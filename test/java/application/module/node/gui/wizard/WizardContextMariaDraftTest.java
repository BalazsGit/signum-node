package application.module.node.gui.wizard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D7 tests for the {@link WizardContext} MariaDB provisioning drafts:
 * database / user drafts, admin credentials and the primary database / user.
 */
@DisplayName("WizardContext MariaDB drafts")
class WizardContextMariaDraftTest {

    @Test
    @DisplayName("defaults: no drafts, no admin credentials, no primary database / user")
    void defaults() {
        WizardContext c = new WizardContext();
        assertTrue(c.getDatabasesDraft().isEmpty());
        assertTrue(c.getUsersDraft().isEmpty());
        assertNull(c.getAdminUsername());
        assertNull(c.getAdminPassword());
        assertNull(c.getPrimaryDatabase());
        assertNull(c.getPrimaryUser());
    }

    @Test
    @DisplayName("database drafts: stored defensively in order")
    void databaseDraftsDefensive() {
        WizardContext c = new WizardContext();
        List<WizardContext.DatabaseDraft> input = new ArrayList<>(List.of(
                new WizardContext.DatabaseDraft("signum", "main"),
                new WizardContext.DatabaseDraft("cache", null)));
        c.setDatabasesDraft(input);
        input.clear(); // mutating the caller's list must not affect the context
        assertEquals(2, c.getDatabasesDraft().size());
        assertEquals("signum", c.getDatabasesDraft().get(0).name());
        assertEquals("main", c.getDatabasesDraft().get(0).description());

        List<WizardContext.DatabaseDraft> view = c.getDatabasesDraft();
        view.clear(); // mutating the returned copy must not affect the context
        assertEquals(2, c.getDatabasesDraft().size(), "the getter must return a copy");

        c.setDatabasesDraft(null);
        assertTrue(c.getDatabasesDraft().isEmpty(), "null clears the drafts");
    }

    @Test
    @DisplayName("user drafts: grants are defensively copied and never null")
    void userDraftsDefensive() {
        WizardContext c = new WizardContext();
        List<WizardContext.GrantDraft> grants = new ArrayList<>(List.of(
                new WizardContext.GrantDraft("signum", "ALL")));
        WizardContext.UserDraft user = new WizardContext.UserDraft("node", "localhost", "", grants);
        grants.clear();
        assertEquals(1, user.grants().size(), "the draft must own its grants list");

        c.setUsersDraft(List.of(user));
        assertEquals(user, c.getUsersDraft().get(0), "draft content must round-trip");
        assertEquals("node", c.getUsersDraft().get(0).name());
        assertEquals(1, c.getUsersDraft().get(0).grants().size());
    }

    @Test
    @DisplayName("admin credentials and primary database / user round-trip")
    void adminAndPrimaryRoundTrip() {
        WizardContext c = new WizardContext();
        c.setAdminUsername("root");
        c.setAdminPassword("secret");
        assertEquals("root", c.getAdminUsername());
        assertEquals("secret", c.getAdminPassword());

        c.setPrimaryDatabase("signum");
        c.setPrimaryUser("node");
        assertEquals("signum", c.getPrimaryDatabase());
        assertEquals("node", c.getPrimaryUser());

        c.setAdminUsername(null);
        c.setAdminPassword(null);
        c.setPrimaryDatabase(null);
        c.setPrimaryUser(null);
        assertNull(c.getAdminUsername());
        assertNull(c.getAdminPassword());
        assertNull(c.getPrimaryDatabase());
        assertNull(c.getPrimaryUser());
    }
}