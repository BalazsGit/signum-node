package application.module.database.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DatabaseProvisioningExceptionTest {

    @Test
    @DisplayName("carries the ordered failures and an informative message")
    void carriesFailures() {
        DatabaseProvisioningException ex =
                new DatabaseProvisioningException(List.of("database 'signum': boom", "user 'bob': denied"));

        assertEquals(List.of("database 'signum': boom", "user 'bob': denied"), ex.getFailures());
        assertTrue(ex.getMessage().contains("did not fully complete"));
        assertTrue(ex.getMessage().contains("database 'signum': boom"));
    }

    @Test
    @DisplayName("null failures yield an empty list, not an NPE")
    void nullFailuresAreSafe() {
        assertTrue(new DatabaseProvisioningException(null).getFailures().isEmpty());
    }

    @Test
    @DisplayName("the failures list is unmodifiable")
    void failuresAreUnmodifiable() {
        DatabaseProvisioningException ex = new DatabaseProvisioningException(List.of("a"));
        assertThrows(UnsupportedOperationException.class, () -> ex.getFailures().add("b"));
    }
}