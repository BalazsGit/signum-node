package application.utils.config;

import application.utils.io.PathUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Centralized utility for loading <b>Java {@code .properties}</b>-based module profiles.
 * <p>
 * <h3>Scope</h3>
 * This loader is specifically designed for {@link Properties} files following the
 * standard Java key=value format. Other profile formats (e.g., JSON-based database
 * profiles, XML configurations) use their own dedicated loaders.
 * <p>
 * For non-properties profiles, see:
 * <ul>
 *   <li>{@code MariaDbProfile} - JSON-based database profiles</li>
 * </ul>
 * <p>
 * <h3>Path Schema</h3>
 * <pre>
 *   {ConfigPaths.RUNTIME_CONF_ROOT}/{module}/{category}/*.properties
 *   i.e. ./conf/{module}/{category}/*.properties
 * </pre>
 * <p>
 * <h3>Design Patterns</h3>
 * <ul>
 *   <li><b>Factory:</b> {@link PropertiesProfileFactory} enables creation of strongly-typed
 *       profile entities without the loader needing to know concrete classes.</li>
 *   <li><b>Strategy:</b> Category names (e.g., "profiles", "logging") are swappable strategies
 *       that control which subdirectory is scanned.</li>
 *   <li><b>Template Method:</b> {@link #loadAll(String, String, String, Set, PropertiesProfileFactory, Class)}
 *       provides a common loading skeleton (discover → create → load properties) that
 *       varies only in the profile entity type.</li>
 * </ul>
 *
 * <h3>Default File Synchronization</h3>
 * Default files (e.g., {@code profile-default.properties}) are automatically synchronized
 * from classpath resources to the runtime {@code conf/} directory using SHA-256 hash comparison.
 * This ensures users always have the latest default values when the application is updated,
 * while preserving user-customized profiles.
 *
 * <h3>Usage Example</h3>
 * <pre>{@code
 * // Load all node profiles (properties-based)
 * Set<String> reserved = Set.of("profile-default", "logging-default");
 * NodeProfile[] profiles = PropertiesProfileLoader.loadAll(
 *         "conf", "node", "profiles", reserved,
 *         NodeProfile::new, NodeProfile.class);
 *
 * // Sync default file from resources
 * try (InputStream is = getClass().getResourceAsStream("/conf/node/profiles/profile-default.properties")) {
 *     PropertiesProfileLoader.syncDefaultFile("conf", "node", "profiles",
 *             "profile-default.properties", is);
 * }
 * }</pre>
 *
 * @see PropertiesProfileEntity
 * @see PropertiesProfileFactory
 * @see PathUtils
 */
public final class PropertiesProfileLoader {

    // ── Default Constants (parameterizable) ─────────────────────────────

    /** Default category for module profiles (SSOT: {@link ModuleIds#CATEGORY_PROFILES}). */
    public static final String DEFAULT_CATEGORY_PROFILES = ModuleIds.CATEGORY_PROFILES;

    /** Default category for logging profiles (SSOT: {@link ModuleIds#CATEGORY_LOGGING}). */
    public static final String DEFAULT_CATEGORY_LOGGING = ModuleIds.CATEGORY_LOGGING;

    /**
     * Standard conf root directory (single source of truth: {@link ConfigPaths#RUNTIME_CONF_ROOT}).
     * Points to the runtime configuration directory: {@code ./conf}
     */
    public static final String DEFAULT_CONF_ROOT = ConfigPaths.RUNTIME_CONF_ROOT;

    /** Default filename suffix for module profile defaults. */
    public static final String DEFAULT_MODULE_DEFAULT_FILENAME = "profile-default.properties";

    /** Default filename suffix for logging profile defaults. */
    public static final String DEFAULT_LOGGING_DEFAULT_FILENAME = "logging-default.properties";

    private PropertiesProfileLoader() {
        // utility class — never instantiated
    }

    // ── Path Resolution ────────────────────────────────────────────────

    /**
     * Resolves the profile directory for a given module and category.
     * <p>Schema: {@code confRoot/moduleId/category}</p>
     *
     * @param confRoot  base configuration root (e.g., "conf")
     * @param moduleId  module identifier (e.g., "node", "database")
     * @param category  profile category subdirectory (e.g., "profiles", "logging")
     * @return resolved Path to the profile directory
     */
    public static Path resolveProfileDir(String confRoot, String moduleId, String category) {
        return PathUtils.resolvePath(confRoot + "/" + moduleId + "/" + category);
    }

