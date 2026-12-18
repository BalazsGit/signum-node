package application.module.database.utils;

/**
 * Thrown when a database engine's release configuration (the
 * {@code database/settings.json} section) is invalid, incomplete, or the
 * requested platform is not supported.
 * <p>
 * This is a checked exception on purpose: configuration problems are expected,
 * recoverable conditions (the GUI shows them to the user), not programming
 * errors. Callers that are not positioned to recover should re-throw or map
 * it to a domain exception with the cause preserved.
 * </p>
 *
 * @see DatabaseReleaseConfig
 */
public class DatabaseConfigException extends Exception {

    /**
     * Creates the exception with a detail message.
     *
     * @param message the detail message (may be null)
     */
    public DatabaseConfigException(String message) {
        super(message);
    }

    /**
     * Creates the exception with a detail message and an underlying cause.
     *
     * @param message the detail message (may be null)
     * @param cause   the underlying cause (may be null)
     */
    public DatabaseConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}