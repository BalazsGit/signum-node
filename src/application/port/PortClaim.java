package application.port;

/**
 * An immutable description of a single port claim, for the port-conflict presentation
 * (redesign plan §6.2). A claim is one listener/endpoint that a module profile or an
 * external process holds - e.g. a Node API/P2P/WebSocket port, a MariaDB instance port, or
 * an OS port occupied by an unknown process.
 *
 * <p>This is a presentation <b>input</b> value only. It carries no credentials, is never a
 * source of truth for enforcement, and is produced by the caller (the Node
 * {@code ProfileConflictDetector}/{@code NodeModule} ownership evidence and the MariaDB
 * instance identity checks). A Node's <b>outgoing</b> JDBC connection port is a client
 * endpoint, not a listening one, and therefore must not be supplied as a listening claim.
 *
 * @param module   the owning module (never null)
 * @param profile  the profile name, or {@code null} for an external (non-profile) claim
 * @param listener the listener/field name (e.g. {@code "API.Port"}, {@code "Instance"});
 *                 used for the exact-field exclusion and the tooltip
 * @param port     the TCP/UDP port (1..65535 when valid; the target may be invalid during editing)
 * @param host     the bind address (loopback, wildcard, or a specific address);
 *                 {@code null}/blank means unknown
 * @param protocol TCP or UDP (never null); a TCP claim does not collide with a UDP claim
 * @param enabled  whether the listener is enabled in the profile; a disabled listener does
 *                 not claim its port
 * @param state    the observed state (never null)
 *
 * @see PortConflictEvaluator
 * @see PortClaim.Module
 * @see PortClaim.State
 */
public record PortClaim(
        Module module,
        String profile,
        String listener,
        int port,
        String host,
        Protocol protocol,
        boolean enabled,
        State state) {

    /** The module that owns a port claim. */
    public enum Module {
        /** A Node (module) profile listener (API, P2P, WebSocket). */
        NODE,
        /** A managed MariaDB server instance port. */
        MARIADB,
        /** An external process (an OS-occupied port with no verified Signum owner). */
        EXTERNAL
    }

    /** The transport protocol of the listener (TCP and UDP are distinct resources). */
    public enum Protocol {
        TCP,
        UDP
    }

    /**
     * The observed state of a claim (redesign plan §6.2: configured vs actually occupied).
     */
    public enum State {
        /** Verified currently listening - the owner is a known, running profile. */
        LISTENING,
        /** A stopped profile merely configures this port; it is not currently listening. */
        CONFIGURED,
        /** The OS port is occupied but no Signum profile is verified to own it. */
        UNKNOWN_EXTERNAL
    }

    /**
     * Compact constructor: enforces the invariants that make a claim usable.
     *
     * @throws IllegalArgumentException if {@code module}, {@code protocol} or {@code state} is null
     */
    public PortClaim {
        if (module == null) {
            throw new IllegalArgumentException("PortClaim.module must not be null");
        }
        if (protocol == null) {
            throw new IllegalArgumentException("PortClaim.protocol must not be null");
        }
        if (state == null) {
            throw new IllegalArgumentException("PortClaim.state must not be null");
        }
    }
}