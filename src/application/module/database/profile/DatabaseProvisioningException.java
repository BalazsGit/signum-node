package application.module.database.profile;

import java.util.Collections;
import java.util.List;

/**
 * Signals that a database provisioning run did not fully complete.
 * <p>
 * Successful items are preserved (the service persists them as they succeed);
 * this exception carries the ordered list of the items that failed so the
 * caller can surface a precise message. It is a checked exception on purpose —
 * a partial provisioning failure is an expected, recoverable condition (the
 * user can re-run the setup), not a programming error.
 * </p>
 *
 * @see PostgresProvisioningService
 */
public class DatabaseProvisioningException extends Exception {

    private final List<String> failures;

    /**
     * Creates the exception from the ordered list of failed items.
     *
     * @param failures descriptions of the failed items (may be null or empty)
     */
    public DatabaseProvisioningException(List<String> failures) {
        List<String> items = failures == null ? Collections.emptyList() : List.copyOf(failures);
        super("Provisioning did not fully complete — " + String.join("; ", items));
        this.failures = items;
    }

    /**
     * @return the ordered, unmodifiable list of failed-item descriptions (never null)
     */
    public List<String> getFailures() {
        return failures;
    }
}