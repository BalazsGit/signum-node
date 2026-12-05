package application.module.database.logging;

import application.utils.config.ModuleIds;
import application.utils.logging.ModuleLoggingProfile;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Database module logging profile for logs emitted through a database
 * profile's own {@code ProfileLogger}. Shared connection-pool, query-engine
 * and JDBC-driver loggers belong to the JVM-global System profile.
 * <p>
 * Config files are resolved from {@code conf/database/logging/*.properties}.
 * </p>
 *
 * @see application.utils.logging.ModuleLoggingProfile
 * @see DatabaseLoggingProvider
 */
public class DatabaseLoggingProfile extends ModuleLoggingProfile {

    private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseLoggingProfile.class);

    public static final String MODULE_ID = ModuleIds.DATABASE;
    public static final String DISPLAY_NAME = "Database Profiles";
    public static final String DESCRIPTION =
            "Controls application log events associated with a database profile. Shared database "
                    + "drivers and connection-pool loggers are configured under System.";

    // ── Abstract overrides ────────────────────────────────────────────

    @Override
    public String getModuleId() {
        return MODULE_ID;
    }

    @Override
    public String getDisplayName() {
        return DISPLAY_NAME;
    }

    @Override
    public String getDescription() {
        return DESCRIPTION;
    }

    /** Returns the default level for this database profile's scoped logger. */
    @Override
    public Map<String, String> getDefaults() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("database.level", "INFO");
        LOGGER.debug("DatabaseLoggingProfile defaults initialized with {} entries", defaults.size());
        return Collections.unmodifiableMap(defaults);
    }

    @Override
    public String toString() {
        return "DatabaseLoggingProfile{moduleId=" + getModuleId() + '}';
    }
}