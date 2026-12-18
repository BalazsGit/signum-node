package application.module.database.profile;

/**
 * The lifecycle state of a PostgreSQL instance — the PostgreSQL counterpart of
 * {@code MariaDBServerTasks.State}.
 * <p>
 * This is the single SSOT of the PG instance state machine: the lifecycle
 * bridge (Start/Stop/Restart), the toolbar enable matrix, the info-bar state
 * chip and the container tab icon all resolve through this enum, so the
 * appearance for a given state is identical across every PG surface (plan §5,
 * the node {@code NodeState} parity). The enum is deliberately <b>engine-
 * specific</b> (a separate type from the MariaDB state) so the two engines'
 * state machines, and any per-engine handling keyed on state, stay fully
 * isolated — no shared mutable state can leak between the MariaDB and
 * PostgreSQL GUIs.
 * </p>
 * <ul>
 *   <li>{@link #STOPPED} — not installed / not started (nothing to stop).</li>
 *   <li>{@link #READY} — installed, ready to start.</li>
 *   <li>{@link #STARTING} / {@link #STOPPING} / {@link #RESTARTING} — a
 *       lifecycle task is in flight (busy).</li>
 *   <li>{@link #RUNNING} — the server is up.</li>
 *   <li>{@link #FAILED} — the last lifecycle attempt failed.</li>
 *   <li>{@link #PORT_IN_USE} — another data directory owns this port.</li>
 *   <li>{@link #UNVERIFIED} — the server identity could not be verified.</li>
 * </ul>
 */
public enum PostgresState {
    /** Not installed / not started (nothing to stop yet). */
    STOPPED,
    /** Installed, ready to start. */
    READY,
    /** Starting (busy). */
    STARTING,
    /** The server is running. */
    RUNNING,
    /** Stopping (busy). */
    STOPPING,
    /** Restarting (busy). */
    RESTARTING,
    /** The last lifecycle attempt failed. */
    FAILED,
    /** Another data directory owns this port. */
    PORT_IN_USE,
    /** The server identity could not be verified. */
    UNVERIFIED
}