    /**
     * Resolves the full path to a specific properties-profile file.
     * <p>Schema: {@code confRoot/moduleId/category/profileName.properties}</p>
     *
     * @param confRoot    base configuration root
     * @param moduleId    module identifier
     * @param category    profile category
     * @param profileName profile name without extension
     * @return resolved Path to the profile file
     */
    public static Path resolveProfileFile(String confRoot, String moduleId, String category,
            String profileName) {
        String fileName = profileName.endsWith(".properties") ? profileName : profileName + ".properties";
        return resolveProfileDir(confRoot, moduleId, category).resolve(fileName);
    }

    // ── Discovery ──────────────────────────────────────────────────────

    /**
     * Discovers all properties-profile names in the given module/category directory.
     * <p>
     * Scans for {@code *.properties} files and excludes reserved names
     * (default templates that are not runnable profiles).
     *
     * @param confRoot      base configuration root
     * @param moduleId      module identifier
     * @param category      profile category
     * @param reservedNames set of profile names to exclude from discovery
     * @return sorted list of discoverable profile names (without extension), never null
     */
    public static List<String> discoverProfiles(String confRoot, String moduleId,
            String category, Set<String> reservedNames) {

        Path dir = resolveProfileDir(confRoot, moduleId, category);

        if (!Files.exists(dir) || !Files.isDirectory(dir)) {
            return Collections.emptyList();
        }

        try (Stream<Path> stream = Files.list(dir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".properties"))
                    .map(name -> name.substring(0, name.length() - 11)) // strip ".properties"
                    .filter(name -> reservedNames == null || !reservedNames.contains(name))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new RuntimeException("Failed to scan properties-profile directory: " + dir, e);
        }
    }

    /**
     * Returns the count of discoverable properties-profiles (excluding reserved names).
     *
     * @param confRoot      base configuration root
     * @param moduleId      module identifier
     * @param category      profile category
     * @param reservedNames set of reserved profile names
     * @return number of user profiles available
     */
    public static int countProfiles(String confRoot, String moduleId,
            String category, Set<String> reservedNames) {
        return discoverProfiles(confRoot, moduleId, category, reservedNames).size();
    }

    // ── Loading ────────────────────────────────────────────────────────

    /**
     * Loads a single properties-profile file into a {@link Properties} object.
     *
     * @param confRoot    base configuration root
     * @param moduleId    module identifier
     * @param category    profile category
     * @param profileName profile name (without extension)
     * @return loaded Properties, or empty Properties if file does not exist
     * @throws RuntimeException if the file exists but cannot be read
     */
    public static Properties loadProfile(String confRoot, String moduleId,
            String category, String profileName) {

        Path file = resolveProfileFile(confRoot, moduleId, category, profileName);

        if (!Files.exists(file)) {
            return new Properties();
        }

        Properties props = new Properties();
        try (InputStream is = Files.newInputStream(file)) {
            props.load(is);
        } catch (IOException e) {
            throw new RuntimeException("Failed to load properties-profile from: " + file, e);
        }
        return props;
    }

    /**
     * Batch loads all discoverable properties-profiles using the provided factory.
     * <p>
     * For each discovered profile name:
     * <ol>
     *   <li>Create entity via {@link PropertiesProfileFactory#create(String)}</li>
     *   <li>Load properties from disk</li>
     *   <li>Set properties on the entity</li>
     * </ol>
     *
     * @param confRoot      base configuration root
     * @param moduleId      module identifier
     * @param category      profile category
     * @param reservedNames set of reserved names to exclude
     * @param factory       factory for creating profile entities
     * @param type          runtime class of the profile entity (for array creation)
     * @param <T>           must implement {@link PropertiesProfileEntity}
     * @return array of loaded profile entities, never null
     */
    public static <T extends PropertiesProfileEntity> T[] loadAll(String confRoot, String moduleId,
            String category, Set<String> reservedNames,
            PropertiesProfileFactory<T> factory, Class<T> type) {

        List<String> names = discoverProfiles(confRoot, moduleId, category, reservedNames);
        @SuppressWarnings("unchecked")
        T[] result = (T[]) java.lang.reflect.Array.newInstance(type, names.size());

        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            T entity = factory.create(name);
            Properties props = loadProfile(confRoot, moduleId, category, name);
            entity.setProperties(props);
            result[i] = entity;
        }

        return result;
    }

    // ── Default File Sync (Hash-Based) ─────────────────────────────────

    /**
     * Synchronizes a default properties-file from a classpath resource to the
     * runtime {@code conf/} directory using SHA-256 hash comparison.
     * <p>
     * Behavior:
     * <ul>
     *   <li>If target file is <b>missing</b>: copy from resource.</li>
     *   <li>If target file <b>exists but hash differs</b>: overwrite (update detected).</li>
     *   <li>If target file <b>exists and hash matches</b>: do nothing.</li>
     * </ul>
     * <p>
     * This ensures default template files are always up-to-date after application updates,
     * while user-modified custom profiles are preserved.
     *
     * @param confRoot          base configuration root (e.g., "conf")
     * @param moduleId          module identifier
     * @param category          profile category
     * @param defaultFileName   filename of the default file (e.g., "profile-default.properties")
     * @param classpathResource InputStream from the embedded classpath resource
     * @throws RuntimeException if synchronization fails
     */
    public static void syncDefaultFile(String confRoot, String moduleId, String category,
            String defaultFileName, InputStream classpathResource) {

        Path target = resolveProfileDir(confRoot, moduleId, category).resolve(defaultFileName);

        if (classpathResource == null) {
            throw new IllegalArgumentException("Classpath resource must not be null for: " + defaultFileName);
        }

        try {
            // Read entire resource into memory first so we can hash AND copy from it
            byte[] resourceBytes = classpathResource.readAllBytes();
            String resourceHash = computeSha256(new java.io.ByteArrayInputStream(resourceBytes));

            if (!Files.exists(target)) {
                // Create directory structure if needed
                Files.createDirectories(target.getParent());
                Files.write(target, resourceBytes);
                return;
            }

            // Step 2: Compare hashes — only overwrite if different
            String fileHash = computeSha256(Files.newInputStream(target));
            if (!fileHash.equals(resourceHash)) {
                Files.write(target, resourceBytes);
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to sync default properties-file: " + target, e);
        }
    }

    /**
     * Overloaded convenience that loads the classpath resource automatically.
     * <p>
     * If the classpath resource does not exist (e.g., module has no embedded default),
     * this method gracefully skips synchronization without throwing an exception.
     *
     * @param confRoot           base configuration root
     * @param moduleId           module identifier
     * @param category           profile category
     * @param defaultFileName    filename of the default file
     * @param classpathResourceName full classpath resource name (e.g., "/conf/node/profiles/profile-default.properties")
     */
    public static void syncDefaultFileFromClasspath(String confRoot, String moduleId, String category,
            String defaultFileName, String classpathResourceName) {

        InputStream is = PropertiesProfileLoader.class.getResourceAsStream(classpathResourceName);
        if (is == null) {
            // Module may not have this embedded resource - gracefully skip
            return;
        }
        syncDefaultFile(confRoot, moduleId, category, defaultFileName, is);
    }

    /**
     * Ensures a USER-OWNED default file (the runtime L1 layer) exists.
     * <p>
     * Unlike {@link #syncDefaultFile} (which keeps the reference template in
     * step with the classpath resource via SHA-256 comparison), the user-owned
     * file is created from the classpath resource ONLY WHEN MISSING and is
     * never overwritten afterwards — a user edit must survive application
     * updates. If the classpath resource does not exist, the call is a
     * graceful no-op.
     *
     * @param confRoot              base configuration root (e.g., "conf")
     * @param moduleId              module identifier
     * @param category              profile category
     * @param defaultFileName       filename of the user-owned default file (e.g., "default.properties")
     * @param classpathResourceName full classpath resource name used as the seed
     */
    public static void ensureUserDefaultFile(String confRoot, String moduleId, String category,
            String defaultFileName, String classpathResourceName) {

        Path target = resolveProfileDir(confRoot, moduleId, category).resolve(defaultFileName);

        if (Files.exists(target)) {
            return; // user-owned — never overwritten
        }

        InputStream is = PropertiesProfileLoader.class.getResourceAsStream(classpathResourceName);
        if (is == null) {
            // Module may not have this embedded resource - gracefully skip
            return;
        }

        try {
            byte[] resourceBytes = is.readAllBytes();
            Files.createDirectories(target.getParent());
            Files.write(target, resourceBytes);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create user-owned default file: " + target, e);
        }
    }

    // ── Empty Placeholder Creation ─────────────────────────────────────

    /**
     * Ensures a fallback properties-file exists when NO user profiles are discovered
     * (excluding reserved/default names).
     * <p>
     * This is a failure recovery mechanism: if no user-defined profiles are present,
     * an empty placeholder is created so that {@link #loadAll} can still return at
     * least one valid profile. If file creation succeeds, this is NOT an error
     * condition - the newly created file becomes the active profile.
     * <p>
     * If at least one custom profile exists in the directory, this method does nothing.
     *
     * @param confRoot      base configuration root
     * @param moduleId      module identifier
     * @param category      profile category
     * @param reservedNames set of reserved names to exclude from discovery
     * @param placeholderName name for the empty placeholder (without .properties extension)
     * @throws RuntimeException if file creation fails (true error condition)
     */
    public static void ensureEmptyPlaceholderIfNoProfiles(String confRoot, String moduleId,
            String category, Set<String> reservedNames, String placeholderName) {

        int count = countProfiles(confRoot, moduleId, category, reservedNames);

        if (count > 0) {
            // User profiles already exist — no need for placeholders
            return;
        }

        Path file = resolveProfileFile(confRoot, moduleId, category, placeholderName);

        if (!Files.exists(file)) {
            try {
                Files.createDirectories(file.getParent());
                Files.createFile(file);
            } catch (IOException e) {
                throw new RuntimeException("Failed to create fallback properties-profile: " + file, e);
            }
        }
    }

    /**
     * Convenience: ensures both module and logging placeholders when no profiles exist.
     *
     * @param confRoot             base configuration root
     * @param moduleId             module identifier
     * @param reservedNames        set of reserved names
     * @param profilePlaceholder   placeholder name for profiles category
     * @param loggingPlaceholder   placeholder name for logging category, or {@code null} to
     *                             skip the logging placeholder entirely
     */
    public static void ensureEmptyPlaceholdersForModule(String confRoot, String moduleId,
            Set<String> reservedNames,
            String profilePlaceholder, String loggingPlaceholder) {

        ensureEmptyPlaceholderIfNoProfiles(confRoot, moduleId, DEFAULT_CATEGORY_PROFILES,
                reservedNames, profilePlaceholder);
        if (loggingPlaceholder != null) {
            ensureEmptyPlaceholderIfNoProfiles(confRoot, moduleId, DEFAULT_CATEGORY_LOGGING,
                    reservedNames, loggingPlaceholder);
        }
    }

    // ── Module Initialization (Centralized Bootstrap) ────────────────────

    /**
     * Full module bootstrap sequence for properties-based configurations.
     * <p>
     * Executes the following steps in order:
     * <ol>
     *   <li>Ensure profile and logging directories exist</li>
     *   <li>Sync default files from classpath resources using SHA-256 hash comparison</li>
     *   <li>Create fallback placeholder profiles if no user profiles are discovered</li>
     * </ol>
     * <p>
     * This centralizes all initialization logic so every module follows the same
     * pattern. Call this ONCE per module during application startup, before any
     * profile loading occurs.
     * <p>
     * Example usage:
     * <pre>{@code
     * // Opt-in fallback placeholders (both names non-null)
     * PropertiesProfileLoader.initializeModule(
     *         "../conf", "my-module", reservedNames, "fallback", "logging-fallback");
     * // No auto-created placeholders (both names null)
     * PropertiesProfileLoader.initializeModule(
     *         "../conf", "node", reservedNames, null, null);
     * }</pre>
     *
     * @param confRoot           base configuration root (e.g., "../conf")
     * @param moduleId           module identifier (e.g., "node", "database", "system")
     * @param reservedNames      set of reserved profile names to exclude from discovery
     * @param profilePlaceholder fallback profile name for profiles category, or {@code null}
     *                           to skip the profile placeholder entirely. Pass {@code null}
     *                           when a zero-profile state is an intended empty state rather
     *                           than a failure (e.g., the node module: the GUI shows its
     *                           onboarding empty state and the user creates a profile on
     *                           demand — an empty profile must NOT be auto-created).
     * @param loggingPlaceholder fallback profile name for logging category, or {@code null}
     *                           to skip the logging placeholder entirely. Pass {@code null}
     *                           when logging profiles fall back to the module's L0 built-in
     *                           defaults while none exist, so an empty {@code logging.properties}
     *                           must NOT be created automatically (the user creates one on demand).
     * @throws RuntimeException if any initialization step fails irrecoverably
     */
    public static void initializeModule(String confRoot, String moduleId,
            Set<String> reservedNames,
            String profilePlaceholder, String loggingPlaceholder) {

        // Step 1: Ensure directories exist
        ensureProfileDirExists(confRoot, moduleId, DEFAULT_CATEGORY_PROFILES);
        ensureProfileDirExists(confRoot, moduleId, DEFAULT_CATEGORY_LOGGING);

        // Step 2: Sync default files from classpath resources (SHA-256 hash comparison)
        // Uses module-specific default filename: {module}-default.properties
        String moduleDefaultFilename = moduleId + "-default.properties";
        String profileDefaultResource = "/conf/" + moduleId + "/" + DEFAULT_CATEGORY_PROFILES
                + "/" + moduleDefaultFilename;
        syncDefaultFileFromClasspath(confRoot, moduleId, DEFAULT_CATEGORY_PROFILES,
                moduleDefaultFilename, profileDefaultResource);

        String loggingDefaultResource = "/conf/" + moduleId + "/" + DEFAULT_CATEGORY_LOGGING
                + "/" + DEFAULT_LOGGING_DEFAULT_FILENAME;
        syncDefaultFileFromClasspath(confRoot, moduleId, DEFAULT_CATEGORY_LOGGING,
                DEFAULT_LOGGING_DEFAULT_FILENAME, loggingDefaultResource);

        // Step 3: Create the fallback placeholders when no user profiles are discovered.
        // BOTH placeholders are OPTIONAL (created only when a non-null name is given):
        // logging profiles fall back to the L0 built-in defaults while none exist, so an
        // empty logging.properties must not be created automatically; and a module may
        // equally treat the zero-profile state as an intended empty state (GUI onboarding)
        // and skip the profile placeholder — the node module does this (see
        // NodeProfileRepository.initialize): an empty node profile must never be
        // auto-created.
        if (profilePlaceholder != null) {
            ensureEmptyPlaceholderIfNoProfiles(confRoot, moduleId, DEFAULT_CATEGORY_PROFILES,
                    reservedNames, profilePlaceholder);
        }
        if (loggingPlaceholder != null) {
            ensureEmptyPlaceholderIfNoProfiles(confRoot, moduleId, DEFAULT_CATEGORY_LOGGING,
                    reservedNames, loggingPlaceholder);
        }
    }

    // ── Directory Management ───────────────────────────────────────────

    /**
     * Ensures the profile directory exists, creating it (and parents) if necessary.
     *
     * @param confRoot   base configuration root
     * @param moduleId   module identifier
     * @param category   profile category
     * @return the (possibly newly created) directory Path
     */
    public static Path ensureProfileDirExists(String confRoot, String moduleId, String category) {
        Path dir = resolveProfileDir(confRoot, moduleId, category);
        if (!Files.exists(dir)) {
            try {
                Files.createDirectories(dir);
            } catch (IOException e) {
                throw new RuntimeException("Failed to create profile directory: " + dir, e);
            }
        }
        return dir;
    }

    // ── Private Helpers ────────────────────────────────────────────────

    /**
     * Computes the SHA-256 hex digest of an InputStream.
     * The stream is fully consumed.
     */
    static String computeSha256(InputStream is) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(is.readAllBytes());
            return bytesToHex(hash);
        } catch (Exception e) {
            throw new RuntimeException("Failed to compute SHA-256 hash", e);
        }
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static void copyStream(InputStream is, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Files.copy(is, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}