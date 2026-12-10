package application.module.database.gui;

import application.module.database.logging.DatabaseLoggingProvider;
import application.module.logging.LoggingAssignmentStore;
import application.module.logging.LoggingProfileRepository;
import application.module.logging.gui.ModuleLoggingProfilePanel;
import application.utils.config.ModuleIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Database module logging tab (redesign plan §3.3, P2) — the thin MariaDB
 * adapter over the generic {@link ModuleLoggingProfilePanel} core, exactly the
 * {@code NodeLoggingPanel} pattern for the database module.
 * <p>
 * The core already provides the shared logging-profile editor (profile menu,
 * live search, the four-state row coloring, Save/Save As/Apply/Refresh). This
 * adapter binds it to the <b>database</b> module:
 * </p>
 * <ul>
 *   <li>provider = {@link DatabaseLoggingProvider} (module
 *       {@link ModuleIds#DATABASE}, {@code DatabaseLoggingProfile});</li>
 *   <li>the "applied" baseline follows the per-database-profile assignment
 *       (SSOT {@code conf/node/profiles.json} via {@link LoggingAssignmentStore})
 *       while a database profile is bound, falling back to the reserved
 *       built-in {@code default} profile — the node tab's
 *       {@code resolveNodeAppliedProfileName} behavior, database-flavored.</li>
 * </ul>
 * <p>
 * Node-specific extras of {@code NodeLoggingPanel} (node link control, node
 * help content, runtime apply against a running node) intentionally do NOT
 * exist here: a MariaDB server has no live-apply channel — its logging is
 * re-read at the next server start.
 * </p>
 */
public class DatabaseLoggingPanel extends ModuleLoggingProfilePanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseLoggingPanel.class);

    /**
     * The database profile this tab is bound to (for the per-profile logging
     * assignment), or {@code null} when used standalone (tests).
     */
    private final String databaseProfileName;

    /**
     * Creates the database logging tab (standalone, no per-profile assignment).
     * The applied baseline is the shared module marker / built-in default.
     */
    public DatabaseLoggingPanel() {
        this(null);
    }

    /**
     * Creates the database logging tab bound to a specific database profile.
     *
     * @param databaseProfileName the database profile this tab belongs to (for the
     *                            per-profile assignment SSOT); null to skip the
     *                            assignment and follow the module default
     */
    public DatabaseLoggingPanel(String databaseProfileName) {
        super(new DatabaseLoggingProvider());
        this.databaseProfileName = databaseProfileName;

        if (databaseProfileName != null && !databaseProfileName.isBlank()) {
            setAppliedProfileNameSupplier(this::resolveAppliedProfileName);
            refreshAppliedMarker();
        }
    }

    /**
     * The database profile this tab is bound to, or null for standalone use.
     *
     * @return the bound profile name
     */
    public String getDatabaseProfileName() {
        return databaseProfileName;
    }

    /**
     * Resolves the logging profile that is <b>applied</b> to this database
     * profile: the per-profile assignment (the SSOT in
     * {@code conf/node/profiles.json}) or the reserved built-in
     * {@code default} profile while no assignment exists — mirroring the node
     * tab's applied-baseline resolution.
     */
    private String resolveAppliedProfileName() {
        try {
            String name = new LoggingAssignmentStore().getAssignment(databaseProfileName).get(ModuleIds.DATABASE);
            if (name != null && !name.isBlank() && !LoggingProfileRepository.RESERVED_PROFILE_NAME.equals(name)) {
                return name;
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read the per-profile logging assignment for database profile '{}': {}",
                    databaseProfileName, e.getMessage());
        }
        return LoggingProfileRepository.RESERVED_PROFILE_NAME;
    }
}