package application.module.database;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.PostgresProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Commit A - {@link DatabaseAutoLifecycle} readiness signal, {@code isDatabaseReachable},
 * and the {@link DatabaseStartup} facade delegation.
 * <p>
 * The readiness tests run the auto-start routine through the {@code setAutoStartRoutineForTest}
 * seam with a no-op / counting routine, so NO real database worker is ever spawned. The
 * {@code isDatabaseReachable} tests are synchronous (called on the test thread) and mock the
 * profile factories statically, so they are side-effect-free as well.
 * </p>
 */
@DisplayName("Commit A - DatabaseAutoLifecycle readiness + isDatabaseReachable")
class DatabaseAutoLifecycleTest {

    @BeforeEach
    void setUp() {
        DatabaseAutoLifecycle.resetForTest();
    }

    @AfterEach
    void tearDown() {
        DatabaseAutoLifecycle.resetForTest();
    }

    // ── readiness signal ────────────────────────────────────────────────

    @Test
    @DisplayName("await returns true once the routine has run")
    void awaitReturnsTrueAfterRoutineRuns() {
        DatabaseAutoLifecycle.setAutoStartRoutineForTest(() -> { });
        DatabaseAutoLifecycle.startAutoStartedDatabases();
        assertTrue(DatabaseAutoLifecycle.awaitAutoStartedDatabasesReady(5_000),
                "the routine completed, so the readiness signal must be set");
    }

    @Test
    @DisplayName("idempotent: two start() calls run the routine exactly once")
    void startIsIdempotent() {
        AtomicInteger runs = new AtomicInteger();
        DatabaseAutoLifecycle.setAutoStartRoutineForTest(runs::incrementAndGet);
        DatabaseAutoLifecycle.startAutoStartedDatabases();
        DatabaseAutoLifecycle.startAutoStartedDatabases();
        assertTrue(DatabaseAutoLifecycle.awaitAutoStartedDatabasesReady(5_000),
                "wait for the single worker to finish");
        assertEquals(1, runs.get(), "the routine must run exactly once for two start() calls");
    }

    @Test
    @DisplayName("await returns false when the routine has not completed (timeout)")
    void awaitTimesOutWhenNotCompleted() {
        // No completed routine -> the signal is never set -> the wait times out to false.
        assertFalse(DatabaseAutoLifecycle.awaitAutoStartedDatabasesReady(50),
                "with no completed routine the bounded wait must return false");
    }

    // ── isDatabaseReachable ─────────────────────────────────────────────

    @Test
    @DisplayName("null / blank link is reachable (no linked server)")
    void nullAndBlankLinkAreReachable() {
        assertTrue(DatabaseAutoLifecycle.isDatabaseReachable(null));
        assertTrue(DatabaseAutoLifecycle.isDatabaseReachable(""));
        assertTrue(DatabaseAutoLifecycle.isDatabaseReachable("   "));
    }

    @Test
    @DisplayName("a SQLite link is reachable (no server process)")
    void sqliteLinkIsReachable() {
        assertTrue(DatabaseAutoLifecycle.isDatabaseReachable("SQLite:local"));
    }

    @Test
    @DisplayName("a MariaDB link reports the instance running state")
    void mariadbLinkReflectsRunningState() {
        try (MockedStatic<MariadbProfile> mariadb = mockStatic(MariadbProfile.class)) {
            MariadbProfile up = mock(MariadbProfile.class);
            when(up.isInstanceRunning()).thenReturn(true);
            mariadb.when(() -> MariadbProfile.forInstallation("up")).thenReturn(up);

            MariadbProfile down = mock(MariadbProfile.class);
            when(down.isInstanceRunning()).thenReturn(false);
            mariadb.when(() -> MariadbProfile.forInstallation("down")).thenReturn(down);

            assertTrue(DatabaseAutoLifecycle.isDatabaseReachable("MariaDB:up"));
            assertFalse(DatabaseAutoLifecycle.isDatabaseReachable("MariaDB:down"));
        }
    }

    @Test
    @DisplayName("a PostgreSQL link reports the instance running state")
    void postgresLinkReflectsRunningState() {
        try (MockedStatic<PostgresProfile> postgres = mockStatic(PostgresProfile.class)) {
            PostgresProfile up = mock(PostgresProfile.class);
            when(up.isInstanceRunning()).thenReturn(true);
            postgres.when(() -> PostgresProfile.loadExisting("up")).thenReturn(up);

            assertTrue(DatabaseAutoLifecycle.isDatabaseReachable("PostgreSQL:up"));
        }
    }

    @Test
    @DisplayName("an unresolvable profile (load throws) is unreachable")
    void unresolvableProfileIsUnreachable() {
        try (MockedStatic<MariadbProfile> mariadb = mockStatic(MariadbProfile.class)) {
            mariadb.when(() -> MariadbProfile.forInstallation("missing"))
                    .thenThrow(new RuntimeException("no such profile"));
            assertFalse(DatabaseAutoLifecycle.isDatabaseReachable("MariaDB:missing"));
        }
    }

    @Test
    @DisplayName("an unknown engine or a malformed link is unreachable")
    void unknownEngineAndMalformedLinkAreUnreachable() {
        assertFalse(DatabaseAutoLifecycle.isDatabaseReachable("Redis:cache"));
        assertFalse(DatabaseAutoLifecycle.isDatabaseReachable("nocolon"));
        assertFalse(DatabaseAutoLifecycle.isDatabaseReachable("MariaDB:"));
    }

    // ── DatabaseStartup facade delegation ───────────────────────────────

    @Test
    @DisplayName("the DatabaseStartup facade delegates isDatabaseReachable to the lifecycle")
    void facadeDelegatesIsDatabaseReachable() {
        assertTrue(DatabaseStartup.isDatabaseReachable(null), "facade: null link -> reachable");
        assertTrue(DatabaseStartup.isDatabaseReachable("SQLite:x"), "facade: SQLite -> reachable");

        try (MockedStatic<MariadbProfile> mariadb = mockStatic(MariadbProfile.class)) {
            MariadbProfile down = mock(MariadbProfile.class);
            when(down.isInstanceRunning()).thenReturn(false);
            mariadb.when(() -> MariadbProfile.forInstallation("down")).thenReturn(down);
            assertFalse(DatabaseStartup.isDatabaseReachable("MariaDB:down"),
                    "facade: MariaDB down -> unreachable");
        }
    }

    @Test
    @DisplayName("the DatabaseStartup facade delegates the bounded readiness wait")
    void facadeDelegatesAwait() {
        DatabaseAutoLifecycle.setAutoStartRoutineForTest(() -> { });
        DatabaseStartup.startAutoStartedDatabases();
        assertTrue(DatabaseStartup.awaitAutoStartedDatabasesReady(5_000),
                "facade: await must observe the completed routine");
    }

    @Test
    @DisplayName("setAutoStartRoutineForTest(null) is rejected")
    void testRoutineNullRejected() {
        assertThrows(NullPointerException.class,
                () -> DatabaseAutoLifecycle.setAutoStartRoutineForTest(null));
    }
}
