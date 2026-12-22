package application.module.database.profile;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import application.module.database.gui.DatabaseConfigurationPanel;
import application.module.database.api.PostgresWindowsReleases;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.DatabaseConfigurationUtils.ProgressListener;
import application.module.database.utils.ProfileMetadataStore;
import application.utils.io.PathUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * PostgreSQL profile implementation for portable database management.
 */
public class PostgresProfile {
    private static final Logger logger = LoggerFactory.getLogger(PostgresProfile.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static class DatabaseInfo {
        public String id;
        public String name;
        public String user;
        public String permissions;

        public DatabaseInfo(String id, String name, String user, String permissions) {
            this.id = id;
            this.name = name;
            this.user = user;
            this.permissions = permissions;
        }
    }

    public static class UserGrant {
        public String databaseId;
        public String permissions;

        public UserGrant(String databaseId, String permissions) {
            this.databaseId = databaseId;
            this.permissions = permissions;
        }
    }

    public static class UserInfo {
        public String id;
        public String username;
        public String password;
        public String host;
        public List<UserGrant> grants = new ArrayList<>();

        public UserInfo(String id, String username, String password, String host) {
            this.id = id;
            this.username = username;
            this.password = password;
            this.host = host != null ? host : "localhost";
        }
    }

    // Directory and File Constants
    public static final String BIN_DIR = "bin";
    public static final String DATA_DIR = "data";
    public static final String CONFIG_FILE = "postgresql.conf";
    public static final String HBA_FILE = "pg_hba.conf";
    public static final String WIN_INIT_EXE = "initdb.exe";
    public static final String LIN_INIT_EXE = "initdb";
    public static final String WIN_DAEMON_EXE = "postgres.exe";
    public static final String LIN_DAEMON_EXE = "postgres";
    public static final String WIN_CTL_EXE = "pg_ctl.exe";
    public static final String LIN_CTL_EXE = "pg_ctl";

    public static final String CFG_PORT = "port";
    public static final String DEFAULT_PORT = "5432";

    /**
     * PostgreSQL's documented built-in defaults for the parameters offered in the
     * instance editors (the wizard's initialization step and the profile panel),
     * so both surfaces share one source of truth for the known parameter set and
     * the "reset to defaults" action.
     */
    public static final Map<String, String> KNOWN_DEFAULTS = Map.ofEntries(
            Map.entry(CFG_PORT, DEFAULT_PORT),
            Map.entry("max_connections", "100"),
            Map.entry("shared_buffers", "128MB"),
            Map.entry("effective_cache_size", "4GB"),
            Map.entry("maintenance_work_mem", "64MB"),
            Map.entry("work_mem", "4MB"),
            Map.entry("checkpoint_completion_target", "0.9"),
            Map.entry("wal_buffers", "-1"),
            Map.entry("default_statistics_target", "100"),
            Map.entry("random_page_cost", "4"),
            Map.entry("huge_pages", "try"),
            Map.entry("min_wal_size", "80MB"),
            Map.entry("max_wal_size", "1GB"));

    private String profileName;
    private Path profileRoot;
    private final String currentOsName;
    private String installedVersion;
    private String downloadedVersion;
    private String downloadedOs;
    private String downloadedArch;
    private String binaryFolderName;
    private boolean step1Completed;
    private boolean step2Completed;
    private boolean step3Completed;
    private boolean isReady;
    private String adminUsername;
    private String adminPassword;
    private final List<DatabaseInfo> createdDatabases = new ArrayList<>();
    private final List<UserInfo> createdUsers = new ArrayList<>();
    private String configFilePath;
    // Whether the application should start this database instance automatically
    // when it launches (auto-start) and stop it automatically on shutdown
    // (auto-stop). The database profile is the single source of truth for both;
    // the Node Configuration panel edits the currently-linked profile's values.
    private boolean autoStart;
    private boolean autoStop;

    private final Map<String, String> configuration = new LinkedHashMap<>();
    private final Set<String> visibleProperties = new LinkedHashSet<>();
    private byte[] loadedConfigBytes;
    private JsonObject loadedMetadata;
    private boolean checkMetadataConflicts;

    public PostgresProfile(String profileName) {
        this.profileName = profileName;
        this.profileRoot = (profileName != null && !profileName.trim().isEmpty())
                ? PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                        .resolve(DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL.toString()).resolve(profileName)
                : null;
        this.currentOsName = DatabaseConfigurationUtils.getOsName();
        this.adminUsername = "postgres";
        this.adminPassword = "";
        initDefaultConfiguration();
    }

    /**
     * Loads a previously saved profile without substituting defaults for missing metadata.
     *
     * @param profileName the existing profile name
     * @return the profile with its saved installation and configuration
     * @throws IOException if the metadata cannot be read
     */
    public static PostgresProfile loadExisting(String profileName) throws IOException {
        if (profileName == null || profileName.isBlank()) {
            throw new IllegalArgumentException("The profile name is missing.");
        }
        Path name = Path.of(profileName);
        if (name.isAbsolute() || name.getNameCount() != 1
                || profileName.equals(".") || profileName.equals("..")) {
            throw new IllegalArgumentException("Invalid PostgreSQL profile name.");
        }
        Path metadata = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve(DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL.toString())
                .resolve(profileName).resolve("profile.json");
        try (BufferedReader reader = Files.newBufferedReader(metadata, StandardCharsets.UTF_8)) {
            JsonElement document = com.google.gson.JsonParser.parseReader(reader);
            if (!document.isJsonObject()) {
                throw new IOException("Invalid PostgreSQL profile metadata: " + metadata);
            }
            return new PostgresProfile(profileName, document.getAsJsonObject());
        } catch (com.google.gson.JsonParseException ex) {
            throw new IOException("Invalid PostgreSQL profile metadata: " + metadata, ex);
        }
    }

    private void initDefaultConfiguration() {
        configuration.put(CFG_PORT, DEFAULT_PORT);
        visibleProperties.add(CFG_PORT);
    }

    public PostgresProfile(String profileName, JsonObject json) {
        this(profileName);
        this.loadedMetadata = json.deepCopy();
        this.installedVersion = getString(json, "installedVersion", null);
        this.downloadedVersion = getString(json, "downloadedVersion", null);
        this.downloadedOs = getString(json, "downloadedOs", null);
        this.downloadedArch = getString(json, "downloadedArch", null);
        this.binaryFolderName = getString(json, "binaryFolderName", null);
        this.step1Completed = getBoolean(json, "step1Completed");
        this.step2Completed = getBoolean(json, "step2Completed");
        this.step3Completed = getBoolean(json, "step3Completed");
        this.isReady = getBoolean(json, "isReady");
        this.adminUsername = getString(json, "adminUsername", "postgres");
        this.adminPassword = getString(json, "adminPassword", "");
        this.configFilePath = getString(json, "configFilePath", null);
        this.autoStart = getBoolean(json, "autoStart");
        this.autoStop = getBoolean(json, "autoStop");

        loadSettingsFromConfig();

        if (json.has("createdDatabases") && !json.get("createdDatabases").isJsonNull()) {
            JsonArray dbs = json.getAsJsonArray("createdDatabases");
            for (JsonElement el : dbs) {
                JsonObject obj = el.getAsJsonObject();
                createdDatabases.add(new DatabaseInfo(
                        getString(obj, "id", UUID.randomUUID().toString().substring(0, 8)),
                        getString(obj, "name", ""),
                        getString(obj, "user", ""),
                        getString(obj, "permissions", "")));
            }
        }

        if (json.has("createdUsers") && !json.get("createdUsers").isJsonNull()) {
            JsonArray users = json.getAsJsonArray("createdUsers");
            for (JsonElement el : users) {
                JsonObject obj = el.getAsJsonObject();
                UserInfo user = new UserInfo(
                        getString(obj, "id", UUID.randomUUID().toString().substring(0, 8)),
                        getString(obj, "username", ""),
                        getString(obj, "password", ""),
                        getString(obj, "host", "localhost"));
                if (obj.has("grants")) {
                    obj.getAsJsonArray("grants").forEach(g -> {
                        JsonObject gObj = g.getAsJsonObject();
                        user.grants.add(new UserGrant(getString(gObj, "databaseId", "global"),
                                getString(gObj, "permissions", "ALL")));
                    });
                }
                createdUsers.add(user);
            }
        }
    }

    private static String getString(JsonObject json, String memberName, String defaultValue) {
        return json.has(memberName) && !json.get(memberName).isJsonNull() ? json.get(memberName).getAsString()
                : defaultValue;
    }

    private static boolean getBoolean(JsonObject json, String memberName) {
        return json.has(memberName) && !json.get(memberName).isJsonNull() && json.get(memberName).getAsBoolean();
    }

    /**
     * Whether the application starts this database instance automatically when
     * it launches.
     *
     * @return {@code true} if auto-start is enabled for this profile
     */
    public boolean isAutoStart() {
        return autoStart;
    }

    /**
     * Sets whether the application starts this database instance automatically
     * when it launches.
     *
     * @param autoStart the desired auto-start state (persist via {@link #saveToProfileJson})
     */
    public void setAutoStart(boolean autoStart) {
        this.autoStart = autoStart;
    }

    /**
     * Whether the application stops this database instance automatically on
     * shutdown.
     *
     * @return {@code true} if auto-stop is enabled for this profile
     */
    public boolean isAutoStop() {
        return autoStop;
    }

    /**
     * Sets whether the application stops this database instance automatically on
     * shutdown.
     *
     * @param autoStop the desired auto-stop state (persist via {@link #saveToProfileJson})
     */
    public void setAutoStop(boolean autoStop) {
        this.autoStop = autoStop;
    }

    /**
     * Persists the auto start/stop flags to this profile's metadata file (the
     * single source of truth), updating the in-memory state and the on-disk
     * document in one conflict-checked write.
     *
     * @param autoStart whether the application starts this instance at launch
     * @param autoStop  whether the application stops this instance on shutdown
     * @throws IOException if the metadata file cannot be read or written, or it
     *                     changed concurrently
     */
    public void setAutoStartAndStop(boolean autoStart, boolean autoStop) throws IOException {
        saveToProfileJson(Map.of("autoStart", autoStart, "autoStop", autoStop));
        this.autoStart = autoStart;
        this.autoStop = autoStop;
    }

    public JsonObject toJsonObject() {
        JsonObject json = new JsonObject();
        json.addProperty("step1Completed", step1Completed);
        json.addProperty("step2Completed", step2Completed);
        json.addProperty("step3Completed", step3Completed);
        json.addProperty("isReady", isReady);
        json.addProperty("autoStart", autoStart);
        json.addProperty("autoStop", autoStop);
        if (installedVersion != null)
            json.addProperty("installedVersion", installedVersion);
        if (downloadedVersion != null)
            json.addProperty("downloadedVersion", downloadedVersion);
        if (downloadedOs != null)
            json.addProperty("downloadedOs", downloadedOs);
        if (downloadedArch != null)
            json.addProperty("downloadedArch", downloadedArch);
        if (binaryFolderName != null)
            json.addProperty("binaryFolderName", binaryFolderName);
        json.addProperty("adminUsername", adminUsername);
        json.addProperty("adminPassword", adminPassword);
        if (configFilePath != null)
            json.addProperty("configFilePath", configFilePath);

        if (!createdDatabases.isEmpty()) {
            JsonArray dbs = new JsonArray();
            for (DatabaseInfo db : createdDatabases) {
                JsonObject dbObj = new JsonObject();
                dbObj.addProperty("id", db.id);
                dbObj.addProperty("name", db.name);
                dbObj.addProperty("user", db.user);
                dbObj.addProperty("permissions", db.permissions);
                dbs.add(dbObj);
            }
            json.add("createdDatabases", dbs);
        }

        if (!createdUsers.isEmpty()) {
            JsonArray users = new JsonArray();
            for (UserInfo user : createdUsers) {
                JsonObject uObj = new JsonObject();
                uObj.addProperty("id", user.id);
                uObj.addProperty("username", user.username);
                uObj.addProperty("password", user.password);
                uObj.addProperty("host", user.host);
                JsonArray grants = new JsonArray();
                for (UserGrant grant : user.grants) {
                    JsonObject gObj = new JsonObject();
                    gObj.addProperty("databaseId", grant.databaseId);
                    gObj.addProperty("permissions", grant.permissions);
                    grants.add(gObj);
                }
                uObj.add("grants", grants);
                users.add(uObj);
            }
            json.add("createdUsers", users);
        }
        return json;
    }

    public Path getBaseDir() {
        if (profileRoot == null)
            return null;
        return (binaryFolderName != null && !binaryFolderName.isEmpty()) ? profileRoot.resolve(binaryFolderName)
                : profileRoot;
    }

    public Path getBinPath() {
        Path base = getBaseDir();
        return base != null ? base.resolve(BIN_DIR) : null;
    }

    public Path getDataPath() {
        Path base = getBaseDir();
        return base != null ? base.resolve(DATA_DIR) : null;
    }

    public Path getConfigPath() {
        Path data = getDataPath();
        return data != null ? data.resolve(CONFIG_FILE) : null;
    }

    /** Whether the current configuration file was read successfully. */
    public boolean hasLoadedConfiguration() {
        return loadedConfigBytes != null;
    }

    public Path getHbaPath() {
        Path data = getDataPath();
        return data != null ? data.resolve(HBA_FILE) : null;
    }

    public Path getInitExecutablePath() {
        Path bin = getBinPath();
        if (bin == null)
            return null;
        return bin.resolve(currentOsName.equalsIgnoreCase("windows") ? WIN_INIT_EXE : LIN_INIT_EXE);
    }

    public Path getCtlExecutablePath() {
        Path bin = getBinPath();
        if (bin == null)
            return null;
        return bin.resolve(currentOsName.equalsIgnoreCase("windows") ? WIN_CTL_EXE : LIN_CTL_EXE);
    }

    public String getProfileName() {
        return profileName;
    }

    public String getInstalledVersion() {
        return installedVersion;
    }

    public String getDownloadedVersion() {
        return downloadedVersion;
    }

    public String getDownloadedOs() {
        return downloadedOs;
    }

    public String getDownloadedArch() {
        return downloadedArch;
    }

    public boolean isStep1Completed() {
        return step1Completed;
    }

    public boolean isStep2Completed() {
        return step2Completed;
    }

    public boolean isStep3Completed() {
        return step3Completed;
    }

    public boolean isReady() {
        return isReady;
    }

    public String getPort() {
        return configuration.getOrDefault(CFG_PORT, DEFAULT_PORT);
    }

    public void setProfileName(String profileName) {
        this.profileName = profileName;
        this.profileRoot = (profileName != null && !profileName.trim().isEmpty())
                ? PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                        .resolve(DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL.toString()).resolve(profileName)
                : null;
    }

    public String getAdminUsername() {
        return adminUsername;
    }

    public String getAdminPassword() {
        return adminPassword;
    }

    public String getConfigFilePath() {
        return configFilePath;
    }

    public List<DatabaseInfo> getCreatedDatabases() {
        return createdDatabases;
    }

    public List<UserInfo> getCreatedUsers() {
        return createdUsers;
    }

    public Map<String, String> getConfiguration() {
        return configuration;
    }

    public Set<String> getVisibleProperties() {
        return visibleProperties;
    }

    public void setAdminUsername(String adminUsername) {
        this.adminUsername = adminUsername;
    }

    public void setAdminPassword(String adminPassword) {
        this.adminPassword = adminPassword;
    }

    /**
     * Validates and stages settings for a new instance without writing profile metadata.
     *
     * @param username initial PostgreSQL administrator name
     * @param password initial administrator password
     * @param settings configuration values, including the port if changed
     * @throws IllegalArgumentException if the administrator, password, or port is invalid
     * @throws IllegalStateException if the instance has already been initialized
     * @throws IOException if a configuration setting cannot be written safely
     */
    public void configureInitialization(String username, String password, Map<String, String> settings)
            throws IOException {
        if (step2Completed) {
            throw new IllegalStateException("The PostgreSQL profile is already initialized.");
        }
        String validatedUsername = PostgresSqlIdentifiers.requireUserName(username);
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("Admin password must not be empty.");
        }
        Map<String, String> staged = new LinkedHashMap<>(configuration);
        staged.putAll(Objects.requireNonNull(settings, "settings"));
        validateConfigurationSettings(staged);
        int port;
        try {
            port = Integer.parseInt(staged.getOrDefault(CFG_PORT, "").trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Port must be between 1 and 65535.", ex);
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 1 and 65535.");
        }
        staged.put(CFG_PORT, Integer.toString(port));
        adminUsername = validatedUsername;
        adminPassword = password;
        configuration.clear();
        configuration.putAll(staged);
    }

    public void addVisibleProperty(String key, String value) {
        visibleProperties.add(key);
        configuration.put(key, value);
    }

    public void removeProperty(String key) {
        visibleProperties.remove(key);
        configuration.remove(key);
    }

    public boolean isKeyInConfigFile(String key) {
        return visibleProperties.contains(key);
    }

    public void install(String downloadUrl, String version, String arch, ProgressListener listener) throws IOException {
        install(downloadUrl, version, arch, listener, null);
    }

    /**
     * Step 1: downloads and extracts the PostgreSQL binaries, with cooperative cancellation.
     *
     * @param downloadUrl the URL of the archive to install
     * @param version     the version string to record in the profile state
     * @param arch        the architecture string to record in the profile state
     * @param listener    progress callback (may be null)
     * @param token       cooperative cancellation token (may be null); when cancelled the
     *                    download/extract aborts so the caller can surface the suspended state
     * @throws IOException if the download or extraction fails (including cancellation)
     */
    public void install(String downloadUrl, String version, String arch, ProgressListener listener,
            DatabaseConfigurationUtils.CancelToken token) throws IOException {
        String filename = downloadUrl.substring(downloadUrl.lastIndexOf('/') + 1);
        Path archiveFile = this.profileRoot.resolve(filename);
        if (!Files.exists(archiveFile)) {
            DatabaseConfigurationUtils.downloadFile(downloadUrl, archiveFile, listener, token);
        }
        this.binaryFolderName = DatabaseConfigurationUtils.detectRootFolder(archiveFile);
        DatabaseConfigurationUtils.extractZip(archiveFile, this.profileRoot, listener, token);
        completeInstallation(version, arch);
    }

    /**
     * Downloads a vendor archive into an isolated staging directory, verifies its
     * SHA-256 checksum, and installs it without replacing an existing directory.
     */
    public void installWindowsRelease(PostgresWindowsReleases.Release release, ProgressListener listener)
            throws IOException {
        installWindowsRelease(release, listener, null);
    }

    /**
     * Downloads a vendor archive into an isolated staging directory, verifies its
     * SHA-256 checksum, and installs it without replacing an existing directory.
     *
     * @param release  the vendor release to install (must be non-null and valid)
     * @param listener progress callback (must not be null)
     * @param token    cooperative cancellation token (may be null); the staging directory is
     *                 always cleaned up, including when the download or extraction is cancelled
     * @throws IOException            if the download, checksum verification, or install fails
     *                                (including cancellation)
     * @throws IllegalArgumentException if {@code release} or {@code listener} is null
     */
    public void installWindowsRelease(PostgresWindowsReleases.Release release, ProgressListener listener,
            DatabaseConfigurationUtils.CancelToken token) throws IOException {
        if (profileRoot == null || release == null || listener == null) {
            throw new IllegalArgumentException("Profile, release and progress listener are required.");
        }
        Files.createDirectories(profileRoot);
        Path target = profileRoot.resolve("pgsql");
        if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The PostgreSQL installation directory already exists: " + target);
        }
        String checksum = PostgresWindowsReleases.checksum(release);
        Path staging = Files.createTempDirectory(profileRoot, ".postgres-install-");
        try {
            Path archive = staging.resolve("postgresql.zip");
            PostgresWindowsReleases.download(release, archive, listener, token);
            verifyArchiveChecksum(archive, checksum);
            Path extracted = staging.resolve("contents");
            DatabaseConfigurationUtils.extractZip(archive, extracted, listener, token);
            Path binaryRoot = extracted.resolve("pgsql");
            if (!Files.isRegularFile(binaryRoot.resolve("bin").resolve("initdb.exe"))
                    || !Files.isRegularFile(binaryRoot.resolve("bin").resolve("pg_ctl.exe"))
                    || !Files.isRegularFile(binaryRoot.resolve("bin").resolve("postgres.exe"))) {
                throw new IOException("The downloaded archive is missing PostgreSQL server binaries.");
            }
            Files.move(binaryRoot, target);
            binaryFolderName = "pgsql";
            completeInstallation(release.version(), "x64");
        } finally {
            DatabaseConfigurationUtils.deleteDirectoryRecursively(staging);
        }
    }

