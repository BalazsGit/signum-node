package application.module.node;

import application.module.database.DatabaseStartup;
import application.module.node.instance.NodeStartupException;
import application.module.node.profile.NodeProfile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;

/**
 * Commit D - {@link Signum#ensureLinkedDatabaseReachable()} (the Step 2.75 per-node
 * "linked DB not running" pre-check).
 * <p>
 * The link lookup is stubbed via a Mockito spy on the package-private
 * {@link Signum#linkedDatabaseProfile(String)} seam, and the database reachability is controlled
 * with a statically-mocked {@link DatabaseStartup}, so the test never touches a real database or
 * the on-disk profile config. A {@link Signum} is constructed the same lightweight way the other
 * NodeModule tests do; {@code start()} is never called, so no node component is initialized.
 * </p>
 */
@DisplayName("Commit D - Signum linked-database reachability pre-check")
class SignumLinkedDatabaseCheckTest {

    @TempDir
    static Path CONF;

    private Signum signumWithLink(String link) {
        Signum signum = spy(new Signum(new NodeProfile("db-check-profile"), CONF));
        doReturn(link).when(signum).linkedDatabaseProfile(anyString());
        return signum;
    }

    @Test
    @DisplayName("a linked server DB that is not running fails with an actionable error")
    void linkedServerDatabaseNotRunning_throws() {
        Signum signum = signumWithLink("MariaDB:db1");
        try (MockedStatic<DatabaseStartup> db = mockStatic(DatabaseStartup.class)) {
            db.when(() -> DatabaseStartup.isDatabaseReachable("MariaDB:db1")).thenReturn(false);

            NodeStartupException ex =
                    assertThrows(NodeStartupException.class, signum::ensureLinkedDatabaseReachable);
            assertTrue(ex.getMessage().contains("MariaDB:db1"),
                    "the error must name the offending link; was: " + ex.getMessage());
        }
    }

    @Test
    @DisplayName("a linked server DB that is running passes the check")
    void linkedServerDatabaseRunning_passes() {
        Signum signum = signumWithLink("MariaDB:db1");
        try (MockedStatic<DatabaseStartup> db = mockStatic(DatabaseStartup.class)) {
            db.when(() -> DatabaseStartup.isDatabaseReachable("MariaDB:db1")).thenReturn(true);

            assertDoesNotThrow(signum::ensureLinkedDatabaseReachable);
        }
    }

    @Test
    @DisplayName("no linked server DB (null link) is a no-op")
    void noLinkedDatabase_noop() {
        Signum signum = signumWithLink(null);
        try (MockedStatic<DatabaseStartup> db = mockStatic(DatabaseStartup.class)) {
            db.when(() -> DatabaseStartup.isDatabaseReachable(null)).thenReturn(true);

            assertDoesNotThrow(signum::ensureLinkedDatabaseReachable);
        }
    }

    @Test
    @DisplayName("a SQLite link (no server process) is a no-op")
    void sqliteLink_noop() {
        Signum signum = signumWithLink("SQLite:local");
        try (MockedStatic<DatabaseStartup> db = mockStatic(DatabaseStartup.class)) {
            db.when(() -> DatabaseStartup.isDatabaseReachable("SQLite:local")).thenReturn(true);

            assertDoesNotThrow(signum::ensureLinkedDatabaseReachable);
        }
    }
}
