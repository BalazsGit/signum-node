package application.module.database.profile;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import application.module.database.gui.DatabaseConfigurationPanel;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.DatabaseConfigurationUtils.ProgressListener;
import application.module.database.utils.ProfileMetadataStore;
import application.utils.io.PathUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.UserPrincipal;
import java.util.*;
import java.util.stream.Collectors;

public class MariadbProfile {
    private static final Logger LOG = LoggerFactory.getLogger(MariadbProfile.class);
    private static final Object CONFIG_WRITE_LOCK = new Object();
    private static final java.util.concurrent.ConcurrentMap<Path, Object> INITIALIZATION_LOCKS =
            new java.util.concurrent.ConcurrentHashMap<>();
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
        public String databaseId; // "global" or specific DB ID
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

    // Centralized Directory and File Constants
    public static final String BIN_DIR = "bin";
    public static final String DATA_DIR = "data";
    public static final String WIN_CONFIG = "my.ini";
    public static final String LIN_CONFIG = "my.cnf";
    public static final String WIN_INSTALL_EXE = "mysql_install_db.exe";
    public static final String LIN_INSTALL_EXE = "mysql_install_db";
    public static final String WIN_DAEMON_EXE = "mariadbd.exe";
    public static final String LIN_DAEMON_EXE = "mariadbd";

    // Configuration Keys
    public static final String MYSQLD_SECTION = "[mysqld]";
    public static final String CFG_PORT = "port";
    public static final String CFG_DATADIR = "datadir";
    public static final String CFG_LOG_ERROR = "log_error";
    public static final String CFG_PID_FILE = "pid_file";
    public static final String CFG_BIND_ADDRESS = "bind-address";
    public static final String CFG_INNODB_FLUSH = "innodb_flush_log_at_trx_commit";

    // Default Configuration Values
    public static final String DEFAULT_PORT = "3306";
    public static final String DEFAULT_DATA_DIR_RELATIVE = "./data";
    public static final String DEFAULT_ERROR_LOG = "./error.log";
    public static final String DEFAULT_PID_FILE = "./mariadb.pid";
    public static final String DEFAULT_BIND_ADDRESS = "127.0.0.1";
    public static final String DEFAULT_INNODB_FLUSH_VAL = "0";

    private String profileName;
    private Path profileRootPath;
    private Path enginePath;
    private final String currentOsName;
    private String installedVersion;
    private String downloadedVersion;
    private String downloadedOs;
    private String downloadedArch;
    private String binaryFolderName; // Name of the root directory extracted from the ZIP archive
    // Durable record of a successful database initialization (redesign plan §5.2:
    // a persisted fact, not a wizard-step flag). It is recorded only after a
    // successful initialization and does not prove the files are still intact.
    private boolean instanceInitialized;
    private String adminUsername;
    private String adminPassword;
    private String appUsername;
    private String appUserPassword;
    private String appUserPermissions;
    private final List<DatabaseInfo> createdDatabases = new ArrayList<>();
    private final List<UserInfo> createdUsers = new ArrayList<>();
    private String configFilePath;
    // Whether the application should start this database instance automatically
    // when it launches (auto-start) and stop it automatically on shutdown
    // (auto-stop). The database profile is the single source of truth for both;
    // the Node Configuration panel edits the currently-linked profile's values.
    private boolean autoStart;
    private boolean autoStop;
    private boolean deferNewProfileCreation;
    private JsonObject metadataBaseline = new JsonObject();
    private boolean metadataBaselineValid = true;

    private final Map<String, String> configuration = new LinkedHashMap<>();
    private final Set<String> keysInFile = new HashSet<>();
    private final Set<String> visibleProperties = new LinkedHashSet<>();

    // Single constructor: resolve profile root, load persisted state if the JSON
    // file
    // already exists, otherwise create an empty profile.json for the new profile.
    public MariadbProfile(String profileName) {
        this(profileName, true);
    }

    /** Opens the installer target without creating a profile until installation succeeds. */
    public static MariadbProfile forInstallation(String profileName) {
        return new MariadbProfile(profileName, false);
    }

    /**
     * Builds an initial view from an already-read metadata document without
     * writing it. Parsing errors are propagated so callers cannot mistake
     * partial data for an empty profile.
     *
     * @param profileName the profile directory name
     * @param metadata the metadata snapshot
     * @return the profile parsed from that snapshot
     */
    public static MariadbProfile fromMetadataSnapshot(String profileName, JsonObject metadata) {
        if (profileName == null || profileName.isBlank() || metadata == null) {
            throw new IllegalArgumentException("Profile name and metadata are required.");
        }
        MariadbProfile profile = new MariadbProfile(null, false);
        profile.profileName = profileName;
        profile.profileRootPath = profile.enginePath.resolve(profileName);
        JsonObject snapshot = metadata.deepCopy();
        profile.loadFromJson(snapshot);
        profile.metadataBaseline = snapshot;
        return profile;
    }

    /**
     * Rejects operations that require metadata when the profile could not be read.
     *
     * @throws IOException if the metadata was unreadable or invalid on load
     */
    public void requireReadableMetadata() throws IOException {
        if (!metadataBaselineValid) {
            throw new IOException("MariaDB profile metadata could not be read. Reopen the profile.");
        }
    }

    private MariadbProfile(String profileName, boolean createIfMissing) {
        this.profileName = profileName;
        this.profileRootPath = (profileName != null && !profileName.trim().isEmpty())
                ? PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                        .resolve(DatabaseConfigurationPanel.DatabaseEngine.MARIADB.toString()).resolve(profileName)
                : null;
        this.currentOsName = DatabaseConfigurationUtils.getOsName();

        this.enginePath = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve(DatabaseConfigurationPanel.DatabaseEngine.MARIADB.toString());
        this.adminPassword = "";
        this.installedVersion = null;
        this.downloadedVersion = null;
        this.downloadedOs = null;
        this.downloadedArch = null;
        this.binaryFolderName = null;
        this.instanceInitialized = false;
        this.adminUsername = "root";
        this.adminPassword = "";
        this.appUsername = null;
        this.appUserPassword = null;
        this.appUserPermissions = null;
        this.configFilePath = null;

        initDefaultConfiguration();

        if (profileRootPath != null) {
        Path profileJson = profileRootPath.resolve("profile.json");
            if (Files.exists(profileJson)) {
                try (BufferedReader reader = Files.newBufferedReader(profileJson, StandardCharsets.UTF_8)) {
                    JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                    loadFromJson(json);
                    metadataBaseline = json.deepCopy();
                } catch (Exception e) {
                    metadataBaselineValid = false;
                    LOG.warn("Could not load profile metadata from {}: {}", profileJson, e.getMessage());
                }
            } else if (createIfMissing) {
                ensureProfileJsonExists();
                try {
                    metadataBaseline = ProfileMetadataStore.read(profileJson);
                } catch (IOException e) {
                    metadataBaselineValid = false;
                    LOG.warn("Could not read the initial profile metadata from {}: {}", profileJson, e.getMessage());
                }
            } else {
                deferNewProfileCreation = true;
            }
        }
    }

    private void initDefaultConfiguration() {
        configuration.put(CFG_PORT, DEFAULT_PORT);
        configuration.put(CFG_DATADIR, DEFAULT_DATA_DIR_RELATIVE);
        visibleProperties.add(CFG_PORT);
        visibleProperties.add(CFG_DATADIR);
    }

