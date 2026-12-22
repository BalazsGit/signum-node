package application.module.database;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.PostgresProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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

    /** Routine-level idempotency latch: once set, no further worker thread is spawned. */
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    /**
     * Completes when the auto-start routine has finished attempting every profile.
     * Reassigned by {@link #resetForTest()}; read into a local in
     * {@link #awaitAutoStartedDatabasesReady(long)} to avoid a concurrent-reset race.
     */
    private static volatile CompletableFuture<Void> AUTO_START_DONE = new CompletableFuture<>();
    /**
     * The routine the auto-start worker thread runs. Defaults to the real
     * {@link #startAutoStartedDatabasesBlocking()}; tests replace it (via
     * {@link #setAutoStartRoutineForTest(Runnable)}) to observe the idempotency/readiness
     * behavior without spawning real database workers.
     */
    private static final AtomicReference<Runnable> AUTO_START_ROUTINE =
            new AtomicReference<>(DatabaseAutoLifecycle::startAutoStartedDatabasesBlocking);

    private DatabaseAutoLifecycle() {
    }

    /**
     * Starts every database profile with auto-start enabled. The whole operation
     * runs on a background daemon thread so a slow instance start (for example
     * PostgreSQL waiting for readiness) never blocks the application boot; the
     * instances simply come up a moment after launch. Idempotent per profile.
     * <p>
     * The method is also idempotent at the routine level: only the first call spawns the
     * worker (see {@link #STARTED}); later calls return immediately. When the routine
     * finishes (every profile attempted, failures isolated) the {@link #AUTO_START_DONE}
     * signal is completed, which {@link #awaitAutoStartedDatabasesReady(long)} blocks on.
     * </p>
     */
    static void startAutoStartedDatabases() {
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                AUTO_START_ROUTINE.get().run();
            } finally {
                AUTO_START_DONE.complete(null);
            }
        }, "DatabaseAutoStart");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Blocks until the auto-start routine has finished attempting every auto-start
     * profile (or {@code timeoutMs} elapses).
     * <p>
     * The signal reflects the <b>routine completing</b>, not that every profile is
     * confirmed RUNNING: per-profile failures are isolated (logged, not propagated), so a
     * broken profile never blocks the signal. A caller that needs one specific profile to
     * be up should use {@link #isDatabaseReachable(String)} instead.
     * </p>
     *
     * @param timeoutMs max time to wait (non-negative)
     * @return {@code true} if the routine completed within the timeout, {@code false} on
     *         timeout (the caller decides how to proceed)
     */
    static boolean awaitAutoStartedDatabasesReady(long timeoutMs) {
        final CompletableFuture<Void> done = AUTO_START_DONE;
        try {
            done.get(timeoutMs, TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException e) {
            // The routine completes with complete(null), so this is not expected; treat
            // it as "not ready" rather than crashing the boot.
            return false;
        }
    }

    /**
     * Side-effect-free check of whether the database profile referenced by a node
     * profile's {@code databaseProfileLink} (form {@code "Engine:<name>"}) is currently
     * running.
     * <p>
     * A {@code null}/blank link (no linked server) and a {@code SQLite:} link (no server
     * process) both report reachable. An unknown engine, an unresolvable profile, or a
     * profile whose instance is not running reports unreachable. This never starts or
     * stops anything.
     * </p>
     *
     * @param databaseProfileLink the link value, e.g. {@code "MariaDB:db1"} (may be null)
     * @return {@code true} if the linked server database is running (or there is none)
     */
    static boolean isDatabaseReachable(String databaseProfileLink) {
        if (databaseProfileLink == null || databaseProfileLink.isBlank()) {
            return true;
        }
        int colon = databaseProfileLink.indexOf(':');
        if (colon <= 0 || colon == databaseProfileLink.length() - 1) {
            LOG.warn("Malformed database profile link '{}'; assuming unreachable", databaseProfileLink);
            return false;
        }
        String engine = databaseProfileLink.substring(0, colon);
        String name = databaseProfileLink.substring(colon + 1);
        if ("SQLite".equalsIgnoreCase(engine)) {
            return true;
        }
        try {
            if (MARIADB_ENGINE.equalsIgnoreCase(engine)) {
                return MariadbProfile.forInstallation(name).isInstanceRunning();
            }
            if (POSTGRES_ENGINE.equalsIgnoreCase(engine)) {
                return PostgresProfile.loadExisting(name).isInstanceRunning();
            }
        } catch (Exception e) {
            LOG.warn("Could not resolve database profile '{}' from link '{}': {}",
                    name, databaseProfileLink, e.getMessage());
            return false;
        }
        LOG.warn("Unknown database engine '{}' in link '{}'; assuming unreachable", engine, databaseProfileLink);
        return false;
    }

    /**
     * Test-only: replaces the routine that {@link #startAutoStartedDatabases()} runs on
     * its worker thread, so tests can observe the idempotency/readiness behavior without
     * spawning real database workers. Never invoked in production.
     *
     * @param routine the routine to run (must not be null)
     */
    static void setAutoStartRoutineForTest(Runnable routine) {
        AUTO_START_ROUTINE.set(Objects.requireNonNull(routine, "routine"));
    }

    /**
     * Test-only reset of the routine idempotency latch, the readiness signal, and the
     * auto-start routine (back to the real one) so each test observes a fresh start.
     * Never invoked in production.
     */
    static void resetForTest() {
        STARTED.set(false);
        AUTO_START_DONE = new CompletableFuture<>();
        AUTO_START_ROUTINE.set(DatabaseAutoLifecycle::startAutoStartedDatabasesBlocking);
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