    static void verifyArchiveChecksum(Path archive, String expected) throws IOException {
        final java.security.MessageDigest digest;
        try {
            digest = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IOException("SHA-256 is unavailable.", ex);
        }
        try (InputStream input = Files.newInputStream(archive)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }
        String actual = java.util.HexFormat.of().formatHex(digest.digest());
        if (!actual.equalsIgnoreCase(expected)) {
            throw new IOException("PostgreSQL archive checksum verification failed.");
        }
    }

    private void completeInstallation(String version, String arch) throws IOException {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("step1Completed", true);
        metadata.put("installedVersion", version);
        metadata.put("downloadedVersion", version);
        metadata.put("downloadedOs", currentOsName);
        metadata.put("downloadedArch", arch);
        metadata.put("binaryFolderName", binaryFolderName);
        saveToProfileJson(metadata);
        this.downloadedVersion = version;
        this.installedVersion = version;
        this.downloadedOs = currentOsName;
        this.downloadedArch = arch;
        this.step1Completed = true;
        this.updateReadiness();
    }

    public void initializeInstance(ProgressListener listener) throws IOException, InterruptedException {
        Path dataPath = getDataPath();
        listener.onProgress("Preparing data directory...", 10);
        Path initExe = getInitExecutablePath();
        if (dataPath == null || initExe == null || !Files.isRegularFile(initExe)) {
            throw new IOException("PostgreSQL binaries are not installed for this profile.");
        }
        validateConfigurationSettings(configuration);
        Files.createDirectory(dataPath);

        listener.onProgress("Running initdb...", 40);
        Path pwFile = Files.createTempFile(getBaseDir(), "postgres-init-", ".pw");
        try {
            Files.write(pwFile, adminPassword.getBytes(StandardCharsets.UTF_8));
            List<String> command = Arrays.asList(initExe.toAbsolutePath().toString(), "-D",
                    dataPath.toAbsolutePath().toString(), "-U", adminUsername, "--auth=md5",
                    "--pwfile=" + pwFile.toAbsolutePath());
            DatabaseConfigurationUtils.executeExternalProcess(command, getBaseDir().toFile(), "Postgres Init", listener);
        } finally {
            Files.deleteIfExists(pwFile);
        }

        listener.onProgress("Writing configuration...", 70);
        Map<String, String> initialConfiguration = new LinkedHashMap<>(configuration);
        loadSettingsFromConfig();
        saveConfiguration(initialConfiguration);

        String initializedConfigPath = PathUtils.toRelative(getConfigPath());
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("step2Completed", true);
        metadata.put("configFilePath", initializedConfigPath);
        metadata.put("adminUsername", adminUsername);
        metadata.put("adminPassword", adminPassword);
        saveToProfileJson(metadata);
        this.configFilePath = initializedConfigPath;
        this.step2Completed = true;
        this.updateReadiness();
    }