    private void loadFromJson(JsonObject json) {
        this.installedVersion = getString(json, "installedVersion", null);
        this.downloadedVersion = getString(json, "downloadedVersion", null);
        this.downloadedOs = getString(json, "downloadedOs", null);
        this.downloadedArch = getString(json, "downloadedArch", null);
        this.binaryFolderName = getString(json, "binaryFolderName", null);
        this.instanceInitialized = getBoolean(json, "instanceInitialized");
        this.adminUsername = getString(json, "adminUsername", "root");
        this.adminPassword = getString(json, "adminPassword", "");
        this.appUsername = getString(json, "appUsername", null);
        this.appUserPassword = getString(json, "appUserPassword", null);
        this.appUserPermissions = getString(json, "appUserPermissions", null);
        this.configFilePath = getString(json, "configFilePath", null);
        this.autoStart = getBoolean(json, "autoStart");
        this.autoStop = getBoolean(json, "autoStop");

        // Configuration values are sourced from the config file when available.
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

    public void ensureProfileJsonExists() {
        if (profileRootPath == null) {
            return;
        }

        try {
            // A pure create-if-absent: an existing file (even a malformed one)
            // is never rewritten or repaired by this path.
            ProfileMetadataStore.createIfAbsent(profileRootPath.resolve("profile.json"), toJsonObject());
            LOG.info("Created profile metadata file for profile '{}'", profileName);
        } catch (java.nio.file.FileAlreadyExistsException e) {
            // The file appeared concurrently — nothing to do.
        } catch (IOException e) {
            LOG.warn("Could not create profile metadata for profile '{}': {}", profileName, e.getMessage());
        }
    }

    // Convert to JsonObject for saving (first-release schema: persisted facts only —
    // step booleans and derived readiness are no longer stored; see redesign plan §5.2)
    public JsonObject toJsonObject() {
        JsonObject json = new JsonObject();
        json.addProperty("instanceInitialized", instanceInitialized);
        json.addProperty("autoStart", autoStart);
        json.addProperty("autoStop", autoStop);

        if (isInstalled()) {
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
        }

        if (instanceInitialized) {
            json.addProperty("adminUsername", getAdminUsername());
            json.addProperty("adminPassword", getAdminPassword());
            if (configFilePath != null) // configFilePath is set by initializeInstance (the step-2 fact)
                json.addProperty("configFilePath", configFilePath);
        }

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

    // --- Path Resolution Logic (Professional separation of concerns) ---

    public Path getBaseDir() {
        if (profileRootPath == null)
            return null;
        if (binaryFolderName != null && !binaryFolderName.isEmpty()) {
            return profileRootPath.resolve(binaryFolderName);
        }
        return profileRootPath;
    }

    public Path getBinPath() {
        Path base = getBaseDir();
        return base != null ? base.resolve(BIN_DIR) : null;
    }

    public Path getDataPath() {
        Path base = getBaseDir();
        return base != null ? base.resolve(getDataDirectory()) : null;
    }

    public Path getConfigPath() {
        Path base = getBaseDir();
        if (base == null)
            return null;
        boolean isWin = currentOsName.equalsIgnoreCase("windows");
        return base.resolve(isWin ? WIN_CONFIG : LIN_CONFIG);
    }

    public Path getInstallExecutablePath() {
        Path bin = getBinPath();
        if (bin == null)
            return null;
        boolean isWin = currentOsName.equalsIgnoreCase("windows");
        return bin.resolve(isWin ? WIN_INSTALL_EXE : LIN_INSTALL_EXE);
    }

    public Path getDaemonExecutablePath() {
        Path bin = getBinPath();
        if (bin == null)
            return null;
        boolean isWin = currentOsName.equalsIgnoreCase("windows");
        return bin.resolve(isWin ? WIN_DAEMON_EXE : LIN_DAEMON_EXE);
    }

    // --- Getters ---
    public String getProfileName() {
        return profileName;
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

    public Path getProfileRootPath() {
        return profileRootPath;
    }

    public Path getEnginePath() {
        return enginePath;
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

    public String getBinaryFolderName() {
        return binaryFolderName;
    }

    /**
     * Durable record of a successful database initialization (the persisted
     * step-2 fact). It does not prove the data files are still intact or the
     * server is running.
     */
    public boolean isInstanceInitialized() {
        return instanceInitialized;
    }

    /**
     * Derived capability: the engine binaries were installed into this
     * profile (recorded by a successful install: a version string and/or the
     * binary folder name).
     */
    public boolean isInstalled() {
        return installedVersion != null || binaryFolderName != null;
    }

    /**
     * Derived capability: the profile carries managed provisioning records
     * (created databases or users) — the durable step-3 facts.
     */
    public boolean hasProvisioningRecords() {
        return !createdDatabases.isEmpty() || !createdUsers.isEmpty();
    }

    /**
     * Derived capability: the server can be started (installed and
     * initialized). Provisioning completion is deliberately not required
     * (redesign plan §5.1: startability is not conflation with provisioning).
     */
    public boolean isStartable() {
        return isInstalled() && instanceInitialized;
    }

    public String getPort() {
        return configuration.getOrDefault(CFG_PORT, DEFAULT_PORT);
    }

    public String getDataDirectory() {
        return configuration.getOrDefault(CFG_DATADIR, DEFAULT_DATA_DIR_RELATIVE);
    }

    public String getAdminUsername() {
        return adminUsername;
    }

    public String getAdminPassword() {
        return adminPassword;
    }

    public String getAppUsername() {
        return appUsername; // This is now deprecated, users are managed via createdUsers list
    }

    public String getAppUserPassword() {
        return appUserPassword; // This is now deprecated
    }

    public String getAppUserPermissions() {
        return appUserPermissions != null ? appUserPermissions : "ALL"; // Hardcoded default for now, could be constant
    }

    public String getLogError() {
        return configuration.getOrDefault(CFG_LOG_ERROR, DEFAULT_ERROR_LOG);
    }

    public String getPidFile() {
        return configuration.getOrDefault(CFG_PID_FILE, DEFAULT_PID_FILE);
    }

    public String getBindAddress() {
        return configuration.getOrDefault(CFG_BIND_ADDRESS, DEFAULT_BIND_ADDRESS);
    }

    public String getInnodbFlushLogAtTrxCommit() {
        return configuration.getOrDefault(CFG_INNODB_FLUSH, DEFAULT_INNODB_FLUSH_VAL);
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

    public void addVisibleProperty(String key, String value) {
        visibleProperties.add(key);
        configuration.put(key, value);
    }

    public void removeProperty(String key) {
        visibleProperties.remove(key);
        configuration.remove(key);
    }

    public boolean isMyIniProperty(String key) {
        return configuration.containsKey(key);
    }

    public boolean isKeyInConfigFile(String key) {
        return keysInFile.contains(key);
    }

    // --- Setters ---
    public void setProfileName(String profileName) {
        this.profileName = profileName;
        this.profileRootPath = (profileName != null && !profileName.trim().isEmpty())
                ? PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                        .resolve(DatabaseConfigurationPanel.DatabaseEngine.MARIADB.toString()).resolve(profileName)
                : null;
    }

    public void setInstalledVersion(String installedVersion) {
        this.installedVersion = installedVersion;
    }

    public void setDownloadedVersion(String downloadedVersion) {
        this.downloadedVersion = downloadedVersion;
    }

    public void setDownloadedOs(String downloadedOs) {
        this.downloadedOs = downloadedOs;
    }

    public void setDownloadedArch(String downloadedArch) {
        this.downloadedArch = downloadedArch;
    }

    public void setBinaryFolderName(String binaryFolderName) {
        this.binaryFolderName = binaryFolderName;
    }

    /**
     * Records a successful database initialization as the durable step-2 fact.
     * Call only after the initialization operation has actually succeeded
     * (partial failures must keep the prior state).
     */
    public void setInstanceInitialized(boolean instanceInitialized) {
        this.instanceInitialized = instanceInitialized;
    }

    public void setPort(String port) {
        configuration.put(CFG_PORT, port);
    }

    public void setDataDirectory(String dataDirectory) {
        configuration.put(CFG_DATADIR, dataDirectory);
    }

    public void setAdminUsername(String adminUsername) {
        this.adminUsername = adminUsername;
    }

    public void setAdminPassword(String adminPassword) {
        this.adminPassword = adminPassword;
    }

    /** Reloads only the saved administrator credentials and their conflict baseline. */
    public synchronized void reloadSavedAdminCredentials() throws IOException {
        if (profileRootPath == null) throw new IOException("Profile path is unavailable.");
        JsonObject saved = ProfileMetadataStore.read(profileRootPath.resolve("profile.json"));
        String username;
        String password;
        try {
            username = getString(saved, "adminUsername", "root");
            password = getString(saved, "adminPassword", "");
        } catch (IllegalStateException | UnsupportedOperationException e) {
            throw new IOException("Invalid saved administrator credentials.", e);
        }
        for (String key : Set.of("adminUsername", "adminPassword")) {
            if (saved.has(key)) metadataBaseline.add(key, saved.get(key).deepCopy());
            else metadataBaseline.remove(key);
        }
        adminUsername = username;
        adminPassword = password;
    }

    /**
     * Re-reads this profile's metadata ({@code profile.json}) and its
     * configuration file ({@code my.ini} / {@code my.cnf}) from disk into the
     * existing instance, replacing the in-memory state (created databases,
     * created users, admin credentials and the tracked configuration values).
     * <p>
     * Used by the configuration panel's Reload / Reset-to-Saved toolbar actions
     * to re-anchor the editor on the on-disk source of truth. The write
     * baseline is refreshed too, so subsequent saves conflict-check against the
     * re-read content.
     * </p>
     *
     * @throws IOException if the metadata file cannot be read
     */
    public synchronized void reloadFromDisk() throws IOException {
        if (profileRootPath == null) {
            return;
        }
        Path profileJson = profileRootPath.resolve("profile.json");
        if (!Files.exists(profileJson)) {
            return;
        }
        try (BufferedReader reader = Files.newBufferedReader(profileJson, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            createdDatabases.clear();
            createdUsers.clear();
            loadFromJson(json); // also re-reads the configuration file (loadSettingsFromConfig)
            metadataBaseline = json.deepCopy();
            metadataBaselineValid = true;
        }
    }

    /**
     * Resets the tracked instance configuration (the {@code my.ini} /
     * {@code my.cnf} values) to the engine's built-in defaults, in memory only
     * (the configuration file on disk is left untouched — this is an unsaved
     * editor reset). Keys with no built-in default fall back to their default
     * when the editor re-reads this profile.
     */
    public void resetConfigurationToDefaults() {
        configuration.clear();
        configuration.put(CFG_PORT, DEFAULT_PORT);
        configuration.put(CFG_DATADIR, DEFAULT_DATA_DIR_RELATIVE);
    }

    /**
     * Adopts fields committed by another editor of this same profile without
     * changing unrelated baselines or pending initialization settings.
     */
    public synchronized void acceptCommittedProvisioningMetadata(MariadbProfile source, Set<String> keys) {
        if (source == null || !Objects.equals(profileRootPath, source.profileRootPath)) {
            throw new IllegalArgumentException("The committed metadata belongs to another profile.");
        }
        if (source == this) return;
        for (String key : keys) {
            switch (key) {
                case "adminUsername" -> adminUsername = source.adminUsername;
                case "adminPassword" -> adminPassword = source.adminPassword;
                case "createdDatabases" -> {
                    createdDatabases.clear();
                    for (DatabaseInfo db : source.createdDatabases) {
                        createdDatabases.add(new DatabaseInfo(db.id, db.name, db.user, db.permissions));
                    }
                }
                case "createdUsers" -> {
                    createdUsers.clear();
                    for (UserInfo user : source.createdUsers) {
                        UserInfo copy = new UserInfo(user.id, user.username, user.password, user.host);
                        for (UserGrant grant : user.grants) {
                            copy.grants.add(new UserGrant(grant.databaseId, grant.permissions));
                        }
                        createdUsers.add(copy);
                    }
                }
                default -> { continue; }
            }
            if (source.metadataBaseline.has(key)) {
                metadataBaseline.add(key, source.metadataBaseline.get(key).deepCopy());
            } else {
                metadataBaseline.remove(key);
            }
        }
    }

    public void setAppUsername(String appUsername) {
        this.appUsername = appUsername;
    }

    public void setAppUserPassword(String appUserPassword) {
        this.appUserPassword = appUserPassword;
    }

    public void setAppUserPermissions(String appUserPermissions) {
        this.appUserPermissions = appUserPermissions;
    }

    public void setLogError(String logError) {
        configuration.put(CFG_LOG_ERROR, logError);
    }

    public void setPidFile(String pidFile) {
        configuration.put(CFG_PID_FILE, pidFile);
    }

    public void setBindAddress(String bindAddress) {
        configuration.put(CFG_BIND_ADDRESS, bindAddress);
    }

    public void setInnodbFlushLogAtTrxCommit(String innodbFlushLogAtTrxCommit) {
        configuration.put(CFG_INNODB_FLUSH, innodbFlushLogAtTrxCommit);
    }

    public String getCustomConfigEntries() {
        return ""; // No longer used directly
    }

    public void setConfigFilePath(String configFilePath) {
        this.configFilePath = configFilePath;
    }

    public void addCreatedDatabase(String name, String user, String permissions) {
        // Check if it already exists by name.
        createdDatabases.removeIf(db -> db.name.equalsIgnoreCase(name));

        String id = UUID.randomUUID().toString().substring(0, 8);
        createdDatabases.add(new DatabaseInfo(id, name, user, permissions));
    }

    public void updateDatabase(String id, String oldName, String newName, String newUser, String newPermissions)
            throws IOException {
        Optional<DatabaseInfo> existingDb = createdDatabases.stream()
                .filter(db -> db.id.equals(id))
                .findFirst();

        if (existingDb.isPresent()) {
            DatabaseInfo dbInfo = existingDb.get();
            String previousName = dbInfo.name;
            String previousUser = dbInfo.user;
            String previousPermissions = dbInfo.permissions;
            dbInfo.name = newName; // Update name
            dbInfo.user = newUser; // Update user
            dbInfo.permissions = newPermissions; // Update permissions
            Map<String, Object> updates = new HashMap<>();
            updates.put("createdDatabases", this.createdDatabases); // Save the whole list
            try {
                saveToProfileJson(updates);
            } catch (IOException | RuntimeException e) {
                dbInfo.name = previousName;
                dbInfo.user = previousUser;
                dbInfo.permissions = previousPermissions;
                throw e;
            }
            LOG.info("Database ID '{}' (Name: '{}') updated to Name: '{}' in profile '{}'.", id, oldName, newName,
                    profileName);
        } else {
            LOG.warn("Attempted to update non-existent database ID '{}' in profile '{}'.", id, profileName);
            throw new IllegalArgumentException("Database ID '" + id + "' not found.");
        }
    }

    public void removeDatabase(String id) throws IOException {
        Optional<DatabaseInfo> dbToRemove = createdDatabases.stream()
                .filter(db -> db.id.equals(id))
                .findFirst();

        if (dbToRemove.isPresent()) {
            String dbName = dbToRemove.get().name;
            int previousIndex = createdDatabases.indexOf(dbToRemove.get());
            createdDatabases.removeIf(db -> db.id.equals(id));
            Map<String, Object> updates = new HashMap<>();
            updates.put("createdDatabases", this.createdDatabases); // Save the whole list
            try {
                saveToProfileJson(updates);
            } catch (IOException | RuntimeException e) {
                createdDatabases.add(previousIndex, dbToRemove.get());
                throw e;
            }
            LOG.info("Database ID '{}' (Name: '{}') removed from profile '{}'.", id, dbName, profileName);
        }
    }

    public void addCreatedUser(String username, String password, List<UserGrant> grants) throws IOException {
        // This method is deprecated. Use the one with host.
        // For now, default host to localhost for compatibility.
        addCreatedUser(username, password, "localhost", grants);
    }

    public void addCreatedUser(String username, String password, String host, List<UserGrant> grants)
            throws IOException {
        List<UserInfo> previous = new ArrayList<>(createdUsers);
        // Ensure uniqueness by username@host
        createdUsers.removeIf(u -> u.username.equalsIgnoreCase(username) && u.host.equalsIgnoreCase(host));
        UserInfo newUser = new UserInfo(UUID.randomUUID().toString().substring(0, 8), username, password, host);
        if (grants != null && !grants.isEmpty()) {
            newUser.grants.addAll(grants);
        }
        // Ensure uniqueness of grants within the new user's list
        newUser.grants = newUser.grants.stream()
                .collect(Collectors.toMap(g -> g.databaseId, g -> g, (existing, replacement) -> existing))
                .values().stream().collect(Collectors.toList());
        createdUsers.add(newUser);
        Map<String, Object> updates = new HashMap<>(); // Save immediately to profile.json
        updates.put("createdUsers", this.createdUsers);
        try {
            saveToProfileJson(updates);
        } catch (IOException | RuntimeException e) {
            createdUsers.clear();
            createdUsers.addAll(previous);
            throw e;
        }
    }

    /** Replaces a recorded user's direct grants without changing its identity or password. */
    public void updateUserGrants(String username, String host, List<UserGrant> grants) throws IOException {
        UserInfo user = createdUsers.stream()
                .filter(info -> username.equals(info.username) && host.equalsIgnoreCase(info.host))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Account is not recorded in the profile."));
        List<UserGrant> previous = user.grants;
        user.grants = new ArrayList<>(grants);
        try {
            saveToProfileJson(Map.of("createdUsers", createdUsers));
        } catch (IOException | RuntimeException ex) {
            user.grants = previous;
            throw ex;
        }
    }

    public void stopInstance(ProgressListener listener) throws Exception {
        InstanceStatus status = inspectInstance();
        if (status == InstanceStatus.STOPPED) {
            if (listener != null)
                listener.onProgress("MariaDB is already stopped.", 100);
            return;
        }
        requireOwnInstance(status);

        if (listener != null)
            listener.onProgress("Stopping MariaDB instance...", 20);
        Path binPath = getBinPath();
        if (binPath == null)
            throw new IOException("MariaDB binary path could not be resolved.");

        Path mysqlAdmin = binPath.resolve(currentOsName.equalsIgnoreCase("windows") ? "mysqladmin.exe" : "mysqladmin");
        if (!Files.exists(mysqlAdmin)) {
            throw new FileNotFoundException("mysqladmin not found at: " + mysqlAdmin.toAbsolutePath());
        }

        List<String> command = new ArrayList<>();
        command.add(mysqlAdmin.toAbsolutePath().toString());
        command.add("--defaults-file=" + getConfigPath().toAbsolutePath().toString());
        command.add("--host=127.0.0.1");
        command.add("--port=" + getPort());
        command.add("-u" + getAdminUsername());
        // The password travels through the environment (MYSQL_PWD, below) so it
        // never appears in the process command line — the OS process list and
        // shell error messages would otherwise expose it.
        String pwd = getAdminPassword();
        command.add("shutdown");

        Map<String, String> extraEnv = new HashMap<>();
        if (pwd != null && !pwd.isEmpty()) {
            extraEnv.put("MYSQL_PWD", pwd);
        }
        DatabaseConfigurationUtils.executeExternalProcess(command, getBaseDir().toFile(), "MariaDB Stop",
                listener, extraEnv);

        // Wait loop for shutdown confirmation
        for (int i = 0; i < 20; i++) {
            Thread.sleep(1000);
            if (inspectInstance() == InstanceStatus.STOPPED) {
                if (listener != null)
                    listener.onProgress("MariaDB instance stopped.", 100);
                return;
            }
        }
        throw new IOException("MariaDB failed to stop within timeout.");
    }

    public void restartInstance(ProgressListener listener) throws Exception {
        stopInstance(scaledProgress(listener, 0));
        ensureInstanceRunning(scaledProgress(listener, 50));
    }

    private ProgressListener scaledProgress(ProgressListener listener, int offset) {
        return new ProgressListener() {
            @Override
            public void onProgress(String message, int percent) {
                if (listener != null) listener.onProgress(message, offset + percent / 2);
            }

            @Override
            public void onLog(String line) {
                if (listener != null) listener.onLog(line);
            }

            @Override
            public void onDaemonLog(String line) {
                if (listener != null) listener.onDaemonLog(line);
            }
        };
    }

    /**
     * Wraps a listener so that every log line it receives has the given secret
     * masked (defense in depth: a client's error output or an exception message
     * must never echo the administrator password into the console, search or
     * application log). A null/empty secret returns the original listener.
     *
     * @param listener the delegate (may be null — a null-safe wrapper is still
     *                 returned so the caller can use one code path)
     * @param secret   the credential to mask (null/empty = no redaction)
     * @return a listener that redacts {@code secret} from log lines (never null)
     */
    private static ProgressListener redactingListener(ProgressListener listener, String secret) {
        return new ProgressListener() {
            @Override
            public void onProgress(String message, int percent) {
                if (listener != null) listener.onProgress(message, percent);
            }

            @Override
            public void onLog(String line) {
                if (listener != null) listener.onLog(DatabaseConfigurationUtils.redactSecret(line, secret));
            }

            @Override
            public void onDaemonLog(String line) {
                if (listener != null) listener.onDaemonLog(DatabaseConfigurationUtils.redactSecret(line, secret));
            }
        };
    }

    public void removeUser(String id) throws IOException {
        Optional<UserInfo> userToRemove = createdUsers.stream().filter(u -> u.id.equals(id)).findFirst();
        if (userToRemove.isPresent()) {
            int index = createdUsers.indexOf(userToRemove.get());
            createdUsers.remove(index);
            try {
                saveToProfileJson(Map.of("createdUsers", createdUsers));
            } catch (IOException | RuntimeException ex) {
                createdUsers.add(index, userToRemove.get());
                throw ex;
            }
            LOG.info("User ID '{}' removed from profile '{}'.", id, profileName);
        }
    }

    public void updateUserPassword(String userId, String newPassword) throws IOException {
        UserInfo user = createdUsers.stream().filter(u -> u.id.equals(userId)).findFirst().orElse(null);
        String previousPassword = user == null ? null : user.password;
        if (user != null) {
            user.password = newPassword;
        }
        Map<String, Object> updates = new HashMap<>();
        updates.put("createdUsers", this.createdUsers);
        try {
            saveToProfileJson(updates);
        } catch (IOException | RuntimeException e) {
            if (user != null) user.password = previousPassword;
            throw e;
        }
        LOG.info("Password for user ID '{}' updated in profile '{}'.", userId, profileName);
    }

    public void addUserGrant(String userId, String dbId, String permissions) throws IOException {
        UserInfo user = createdUsers.stream().filter(u -> u.id.equals(userId)).findFirst().orElse(null);
        List<UserGrant> previous = user == null ? null : new ArrayList<>(user.grants);
        if (user != null) {
            user.grants.removeIf(g -> g.databaseId.equals(dbId));
            user.grants.add(new UserGrant(dbId, permissions));
        }
        Map<String, Object> updates = new HashMap<>();
        updates.put("createdUsers", this.createdUsers);
        try {
            saveToProfileJson(updates);
        } catch (IOException | RuntimeException e) {
            if (user != null) user.grants = previous;
            throw e;
        }
        LOG.info("Grant for user ID '{}' on DB '{}' with permissions '{}' added/updated in profile '{}'.", userId,
                dbId, permissions, profileName);
    }

    public void removeUserGrant(String userId, String dbId) throws IOException {
        UserInfo user = createdUsers.stream().filter(u -> u.id.equals(userId)).findFirst().orElse(null);
        List<UserGrant> previous = user == null ? null : new ArrayList<>(user.grants);
        if (user != null) {
            user.grants.removeIf(g -> g.databaseId.equals(dbId));
        }
        Map<String, Object> updates = new HashMap<>();
        updates.put("createdUsers", this.createdUsers);
        try {
            saveToProfileJson(updates);
        } catch (IOException | RuntimeException e) {
            if (user != null) user.grants = previous;
            throw e;
        }
        LOG.info("Grant for user ID '{}' on DB '{}' removed from profile '{}'.", userId, dbId, profileName);
    }

    // Helper to map permission string to SQL — the SSOT lives in
    // MariadbProvisioningService (the wizard's provisioning path); this legacy
    // setup path delegates to it so both generate identical GRANT clauses.
    private String mapPermissionsToSql(String permissions) {
        return MariadbProvisioningService.permissionsToSql(permissions);
    }

    // --- Utility methods ---
    public boolean isDownloadAndInstallNeeded() {
        return !isInstalled();
    }

    public boolean isInitializationNeeded() {
        return isInstalled() && !instanceInitialized;
    }

    public boolean isSetupNeeded() {
        return instanceInitialized && !hasProvisioningRecords();
    }

    public synchronized void uninstall() throws IOException {
        if (this.profileRootPath == null)
            return;
        Map<String, Object> updates = new HashMap<>();
        updates.put("installedVersion", null);
        updates.put("downloadedVersion", null);
        updates.put("downloadedOs", null);
        updates.put("downloadedArch", null);
        updates.put("binaryFolderName", null);
        updates.put("instanceInitialized", false);
        updates.put("configFilePath", null);
        updates.put("adminUsername", "root");
        updates.put("adminPassword", "");
        updates.put("appUsername", null);
        updates.put("createdDatabases", new ArrayList<>());
        updates.put("createdUsers", new ArrayList<>());
        verifyMetadataBaseline(updates.keySet());
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(this.profileRootPath)) {
            for (Path entry : stream) {
                if (!entry.getFileName().toString().equals("profile.json")) {
                    if (Files.isDirectory(entry)) {
                        DatabaseConfigurationUtils.deleteDirectoryRecursively(entry);
                    } else {
                        Files.delete(entry);
                    }
                }
            }
        }
        this.installedVersion = null;
        this.downloadedVersion = null;
        this.downloadedOs = null;
        this.downloadedArch = null;
        this.binaryFolderName = null;
        this.instanceInitialized = false;
        this.adminUsername = "root"; // Reset admin credentials to default
        this.adminPassword = "";
        this.appUsername = null; // Clear deprecated app user

        saveToProfileJson(updates);
        this.configFilePath = null;
        this.createdDatabases.clear();
        this.createdUsers.clear();
        keysInFile.clear();
    }

    void verifyMetadataBaseline(Set<String> keys) throws IOException {
        Path metadata = profileRootPath.resolve("profile.json");
        verifyMetadataBaseline(keys, ProfileMetadataStore.read(metadata), metadata);
    }

    private void verifyMetadataBaseline(Set<String> keys, JsonObject current, Path metadata) throws IOException {
        if (!metadataBaselineValid) {
            throw new IOException("Cannot modify profile without a valid metadata baseline: " + metadata);
        }
        for (String key : keys) {
            if (!Objects.equals(metadataBaseline.get(key), current.get(key))) {
                throw new application.module.database.utils.ProfileMetadataConflictException(metadata);
            }
        }
    }

    /**
     * Updates specified key-value pairs in the profile.json file, or creates them
     * if they do not exist. All unrelated fields already present in the file
     * remain unchanged — including fields owned by other writers (the generic
     * server-database wizard, the logging profile, ...) that share the document.
     * <p>
     * The write runs through the shared metadata coordinator: serialized per
     * profile, merged onto a fresh read of the current document, conflict-
     * checked against this instance's baseline and atomically replaced (redesign plan §5.3).
     * A stale edit to an updated field is rejected; unrelated external changes are
     * preserved without updating this instance's baseline for those fields. Only the intended
     * {@code updates} are merged onto an existing file — the full in-memory
     * snapshot is deliberately NOT overlaid on one, because it may be stale
     * relative to a concurrent writer and would otherwise clobber that writer's
     * unrelated changes. For a brand-new (empty) file the snapshot seeds the
     * initial baseline, since there is nothing in the file to preserve.
     * </p>
     *
     * @param updates a Map containing the key-value pairs to be updated
     *                (null values are persisted as JSON null)
     * @throws IOException If an I/O error occurs during file reading or writing,
     *                     or the file changed concurrently
     */
    public synchronized void saveToProfileJson(Map<String, Object> updates) throws IOException {
        if (profileRootPath == null || updates == null) {
            return;
        }

        Path profileJson = profileRootPath.resolve("profile.json");
        if (!metadataBaselineValid) {
            throw new IOException("Cannot save profile metadata without a valid baseline: " + profileJson);
        }
        Map<String, com.google.gson.JsonElement> expected = new HashMap<>();
        for (String key : updates.keySet()) {
            com.google.gson.JsonElement value = metadataBaseline.get(key);
            expected.put(key, value == null ? null : value.deepCopy());
        }
        JsonObject snapshot = toJsonObject();
        boolean[] seeded = {false};
        JsonObject committed = ProfileMetadataStore.update(profileJson, expected, current -> {
            JsonObject merged = new JsonObject();
            // Preserve every field already present in the file (unrelated keys,
            // other writers' fields, wizard-added fields, ...).
            current.entrySet().forEach(e -> merged.add(e.getKey(), e.getValue()));
            // Only a brand-new (empty) file has nothing to preserve: seed the
            // full baseline there. For an existing file, overlaying the
            // (possibly stale) snapshot would clobber a concurrent writer's
            // unrelated changes, so merge ONLY the intended updates (plan §5.3).
            if (current.size() == 0) {
                seeded[0] = true;
                snapshot.entrySet().forEach(e -> merged.add(e.getKey(), e.getValue()));
            }
            if (profileName != null && !merged.has("profileName")) {
                merged.addProperty("profileName", profileName);
            }
            applyUpdates(merged, updates);
            return reorderAdminCredentials(merged);
        });
        if (seeded[0]) {
            metadataBaseline = committed.deepCopy();
        } else {
            for (String key : updates.keySet()) {
                metadataBaseline.add(key, committed.get(key).deepCopy());
            }
        }
        LOG.info("Partial profile update for profile '{}'. Keys updated: {}", profileName,
                String.join(", ", updates.keySet()));
    }

    private static void applyUpdates(JsonObject json, Map<String, Object> updates) {
        for (Map.Entry<String, Object> entry : updates.entrySet()) {
            String key = entry.getKey();
            Object val = entry.getValue();
            if (val == null) {
                json.add(key, com.google.gson.JsonNull.INSTANCE);
            } else if (val instanceof String) {
                json.addProperty(key, (String) val);
            } else if (val instanceof Boolean) {
                json.addProperty(key, (Boolean) val);
            } else if (val instanceof Number) {
                json.addProperty(key, (Number) val);
            } else {
                json.add(key, GSON.toJsonTree(val));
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
        com.google.gson.JsonElement password = json.get("adminPassword");
        JsonObject ordered = new JsonObject();
        for (Map.Entry<String, com.google.gson.JsonElement> entry : json.entrySet()) {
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

    /**
     * Step 1: Downloads and installs (extracts) MariaDB binaries.
     */
    public void install(String downloadUrl, String version, String arch,
            ProgressListener listener) throws IOException {
        install(downloadUrl, version, arch, listener, null);
    }

    /**
     * Step 1: Downloads and installs (extracts) MariaDB binaries.
     *
     * @param downloadUrl the URL to download the archive from
     * @param version     the version string to record in the profile state
     * @param arch        the architecture string to record in the profile state
     * @param listener    progress callback (may be null)
     * @param token       cooperative cancellation token (may be null); when cancelled
     *                    the download/extract aborts and the partial artifacts are
     *                    cleaned up so a retry can start fresh
     * @throws IOException if the download or extraction fails (including cancellation)
     */
    public void install(String downloadUrl, String version, String arch,
            ProgressListener listener,
            DatabaseConfigurationUtils.CancelToken token) throws IOException {
        if (deferNewProfileCreation) {
            installNewProfile(downloadUrl, version, arch, listener, token);
            return;
        }
        installIntoProfile(downloadUrl, version, arch, listener, token);
    }

    private void installNewProfile(String downloadUrl, String version, String arch,
            ProgressListener listener, DatabaseConfigurationUtils.CancelToken token) throws IOException {
        if (profileRootPath == null) {
            throw new IOException("A MariaDB profile name is required for installation");
        }
        if (Files.exists(profileRootPath)) {
            throw new java.nio.file.FileAlreadyExistsException(profileRootPath.toString());
        }
        Files.createDirectories(enginePath);
        Path staging = Files.createTempDirectory(enginePath.getParent(), ".mariadb-install-");
        try {
            MariadbProfile staged = new MariadbProfile(null, false);
            staged.profileName = profileName;
            staged.profileRootPath = staging;
            staged.installIntoProfile(downloadUrl, version, arch, listener, token);
            synchronized (token != null ? token : this) {
                if (token != null && token.isCancelled()) {
                    throw new IOException("Installation cancelled");
                }
                Files.move(staging, profileRootPath);
                downloadedVersion = staged.downloadedVersion;
                installedVersion = staged.installedVersion;
                downloadedOs = staged.downloadedOs;
                downloadedArch = staged.downloadedArch;
                binaryFolderName = staged.binaryFolderName;
                instanceInitialized = staged.instanceInitialized;
                metadataBaseline = staged.metadataBaseline.deepCopy();
                metadataBaselineValid = staged.metadataBaselineValid;
                deferNewProfileCreation = false;
            }
        } finally {
            if (Files.exists(staging)) {
                cleanupQuietly(staging);
            }
        }
    }

    private void installIntoProfile(String downloadUrl, String version, String arch,
            ProgressListener listener, DatabaseConfigurationUtils.CancelToken token) throws IOException {
        String previousBinaryFolderName = this.binaryFolderName;
        String filename = downloadUrl.substring(downloadUrl.lastIndexOf('/') + 1);
        Path archiveFile = this.profileRootPath.resolve(filename);

        // 1. Download (if necessary)
        if (!Files.exists(archiveFile)) {
            try {
                DatabaseConfigurationUtils.downloadFile(downloadUrl, archiveFile, listener, token);
            } catch (IOException e) {
                // Clean up the partially downloaded file so a retry can start fresh.
                cleanupQuietly(archiveFile);
                throw e;
            }
        }

        // Detect root folder inside the zip
        this.binaryFolderName = DatabaseConfigurationUtils.detectRootFolder(archiveFile);
        LOG.info("Detected binary root folder in ZIP: {}", binaryFolderName != null ? binaryFolderName : "(none)");
        // Register the partial-extract folder for shutdown cleanup.
        if (token != null && binaryFolderName != null) {
            token.setPartialDir(this.profileRootPath.resolve(binaryFolderName));
        }

        // 2. Extraction
        try {
            DatabaseConfigurationUtils.extractZip(archiveFile, this.profileRootPath, listener, token);
        } catch (IOException e) {
            // Clean up the partially extracted folder and the archive so a retry can start fresh.
            if (binaryFolderName != null) {
                cleanupQuietly(this.profileRootPath.resolve(binaryFolderName));
            }
            cleanupQuietly(archiveFile);
            throw e;
        }

        String previousDownloadedVersion = this.downloadedVersion;
        String previousInstalledVersion = this.installedVersion;
        String previousDownloadedOs = this.downloadedOs;
        String previousDownloadedArch = this.downloadedArch;

        this.downloadedVersion = version;
        this.installedVersion = version;
        this.downloadedOs = currentOsName;
        this.downloadedArch = arch;

        Map<String, Object> updates = new HashMap<>();
        updates.put("downloadedVersion", this.downloadedVersion);
        updates.put("installedVersion", this.installedVersion);
        updates.put("downloadedOs", this.downloadedOs);
        updates.put("downloadedArch", this.downloadedArch);
        updates.put("binaryFolderName", this.binaryFolderName);
        try {
            saveToProfileJson(updates);
        } catch (IOException | RuntimeException e) {
            this.downloadedVersion = previousDownloadedVersion;
            this.installedVersion = previousInstalledVersion;
            this.downloadedOs = previousDownloadedOs;
            this.downloadedArch = previousDownloadedArch;
            this.binaryFolderName = previousBinaryFolderName;
            throw e;
        }
    }

    /**
     * Best-effort deletion of a file or directory (recursive). Used to clean up
     * partial download/extraction artifacts after a failed install so that a retry
     * starts from a clean state.
     *
     * @param path the file or directory to delete (may not exist)
     */
    private void cleanupQuietly(Path path) {
        try {
            if (Files.exists(path)) {
                DatabaseConfigurationUtils.deleteDirectoryRecursively(path);
                LOG.info("Cleaned up partial install artifact: {}", path);
            }
        } catch (Exception e) {
            LOG.warn("Failed to clean up {} after install failure: {}", path, e.getMessage());
        }
    }

    /**
     * Rewrites the MariaDB configuration file based on the current profile
     * settings.
     * This method is triggered by the "Update my.ini" action in the GUI.
     *
     * @throws IOException If an I/O error occurs during file writing.
     */
    public void writeConfigFile() throws IOException {
        synchronized (CONFIG_WRITE_LOCK) {
            writeEntireConfigFile();
        }
    }

    private void writeEntireConfigFile() throws IOException {
        Path configPath = getConfigPath();
        if (configPath == null)
            return;

        LOG.info("Writing MariaDB configuration to {}", configPath.toAbsolutePath());
        Files.createDirectories(configPath.getParent());

        try (BufferedWriter writer = Files.newBufferedWriter(configPath, StandardCharsets.UTF_8)) {
            writer.write(MYSQLD_SECTION + "\n");
            for (Map.Entry<String, String> entry : configuration.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();

                // Apply quoting and relative path logic for specific keys
                if (key.equals(CFG_DATADIR)) {
                    if (!value.startsWith("./") && !new File(value).isAbsolute()) {
                        value = "./" + value;
                    }
                    if (!value.startsWith("\"") && !value.endsWith("\"")) {
                        value = "\"" + value + "\"";
                    }
                } else if (key.equals(CFG_LOG_ERROR) || key.equals(CFG_PID_FILE)) {
                    if (!value.startsWith("\"") && !value.endsWith("\"")) {
                        value = "\"" + value + "\"";
                    }
                }
                writer.write(String.format("%s=%s%n", key, value));
            }
        }
        this.configFilePath = PathUtils.toRelative(configPath);
        keysInFile.clear();
        keysInFile.addAll(configuration.keySet());
    }

    /**
     * Reads key/value entries from the mysqld sections without changing profile state.
     * Standalone directives are left untouched by the selective writer.
     */
    public Map<String, String> readConfigFileValues() throws IOException {
        Path path = getConfigPath();
        if (path == null) throw new IOException("Configuration path is unavailable");
        return parseConfigValues(Files.exists(path) ? Files.readString(path, StandardCharsets.UTF_8) : "");
    }

    /**
     * Updates only the supplied mysqld settings, retaining all other file content.
     * The replacement is written to a sibling file before replacing the original.
     */
    public void updateConfigFileValues(Map<String, String> updates) throws IOException {
        updateConfigFileValues(updates, null);
    }

    /**
     * Updates settings only if their on-disk values still match the editor's baseline.
     * A null expected value means that the key was absent from the file.
     */
    public void updateConfigFileValues(Map<String, String> updates, Map<String, String> expected) throws IOException {
        Path path = getConfigPath();
        if (path == null || path.getParent() == null) throw new IOException("Configuration path is unavailable");
        if (updates == null || updates.isEmpty()) return;
        for (Map.Entry<String, String> entry : updates.entrySet()) {
            if (entry.getKey() == null || !entry.getKey().matches("[A-Za-z0-9_.-]+")
                    || entry.getValue() == null || entry.getValue().contains("\n")
                    || entry.getValue().contains("\r")) {
                throw new IOException("Invalid MariaDB configuration parameter or value: " + entry.getKey());
            }
            if (configCommentStart(entry.getValue(), 0) >= 0) {
                throw new IOException("Value for " + entry.getKey()
                        + " contains an unquoted comment marker; quote the value before saving.");
            }
        }
        writeConfigFileValues(updates, expected);
    }

    /**
     * Removes a single mysqld setting while retaining the rest of the configuration file.
     */
    public void removeConfigFileValue(String key) throws IOException {
        removeConfigFileValue(key, null, false);
    }

    /** Removes a setting only if its on-disk value still matches the editor's baseline. */
    public void removeConfigFileValue(String key, String expected) throws IOException {
        removeConfigFileValue(key, expected, true);
    }

    private void removeConfigFileValue(String key, String expected, boolean checkExpected) throws IOException {
        if (key == null || !key.matches("[A-Za-z0-9_.-]+")) {
            throw new IOException("Invalid MariaDB configuration parameter: " + key);
        }
        Path path = getConfigPath();
        if (path == null || path.getParent() == null) throw new IOException("Configuration path is unavailable");
        if (!Files.exists(path) && !checkExpected) return;
        writeConfigFileValues(Collections.singletonMap(key, null),
                checkExpected ? Collections.singletonMap(key, expected) : null);
    }

    private void writeConfigFileValues(Map<String, String> updates, Map<String, String> expected) throws IOException {
        synchronized (CONFIG_WRITE_LOCK) {
            writeConfigFileValuesLocked(updates, expected);
        }
    }

    private void writeConfigFileValuesLocked(Map<String, String> updates, Map<String, String> expected)
            throws IOException {
        Path path = getConfigPath();
        if (path == null || path.getParent() == null) throw new IOException("Configuration path is unavailable");
        boolean existed = Files.exists(path);
        String original = existed ? Files.readString(path, StandardCharsets.UTF_8) : "";
        if (expected != null) {
            Map<String, String> disk = parseConfigValues(original);
            for (String key : updates.keySet()) {
                if (!expected.containsKey(key) || !java.util.Objects.equals(expected.get(key), disk.get(key))) {
                    throw new IOException("The my.ini setting '" + key
                            + "' changed outside this editor. Reopen the profile before saving.");
                }
            }
        }
        if (!existed && updates.values().stream().allMatch(java.util.Objects::isNull)) return;
        String updated = updateConfigContent(original, updates);
        writeFilePreservingAttributes(path, updated, existed, original);
        configFilePath = PathUtils.toRelative(path);
        keysInFile.clear();
        keysInFile.addAll(configKeys(updated));
    }

    private static void writeFilePreservingAttributes(Path path, String content, boolean existed, String original)
            throws IOException {
        Path target = Files.isSymbolicLink(path) ? path.toRealPath() : path;
        Files.createDirectories(target.getParent());
        PosixFileAttributeView existingView = Files.exists(target)
                ? Files.getFileAttributeView(target, PosixFileAttributeView.class) : null;
        PosixFileAttributes existingAttributes = existingView != null ? existingView.readAttributes() : null;
        AclFileAttributeView existingAclView = Files.exists(target)
                ? Files.getFileAttributeView(target, AclFileAttributeView.class) : null;
        List<AclEntry> existingAcl = existingAclView != null ? existingAclView.getAcl() : null;
        UserPrincipal existingOwner = existingAclView != null ? existingAclView.getOwner() : null;
        Path temporary = Files.createTempFile(target.getParent(), ".mariadb-write-", ".tmp");
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8);
            if (existingAttributes != null) {
                PosixFileAttributeView temporaryView = Files.getFileAttributeView(temporary, PosixFileAttributeView.class);
                if (temporaryView == null) throw new IOException("Cannot preserve configuration file permissions");
                PosixFileAttributes temporaryAttributes = temporaryView.readAttributes();
                if (!temporaryAttributes.owner().equals(existingAttributes.owner())) {
                    temporaryView.setOwner(existingAttributes.owner());
                }
                if (!temporaryAttributes.group().equals(existingAttributes.group())) {
                    temporaryView.setGroup(existingAttributes.group());
                }
                temporaryView.setPermissions(existingAttributes.permissions());
            }
            if (existingAcl != null) {
                AclFileAttributeView temporaryAclView = Files.getFileAttributeView(temporary, AclFileAttributeView.class);
                if (temporaryAclView == null) throw new IOException("Cannot preserve configuration file ACL");
                if (!temporaryAclView.getOwner().equals(existingOwner)) {
                    temporaryAclView.setOwner(existingOwner);
                }
                temporaryAclView.setAcl(existingAcl);
            }
            if (Files.exists(target) != existed
                    || existed && !original.equals(Files.readString(target, StandardCharsets.UTF_8))) {
                throw new IOException("my.ini changed during the save. Reopen the profile before retrying.");
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String updateConfigContent(String original, Map<String, String> updates) {
        String newline = original.contains("\r\n") ? "\r\n" : original.contains("\n") ? "\n"
                : original.contains("\r") ? "\r" : System.lineSeparator();
        List<String> lines = new ArrayList<>(Arrays.asList(original.split("(?<=\\n)|(?<=\\r)(?!\\n)", -1)));
        Set<String> found = new HashSet<>();
        boolean inMysqld = false;
        boolean sawMysqld = false;
        int insertionIndex = -1;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String body = stripLineEnding(line);
            String section = configSection(body);
            if (section != null) {
                if (inMysqld && insertionIndex < 0) insertionIndex = i;
                inMysqld = section.equalsIgnoreCase("mysqld");
                sawMysqld |= inMysqld;
                continue;
            }
            if (!inMysqld) continue;
            String key = configKey(body);
            if (key == null || !updates.containsKey(key)) continue;
            found.add(key);
            if (updates.get(key) == null) {
                lines.remove(i--);
                continue;
            }
            int equals = body.indexOf('=');
            int existingComment = configCommentStart(body, 0);
            if (existingComment >= 0 && equals > existingComment) equals = -1;
            String value = formatConfigValue(key, updates.get(key));
            if (equals >= 0) {
                int valueStart = equals + 1;
                while (valueStart < body.length() && Character.isWhitespace(body.charAt(valueStart))) valueStart++;
                int comment = configCommentStart(body, valueStart);
                lines.set(i, body.substring(0, valueStart) + value
                        + (comment < 0 ? "" : (comment == valueStart ? " " : "") + body.substring(comment))
                        + line.substring(body.length()));
            } else {
                int start = body.indexOf(key);
                int end = start + key.length();
                lines.set(i, body.substring(0, start) + key + "=" + value + body.substring(end)
                        + line.substring(body.length()));
            }
        }
        List<String> additions = new ArrayList<>();
        for (Map.Entry<String, String> entry : updates.entrySet()) {
            if (!found.contains(entry.getKey()) && entry.getValue() != null) {
                additions.add(entry.getKey() + "=" + formatConfigValue(entry.getKey(), entry.getValue()) + newline);
            }
        }
        if (!additions.isEmpty()) {
            if (!sawMysqld) {
                if (!original.isEmpty() && !endsWithLineEnding(original)) lines.add(newline);
                lines.add(MYSQLD_SECTION + newline);
                lines.addAll(additions);
            } else {
                int index = insertionIndex >= 0 ? insertionIndex : lines.size();
                if (index > 0 && lines.get(index - 1).isEmpty()) index--;
                if (index > 0 && !endsWithLineEnding(lines.get(index - 1))) additions.add(0, newline);
                lines.addAll(index, additions);
            }
        }
        return String.join("", lines);
    }

    private static Map<String, String> parseConfigValues(String content) {
        Map<String, String> values = new LinkedHashMap<>();
        boolean inMysqld = false;
        for (String line : content.split("\\r\\n|\\n|\\r", -1)) {
            String section = configSection(line);
            if (section != null) {
                inMysqld = section.equalsIgnoreCase("mysqld");
                continue;
            }
            String key = inMysqld ? configKey(line) : null;
            int equals = line.indexOf('=');
            int priorComment = configCommentStart(line, 0);
            if (key == null || equals < 0 || (priorComment >= 0 && equals > priorComment)) continue;
            int comment = configCommentStart(line, equals + 1);
            String value = line.substring(equals + 1, comment < 0 ? line.length() : comment).trim();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            values.put(key, value);
        }
        return values;
    }

    private static Set<String> configKeys(String content) {
        Set<String> keys = new HashSet<>();
        boolean inMysqld = false;
        for (String line : content.split("\\r\\n|\\n|\\r", -1)) {
            String section = configSection(line);
            if (section != null) {
                inMysqld = section.equalsIgnoreCase("mysqld");
            } else if (inMysqld) {
                String key = configKey(line);
                if (key != null) keys.add(key);
            }
        }
        return keys;
    }

    private static String stripLineEnding(String line) {
        if (line.endsWith("\r\n")) return line.substring(0, line.length() - 2);
        return endsWithLineEnding(line) ? line.substring(0, line.length() - 1) : line;
    }

    private static boolean endsWithLineEnding(String value) {
        return value.endsWith("\n") || value.endsWith("\r");
    }

    private static String configSection(String line) {
        String trimmed = line.trim();
        if (trimmed.startsWith("\uFEFF")) trimmed = trimmed.substring(1).trim();
        if (!trimmed.startsWith("[")) return null;
        int end = trimmed.indexOf(']');
        if (end < 0) return null;
        String rest = trimmed.substring(end + 1).trim();
        if (!rest.isEmpty() && !rest.startsWith("#") && !rest.startsWith(";")) return null;
        return trimmed.substring(1, end).trim();
    }

    private static String configKey(String line) {
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")
                || trimmed.startsWith("!")) return null;
        int comment = configCommentStart(trimmed, 0);
        if (comment >= 0) trimmed = trimmed.substring(0, comment).trim();
        int equals = trimmed.indexOf('=');
        String key = equals >= 0 ? trimmed.substring(0, equals).trim() : trimmed.split("\\s+", 2)[0];
        return key.matches("[A-Za-z0-9_.-]+") ? key : null;
    }

    private static int configCommentStart(String line, int start) {
        char quote = 0;
        for (int i = start; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && quote != 0 && i + 1 < line.length()) {
                i++;
            } else if (quote == 0 && (c == '"' || c == '\'')) {
                quote = c;
            } else if (c == quote) {
                quote = 0;
            } else if (quote == 0 && (c == '#' || c == ';')
                    && (i == start || Character.isWhitespace(line.charAt(i - 1)))) {
                int comment = i;
                while (comment > start && Character.isWhitespace(line.charAt(comment - 1))) comment--;
                return comment;
            }
        }
        return -1;
    }

    private static String formatConfigValue(String key, String value) {
        if (CFG_DATADIR.equals(key) && !value.startsWith("./") && !new File(value).isAbsolute()) {
            value = "./" + value;
        }
        if ((CFG_DATADIR.equals(key) || CFG_LOG_ERROR.equals(key) || CFG_PID_FILE.equals(key))
                && !value.startsWith("\"") && !value.endsWith("\"")) {
            value = "\"" + value + "\"";
        }
        return value;
    }

    /**
     * Reads the MariaDB configuration file and updates the profile fields.
     */
    public void loadSettingsFromConfig() {
        Path configPath = getConfigPath();

        // Reset to clean state (defaults only) before loading from file.
        // This ensures that properties manually removed from the file are also removed
        // from the UI.
        configuration.clear();
        visibleProperties.clear();
        keysInFile.clear();
        initDefaultConfiguration();

        if (configPath == null || !Files.exists(configPath))
            return;

        this.configFilePath = PathUtils.toRelative(configPath);

        try (BufferedReader reader = Files.newBufferedReader(configPath, StandardCharsets.UTF_8)) {
            String line;
            boolean inMysqld = false;

            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";"))
                    continue;
                if (line.startsWith("[")) {
                    inMysqld = line.equalsIgnoreCase(MYSQLD_SECTION);
                    continue;
                }
                if (inMysqld && line.contains("=")) {
                    int eqIdx = line.indexOf('=');
                    String key = line.substring(0, eqIdx).trim();
                    String val = line.substring(eqIdx + 1).trim();

                    if (val.startsWith("\"") && val.endsWith("\""))
                        val = val.substring(1, val.length() - 1);

                    configuration.put(key, val);
                    visibleProperties.add(key);
                    keysInFile.add(key);
                }
            }
        } catch (IOException e) {
            LOG.error("Error reading MariaDB config file: {}", e.getMessage());
        }
    }

    /**
     * Step 2: Creates the configuration and initializes the database directory.
     */
    public void initializeInstance(ProgressListener listener)
            throws IOException, InterruptedException {
        initializeInstance(listener, false);
    }

    /** Initializes the instance while retaining unrelated configuration file content. */
    public void initializeInstancePreservingConfig(ProgressListener listener)
            throws IOException, InterruptedException {
        initializeInstance(listener, true);
    }

    private void initializeInstance(ProgressListener listener, boolean preserveConfig)
            throws IOException, InterruptedException {
        if (profileRootPath == null) {
            throw new IOException("Cannot initialize a MariaDB instance without a profile directory.");
        }
        Path metadata = profileRootPath.toAbsolutePath().normalize().resolve("profile.json");
        synchronized (INITIALIZATION_LOCKS.computeIfAbsent(metadata, ignored -> new Object())) {
            initializeInstanceLocked(listener, preserveConfig, metadata);
        }
    }

    private void initializeInstanceLocked(ProgressListener listener, boolean preserveConfig, Path metadata)
            throws IOException, InterruptedException {
        if (instanceInitialized) {
            throw new IOException("This MariaDB instance has already been initialized; reinitialization is not allowed.");
        }
        JsonObject saved;
        try {
            saved = ProfileMetadataStore.read(metadata);
            if (saved.has("instanceInitialized") && !saved.get("instanceInitialized").isJsonNull()) {
                if (!saved.get("instanceInitialized").isJsonPrimitive()
                        || !saved.getAsJsonPrimitive("instanceInitialized").isBoolean()) {
                    throw new IOException("Invalid initialization state in " + metadata);
                }
                if (saved.get("instanceInitialized").getAsBoolean()) {
                    throw new IOException("This MariaDB instance has already been initialized; reinitialization is not allowed.");
                }
            }
        } catch (java.nio.file.NoSuchFileException e) {
            saved = new JsonObject();
        }
        verifyMetadataBaseline(Set.of("adminUsername", "adminPassword", "configFilePath", "instanceInitialized"),
                saved, metadata);
        Path baseDir = getBaseDir();
        Path dataPath = getDataPath();
        Path configPath = getConfigPath();

        LOG.info("Starting MariaDB initialization. BaseDir: {}, DataPath: {}, ConfigPath: {}",
                baseDir.toAbsolutePath(), dataPath.toAbsolutePath(), configPath.toAbsolutePath());

        listener.onProgress("Preparing data directory...", 10);
        if (Files.isDirectory(dataPath)) {
            try (java.util.stream.Stream<Path> entries = Files.list(dataPath)) {
                if (entries.findAny().isPresent()) {
                    throw new IOException("The MariaDB data directory is not empty; existing data was not modified.");
                }
            }
        }
        Files.createDirectories(dataPath);

        listener.onProgress("Writing configuration file...", 30);
        if (preserveConfig) {
            updateConfigFileValues(new LinkedHashMap<>(configuration));
        } else {
            writeConfigFile();
        }

        listener.onProgress("Running database initialization command...", 60);
        Path exePath = getInstallExecutablePath();
        if (!Files.exists(exePath)) {
            String errorMsg = "Database initialization executable not found at: " + exePath.toAbsolutePath();
            LOG.error(errorMsg);
            throw new FileNotFoundException(errorMsg);
        }
        List<String> command = Arrays.asList(exePath.toAbsolutePath().toString(), "--datadir=" + getDataDirectory());

        DatabaseConfigurationUtils.executeExternalProcess(command, baseDir.toFile(), "MariaDB Init", listener);

        // Set defaults for admin credentials if they are missing
        if (this.adminUsername == null || this.adminUsername.trim().isEmpty()) {
            this.adminUsername = "root";
        }
        if (this.adminPassword == null) {
            this.adminPassword = "";
        }

        // Record the durable step-2 fact only after the initialization command
        // succeeded (redesign plan §5.1: facts update after success).
        this.instanceInitialized = true;

        Map<String, Object> updates = new HashMap<>();
        updates.put("adminUsername", this.adminUsername);
        updates.put("adminPassword", this.adminPassword);
        updates.put("configFilePath", this.configFilePath);
        updates.put("instanceInitialized", this.instanceInitialized);
        saveToProfileJson(updates);
    }

    public enum InstanceStatus {
        STOPPED, RUNNING, PORT_IN_USE, UNVERIFIED
    }

    /**
     * Checks both the configured port and the server's data directory. An open
     * port alone cannot identify which profile owns the server.
     */
    public InstanceStatus inspectInstance() throws IOException {
        int port;
        try {
            port = Integer.parseInt(getPort());
            if (port < 1 || port > 65535) throw new NumberFormatException("out of range");
        } catch (NumberFormatException e) {
            throw new IOException("Invalid MariaDB port: " + getPort(), e);
        }
        String url = "jdbc:mariadb://127.0.0.1:" + port + "/?connectTimeout=500&socketTimeout=2000";
        try (Connection connection = DriverManager.getConnection(url, getAdminUsername(), getAdminPassword());
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT @@datadir")) {
            Path base = getBaseDir();
            Path data = getDataPath();
            if (base == null || data == null) return InstanceStatus.UNVERIFIED;
            String configuredData = readConfigFileValues().get(CFG_DATADIR);
            if (configuredData != null && !configuredData.isBlank()) data = base.resolve(configuredData);
            if (!result.next() || result.getString(1) == null) return InstanceStatus.UNVERIFIED;
            Path serverData = Path.of(result.getString(1)).toAbsolutePath().normalize();
            Path expectedData = data.toAbsolutePath().normalize();
            boolean same = serverData.equals(expectedData)
                    || (Files.exists(serverData) && Files.exists(expectedData)
                        && Files.isSameFile(serverData, expectedData));
            return same ? InstanceStatus.RUNNING : InstanceStatus.PORT_IN_USE;
        } catch (SQLException e) {
            try (java.net.Socket socket = new java.net.Socket()) {
                socket.connect(new java.net.InetSocketAddress("127.0.0.1", port), 500);
            } catch (java.net.ConnectException refused) {
                return InstanceStatus.STOPPED;
            } catch (IOException probeError) {
                LOG.warn("Cannot probe MariaDB port {} for profile '{}': {}", port, profileName, probeError.getMessage());
                return InstanceStatus.UNVERIFIED;
            }
            LOG.warn("Cannot verify MariaDB on port {} for profile '{}': {}", port, profileName, e.getMessage());
            return InstanceStatus.UNVERIFIED;
        } catch (java.nio.file.InvalidPathException e) {
            throw new IOException("Invalid MariaDB data directory in profile configuration.", e);
        }
    }

    public boolean isInstanceRunning() {
        try {
            return inspectInstance() == InstanceStatus.RUNNING;
        } catch (IOException e) {
            LOG.warn("Cannot check MariaDB profile '{}': {}", profileName, e.getMessage());
            return false;
        }
    }

    private void requireOwnInstance(InstanceStatus status) throws IOException {
        if (status == InstanceStatus.PORT_IN_USE) {
            throw new IOException("Port " + getPort() + " is used by a different MariaDB data directory.");
        }
        if (status == InstanceStatus.UNVERIFIED) {
            throw new IOException("Cannot verify the MariaDB instance on port " + getPort()
                    + ". Check the profile configuration and administrator credentials.");
        }
    }

    /**
     * Ensures the database is running, starting it if necessary.
     */
    public void ensureInstanceRunning(ProgressListener listener) throws Exception {
        InstanceStatus status = inspectInstance();
        if (status == InstanceStatus.RUNNING) {
            if (listener != null)
                listener.onProgress("MariaDB is already running.", 20);
            return;
        }
        requireOwnInstance(status);

        if (listener != null)
            listener.onProgress("Starting MariaDB instance...", 10);
        Path daemonExe = getDaemonExecutablePath();
        Path baseDir = getBaseDir();
        Path configPath = getConfigPath();

        if (!Files.exists(daemonExe)) {
            throw new FileNotFoundException("MariaDB daemon not found at: " + daemonExe.toAbsolutePath());
        }

        List<String> command = new ArrayList<>();
        command.add(daemonExe.toAbsolutePath().toString());
        command.add("--defaults-file=" + configPath.toAbsolutePath().toString());
        command.add("--console"); // Windowson szükséges a logok elkapásához

        ProcessBuilder pb = new ProcessBuilder(command).directory(baseDir.toFile());
        pb.redirectErrorStream(true);
        Process process = pb.start();

        // Kimenet olvasása háttérszálon, hogy ne akadjon meg a folyamat és lássuk a
        // logokat a GUI-ban
        Path logFile = getDataPath().resolve("mariadb_daemon.log");
        Thread forwarder = new Thread(() -> {
            BufferedWriter writer = null;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                try {
                    writer = Files.newBufferedWriter(logFile, StandardCharsets.UTF_8,
                            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                } catch (IOException e) {
                    reportDaemonLogFailure(listener, logFile, e);
                }
                String line;
                while ((line = reader.readLine()) != null) {
                    if (writer != null) {
                        try {
                            writer.write(line);
                            writer.newLine();
                            writer.flush();
                        } catch (IOException e) {
                            reportDaemonLogFailure(listener, logFile, e);
                            try {
                                writer.close();
                            } catch (IOException closeError) {
                                LOG.warn("Cannot close MariaDB daemon log {}: {}", logFile, closeError.getMessage());
                            }
                            writer = null;
                        }
                    }
                    if (listener != null) {
                        if (writer == null) listener.onLog(line);
                        else listener.onDaemonLog(line);
                    }
                }
            } catch (IOException e) {
                LOG.warn("Cannot read MariaDB daemon output for profile '{}': {}", profileName, e.getMessage());
                if (listener != null) listener.onLog("Cannot read MariaDB daemon output: " + e.getMessage());
            } finally {
                if (writer != null) {
                    try {
                        writer.close();
                    } catch (IOException e) {
                        LOG.warn("Cannot close MariaDB daemon log {}: {}", logFile, e.getMessage());
                    }
                }
            }
        }, "MariaDB-Log-Forwarder-" + profileName);
        forwarder.setDaemon(true);
        forwarder.start();

        // Wait loop for startup confirmation
        for (int i = 0; i < 15; i++) {
            Thread.sleep(1000);
            if (!process.isAlive()) {
                throw new IOException("MariaDB exited during startup (exit code " + process.exitValue()
                        + "). Check mariadb_daemon.log.");
            }

            InstanceStatus runningStatus = inspectInstance();
            if (runningStatus == InstanceStatus.RUNNING) {
                if (listener != null)
                    listener.onProgress("MariaDB instance started.", 40);
                return;
            }
            if (runningStatus == InstanceStatus.PORT_IN_USE) {
                requireOwnInstance(runningStatus);
            }
        }
        throw new IOException("MariaDB could not be verified within the startup timeout. "
                + "Check the administrator credentials and mariadb_daemon.log.");
    }

    private void reportDaemonLogFailure(ProgressListener listener, Path logFile, IOException error) {
        LOG.warn("Cannot write MariaDB daemon log {}: {}", logFile, error.getMessage());
        if (listener != null) {
            listener.onLog("Cannot write MariaDB daemon log; displaying live output only: " + error.getMessage());
        }
    }

    public void runClientCommand(String cmd, ProgressListener listener) {
        try {
            InstanceStatus status = inspectInstance();
            requireOwnInstance(status);
            if (status != InstanceStatus.RUNNING) {
                throw new IOException("The MariaDB instance is not running.");
            }
        } catch (IOException e) {
            LOG.warn("Cannot execute MariaDB command for profile '{}': {}", profileName, e.getMessage());
            if (listener != null) listener.onLog("Command failed: " + e.getMessage());
            return;
        }
        Path binPath = getBinPath();
        if (binPath == null)
            return;

        Path mysqlExe = binPath.resolve(currentOsName.equalsIgnoreCase("windows") ? "mysql.exe" : "mysql");
        if (!Files.exists(mysqlExe)) {
            if (listener != null)
                listener.onLog("Error: mysql client not found.");
            return;
        }

        List<String> command = new ArrayList<>();
        command.add(mysqlExe.toAbsolutePath().toString());
        command.add("--host=127.0.0.1");
        command.add("--port=" + getPort());
        command.add("-u" + getAdminUsername());
        // The password travels through the environment (MYSQL_PWD) instead of
        // the -p command-line argument: the OS process list, the client's error
        // output and exception messages must not echo it.
        String pwd = getAdminPassword();
        command.add("-e");
        command.add(cmd);

        Map<String, String> extraEnv = new HashMap<>();
        if (pwd != null && !pwd.isEmpty()) {
            extraEnv.put("MYSQL_PWD", pwd);
        }
        ProgressListener safeListener = redactingListener(listener, pwd);

        try {
            DatabaseConfigurationUtils.executeExternalProcess(command, getBaseDir().toFile(), "SQL",
                    safeListener, extraEnv);
        } catch (Exception e) {
            if (safeListener != null)
                safeListener.onLog("Command failed: "
                        + DatabaseConfigurationUtils.redactSecret(e.getMessage(), pwd));
        }
    }

    // Step 3: Perform database creation and user setup based on the profile
    public boolean createDatabase(String dbName, String appUser, String permissions,
            ProgressListener listener) throws Exception {
        ensureInstanceRunning(listener);

        String url = "jdbc:mariadb://127.0.0.1:" + getPort() + "/mysql";
        try (Connection conn = DriverManager.getConnection(url, getAdminUsername(), getAdminPassword());
                Statement stmt = conn.createStatement()) {

            listener.onProgress("Checking database existence...", 30);
            boolean exists = false;
            try (java.sql.ResultSet rs = conn.getMetaData().getCatalogs()) {
                while (rs.next()) {
                    if (rs.getString(1).equalsIgnoreCase(dbName)) {
                        exists = true;
                        break;
                    }
                }
            }

            if (exists) {
                listener.onLog("Database '" + dbName + "' already exists.");
                addCreatedDatabase(dbName, appUser, permissions);
                Map<String, Object> updates = new HashMap<>();
                updates.put("createdDatabases", this.createdDatabases);
                saveToProfileJson(updates);
                return false;
            }

            listener.onProgress("Creating database: " + dbName, 60);
            listener.onLog("SQL: CREATE DATABASE `" + dbName + "`");
            stmt.execute("CREATE DATABASE `" + dbName + "`");

            addCreatedDatabase(dbName, appUser, permissions);
            Map<String, Object> updates = new HashMap<>();
            updates.put("createdDatabases", this.createdDatabases);
            saveToProfileJson(updates);
            return true;
        }
    }

    /**
     * Step 3: SQL configuration (database and user creation).
     */
    public void setupDatabase(ProgressListener listener) throws Exception {
        ensureInstanceRunning(listener);
        listener.onProgress("Database is running. Starting user and grant setup...", 10);

        String url = "jdbc:mariadb://127.0.0.1:" + getPort() + "/mysql";
        try (Connection conn = DriverManager.getConnection(url, getAdminUsername(), getAdminPassword());
                Statement stmt = conn.createStatement()) {

            // 1. Process created databases (ensure they exist)
            for (DatabaseInfo db : createdDatabases) {
                listener.onProgress("Ensuring database '" + db.name + "' exists...", 20);
                listener.onLog("SQL: CREATE DATABASE IF NOT EXISTS `" + db.name + "`");
                stmt.execute("CREATE DATABASE IF NOT EXISTS `" + db.name + "`");
            }

            // 2. Process created users and their grants
            for (UserInfo user : createdUsers) {
                listener.onProgress("Processing user '" + user.username + "'...", 40);

                String host = (user.host == null || user.host.isEmpty()) ? "localhost" : user.host;

                try {
                    listener.onLog("Ensuring user exists: " + user.username + "@" + host);
                    stmt.execute(String.format("CREATE USER IF NOT EXISTS '%s'@'%s' IDENTIFIED BY '%s'",
                            user.username, host, user.password));
                    stmt.execute(String.format("ALTER USER '%s'@'%s' IDENTIFIED BY '%s'",
                            user.username, host, user.password));
                    LOG.info("Ensured user exists: {}@{}", user.username, host);
                } catch (java.sql.SQLException e) {
                    LOG.error("Failed to create/alter user {}@{}", user.username, host, e);
                    throw e;
                }

                // Apply grants
                for (UserGrant grant : user.grants) {
                    String sqlPermissions = mapPermissionsToSql(grant.permissions);
                    String target = grant.databaseId.equals("global") ? "*.*"
                            : "`" + getDatabaseNameById(grant.databaseId) + "`.*";

                    listener.onProgress(
                            String.format("Granting %s on %s to %s...", sqlPermissions, target, user.username), 60);
                    listener.onLog("SQL: GRANT " + sqlPermissions + " ON " + target + " TO '" + user.username + "'@'"
                            + host + "'");
                    stmt.execute(String.format("GRANT %s ON %s TO '%s'@'%s'",
                            sqlPermissions, target, user.username, host));
                }
            }

            listener.onProgress("Flushing privileges...", 90);
            stmt.execute("FLUSH PRIVILEGES");

            listener.onProgress("User and grant setup complete.", 100);
        }

        // After a successful setup, persist the provisioning records — the
        // createdDatabases/createdUsers lists are the durable step-3 facts
        // (no separate step flag is stored; see redesign plan §5.2).
        Map<String, Object> updates = new HashMap<>();
        updates.put("createdDatabases", this.createdDatabases);
        updates.put("createdUsers", this.createdUsers);
        saveToProfileJson(updates);
    }

    private String getDatabaseNameById(String dbId) {
        return createdDatabases.stream()
                .filter(db -> db.id.equals(dbId))
                .map(db -> db.name)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Database with ID " + dbId + " not found."));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (o == null || getClass() != o.getClass())
            return false;
        MariadbProfile that = (MariadbProfile) o;
        return instanceInitialized == that.instanceInitialized &&
                Objects.equals(profileName, that.profileName) &&
                Objects.equals(installedVersion, that.installedVersion) &&
                Objects.equals(downloadedOs, that.downloadedOs) &&
                Objects.equals(downloadedArch, that.downloadedArch) &&
                Objects.equals(binaryFolderName, that.binaryFolderName) &&
                Objects.equals(adminUsername, that.adminUsername) &&
                Objects.equals(adminPassword, that.adminPassword) &&
                Objects.equals(appUsername, that.appUsername) &&
                Objects.equals(appUserPassword, that.appUserPassword) &&
                Objects.equals(appUserPermissions, that.appUserPermissions) &&
                Objects.equals(configuration, that.configuration) &&
                Objects.equals(visibleProperties, that.visibleProperties);
    }

    @Override
    public int hashCode() {
        return Objects.hash(profileName, installedVersion, downloadedOs, downloadedArch, instanceInitialized,
                binaryFolderName, adminUsername, adminPassword, appUsername,
                appUserPassword, appUserPermissions, configuration, visibleProperties);
    }

    @Override
    public String toString() {
        return "MariadbProfile{" +
                "profileName='" + profileName + '\'' +
                ", installedVersion='" + installedVersion + '\'' +
                ", instanceInitialized=" + instanceInitialized +
                '}';
    }
}