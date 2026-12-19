package application.module.database.utils;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * A typed, validated view of one database engine's release configuration from
 * {@code database/settings.json}.
 * <p>
 * This is the single source of truth for how the node resolves the download
 * URL of a database release for the current platform. The file is user-editable
 * (the database vendors reorganise their download sites periodically). The
 * PostgreSQL installer maps its known historical default endpoints to the
 * built-in vendor source; other configured endpoints retain their patterns.
 * </p>
 * <p>
 * Two resolution styles are supported, matching the two engines:
 * </p>
 * <ul>
 *   <li><b>REST-API engines</b> (MariaDB): {@link #versionPattern} and
 *       {@link #filePattern} are null — the concrete artifact name arrives from
 *       the version-listing API response, so {@link #resolveDownloadUrl} is not
 *       used for them.</li>
 *   <li><b>Pattern engines</b> (PostgreSQL): {@link #filePattern} carries
 *       {@code {version}}, {@code {os}} and {@code {arch}} placeholders that
 *       {@link #resolveDownloadUrl} substitutes.</li>
 * </ul>
 *
 * @param versionInfoUrl      the version-listing endpoint (null/blank when the
 *                            engine has none)
 * @param downloadBaseUrl     the base URL the artifact path is appended to
 *                            (never null)
 * @param versionPattern      the URL path segment that carries the version tag,
 *                            e.g. {@code v{version}} (null for REST-API engines)
 * @param filePattern         the artifact file name with placeholders, e.g.
 *                            {@code embedded-postgres-binaries-{os}-{arch}-{version}.zip}
 *                            (null for REST-API engines)
 * @param supportedOs         the OS values the configuration accepts (empty:
 *                            no restriction)
 * @param supportedArch       the architecture values the configuration accepts
 *                            (empty: no restriction)
 * @param defaultDatabaseName the default database name (never null)
 * @param defaultAdminUsername the default administrator user (never null)
 * @param defaultAdminPassword the default administrator password (blank when
 *                            unset)
 * @param defaultAppUsername   the default application user (never null)
 * @param defaultAppUserPassword the default application password (never null)
 */
public record DatabaseReleaseConfig(
        String versionInfoUrl,
        String downloadBaseUrl,
        String versionPattern,
        String filePattern,
        List<String> supportedOs,
        List<String> supportedArch,
        String defaultDatabaseName,
        String defaultAdminUsername,
        String defaultAdminPassword,
        String defaultAppUsername,
        String defaultAppUserPassword) {

    /** Compact constructor: normalises optional fields to empty values. */
    public DatabaseReleaseConfig {
        versionInfoUrl = valueOrEmpty(versionInfoUrl);
        downloadBaseUrl = valueOrEmpty(downloadBaseUrl);
        supportedOs = valueOrEmpty(supportedOs);
        supportedArch = valueOrEmpty(supportedArch);
        defaultDatabaseName = valueOrEmpty(defaultDatabaseName);
        defaultAdminUsername = valueOrEmpty(defaultAdminUsername);
        defaultAdminPassword = valueOrEmpty(defaultAdminPassword);
        defaultAppUsername = valueOrEmpty(defaultAppUsername);
        defaultAppUserPassword = valueOrEmpty(defaultAppUserPassword);
    }

    /**
     * Loads the release configuration for the given engine from
     * {@code database/settings.json} (through the shared, cached
     * {@link DatabaseConfigurationUtils#loadGlobalSettings()}).
     *
     * @param engine the engine to read (never null)
     * @return the engine's release configuration (never null; absent fields
     *         are empty rather than null)
     * @throws IllegalArgumentException if {@code engine} is null
     * @throws DatabaseConfigException  if the engine's section is missing or
     *                                  malformed
     */
    public static DatabaseReleaseConfig load(DatabaseEngine engine) throws DatabaseConfigException {
        if (engine == null) {
            throw new IllegalArgumentException("The engine must not be null.");
        }
        JsonObject settings = DatabaseConfigurationUtils.loadGlobalSettings();
        JsonElement section = settings.get(engine.getSettingsKey());
        if (section == null || !section.isJsonObject()) {
            throw new DatabaseConfigException("No '" + engine.getSettingsKey()
                    + "' section found in database/settings.json.");
        }
        JsonObject obj = section.getAsJsonObject();
        return new DatabaseReleaseConfig(
                string(obj, "versionInfoUrl", string(obj, "versionListUrl", "")),
                string(obj, "downloadBaseUrl", ""),
                stringOrNull(obj, "versionPattern"),
                stringOrNull(obj, "filePattern"),
                stringList(obj, "supportedOs"),
                stringList(obj, "supportedArch"),
                string(obj, "defaultDatabaseName", ""),
                string(obj, "defaultAdminUsername", ""),
                string(obj, "defaultAdminPassword", ""),
                string(obj, "defaultAppUsername", ""),
                string(obj, "defaultAppUserPassword", ""));
    }

    /**
     * Whether this configuration uses pattern-based URL resolution (the
     * PostgreSQL style) rather than a REST version-listing API (the MariaDB
     * style).
     *
     * @return {@code true} when {@link #filePattern} is present
     */
    public boolean isPatternBased() {
        return filePattern != null && !filePattern.isBlank();
    }

    /**
     * Whether the given platform is within the supported lists declared by this
     * configuration. An empty list places no restriction on that dimension.
     *
     * @param os   the OS value to check (never null)
     * @param arch the architecture value to check (never null)
     * @return {@code true} when the platform is accepted
     * @throws IllegalArgumentException if {@code os} or {@code arch} is null
     */
    public boolean supports(String os, String arch) {
        if (os == null || arch == null) {
            throw new IllegalArgumentException("The OS and architecture must not be null.");
        }
        return matches(supportedOs, os) && matches(supportedArch, arch);
    }

    /**
     * Resolves the full download URL for the given version and platform by
     * substituting the {@code {version}}, {@code {os}} and {@code {arch}}
     * placeholders in {@link #filePattern}.
     * <p>
     * The result is {@code downloadBaseUrl + versionPattern + "/" + file}.
     * Trailing/leading slashes are normalised so the input URLs may or may not
     * carry them.
     * </p>
     *
     * @param version the full version (e.g. {@code 17.6.0}), never null/blank
     * @param os      the platform OS (e.g. {@code linux}), never null/blank
     * @param arch    the platform architecture (e.g. {@code amd64}), never null/blank
     * @return the absolute download URL (never null)
     * @throws IllegalArgumentException if a value is null/blank
     * @throws DatabaseConfigException  if this configuration is not
     *                                  pattern-based, or the platform is not
     *                                  supported
     */
    public String resolveDownloadUrl(String version, String os, String arch) throws DatabaseConfigException {
        String v = required(version, "version");
        String o = required(os, "OS");
        String a = required(arch, "architecture");
        if (!isPatternBased()) {
            throw new DatabaseConfigException("This engine resolves its download URL from its "
                    + "version-listing API, not from patterns.");
        }
        if (!supports(o, a)) {
            throw new DatabaseConfigException("Platform '" + o + "/" + a + "' is not in the supported "
                    + "platforms of this engine configuration.");
        }
        String versionSegment = versionPattern != null && !versionPattern.isBlank()
                ? versionPattern.replace("{version}", v)
                : v;
        String file = filePattern.replace("{version}", v)
                .replace("{os}", o)
                .replace("{arch}", a);
        return join(downloadBaseUrl, versionSegment) + "/" + file;
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private static String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }

    private static List<String> valueOrEmpty(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    private static boolean matches(List<String> allowed, String value) {
        if (allowed.isEmpty()) {
            return true;
        }
        for (String candidate : allowed) {
            if (candidate.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    private static String required(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("The " + label + " must not be blank.");
        }
        return value.trim();
    }

    /** Joins two URL parts with exactly one slash between them. */
    private static String join(String base, String segment) {
        String left = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        String right = segment.startsWith("/") ? segment.substring(1) : segment;
        return left + "/" + right;
    }

    private static String string(JsonObject obj, String key, String fallback) {
        JsonElement element = obj.get(key);
        if (element == null || element.isJsonNull() || element.getAsString().isEmpty()) {
            return fallback;
        }
        return element.getAsString();
    }

    /** Reads an optional string, returning null when absent (for nullable fields). */
    private static String stringOrNull(JsonObject obj, String key) {
        JsonElement element = obj.get(key);
        if (element == null || element.isJsonNull() || element.getAsString().isEmpty()) {
            return null;
        }
        return element.getAsString();
    }

    private static List<String> stringList(JsonObject obj, String key) {
        JsonElement element = obj.get(key);
        if (element == null || !element.isJsonArray()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (JsonElement item : (JsonArray) element) {
            if (item != null && !item.isJsonNull()) {
                String value = item.getAsString().trim();
                if (!value.isEmpty()) {
                    result.add(value);
                }
            }
        }
        return List.copyOf(result);
    }
}