package application.module.logging;

import application.utils.config.ModuleIds;
import application.utils.logging.ModuleLoggingProfile;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The SYSTEM (JVM-global) logging profile — the L0 defaults of the single
 * global (system) {@code LoggerContext}, exposed as a first-class "System" tab
 * in the Logging module.
 * <p>
 * Unlike the node and database profile providers, the system context is a
 * <b>single</b> context: it has no per-profile L2 set and no node-assignments,
 * so its tab follows the node pattern with L0/L1 only and its "Assignments"
 * sub-tab is hidden (decision D5, {@code implementation/logging-implementation.md}
 * §5). Its on-disk layout is {@code conf/system/logging/} (L1
 * {@code default.properties}, read-only reference
 * {@code system-default.properties}) — the same {@code conf/{moduleId}/logging/}
 * contract every module provider uses, so the shared
 * {@code ModuleLoggingProfilePanel} operates on it unchanged.
 * </p>
 *
 * @see SystemLoggingProvider
 * @see ModuleLoggingProfile
 */
public class SystemLoggingProfile extends ModuleLoggingProfile {

    private static final Logger LOGGER = LoggerFactory.getLogger(SystemLoggingProfile.class);

    public static final String MODULE_ID = ModuleIds.SYSTEM;
    public static final String DISPLAY_NAME = "System";
    public static final String DESCRIPTION =
            "Controls the JVM-global logging context: the application root level and loggers "
                    + "shared across node profiles, including database drivers, the browser, and "
                    + "application classes using static global loggers.";

    /** L0 default of the global (system) context root level. */
    public static final String DEFAULT_ROOT_LEVEL = "INFO";
    /** L0 default of the system GUI console buffer size (lines); the SSOT for the System console (F4). */
    public static final int DEFAULT_CONSOLE_MAX_LINES = 1500;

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

    /**
     * Returns the L0 defaults for the JVM-global context. These include the
     * application root, shared third-party libraries, and modules whose
     * loggers are global rather than isolated per node profile.
     */
    @Override
    public Map<String, String> getDefaults() {
        Map<String, String> defaults = new LinkedHashMap<>();
        // Global (system) context root level.
        defaults.put("level", DEFAULT_ROOT_LEVEL);
        // System GUI console buffer (lines) — the SSOT for the System console (F4).
        defaults.put("console.maxLines", String.valueOf(DEFAULT_CONSOLE_MAX_LINES));
        defaults.put("org.eclipse.jetty.level", "OFF");
        defaults.put("javax.servlet.level", "OFF");
        defaults.put("com.zaxxer.hikari.level", "WARN");
        defaults.put("com.zaxxer.hikari.HikariConfig.level", "INFO");
        defaults.put("com.zaxxer.hikari.pool.PoolBase.level", "ERROR");
        defaults.put("sun.rmi.level", "INFO");
        defaults.put("javax.management.level", "INFO");
        defaults.put("org.jooq.level", "OFF");
        defaults.put("org.jooq.tools.LoggerListener.level", "OFF");
        defaults.put("org.mariadb.jdbc.level", "WARN");
        defaults.put("org.sqlite.level", "WARN");
        defaults.put("org.postgresql.level", "WARN");
        defaults.put("application.module.browser.level", "INFO");
        defaults.put("org.cef.level", "WARN");
        defaults.put("application.module.node.Block.level", "INFO");
        defaults.put("application.module.node.Transaction.level", "INFO");
        defaults.put("application.module.node.TransactionType.level", "INFO");
        defaults.put("application.module.node.Account.level", "INFO");
        defaults.put("application.module.node.NodeModule.level", "INFO");
        defaults.put("application.module.node.db.sql.DatabaseAvailabilityChecker.level", "INFO");
        LOGGER.debug("SystemLoggingProfile defaults initialized with {} entries", defaults.size());
        return Collections.unmodifiableMap(defaults);
    }

    @Override
    public String toString() {
        return "SystemLoggingProfile{moduleId=" + getModuleId() + '}';
    }
}
