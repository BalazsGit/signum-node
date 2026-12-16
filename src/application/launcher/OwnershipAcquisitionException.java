package application.launcher;

/**
 * Signals that ownership of a shared managed root could not be established.
 * <p>
 * Thrown by {@link ProcessOwnership#acquire} when another process (or another
 * part of this JVM) already holds the OS-backed lock for the root. The message
 * is deliberately actionable: it names the conflicting canonical root and the
 * remedy (close the other Signum Node instance, or — during a restart — let
 * the previous process finish shutting down).
 * </p>
 *
 * @see ProcessOwnership
 */
public class OwnershipAcquisitionException extends RuntimeException {

    /**
     * @param message the actionable description (names the conflicting root)
     */
    public OwnershipAcquisitionException(String message) {
        super(message);
    }

    /**
     * @param message the actionable description (names the conflicting root)
     * @param cause   the underlying I/O failure, when the root could not be
     *                prepared or opened at all
     */
    public OwnershipAcquisitionException(String message, Throwable cause) {
        super(message, cause);
    }
}