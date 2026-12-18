package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariaDbAssignmentResolver;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.ProfileMetadataStore;
import application.module.node.profile.NodeProfileRepository;
import application.module.node.props.Props;
import application.module.node.props.CaselessProperties;
import application.utils.config.ModuleIds;
import application.utils.config.PropertiesProfileLoader;
import application.utils.io.PathUtils;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.io.InputStream;

/**
 * Read-only source of MariaDB assignment inputs (redesign plan §4): the node-side
 * links (each node profile's saved {@code DB.Url} and its explicit
 * {@code databaseProfileLink}) and the discovered-profile catalog (endpoint +
 * databases).
 *
 * <p>Strictly READ-ONLY (plan §4 rule 4): no writes, no file creation, and never
 * {@code ProfileConfig.load()} (which creates defaults and migrates). The
 * {@code profiles.json} link map is read directly with Gson; a missing or
 * malformed file is reported as an error. A profile is
 * inspected via {@link MariadbProfile#forInstallation(String)} — the one
 * constructor variant that never creates {@code profile.json}.
 *
 * @see MariaDbAssignmentResolver
 * @see ServerDatabaseAssignmentsPanel
 */
final class MariaDbAssignmentReader {

    /** The engine key for MariaDB profile discovery (SSOT: the folder name). */
    private static final String MARIADB_ENGINE = "MariaDB";

    private MariaDbAssignmentReader() {
    }

    /**
     * @param confRoot the {@code conf/} directory the node profiles live under (non-null)
     * @return the node-side links for every discovered node profile, in discovery order
     */
    static List<MariaDbAssignmentResolver.NodeLink> readNodeLinks(String confRoot) throws IOException {
        List<String> profiles = NodeProfileRepository.discoverProfileNames(confRoot);
        if (profiles.isEmpty()) {
            return List.of();
        }
        Map<String, String> links = readDatabaseProfileLinks(confRoot);
        List<MariaDbAssignmentResolver.NodeLink> out = new ArrayList<>();
        for (String nodeProfile : profiles) {
            out.add(new MariaDbAssignmentResolver.NodeLink(
                    nodeProfile, readNodeDbUrl(confRoot, nodeProfile), links.get(nodeProfile)));
        }
        return out;
    }

    /**
     * @return the discovered MariaDB profile catalog (endpoint + databases), in
     *         discovery order
     */
    static List<MariaDbAssignmentResolver.ProfileRef> readProfiles() throws IOException {
        List<MariaDbAssignmentResolver.ProfileRef> out = new ArrayList<>();
        for (String name : DatabaseConfigurationUtils.getProfileNames(null, MARIADB_ENGINE)) {
            out.add(readProfileRef(name));
        }
        return out;
    }

    /**
     * The database-profile link map from {@code profiles.json}, read directly with
     * Gson (no {@code ProfileConfig.load()}).
     *
     * @param confRoot the {@code conf/} directory (non-null)
     * @return node profile name to its {@code databaseProfileLink}
     * @throws IOException if the metadata is missing, malformed or unreadable
     */
    static Map<String, String> readDatabaseProfileLinks(String confRoot) throws IOException {
        Map<String, String> links = new HashMap<>();
        Path file = PathUtils.resolvePath(confRoot).resolve("node").resolve("profiles.json");
        if (!Files.isRegularFile(file)) {
            throw new IOException("Node profile metadata is unavailable: " + file);
        }
        try (Reader reader = Files.newBufferedReader(file)) {
            JsonElement root = JsonParser.parseReader(reader);
            if (root == null || !root.isJsonObject() || root.getAsJsonObject() == null) {
                throw new IOException("Node profile metadata is not an object: " + file);
            }
            JsonObject profiles = root.getAsJsonObject().getAsJsonObject("profiles");
            if (profiles == null) {
                return links;
            }
            for (Map.Entry<String, JsonElement> entry : profiles.entrySet()) {
                if (!entry.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject value = entry.getValue().getAsJsonObject();
                if (value.has("databaseProfileLink") && value.get("databaseProfileLink").isJsonPrimitive()) {
                    links.put(entry.getKey(), value.get("databaseProfileLink").getAsString());
                }
            }
        } catch (com.google.gson.JsonParseException | IllegalStateException e) {
            throw new IOException("Invalid node profile metadata: " + file, e);
        }
        return links;
    }

    private static String readNodeDbUrl(String confRoot, String nodeProfile) throws IOException {
        Path file = PropertiesProfileLoader.resolveProfileFile(
                confRoot, ModuleIds.NODE, ModuleIds.CATEGORY_PROFILES, nodeProfile);
        if (!Files.isRegularFile(file)) {
            throw new IOException("Node profile is unavailable: " + nodeProfile);
        }
        CaselessProperties properties = new CaselessProperties();
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid node profile: " + nodeProfile, e);
        }
        String url = properties.getProperty(Props.DB_URL.getName(), Props.DB_URL.getDefaultValue());
        return (url == null || url.isBlank()) ? null : url;
    }

    private static MariaDbAssignmentResolver.ProfileRef readProfileRef(String name) throws IOException {
        Path metadata = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve(MARIADB_ENGINE).resolve(name).resolve("profile.json");
        ProfileMetadataStore.read(metadata);
        List<String> databases = new ArrayList<>();
        MariadbProfile profile = MariadbProfile.forInstallation(name);
        int port;
        try {
            port = Integer.parseInt(profile.getPort().trim());
            if (port < 1 || port > 65535) {
                throw new NumberFormatException("out of range");
            }
        } catch (NumberFormatException e) {
            throw new IOException("Invalid port in MariaDB profile: " + name, e);
        }
        for (MariadbProfile.DatabaseInfo database : profile.getCreatedDatabases()) {
            if (database.name != null && !database.name.isBlank()) {
                databases.add(database.name);
            }
        }
        return new MariaDbAssignmentResolver.ProfileRef(name, profile.getBindAddress(), port, databases);
    }
}