    /**
     * Saves only the supplied settings, preserving all other configuration lines.
     * A changed file is rejected rather than overwriting another editor's changes.
     *
     * @param updates settings to save
     * @throws IOException if the file changed or cannot be saved
     */
    public void saveConfiguration(Map<String, String> updates) throws IOException {
        validateConfigurationSettings(updates);
        Path configPath = getConfigPath();
        if (configPath == null || loadedConfigBytes == null) {
            throw new IOException("PostgreSQL configuration has not been loaded.");
        }
        byte[] current = Files.readAllBytes(configPath);
        if (!Arrays.equals(loadedConfigBytes, current)) {
            throw new IOException("PostgreSQL configuration changed externally. Reload the profile and retry.");
        }
        String text = new String(current, StandardCharsets.UTF_8);
        for (Map.Entry<String, String> entry : updates.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                    "(?m)^[\\t ]*" + java.util.regex.Pattern.quote(key) + "[\\t ]*=.*$");
            java.util.regex.Matcher matcher = pattern.matcher(text);
            int start = -1;
            int end = -1;
            while (matcher.find()) {
                start = matcher.start();
                end = matcher.end();
            }

            String replacement = key + " = '" + value.replace("\\", "\\\\").replace("'", "''") + "'";
            if (start >= 0) {
                text = text.substring(0, start) + replacement + text.substring(end);
            } else {
                text += (text.isEmpty() || text.endsWith("\n") ? "" : System.lineSeparator())
                        + replacement + System.lineSeparator();
            }
        }
        Path temporary = Files.createTempFile(configPath.getParent(), ".postgresql-conf-", ".tmp");
        try {
            byte[] updated = text.getBytes(StandardCharsets.UTF_8);
            Files.write(temporary, updated);
            if (!Arrays.equals(current, Files.readAllBytes(configPath))) {
                throw new IOException("PostgreSQL configuration changed externally. Reload the profile and retry.");
            }
            Files.move(temporary, configPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            loadedConfigBytes = updated;
            configuration.putAll(updates);
            visibleProperties.addAll(updates.keySet());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void validateConfigurationSettings(Map<String, String> settings) throws IOException {
        for (Map.Entry<String, String> entry : settings.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || !key.matches("[A-Za-z_][A-Za-z0-9_.]*") || value == null
                    || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('\0') >= 0) {
                throw new IOException("Invalid PostgreSQL configuration setting: " + key);
            }
        }
    }

    public void loadSettingsFromConfig() {
        Path configPath = getConfigPath();
        if (configPath == null || !Files.exists(configPath))
            return;
        loadedConfigBytes = null;
        try {
            byte[] contents = Files.readAllBytes(configPath);
            try (BufferedReader reader = new BufferedReader(
                    new StringReader(new String(contents, StandardCharsets.UTF_8)))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#"))
                        continue;
                    if (line.contains("=")) {
                        String[] parts = line.split("=", 2);
                        String key = parts[0].trim();
                        String val = parseConfigValue(parts[1]);
                        configuration.put(key, val);
                        visibleProperties.add(key);
                    }
                }
            }
            loadedConfigBytes = contents;
        } catch (IOException e) {
            logger.error("Error reading Postgres config: {}", e.getMessage());
        }
    }

