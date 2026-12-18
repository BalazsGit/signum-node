package application.module.database.gui;

import application.module.database.profile.PostgresState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.Icon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavior tests for {@link PostgresStateIcon}: the PG state→icon+label SSOT.
 * Every state must resolve to a non-null icon + the documented label, and the
 * PG SSOT must be isolated from the MariaDB one (a separate type mapping).
 */
@DisplayName("PostgresStateIcon")
class PostgresStateIconTest {

    @Test
    @DisplayName("resolve returns a non-null icon and a non-blank label for every PG state")
    void everyStateResolvesToAnIconAndLabel() {
        for (PostgresState state : PostgresState.values()) {
            PostgresStateIcon.Res res = PostgresStateIcon.resolve(state);
            assertNotNull(res, "every state must resolve");
            assertNotNull(res.icon(), "the icon must not be null for " + state);
            assertNotNull(res.label(), "the label must not be null for " + state);
            assertTrue(!res.label().isBlank(), "the label must be non-blank for " + state);
        }
    }

    @Test
    @DisplayName("resolve carries the documented labels (RUNNING/READY/STOPPED/FAILED)")
    void resolveCarriesTheDocumentedLabels() {
        assertEquals("Running", PostgresStateIcon.resolve(PostgresState.RUNNING).label());
        assertEquals("Ready", PostgresStateIcon.resolve(PostgresState.READY).label());
        assertEquals("Stopped", PostgresStateIcon.resolve(PostgresState.STOPPED).label());
        assertEquals("Failed", PostgresStateIcon.resolve(PostgresState.FAILED).label());
        assertEquals("Port in use", PostgresStateIcon.resolve(PostgresState.PORT_IN_USE).label());
    }

    @Test
    @DisplayName("resolve rejects a null state")
    void resolveRejectsNull() {
        assertThrows(NullPointerException.class, () -> PostgresStateIcon.resolve(null));
    }

    @Test
    @DisplayName("the Res record is a plain value (icon + label) and is stable")
    void theResRecordIsAValue() {
        Icon icon = PostgresStateIcon.resolve(PostgresState.RUNNING).icon();
        PostgresStateIcon.Res first = new PostgresStateIcon.Res(icon, "Running");
        PostgresStateIcon.Res second = new PostgresStateIcon.Res(icon, "Running");
        assertEquals(first, second, "Res is an immutable value record");
        assertNotNull(first.hashCode());
    }
}