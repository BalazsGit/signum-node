package application.module.database;

/**
 * Public, dependency-inversion seam between the node module and the database
 * module for the application-managed database auto lifecycle.
 * <p>
 * The node module must stay free of database-profile knowledge (it only knows a node
 * profile's {@code databaseProfileLink} string). This facade is the single point through
 * which the node can (a) trigger the database auto-start, (b) wait (bounded) for that
 * routine to finish, and (c) ask whether one linked database is currently running. All
 * "how does a database start / is it up" knowledge stays inside the database module
 * (see {@link DatabaseAutoLifecycle}).
 * </p>
 *
 * <p>Headless-safe (no Swing).</p>
 *
 * @see DatabaseAutoLifecycle
 */
public final class DatabaseStartup {

    private DatabaseStartup() {
    }

    /**
     * Triggers the auto-start of every database profile flagged for auto-start.
     * Idempotent: if the routine has already been started (or is running) this returns
     * immediately without spawning another worker.
     */
    public static void startAutoStartedDatabases() {
        DatabaseAutoLifecycle.startAutoStartedDatabases();
    }

    /**
     * Blocks (bounded) until the auto-start routine has finished attempting every
     * auto-start profile, or {@code timeoutMs} elapses.
     *
     * @param timeoutMs max time to wait (non-negative)
     * @return {@code true} if the routine completed within the timeout, {@code false} on
     *         timeout
     */
    public static boolean awaitAutoStartedDatabasesReady(long timeoutMs) {
        return DatabaseAutoLifecycle.awaitAutoStartedDatabasesReady(timeoutMs);
    }

    /**
     * Side-effect-free check of whether the database referenced by a node profile's
     * {@code databaseProfileLink} ({@code "Engine:<name>"}) is currently running. A
     * {@code null}/blank link and a {@code SQLite:} link both report reachable.
     *
     * @param databaseProfileLink the link value, e.g. {@code "MariaDB:db1"} (may be null)
     * @return {@code true} if the linked server database is running (or there is none)
     */
    public static boolean isDatabaseReachable(String databaseProfileLink) {
        return DatabaseAutoLifecycle.isDatabaseReachable(databaseProfileLink);
    }
}