    private static String parseConfigValue(String value) {
        StringBuilder parsed = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && quoted && i + 1 < value.length()) {
                parsed.append(c).append(value.charAt(++i));
            } else if (c == '\'') {
                if (quoted && i + 1 < value.length() && value.charAt(i + 1) == '\'') {
                    parsed.append("''");
                    i++;
                } else {
                    quoted = !quoted;
                    parsed.append(c);
                }
            } else if (c == '#' && !quoted) {
                break;
            } else {
                parsed.append(c);
            }
        }
        String result = parsed.toString().trim();
        if (result.length() >= 2 && result.startsWith("'") && result.endsWith("'")) {
            result = result.substring(1, result.length() - 1).replace("''", "'").replace("\\\\", "\\");
        }
        return result;
    }

    public boolean isInstanceRunning() {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("127.0.0.1", Integer.parseInt(getPort())), 500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Starts this profile's data directory, or confirms that it is already running.
     * A different service listening on the configured port is not treated as this instance.
     *
     * @param listener process output listener
     * @throws IOException if the instance state cannot be determined or startup fails
     * @throws InterruptedException if the status or startup operation is interrupted
     */
    public void startProfileInstance(ProgressListener listener) throws IOException, InterruptedException {
        Path ctl = getCtlExecutablePath();
        Path data = getDataPath();
        if (!isStep2Completed() || ctl == null || data == null || !Files.isRegularFile(ctl)) {
            throw new IOException("The PostgreSQL profile is not initialized.");
        }
        Process status = new ProcessBuilder(ctl.toAbsolutePath().toString(), "status", "-D",
                data.toAbsolutePath().toString()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!status.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
            status.destroyForcibly();
            throw new IOException("Timed out checking the PostgreSQL instance.");
        }
        if (status.exitValue() == 0) {
            return;
        }
        if (status.exitValue() != 3) {
            throw new IOException("Could not check the PostgreSQL instance (exit " + status.exitValue() + ").");
        }
        startServer(ctl, data, listener);
    }

    /**
     * Runs {@code pg_ctl start -w}. The server daemon inherits pg_ctl's stdout, so reading
     * it through a pipe would never reach end-of-stream and block forever; the output is
     * discarded instead (the server's own log goes to {@code postgresql.log}).
     */
    private void startServer(Path ctl, Path data, ProgressListener listener) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(ctl.toAbsolutePath().toString(), "start", "-D",
                data.toAbsolutePath().toString(), "-l", data.resolve("postgresql.log").toAbsolutePath().toString(),
                "-w").directory(getBaseDir().toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("Timed out starting the PostgreSQL instance.");
        }
        if (process.exitValue() != 0) {
            throw new IOException(describeStartFailure(data, process.exitValue()));
        }
        if (listener != null) {
            listener.onLog("PostgreSQL server started.");
        }
    }

    private String describeStartFailure(Path data, int exitCode) {
        String detail = "";
        try {
            List<String> lines = Files.readAllLines(data.resolve("postgresql.log"),
                    java.nio.charset.StandardCharsets.UTF_8);
            boolean portBusy = lines.stream().anyMatch(l -> l.contains("could not bind")
                    || l.contains("could not create any TCP/IP sockets"));
            if (portBusy) {
                return "Port " + getPort() + " is already in use, possibly by another running PostgreSQL instance. "
                        + "Stop it or choose a different port.";
            }
            detail = lines.stream().filter(l -> l.contains("FATAL") || l.contains("ERROR")).reduce((a, b) -> b)
                    .map(l -> ": " + l.trim()).orElse("");
        } catch (IOException ignored) {
            // the server log is optional diagnostics
        }
        return "PostgreSQL did not start (exit code " + exitCode + ")" + detail;
    }

    public void ensureInstanceRunning(ProgressListener listener) throws Exception {
        if (isInstanceRunning())
            return;
        startServer(getCtlExecutablePath(), getDataPath(), listener);
    }

    public void stopInstance(ProgressListener listener) throws Exception {
        if (!isInstanceRunning())
            return;
        Path ctlExe = getCtlExecutablePath();
        List<String> command = Arrays.asList(ctlExe.toAbsolutePath().toString(), "stop", "-D",
                getDataPath().toAbsolutePath().toString(), "-m", "fast");
        DatabaseConfigurationUtils.executeExternalProcess(command, getBaseDir().toFile(), "Postgres Stop", listener);
    }

    public void restartInstance(ProgressListener listener) throws Exception {
        stopInstance(listener);
        ensureInstanceRunning(listener);
    }

    public void runClientCommand(String cmd, ProgressListener listener) {
        Path bin = getBinPath();
        if (bin == null)
            return;
        Path psql = bin.resolve(currentOsName.equalsIgnoreCase("windows") ? "psql.exe" : "psql");
        List<String> command = Arrays.asList(psql.toAbsolutePath().toString(), "-h", "127.0.0.1", "-p", getPort(), "-U",
                adminUsername, "-c", cmd);
        try {
            DatabaseConfigurationUtils.executeExternalProcess(command, getBaseDir().toFile(), "SQL", listener);
        } catch (Exception e) {
            if (listener != null)
                listener.onLog("Command failed: " + e.getMessage());
        }
    }

    public void saveToProfileJson(Map<String, Object> updates) throws IOException {
        if (profileRoot == null)
            return;
        Files.createDirectories(profileRoot);
        Path profileJson = profileRoot.resolve("profile.json");
        Map<String, JsonElement> expected = new HashMap<>();
        if (checkMetadataConflicts) {
            for (String key : updates.keySet()) {
                expected.put(key, loadedMetadata.get(key));
            }
        }
        JsonObject committed = ProfileMetadataStore.update(profileJson, expected, json -> {
            updates.forEach((k, v) -> {
                if (v == null)
                    json.add(k, com.google.gson.JsonNull.INSTANCE);
                else if (v instanceof String)
                    json.addProperty(k, (String) v);
                else if (v instanceof Boolean)
                    json.addProperty(k, (Boolean) v);
                else
                    json.add(k, GSON.toJsonTree(v));
            });
            return reorderAdminCredentials(json);
        });
        if (checkMetadataConflicts) {
            for (String key : updates.keySet()) {
                JsonElement value = committed.get(key);
                if (value == null) {
                    loadedMetadata.remove(key);
                } else {
                    loadedMetadata.add(key, value.deepCopy());
                }
            }
        }
    }

    /**
     * Reorders the metadata document so that {@code adminPassword} immediately
     * follows {@code adminUsername}. The two credential keys are written at
     * different points in the profile's lifecycle (a fresh profile starts
     * without them, so their first insertion order — which follows the caller's
     * {@code updates} map, often a {@link HashMap} — is not the desired pairing),
     * so the on-disk order of the pair is not otherwise guaranteed. When either
     * key is absent the document is returned unchanged.
     *
     * @param json the merged document
     * @return a document with the admin credentials adjacent and correctly ordered
     */
    private static JsonObject reorderAdminCredentials(JsonObject json) {
        if (!json.has("adminUsername") || !json.has("adminPassword")) {
            return json;
        }
        JsonElement password = json.get("adminPassword");
        JsonObject ordered = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            if ("adminPassword".equals(entry.getKey())) {
                continue; // re-placed right after adminUsername below
            }
            ordered.add(entry.getKey(), entry.getValue());
            if ("adminUsername".equals(entry.getKey())) {
                ordered.add("adminPassword", password);
            }
        }
        return ordered;
    }

    void enableMetadataConflictChecks() {
        if (loadedMetadata == null) {
            throw new IllegalStateException("The existing PostgreSQL profile has not been loaded.");
        }
        checkMetadataConflicts = true;
    }

    void verifyMetadataUnchanged() throws IOException {
        if (!checkMetadataConflicts) return;
        JsonObject current = ProfileMetadataStore.read(profileRoot.resolve("profile.json"));
        for (String key : List.of("createdDatabases", "createdUsers", "adminUsername", "adminPassword",
                "binaryFolderName", "step2Completed")) {
            if (!Objects.equals(loadedMetadata.get(key), current.get(key))) {
                throw new IOException("The PostgreSQL profile changed. Reopen the wizard and retry.");
            }
        }
    }

    public void uninstall() throws IOException {
        if (profileRoot == null)
            return;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(profileRoot)) {
            for (Path entry : stream) {
                if (!entry.getFileName().toString().equals("profile.json")) {
                    if (Files.isDirectory(entry))
                        DatabaseConfigurationUtils.deleteDirectoryRecursively(entry);
                    else
                        Files.delete(entry);
                }
            }
        }
        step1Completed = step2Completed = step3Completed = isReady = false;
        saveToProfileJson(new HashMap<>());
    }

    public void updateReadiness() {
        this.isReady = step1Completed && step2Completed && step3Completed;
    }

    public void addCreatedDatabase(String name, String user, String permissions) throws IOException {
        DatabaseInfo existing = createdDatabases.stream().filter(db -> db.name.equals(name)).findFirst().orElse(null);
        if (existing == null) {
            createdDatabases.add(new DatabaseInfo(UUID.randomUUID().toString().substring(0, 8), name, user, permissions));
        } else {
            if (user != null && !user.isBlank()) {
                existing.user = user;
            }
            if (permissions != null && !permissions.isBlank()) {
                existing.permissions = permissions;
            }
        }
        DatabaseInfo saved = createdDatabases.stream().filter(db -> db.name.equals(name)).findFirst().orElseThrow();
        saveCreatedRecord("createdDatabases", "name", saved.name, GSON.toJsonTree(saved).getAsJsonObject());
    }

    public void addCreatedUser(String username, String password, String host, List<UserGrant> grants)
            throws IOException {
        UserInfo existing = createdUsers.stream().filter(u -> u.username.equals(username)).findFirst().orElse(null);
        List<UserGrant> savedGrants = grants == null ? Collections.emptyList() : new ArrayList<>(grants);
        if (existing == null) {
            existing = new UserInfo(UUID.randomUUID().toString().substring(0, 8), username, password, host);
            createdUsers.add(existing);
        } else {
            existing.password = password;
            existing.host = host != null ? host : "localhost";
            existing.grants.clear();
        }
        existing.grants.addAll(savedGrants);
        JsonObject serialized = GSON.toJsonTree(existing).getAsJsonObject();
        if (existing.password == null) serialized.add("password", com.google.gson.JsonNull.INSTANCE);
        saveCreatedRecord("createdUsers", "username", existing.username, serialized);
    }

    private void saveCreatedRecord(String field, String identity, String name, JsonObject replacement)
            throws IOException {
        if (profileRoot == null) throw new IOException("The PostgreSQL profile has no directory.");
        Files.createDirectories(profileRoot);
        Path metadata = profileRoot.resolve("profile.json");
        Map<String, JsonElement> expected = new HashMap<>();
        if (checkMetadataConflicts) expected.put(field, loadedMetadata.get(field));
        JsonObject committed = ProfileMetadataStore.update(metadata, expected, root -> {
            JsonArray records = root.has(field) && !root.get(field).isJsonNull()
                    ? root.getAsJsonArray(field) : new JsonArray();
            JsonObject target = null;
            for (JsonElement element : records) {
                if (element.isJsonObject()) {
                    JsonObject candidate = element.getAsJsonObject();
                    if (candidate.has(identity) && !candidate.get(identity).isJsonNull()
                            && name.equals(candidate.get(identity).getAsString())) {
                        target = candidate;
                        break;
                    }
                }
            }
            if (target == null) {
                records.add(replacement);
            } else {
                if (replacement.has("grants") && target.has("grants") && !target.get("grants").isJsonNull()) {
                    preserveGrantFields(target.getAsJsonArray("grants"), replacement.getAsJsonArray("grants"));
                }
                for (Map.Entry<String, JsonElement> entry : replacement.entrySet()) {
                    target.add(entry.getKey(), entry.getValue());
                }
            }
            root.add(field, records);
            return root;
        });
        if (checkMetadataConflicts) {
            loadedMetadata.add(field, committed.get(field).deepCopy());
        }
    }

    private static void preserveGrantFields(JsonArray previous, JsonArray replacements) {
        for (int i = 0; i < replacements.size(); i++) {
            JsonObject replacement = replacements.get(i).getAsJsonObject();
            for (JsonElement element : previous) {
                if (element.isJsonObject()) {
                    JsonObject existing = element.getAsJsonObject();
                    if (Objects.equals(existing.get("databaseId"), replacement.get("databaseId"))) {
                        JsonObject merged = existing.deepCopy();
                        for (Map.Entry<String, JsonElement> entry : replacement.entrySet()) {
                            merged.add(entry.getKey(), entry.getValue());
                        }
                        replacements.set(i, merged);
                        break;
                    }
                }
            }
        }
    }

    public void removeDatabase(String id) throws IOException {
        createdDatabases.removeIf(db -> db.id.equals(id));
        saveToProfileJson(Collections.singletonMap("createdDatabases", createdDatabases));
    }

    public void removeUser(String id) throws IOException {
        createdUsers.removeIf(u -> u.id.equals(id));
        saveToProfileJson(Collections.singletonMap("createdUsers", createdUsers));
    }

    public void updateUserPassword(String userId, String newPassword) throws IOException {
        createdUsers.stream().filter(u -> u.id.equals(userId)).findFirst().ifPresent(u -> u.password = newPassword);
        saveToProfileJson(Collections.singletonMap("createdUsers", createdUsers));
    }

    public void addUserGrant(String userId, String dbId, String permissions) throws IOException {
        createdUsers.stream().filter(u -> u.id.equals(userId)).findFirst().ifPresent(u -> {
            u.grants.removeIf(g -> g.databaseId.equals(dbId));
            u.grants.add(new UserGrant(dbId, permissions));
        });
        saveToProfileJson(Collections.singletonMap("createdUsers", createdUsers));
    }

    public void removeUserGrant(String userId, String dbId) throws IOException {
        createdUsers.stream().filter(u -> u.id.equals(userId)).findFirst()
                .ifPresent(u -> u.grants.removeIf(g -> g.databaseId.equals(dbId)));
        saveToProfileJson(Collections.singletonMap("createdUsers", createdUsers));
    }
}