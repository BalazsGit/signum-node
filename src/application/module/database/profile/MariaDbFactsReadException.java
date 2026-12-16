package application.module.database.profile;

/**
 * Thrown when a MariaDB profile metadata file cannot be interpreted as the
 * expected JSON metadata object (parse error or a wrong field type).
 * <p>
 * Missing files are reported through {@code java.nio.file.NoSuchFileException},
 * not this exception: absence and malformation must stay distinguishable, and
 * a read error must never be presented as an empty (success-shaped) profile.
 * </p>
 *
 * @see MariaDbInstanceFacts#read(java.nio.file.Path)
 */
public class MariaDbFactsReadException extends RuntimeException {

    /** @param message the malformed field and its expected type (never a secret) */
    public MariaDbFactsReadException(String message) {
        super(message);
    }

    /**
     * @param message the malformed field and its expected type (never a secret)
     * @param cause   the underlying parse failure
     */
    public MariaDbFactsReadException(String message, Throwable cause) {
        super(message, cause);
    }
}