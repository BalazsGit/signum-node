package application.module.database;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.PostgresProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Drives the application-managed database lifecycle. The auto start/stop flags
 * live in each database profile's metadata file (the single source of truth).
 * <p>
 * On application launch, every profile flagged for auto-start is started; on
 * shutdown, every profile flagged for auto-stop is stopped. Both operations are
 * idempotent (a profile that is already in the target state is left untouched)
 * and isolate per-profile failures so one broken profile never prevents the
 * others.
 * </p>
 */
final class DatabaseAutoLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(DatabaseAutoLifecycle.class);

    /** Engine folder name used by {@link DatabaseConfigurationUtils#getProfileNames}. */
    private static final String MARIADB_ENGINE = "MariaDB";
    /** Engine folder name used by {@link DatabaseConfigurationUtils#getProfileNames}. */
    private static final String POSTGRES_ENGINE = "PostgreSQL";

    private DatabaseAutoLifecycle() {
    }

    /**
     * Starts every database profile with auto-start enabled. The whole operation
     * runs on a background daemon thread so a slow instance start (for example
     * PostgreSQL waiting for readiness) never blocks the application boot; the
     * instances simply come up a moment after launch. Idempotent per profile.
     */
    static void startAutoStartedDatabases() {
        Thread worker = new Thread(DatabaseAutoLifecycle::startAutoStartedDatabasesBlocking,
                "DatabaseAutoStart");
        worker.setDaemon(true);
        worker.start();
    }

    private static void startAutoStartedDatabasesBlocking() {
        startAutoStartedMariadb();
        startAutoStartedPostgres();
    }

    private static void startAutoStartedMariadb() {
        for (String name : DatabaseConfigurationUtils.getProfileNames(null, MARIADB_ENGINE)) {
            MariadbProfile profile;
            try {
                // forInstallation reads the existing metadata without creating a
                // file, so a profile directory without a profile.json is skipped.
                profile = MariadbProfile.forInstallation(name);
            } catch (Exception e) {
                LOG.warn("Could not load MariaDB profile '{}' for auto-start: {}", name, e.getMessage());
                continue;
            }
            if (!profile.isAutoStart() || !profile.isStartable()) {
                continue;
            }
            try {
                LOG.info("Auto-starting MariaDB profile '{}'", name);
                profile.ensureInstanceRunning(null);
                LOG.info("MariaDB profile '{}' started", name);
            } catch (Exception e) {
                LOG.error("Failed to auto-start MariaDB profile '{}'", name, e);
            }
        }
    }

    private static void startAutoStartedPostgres() {
        for (String name : DatabaseConfigurationUtils.getProfileNames(null, POSTGRES_ENGINE)) {
            PostgresProfile profile;
            try {
                profile = PostgresProfile.loadExisting(name);
            } catch (Exception e) {
                LOG.warn("Could not load PostgreSQL profile '{}' for auto-start: {}", name, e.getMessage());
                continue;
            }
            if (!profile.isAutoStart()) {
                continue;
            }
            try {
                LOG.info("Auto-starting PostgreSQL profile '{}'", name);
                profile.startProfileInstance(null);
                LOG.info("PostgreSQL profile '{}' started", name);
            } catch (Exception e) {
                LOG.error("Failed to auto-start PostgreSQL profile '{}'", name, e);
            }
        }
    }

    /**
     * Stops every database profile with auto-stop enabled. This is invoked from
     * {@link DatabaseModule#stop()}, which the shutdown orchestrator runs after the
     * node module (HIGHEST priority) has released its connections, so the database
     * is stopped only once the nodes that use it are down. Idempotent per profile.
     */
    static void stopAutoStoppedDatabases() {
        stopAutoStoppedMariadb();
        stopAutoStoppedPostgres();
    }

    private static void stopAutoStoppedMariadb() {
        for (String name : DatabaseConfigurationUtils.getProfileNames(null, MARIADB_ENGINE)) {
            MariadbProfile profile;
            try {
                profile = MariadbProfile.forInstallation(name);
            } catch (Exception e) {
                LOG.warn("Could not load MariaDB profile '{}' for auto-stop: {}", name, e.getMessage());
                continue;
            }
            if (!profile.isAutoStop()) {
                continue;
            }
            try {
                LOG.info("Auto-stopping MariaDB profile '{}'", name);
                profile.stopInstance(null);
                LOG.info("MariaDB profile '{}' stopped", name);
            } catch (Exception e) {
                LOG.error("Failed to auto-stop MariaDB profile '{}'", name, e);
            }
        }
    }

    private static void stopAutoStoppedPostgres() {
        for (String name : DatabaseConfigurationUtils.getProfileNames(null, POSTGRES_ENGINE)) {
            PostgresProfile profile;
            try {
                profile = PostgresProfile.loadExisting(name);
            } catch (Exception e) {
                LOG.warn("Could not load PostgreSQL profile '{}' for auto-stop: {}", name, e.getMessage());
                continue;
            }
            if (!profile.isAutoStop()) {
                continue;
            }
            try {
                LOG.info("Auto-stopping PostgreSQL profile '{}'", name);
                profile.stopInstance(null);
                LOG.info("PostgreSQL profile '{}' stopped", name);
            } catch (Exception e) {
                LOG.error("Failed to auto-stop PostgreSQL profile '{}'", name, e);
            }
        }
    }
}
