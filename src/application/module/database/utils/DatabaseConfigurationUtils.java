package application.module.database.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.plaf.basic.ComboPopup;
import javax.swing.*;
import javax.swing.plaf.ComboBoxUI;
import javax.swing.plaf.basic.*;
import java.awt.*;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import application.module.database.api.MariaDbApiModels;
import application.module.database.gui.DatabaseConfigurationPanel;
import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariadbProfile.DatabaseInfo;
import application.module.database.profile.MariadbProfile.UserGrant;
import application.module.database.profile.MariadbProfile.UserInfo;
import application.module.database.profile.PostgresProfile;
import application.module.database.profile.SQLiteProfile;
import application.utils.io.PathUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Collections;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

public class DatabaseConfigurationUtils {

    private static final Logger logger = LoggerFactory.getLogger(DatabaseConfigurationUtils.class);

    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(String message, int progress);

        default void onLog(String line) {
        }

        /** Server daemon output, distinguished from lifecycle command output. */
        default void onDaemonLog(String line) {
            onLog(line);
        }
    }

    /**
     * A cooperative cancellation token shared between the GUI (which flips it
     * when the user dismisses the progress dialog) and the long-running
     * download / extract loops (which check it on every iteration and abort
     * with an {@link IOException}).
     * <p>
     * While a download or extraction is in progress the token is registered in
     * {@link #ACTIVE_TOKENS}; a JVM shutdown hook cancels every registered token
     * and deletes the partially written artifacts so a restart always sees a
     * clean profile folder.
     */
    public static final class CancelToken {
        private volatile boolean cancelled;
        /** Partially downloaded archive (set before the download starts). */
        private volatile Path partialFile;
        /** Partially extracted folder (set before the extraction starts). */
        private volatile Path partialDir;

        /** @return {@code true} once {@link #cancel()} has been invoked. */
        public boolean isCancelled() {
            return cancelled;
        }

        /** Signals cancellation (idempotent). */
        public synchronized void cancel() {
            cancelled = true;
        }

        public void setPartialFile(Path p) {
            this.partialFile = p;
        }

        public void setPartialDir(Path p) {
            this.partialDir = p;
        }

        public Path getPartialFile() {
            return partialFile;
        }

        public Path getPartialDir() {
            return partialDir;
        }
    }

    /** Live tokens (download/extract in progress) – cancelled + cleaned on JVM shutdown. */
    private static final java.util.Set<CancelToken> ACTIVE_TOKENS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (CancelToken token : ACTIVE_TOKENS) {
                token.cancel();
            }
            // Give the worker thread a brief window to observe the cancellation
            // and run its own cleanup; then force-delete any leftover artifacts.
            for (CancelToken token : ACTIVE_TOKENS) {
                Path file = token.getPartialFile();
                Path dir = token.getPartialDir();
                if (file != null && Files.exists(file)) {
                    deleteQuietly(file);
                }
                if (dir != null && Files.exists(dir)) {
                    try {
                        deleteDirectoryRecursively(dir);
                    } catch (Exception e) {
                        logger.warn("Shutdown cleanup: failed to delete dir {}: {}", dir, e.getMessage());
                    }
                }
            }
        }, "db-download-shutdown"));
    }

    /** Best-effort single-file delete (used by the shutdown hook). */
    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (Exception e) {
            logger.warn("Shutdown cleanup: failed to delete {}: {}", path, e.getMessage());
        }
    }

    /**
     * Base directory for database files and profiles.
     * <p>
     * Relative to the application root (JAR location), not the parent directory.
     */
    public static final String DATABASE_BASE_DIR = "./database";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static JsonObject cachedGlobalSettings;

    public static void downloadFile(String urlString, Path targetPath, ProgressListener listener) throws IOException {
        downloadFile(urlString, targetPath, listener, null);
    }

    public static void downloadFile(String urlString, Path targetPath, ProgressListener listener, CancelToken token) throws IOException {
        if (token != null) {
            token.setPartialFile(targetPath);
            ACTIVE_TOKENS.add(token);
        }
        try {
            URL url = new URL(urlString);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestProperty("User-Agent", "SignumNode-ConfigTool/1.0");

            long fileSize = conn.getContentLengthLong();
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(targetPath.toFile())) {
                byte[] buffer = new byte[8192];
                int read;
                long total = 0;
                while ((read = in.read(buffer)) != -1) {
                    if (token != null && token.isCancelled()) {
                        throw new IOException("Download cancelled");
                    }
                    out.write(buffer, 0, read);
                    total += read;
                    if (fileSize > 0) {
                        int pct = (int) (total * 100 / fileSize);
                        listener.onProgress(String.format("Downloading... %.1f MB", total / 1048576.0), pct);
                    }
                }
            }
        } finally {
            if (token != null) {
                ACTIVE_TOKENS.remove(token);
            }
        }
    }

    public static void extractZip(Path zipFilePath, Path destDir, ProgressListener listener) throws IOException {
        extractZip(zipFilePath, destDir, listener, null);
    }

    public static void extractZip(Path zipFilePath, Path destDir, ProgressListener listener, CancelToken token) throws IOException {
        if (token != null) {
            ACTIVE_TOKENS.add(token);
        }
        try {
            long totalUncompressedSize = 0;
            try (ZipFile zipFile = new ZipFile(zipFilePath.toFile())) {
                Enumeration<? extends ZipEntry> enumeration = zipFile.entries();
                while (enumeration.hasMoreElements()) {
                    ZipEntry entry = enumeration.nextElement();
                    if (!entry.isDirectory()) {
                        totalUncompressedSize += entry.getSize();
                    }
                }
            }

            long currentExtractedBytes = 0;
            Files.createDirectories(destDir);
            try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipFilePath))) {
                ZipEntry entry;
                byte[] buffer = new byte[8192];
                while ((entry = zis.getNextEntry()) != null) {
                    if (token != null && token.isCancelled()) {
                        throw new IOException("Extraction cancelled");
                    }
                    Path newPath = destDir.resolve(entry.getName()).normalize();
                    if (!newPath.startsWith(destDir.normalize())) {
                        throw new IOException("Zip Slip detected: " + entry.getName());
                    }
                    if (entry.isDirectory()) {
                        Files.createDirectories(newPath);
                    } else {
                        Files.createDirectories(newPath.getParent());
                        try (OutputStream out = Files.newOutputStream(newPath)) {
                            int len;
                            while ((len = zis.read(buffer)) > 0) {
                                if (token != null && token.isCancelled()) {
                                    throw new IOException("Extraction cancelled");
                                }
                                out.write(buffer, 0, len);
                                currentExtractedBytes += len;
                                if (totalUncompressedSize > 0 && listener != null) {
                                    int progress = (int) ((currentExtractedBytes * 100L) / totalUncompressedSize);
                                    listener.onProgress("Extracting: " + entry.getName(), progress);
                                }
                            }
                        }
                    }
                    zis.closeEntry();
                }
            }
        } finally {
            if (token != null) {
                ACTIVE_TOKENS.remove(token);
            }
        }
    }

    public static String detectRootFolder(Path zipFilePath) {
        try (ZipFile zipFile = new ZipFile(zipFilePath.toFile())) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            String rootDir = null;
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                int idx = name.indexOf('/');
                if (idx == -1)
                    return null;
                String currentPrefix = name.substring(0, idx);
                if (rootDir == null) {
                    rootDir = currentPrefix;
                } else if (!rootDir.equals(currentPrefix)) {
                    return null;
                }
            }
            return rootDir;
        } catch (IOException e) {
            return null;
        }
    }

    public static void executeExternalProcess(List<String> command, File workingDir, String logPrefix,
            ProgressListener listener)
            throws IOException, InterruptedException {
        executeExternalProcess(command, workingDir, logPrefix, listener, null);
    }

    /**
     * Runs an external process, streaming its combined output to the listener,
     * with extra environment variables (used to pass credentials via the
     * environment instead of the command line, so they never appear in the
     * OS process list or in error messages).
     *
     * @param command           the executable and its arguments (never null)
     * @param workingDir        the working directory (may be null)
     * @param logPrefix         the SLF4J log prefix identifying the operation
     * @param listener          the progress/log listener (may be null)
     * @param extraEnvironment  extra environment variables for the child process
     *                          (may be null or empty)
     * @throws IOException            if the process cannot be started
     * @throws InterruptedException if the wait for the process is interrupted
     */
    public static void executeExternalProcess(List<String> command, File workingDir, String logPrefix,
            ProgressListener listener, Map<String, String> extraEnvironment)
            throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).directory(workingDir).redirectErrorStream(true);
        if (extraEnvironment != null) {
            builder.environment().putAll(extraEnvironment);
        }
        Process process = builder.start();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                logger.info("{}: {}", logPrefix, line);
                if (listener != null)
                    listener.onLog(line);
            }
        }
        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new IOException(logPrefix + " failed with exit code " + exitCode);
        }
    }

    /**
     * Replaces every occurrence of the given secret in the text with a mask,
     * so listener/log lines that would otherwise echo a credential (e.g. a
     * client's error message quoting its arguments) are safe to display.
     *
     * @param text   the text to redact (null-safe)
     * @param secret the secret to mask (an empty/null secret means no-op)
     * @return the redacted text (null when the input is null)
     */
    public static String redactSecret(String text, String secret) {
        if (text == null || secret == null || secret.isEmpty()) {
            return text;
        }
        return text.replace(secret, "********");
    }

    /**
     * Base URL for MariaDB version API.
     */
    public static final String MARIA_DB_API_BASE_URL = "https://downloads.mariadb.org/rest-api/mariadb/";

    /**
     * Fetches the list of available MariaDB major releases from the version
     * API (the {@code major_releases} array; each entry's {@code release_id}
     * becomes a {@link MariaDbApiModels.MainVersionInfo}).
     * <p>
     * Single source of truth for the MariaDB version API (the former
     * {@code MariaDBProfilePanel.fetchMajorReleases} static, relocated here so
     * both the MariaDB profile panel and the future profile wizard can share
     * the headless logic).
     * </p>
     * <p>
     * Failure-tolerant by contract: any error (HTTP status other than 200,
     * malformed JSON, unreachable host) degrades to an EMPTY list — this
     * method never throws.
     * </p>
     *
     * @param apiUrl the version-API base URL to query
     * @return the available major releases in API order (never null, possibly empty)
     */
    public static List<MariaDbApiModels.MainVersionInfo> fetchMajorReleases(String apiUrl) {
        List<MariaDbApiModels.MainVersionInfo> mainVersions = new ArrayList<>();
        try {
            URL url = new URL(apiUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);

            if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    JsonObject response = JsonParser.parseReader(reader).getAsJsonObject();
                    if (response.has("major_releases")) {
                        response.getAsJsonArray("major_releases").forEach(el -> {
                            JsonObject obj = el.getAsJsonObject();
                            MariaDbApiModels.MainVersionInfo mv = new MariaDbApiModels.MainVersionInfo();
                            mv.name = obj.get("release_id").getAsString();
                            mainVersions.add(mv);
                        });
                        logger.debug("Successfully fetched {} MariaDB major releases.", mainVersions.size());
                    }
                }
            }
        } catch (Exception e) {
            logger.error("Error fetching MariaDB major releases: {}", e.getMessage());
        }
        return mainVersions;
    }

    /**
     * JDBC Connection URL parsing pattern.
     */
    public static final Pattern JDBC_URL_PATTERN = Pattern
            .compile("jdbc:(mariadb|postgresql)://([^:/]+)(?::(\\d+))?/([^?]*)(.*)");

    /**
     * Default database credentials.
     */
    public static final String DEFAULT_DB_USER = "signumnode";
    public static final String DEFAULT_DB_PASSWORD = "s1gn00m_n0d3";

    /**
     * Pattern for validating database profile names.
     * Allows only alphanumeric characters, underscores, and hyphens.
     * Profile name must start with a letter or underscore and be 1-64 characters
     * long.
     */
    private static final Pattern VALID_PROFILE_NAME_PATTERN = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_-]{0,63}$");

    /**
     * Validates a database profile name.
     *
     * @param profileName The profile name to validate.
     * @return true if the profile name is valid (alphanumeric characters,
     *         underscores,
     *         and hyphens only; must start with a letter or underscore), false
     *         otherwise.
     */
    public static boolean isValidProfileName(String profileName) {
        if (profileName == null || profileName.isEmpty()) {
            return false;
        }
        return VALID_PROFILE_NAME_PATTERN.matcher(profileName).matches();
    }

    public static class DbUser {
        public String username;
        public String password;
        public String host;
        public String permissions;

        @Override
        public String toString() {
            if (username == null)
                return "";
            StringBuilder sb = new StringBuilder(username);
            if (host != null && !host.isEmpty())
                sb.append("@").append(host);
            if (permissions != null && !permissions.isEmpty())
                sb.append(" (").append(permissions).append(")");
            return sb.toString();
        }
    }

    public static class DbInstance {
        public String name;
        public String url;
        public List<DbUser> users = new ArrayList<>();

        @Override
        public String toString() {
            return name;
        }
    }

    public static class DbProfile {
        public String name;
        public List<DbInstance> databases = new ArrayList<>();

        @Override
        public String toString() {
            return name;
        }
    }

    /**
     * Returns a simplified operating system name (e.g., "windows", "macos",
     * "linux")
     * based on the system property "os.name". This is used for database provider
     * compatibility.
     *
     * @return A string representing the simplified OS name.
     */
    public static String getOsName() {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win"))
            return "windows";
        if (os.contains("mac"))
            return "macos";
        if (os.contains("linux"))
            return "linux";
        return "unknown";
    }

    /**
     * Returns a simplified processor architecture name (e.g., "x64", "arm64")
     * based on the system property "os.arch".
     *
     * @return A string representing the simplified architecture name.
     */
    public static String getOsArch() {
        String arch = System.getProperty("os.arch").toLowerCase();
        if (arch.contains("amd64") || arch.contains("x86_64"))
            return "x64";
        if (arch.contains("aarch64") || arch.contains("arm64"))
            return "arm64";
        return "unknown";
    }

    /**
     * Recursively deletes a directory and its contents.
     *
     * @param path The path to the directory or file to be deleted.
     * @throws IOException If an I/O error occurs during deletion.
     */
    public static void deleteDirectoryRecursively(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(path)) {
                for (Path entry : entries) {
                    deleteDirectoryRecursively(entry);
                }
            }
        }
        Files.delete(path);
    }

    /**
     * Ensures that the base database directory (e.g., `../database`)
     * and engine-specific subdirectories (e.g., `../database/MariaDB`,
     * `../database/PostgreSQL`, `../database/SQLite`) exist.
     * If they do not exist, they are created.
     * exist.
     */
    public static void ensureDirectoryStructure() {
        try {
            Path baseDbPath = PathUtils.resolvePath(DATABASE_BASE_DIR);
            if (Files.notExists(baseDbPath)) {
                Files.createDirectories(baseDbPath);
                logger.info("Created base database directory: {}", baseDbPath);
            }

            for (DatabaseConfigurationPanel.DatabaseEngine engine : DatabaseConfigurationPanel.DatabaseEngine
                    .values()) {
                Path p = baseDbPath.resolve(engine.toString());
                if (Files.notExists(p)) {
                    Files.createDirectories(p);
                    logger.info("Created engine directory: {}", p);
                }
            }
        } catch (IOException e) {
            logger.error("Error ensuring database directory structure: {}", e.getMessage());
        }
    }

    /**
     * Reports whether the given engine has at least one installed instance — i.e. its
     * engine directory (e.g. {@code database/MariaDB}) exists and contains at least one
     * entry (profile folder / binary files).
     * <p>
     * Lightweight SSOT check used by the setup wizard to decide whether the
     * download/install step is actually required ("ha szükséges").
     * </p>
     */
    public static boolean isDatabaseInstalled(DatabaseConfigurationPanel.DatabaseEngine engine) {
        Path dir = PathUtils.resolvePath(DATABASE_BASE_DIR).resolve(engine.toString());
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            return stream.iterator().hasNext();
        } catch (IOException e) {
            logger.warn("Cannot inspect database directory {}: {}", dir, e.getMessage());
            return false;
        }
    }

    /**
     * Loads the global database settings from the `settings.json` file located
     * in the `../database` directory.
     * If the file is missing or empty, it creates a default one.
     *
     * @return A {@link JsonObject} containing the global database settings.
     */
    public static synchronized JsonObject loadGlobalSettings() {
        if (cachedGlobalSettings != null) {
            return cachedGlobalSettings;
        }

        Path settingsFile = PathUtils.resolvePath(DATABASE_BASE_DIR).resolve("settings.json");
        if (Files.exists(settingsFile)) {
            try {
                if (Files.size(settingsFile) > 0) {
                    try (BufferedReader reader = Files.newBufferedReader(settingsFile, StandardCharsets.UTF_8)) {
                        logger.info("Loaded global settings from: {}", settingsFile);
                        cachedGlobalSettings = JsonParser.parseReader(reader).getAsJsonObject();
                        return cachedGlobalSettings;
                    }
                }
            } catch (Exception e) {
                logger.error("Error loading global settings from {}: {}", settingsFile, e.getMessage());
            }
        }
        cachedGlobalSettings = createDefaultSettingsJson(settingsFile);
        return cachedGlobalSettings;
    }

    /**
     * Creates a default `settings.json` file with predefined settings for MariaDB,
     * PostgreSQL, and SQLite.
     * This method is called if the `settings.json` file does not exist or is empty.
     * 
     * @param settingsFile The path where the default settings file should be
     *                     created.
     * @return A {@link JsonObject} containing the default settings.
     */
    private static JsonObject createDefaultSettingsJson(Path settingsFile) {
        JsonObject defaultSettings = new JsonObject();

        // MariaDB defaults
        JsonObject mariaDbSettings = new JsonObject();
        mariaDbSettings.addProperty("versionInfoUrl", MARIA_DB_API_BASE_URL);
        mariaDbSettings.addProperty("downloadBaseUrl", "https://downloads.mariadb.org/interstitial/");
        mariaDbSettings.addProperty("defaultDatabaseName", "signum");
        mariaDbSettings.addProperty("defaultAdminUsername", "root");
        mariaDbSettings.addProperty("defaultAdminPassword", "");
        mariaDbSettings.addProperty("defaultAppUsername", "signumnode");
        mariaDbSettings.addProperty("defaultAppUserPassword", "signum_pwd");
        defaultSettings.add("mariaDb", mariaDbSettings);

        // PostgreSQL defaults (pattern-based: the user-editable download patterns)
        JsonObject postgresqlSettings = new JsonObject();
        postgresqlSettings.addProperty("versionListUrl",
                application.module.database.api.PostgresWindowsReleases.RELEASE_PAGE);
        postgresqlSettings.addProperty("downloadBaseUrl",
                "https://github.com/zonkyio/embedded-postgres-binaries/releases/download/");
        postgresqlSettings.addProperty("versionPattern", "v{version}");
        postgresqlSettings.addProperty("filePattern",
                "embedded-postgres-binaries-{os}-{arch}-{version}.zip");
        JsonArray postgresSupportedOs = new JsonArray();
        postgresSupportedOs.add("windows");
        postgresSupportedOs.add("linux");
        postgresSupportedOs.add("macos");
        postgresqlSettings.add("supportedOs", postgresSupportedOs);
        JsonArray postgresSupportedArch = new JsonArray();
        postgresSupportedArch.add("amd64");
        postgresSupportedArch.add("arm64");
        postgresqlSettings.add("supportedArch", postgresSupportedArch);
        postgresqlSettings.addProperty("defaultDatabaseName", "signum");
        postgresqlSettings.addProperty("defaultAdminUsername", "postgres");
        postgresqlSettings.addProperty("defaultAdminPassword", "");
        postgresqlSettings.addProperty("defaultAppUsername", "signumnode");
        postgresqlSettings.addProperty("defaultAppUserPassword", "signum_pwd");
        defaultSettings.add("postgresql", postgresqlSettings);

        // SQLite defaults
        JsonObject sqliteSettings = new JsonObject();
        sqliteSettings.addProperty("versionListUrl", "");
        sqliteSettings.addProperty("downloadBaseUrl", "");
        sqliteSettings.addProperty("defaultDatabaseName", "signum.sqlite.db");
        defaultSettings.add("sqlite", sqliteSettings);

        try (BufferedWriter writer = Files.newBufferedWriter(settingsFile, StandardCharsets.UTF_8)) {
            writer.write(GSON.toJson(defaultSettings));
            logger.info("Created default global settings file: {}", settingsFile);
        } catch (IOException e) {
            logger.error("Error creating default global settings file {}: {}", settingsFile, e.getMessage());
        }
        return defaultSettings;
    }

    /**
     * Persists the given global settings to the {@code settings.json} file
     * (the {@link #loadGlobalSettings()} counterpart — the single write
     * SSOT) and refreshes the in-memory cache with it.
     *
     * @param settings the settings to persist (not null)
     * @throws IllegalStateException if the file cannot be written — a lost
     *             persist (e.g. a dropped tab order) must never fail silently
     */
    public static synchronized void saveGlobalSettings(JsonObject settings) {
        if (settings == null) {
            throw new IllegalArgumentException("settings must not be null");
        }
        Path settingsFile = PathUtils.resolvePath(DATABASE_BASE_DIR).resolve("settings.json");
        try (BufferedWriter writer = Files.newBufferedWriter(settingsFile, StandardCharsets.UTF_8)) {
            writer.write(GSON.toJson(settings));
            logger.info("Saved global settings to: {}", settingsFile);
        } catch (IOException e) {
            logger.error("Error saving global settings to {}: {}", settingsFile, e.getMessage());
            throw new IllegalStateException("Failed to save global settings to " + settingsFile, e);
        }
        cachedGlobalSettings = settings;
    }

    /**
     * The user-defined profile tab display order (plan D7) — an ordered list
     * of profile names, or {@code null} while unset (the key is absent from
     * {@code settings.json}, the filesystem discovery order applies).
     *
     * @return the persisted tab order (null while unset)
     * @see #setTabOrder(List)
     */
    public static List<String> getTabOrder() {
        JsonObject settings = loadGlobalSettings();
        if (!settings.has("tabOrder") || settings.get("tabOrder").isJsonNull()) {
            return null;
        }
        List<String> order = new ArrayList<>();
        for (JsonElement element : settings.getAsJsonArray("tabOrder")) {
            order.add(element.getAsString());
        }
        return order;
    }

    /**
     * Persists the user-defined profile tab display order (plan D7);
     * {@code null} removes the setting (the discovery order applies again).
     *
     * @param order the ordered profile names (may be null to clear)
     * @see #getTabOrder()
     */
    public static synchronized void setTabOrder(List<String> order) {
        JsonObject settings = loadGlobalSettings();
        if (order == null) {
            settings.remove("tabOrder");
        } else {
            JsonArray array = new JsonArray();
            order.forEach(array::add);
            settings.add("tabOrder", array);
        }
        saveGlobalSettings(settings);
    }

    /**
     * The last selected profile tab (plan D7), or {@code null} while unset.
     *
     * @return the persisted selected profile name (possibly null)
     * @see #setSelectedProfile(String)
     */
    public static String getSelectedProfile() {
        JsonObject settings = loadGlobalSettings();
        if (!settings.has("selectedProfile") || settings.get("selectedProfile").isJsonNull()) {
            return null;
        }
        return settings.get("selectedProfile").getAsString();
    }

    /**
     * Persists the last selected profile tab (plan D7); {@code null} removes
     * the setting.
     *
     * @param profileName the selected profile name (may be null to clear)
     * @see #getSelectedProfile()
     */
    public static synchronized void setSelectedProfile(String profileName) {
        JsonObject settings = loadGlobalSettings();
        if (profileName == null) {
            settings.remove("selectedProfile");
        } else {
            settings.addProperty("selectedProfile", profileName);
        }
        saveGlobalSettings(settings);
    }

    /**
     * Drops the in-memory {@code settings.json} cache so the next
     * {@link #loadGlobalSettings()} re-reads the file from disk.
     * Test support: the JVM-level cache outlives single test classes, and a
     * deterministic persistence round-trip test must read what it wrote.
     */
    public static synchronized void clearGlobalSettingsCache() {
        cachedGlobalSettings = null;
    }

    /**
     * Returns a list of profile names found in the configuration folder for a
     * specific engine.
     *
     * @param confFolder The base configuration folder.
     * @param engine     The database engine name.
     * @return A list of profile names.
     */
    public static List<String> getProfileNames(String confFolder, String engine) {
        // Prioritize Portable Database directory: ../database/<EngineName>
        Path base = PathUtils.resolvePath(DATABASE_BASE_DIR).resolve(engine);

        if (!Files.exists(base))
            return new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(base)) {
            List<String> names = new ArrayList<>();
            for (Path path : stream) {
                if (Files.isDirectory(path)) {
                    names.add(path.getFileName().toString());
                }
            }
            Collections.sort(names);
            return names;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /**
     * Loads a database profile from a profile.json file.
     *
     * @param confFolder  The base configuration folder.
     * @param engine      The database engine name.
     * @param profileName The profile name.
     */
    public static DbProfile loadProfile(String confFolder, String engine, String profileName) {
        // Try Portable directory structure first
        Path profileDir = PathUtils.resolvePath(DATABASE_BASE_DIR).resolve(engine).resolve(profileName);

        Path jsonPath = profileDir.resolve("profile.json");
        if (!Files.exists(jsonPath))
            return null;

        try (BufferedReader reader = Files.newBufferedReader(jsonPath, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            DbProfile profile = new DbProfile();
            profile.name = profileName;

            // Handle new MariaDB portable profile format
            if (engine.equalsIgnoreCase("MariaDB") && (json.has("createdDatabases") || json.has("createdUsers"))) {
                MariadbProfile mProfile = MariadbProfile.fromMetadataSnapshot(profileName, json);
                if (!json.equals(ProfileMetadataStore.read(jsonPath))) {
                    throw new IOException("MariaDB profile metadata changed while loading.");
                }
                for (MariadbProfile.DatabaseInfo dbInfo : mProfile.getCreatedDatabases()) {
                    DbInstance instance = new DbInstance();
                    instance.name = dbInfo.name;
                    instance.url = "jdbc:mariadb://127.0.0.1:" + mProfile.getPort() + "/" + dbInfo.name;

                    for (MariadbProfile.UserInfo uInfo : mProfile.getCreatedUsers()) {
                        for (MariadbProfile.UserGrant grant : uInfo.grants) {
                            // The grant's databaseId is persisted as the database NAME by the
                            // provisioning service (older writes used the DB id), so match either
                            // form — mirroring the PostgreSQL branch — and keep the user to a
                            // single entry when several of its grants cover this instance.
                            boolean matches = grant.databaseId.equals(dbInfo.id)
                                    || grant.databaseId.equals(dbInfo.name)
                                    || grant.databaseId.equals("global");
                            if (!matches) {
                                continue;
                            }
                            DbUser user = instance.users.stream()
                                    .filter(existing -> uInfo.username.equals(existing.username))
                                    .findFirst().orElse(null);
                            if (user == null) {
                                user = new DbUser();
                                instance.users.add(user);
                            }
                            user.username = uInfo.username;
                            user.password = uInfo.password;
                            user.host = uInfo.host;
                            user.permissions = grant.permissions;
                        }
                    }
                    profile.databases.add(instance);
                }
            } else if (engine.equalsIgnoreCase("SQLite") && (json.has("DB.Url")
                    || json.has(SQLiteProfile.CFG_JOURNAL_MODE)
                    || json.has(SQLiteProfile.CFG_CACHE_SIZE))) {
                // Portable SQLite profile format: the profile.json carries the
                // engine settings; the JDBC URL is a derived value (a legacy
                // stored DB.Url wins — see SQLiteProfile).
                DbInstance instance = new DbInstance();
                instance.name = profileName;
                instance.url = new SQLiteProfile(profileName, json).getDbUrl();
                profile.databases.add(instance);
            } else if (json.has("databases")) {
                // Legacy/Generic format
                JsonArray dbs = json.getAsJsonArray("databases");
                for (JsonElement dbEl : dbs) {
                    JsonObject dbObj = dbEl.getAsJsonObject();
                    DbInstance db = new DbInstance();
                    db.name = dbObj.get("name").getAsString();
                    db.url = dbObj.get("url").getAsString();
                    if (dbObj.has("users")) {
                        JsonArray users = dbObj.getAsJsonArray("users");
                        for (JsonElement uEl : users) {
                            JsonObject uObj = uEl.getAsJsonObject();
                            DbUser user = new DbUser();
                            user.username = uObj.get("username").getAsString();
                            user.password = uObj.get("password").getAsString();
                            db.users.add(user);
                        }
                    }
                    profile.databases.add(db);
                }
            }
            if (engine.equalsIgnoreCase("PostgreSQL")
                    && (json.has("createdDatabases") || json.has("createdUsers"))) {
                PostgresProfile postgres = new PostgresProfile(profileName, json);
                if (!json.equals(ProfileMetadataStore.read(jsonPath))) {
                    throw new IOException("PostgreSQL profile metadata changed while loading.");
                }
                addPostgresInstances(profile, postgres);
            }
            return profile;
        } catch (IOException | RuntimeException e) {
            logger.warn("Could not load {} database profile '{}' ({})",
                    engine, profileName, e.getClass().getSimpleName());
            return null;
        }

    }

    private static void addPostgresInstances(DbProfile profile, PostgresProfile postgres) {
        for (PostgresProfile.DatabaseInfo database : postgres.getCreatedDatabases()) {
            String url = "jdbc:postgresql://localhost:" + postgres.getPort() + "/" + database.name;
            DbInstance instance = profile.databases.stream()
                    .filter(existing -> url.equals(existing.url))
                    .findFirst().orElse(null);
            if (instance == null) {
                instance = new DbInstance();
                instance.name = database.name;
                instance.url = url;
                profile.databases.add(instance);
            }
            for (PostgresProfile.UserInfo account : postgres.getCreatedUsers()) {
                for (PostgresProfile.UserGrant grant : account.grants) {
                    boolean matches = database.id.equals(grant.databaseId)
                            || database.name.equals(grant.databaseId)
                            || ("global".equals(grant.databaseId) && "postgres".equals(database.name));
                    if (matches) {
                        DbUser user = instance.users.stream()
                                .filter(existing -> account.username.equals(existing.username))
                                .findFirst().orElse(null);
                        if (user == null) {
                            user = new DbUser();
                            instance.users.add(user);
                        }
                        user.username = account.username;
                        user.password = account.password;
                        user.host = account.host;
                        user.permissions = grant.permissions;
                    }
                }
            }
        }
    }

    /**
     * A custom JComboBox that allows multiple checkbox selections.
     */
    public static class CheckSelectionComboBox extends JComboBox<String> {
        private final String initialValue;
        private final String[] options;
        private final List<JCheckBox> checkboxes = new ArrayList<>();
        private final String allKeyword;
        private final Consumer<String> onChange;

        public CheckSelectionComboBox(String initialValue, String[] options, String allKeyword,
                Consumer<String> onChange) {
            this.initialValue = initialValue;
            this.options = options;
            this.allKeyword = allKeyword;
            this.onChange = onChange;

            setFocusable(false); // Prevents the focus border from appearing on the header.

            // Manually trigger updateUI now that instance fields are ready.
            updateUI();
        }

        /**
         * Overrides updateUI to ensure that the custom popup is used, while
         * preserving the Look and Feel's default rendering for the combo box itself
         * and its arrow button.
         */
        @Override
        public void updateUI() {
            // Guard against early calls from JComboBox constructor before instance fields
            // are set.
            if (checkboxes == null || options == null || allKeyword == null) {
                super.updateUI();
                return;
            }

            checkboxes.clear();

            // First, let the default Look and Feel install its UI delegate.
            // UI replacement is avoided to prevent reflection and NPE issues.
            super.updateUI();

            setRenderer(new BasicComboBoxRenderer() {
                @Override
                public Component getListCellRendererComponent(JList list, Object value, int index, boolean isSelected,
                        boolean cellHasFocus) {
                    if (index == -1) {
                        // Do not show selection background for the closed header
                        isSelected = false;
                    }
                    super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);

                    // Text is overwritten with selected items only for the header (index == -1).
                    if (index == -1) {
                        String text = getSelectedItemsString();
                        setText(text.isEmpty() ? "None" : text);
                    } else {
                        // Dropdown list displays nothing (if visible)
                        // as a custom PopupMenu is used instead.
                        setText("");
                    }

                    return this;
                }
            });

            setModel(new DefaultComboBoxModel<>(new String[] { "" }));

            // Initialize checkboxes
            JCheckBox allCb = new JCheckBox(allKeyword);
            checkboxes.add(allCb);
            for (String opt : options) {
                checkboxes.add(new JCheckBox(opt));
            }

            updateState(initialValue);

            // Add listeners
            allCb.addActionListener(e -> {
                boolean sel = allCb.isSelected();
                for (int i = 1; i < checkboxes.size(); i++)
                    checkboxes.get(i).setSelected(sel);
                handleSelection();
            });

            for (int i = 1; i < checkboxes.size(); i++) {
                JCheckBox cb = checkboxes.get(i);
                cb.addActionListener(e -> {
                    if (!cb.isSelected())
                        checkboxes.get(0).setSelected(false);
                    else {
                        boolean allSelected = true;
                        for (int j = 1; j < checkboxes.size(); j++)
                            if (!checkboxes.get(j).isSelected())
                                allSelected = false;
                        checkboxes.get(0).setSelected(allSelected);
                    }
                    handleSelection();
                });
            }

            // Custom popup display is forced on every click,
            // as the Look & Feel might swallow the setPopupVisible call.
            MouseAdapter clickHandler = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (isEnabled())
                        showCustomPopup();
                }
            };
            this.addMouseListener(clickHandler);
            for (Component c : getComponents()) {
                c.addMouseListener(clickHandler);
            }
        }

        /**
         * Popup display is intercepted. A custom JPopupMenu is displayed instead
         * of using the internal, problematic JComboBox popup.
         */
        @Override
        public void setPopupVisible(boolean v) {
            if (v && isEnabled())
                showCustomPopup();
        }

        private void showCustomPopup() {
            if (checkboxes == null || checkboxes.isEmpty())
                return;

            JPopupMenu popup = new JPopupMenu();
            popup.setBorder(UIManager.getBorder("PopupMenu.border"));

            // Background is explicitly set from the theme.
            Color bg = UIManager.getColor("Panel.background");
            if (bg == null)
                bg = Color.WHITE;
            popup.setBackground(bg);

            // GridLayout(0, 1) ensures checkboxes are arranged vertically.
            JPanel panel = new JPanel(new java.awt.GridLayout(0, 1));
            panel.setBackground(bg);

            for (JCheckBox cb : checkboxes) {
                cb.setOpaque(true);
                cb.setBackground(bg);
                cb.setVisible(true);
                panel.add(cb);
            }

            JScrollPane sp = new JScrollPane(panel);
            sp.setBorder(null);
            sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            sp.getViewport().setBackground(bg);
            popup.add(sp);

            // Sizing: at least ComboBox width, height based on checkbox count.
            int width = Math.max(getWidth(), 250);
            int height = Math.min(checkboxes.size() * 25 + 10, 400);
            sp.setPreferredSize(new Dimension(width, height));

            popup.pack();
            popup.show(this, 0, getHeight());
        }

        private void handleSelection() {
            CheckSelectionComboBox.this.repaint();
            if (onChange != null)
                onChange.accept(getSelectedItemsString());
        }

        public void updateState(String value) {
            boolean isAll = allKeyword.equalsIgnoreCase(value);
            checkboxes.get(0).setSelected(isAll);
            java.util.Set<String> set = value == null ? java.util.Collections.emptySet()
                    : java.util.Arrays.stream(value.split(",")).map(String::trim).map(String::toUpperCase)
                            .collect(Collectors.toSet());

            for (int i = 1; i < checkboxes.size(); i++) {
                checkboxes.get(i).setSelected(isAll || set.contains(checkboxes.get(i).getText().toUpperCase()));
            }
            repaint();
        }

        public String getSelectedItemsString() {
            if (checkboxes.get(0).isSelected())
                return allKeyword;
            return checkboxes.stream().skip(1).filter(AbstractButton::isSelected)
                    .map(AbstractButton::getText).collect(Collectors.joining(","));
        }

    }
}
