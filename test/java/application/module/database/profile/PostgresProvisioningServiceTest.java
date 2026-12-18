package application.module.database.profile;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Behavior tests for {@link PostgresProvisioningService} against a fake
 * {@link PostgresProvisioningService.ConnectionFactory} and a mocked
 * {@code Statement}: verifies the exact PostgreSQL SQL emitted, the idempotent
 * already-exists paths, the persistence-after-success ordering, partial
 * failure handling and the secret sanitization of error details.
 */
@DisplayName("PostgresProvisioningService")
class PostgresProvisioningServiceTest {

    private static final String ADMIN_PASSWORD = "adminpw";
    private static final String USER_PASSWORD = "secret123";

    private PostgresProfile profile;
    private Connection connection;
    private Statement statement;
    private PostgresProvisioningService service;

    @BeforeEach
    void setUp() throws Exception {
        profile = mock(PostgresProfile.class);
        connection = mock(Connection.class);
        statement = mock(Statement.class);
        when(profile.getProfileName()).thenReturn("wiz");
        when(profile.getPort()).thenReturn("5432");
        when(profile.getAdminUsername()).thenReturn("postgres");
        when(profile.getAdminPassword()).thenReturn(ADMIN_PASSWORD);
        doNothing().when(profile).ensureInstanceRunning(any());
        when(connection.createStatement()).thenReturn(statement);
        when(connection.isValid(5)).thenReturn(true);
        service = new PostgresProvisioningService(profile, (url, user, password) -> connection);
    }

    /** A single-column mock result set returning {@code values} in order. */
    private static ResultSet resultSet(String... values) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        AtomicInteger index = new AtomicInteger();
        when(rs.next()).thenAnswer(inv -> index.get() < values.length);
        when(rs.getString(1)).thenAnswer(inv -> values[index.getAndIncrement()]);
        return rs;
    }

    /** A prepared statement whose query returns {@code values}. */
    private static PreparedStatement prepared(ResultSet result) throws SQLException {
        PreparedStatement ps = mock(PreparedStatement.class);
        when(ps.executeQuery()).thenReturn(result);
        return ps;
    }

    @Test
    void attachedProvisioningNeverStartsAndRejectsAnotherDataDirectory(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        java.nio.file.Path own = java.nio.file.Files.createDirectory(root.resolve("own"));
        java.nio.file.Path other = java.nio.file.Files.createDirectory(root.resolve("other"));
        when(profile.getDataPath()).thenReturn(own);
        ResultSet status = mock(ResultSet.class);
        when(status.next()).thenReturn(true);
        when(status.getString(1)).thenReturn(other.toString());
        when(statement.executeQuery("SHOW data_directory")).thenReturn(status);
        PostgresProvisioningService attached =
                new PostgresProvisioningService(profile, (url, user, password) -> connection, (saved, keys) -> { }, true);

        assertTrue(attached.createDatabase("ledger", null).isFailure());
        verify(profile, never()).ensureInstanceRunning(any());
        verify(connection, never()).prepareStatement(anyString());
        verify(statement, never()).execute(anyString());
        verify(connection).close();
    }

    @Test
    void attachedProvisioningAcceptsMatchingDataDirectory(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        when(profile.getDataPath()).thenReturn(root);
        ResultSet status = mock(ResultSet.class);
        when(status.next()).thenReturn(true);
        when(status.getString(1)).thenReturn(root.toString());
        when(statement.executeQuery("SHOW data_directory")).thenReturn(status);
        PreparedStatement lookup = prepared(resultSet("ledger"));
        when(connection.prepareStatement(anyString())).thenReturn(lookup);
        PostgresProvisioningService attached =
                new PostgresProvisioningService(profile, (url, user, password) -> connection, (saved, keys) -> { }, true);

        assertFalse(attached.createDatabase("ledger", null).isFailure());
        verify(profile, never()).ensureInstanceRunning(any());
        verify(profile).addCreatedDatabase("ledger", "", "");
    }

    @Test
    void attachedProvisioningDoesNotAlterUnmanagedExistingRole(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        when(profile.getDataPath()).thenReturn(root);
        ResultSet status = mock(ResultSet.class);
        when(status.next()).thenReturn(true);
        when(status.getString(1)).thenReturn(root.toString());
        when(statement.executeQuery("SHOW data_directory")).thenReturn(status);
        PreparedStatement lookup = prepared(resultSet("1"));
        when(connection.prepareStatement(anyString())).thenReturn(lookup);
        when(profile.getCreatedUsers()).thenReturn(List.of());
        PostgresProvisioningService attached =
                new PostgresProvisioningService(profile, (url, user, password) -> connection, (saved, keys) -> { }, true);

        assertTrue(attached.createUser("external", "localhost", USER_PASSWORD, null).isFailure());
        verify(statement, never()).execute(contains("ALTER ROLE"));
        verify(profile, never()).ensureInstanceRunning(any());
    }

    @Test
    void provisioningExistingRolePreservesOtherAndFailedGrants() throws Exception {
        PostgresProfile.UserInfo existing = new PostgresProfile.UserInfo("user", "signum", "old", "localhost");
        existing.grants.add(new PostgresProfile.UserGrant("id-first", "CONNECT"));
        existing.grants.add(new PostgresProfile.UserGrant("otherdb", "CONNECT"));
        existing.grants.add(new PostgresProfile.UserGrant("third", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(existing));
        when(profile.getCreatedDatabases()).thenReturn(
                List.of(new PostgresProfile.DatabaseInfo("id-first", "first", "", "")));
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet("signum")));
        doThrow(new SQLException("Access denied")).when(statement).execute(contains("otherdb"));

        var result = service.provisionUser("signum", "localhost", USER_PASSWORD,
                Map.of("first", "CREATE", "otherdb", "CREATE"), null);

        assertTrue(result.isFailure());
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<PostgresProfile.UserGrant>> grants =
                org.mockito.ArgumentCaptor.forClass((Class) List.class);
        verify(profile).addCreatedUser(eq("signum"), eq(USER_PASSWORD), eq("localhost"), grants.capture());
        assertEquals(3, grants.getValue().size());
        assertEquals("id-first", grants.getValue().get(0).databaseId);
        assertEquals("CONNECT, CREATE", grants.getValue().get(0).permissions);
        assertEquals("CONNECT", grants.getValue().get(1).permissions);
        assertEquals("ALL", grants.getValue().get(2).permissions);
        assertEquals("CONNECT", existing.grants.get(0).permissions);
    }

    @Test
    @DisplayName("permissionsToSql: the token → SQL mapping (SSOT)")
    void permissionsMapping() {
        assertEquals("USAGE", PostgresProvisioningService.permissionsToSql(null));
        assertEquals("USAGE", PostgresProvisioningService.permissionsToSql("  "));
        assertEquals("ALL PRIVILEGES", PostgresProvisioningService.permissionsToSql("ALL"));
        assertEquals("ALL PRIVILEGES", PostgresProvisioningService.permissionsToSql("all privileges"));
        assertEquals("CONNECT, CREATE", PostgresProvisioningService.permissionsToSql("connect, create"));
        assertEquals("CONNECT", PostgresProvisioningService.permissionsToSql("connect,"));
    }

    @Test
    @DisplayName("createDatabase: a fresh database is created, then the profile records it")
    void createDatabaseFresh() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet()));

        PostgresProvisioningService.ProvisioningResult result = service.createDatabase(" signum ", null);

        assertEquals(PostgresProvisioningService.Status.CREATED, result.status());
        assertEquals("signum", result.name());
        org.mockito.InOrder order = inOrder(statement, profile);
        order.verify(statement).execute("CREATE DATABASE \"signum\"");
        order.verify(profile).addCreatedDatabase("signum", "", "");
    }

    @Test
    @DisplayName("createDatabase: an existing database is detected, no CREATE is issued")
    void createDatabaseExisting() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet("1")));

        PostgresProvisioningService.ProvisioningResult result = service.createDatabase("signum", null);

        assertEquals(PostgresProvisioningService.Status.EXISTED, result.status());
        verify(statement, never()).execute(anyString());
        verify(profile).addCreatedDatabase("signum", "", "");
    }

    @Test
    @DisplayName("createDatabase: an invalid or reserved name throws before any SQL is issued")
    void createDatabaseInvalidName() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> service.createDatabase("drop table x", null));
        assertThrows(IllegalArgumentException.class,
                () -> service.createDatabase("template1", null));
        verify(connection, never()).createStatement();
    }

    @Test
    @DisplayName("createDatabases: a batch continues past a failure and reports each outcome")
    void createDatabasesPartialFailure() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet()));
        doThrow(new SQLException("Access denied"))
                .when(statement).execute(contains("badname"));

        List<PostgresProvisioningService.ProvisioningResult> results =
                service.createDatabases(List.of("good", "badname"), null);

        assertEquals(2, results.size());
        assertFalse(results.get(0).isFailure(), "the first database must be created");
        assertTrue(results.get(1).isFailure(), "the failed database must be reported");
        verify(profile).addCreatedDatabase("good", "", "");
        verify(profile, never()).addCreatedDatabase("badname", "", "");
    }

    @Test
    @DisplayName("createUser: a fresh role uses CREATE ROLE with the quoted password")
    void createUserFresh() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet()));

        PostgresProvisioningService.ProvisioningResult result =
                service.createUser("signum", "localhost", USER_PASSWORD, null);

        assertEquals(PostgresProvisioningService.Status.CREATED, result.status());
        assertEquals("signum@localhost", result.name());
        verify(statement).execute(
                "CREATE ROLE \"signum\" WITH LOGIN PASSWORD 'secret123'");
    }

    @Test
    @DisplayName("createUser: an existing role uses ALTER ROLE")
    void createUserExisting() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet("1")));

        PostgresProvisioningService.ProvisioningResult result =
                service.createUser("signum", "localhost", USER_PASSWORD, null);

        assertEquals(PostgresProvisioningService.Status.EXISTED, result.status());
        verify(statement).execute(
                "ALTER ROLE \"signum\" WITH LOGIN PASSWORD 'secret123'");
    }

    @Test
    @DisplayName("createUser: a server failure yields a sanitized FAILED result (no password)")
    void createUserFailureIsSanitized() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet()));
        doThrow(new SQLException("Access denied for 'signum' (using password: 'secret123')"))
                .when(statement).execute(contains("CREATE ROLE"));

        PostgresProvisioningService.ProvisioningResult result =
                service.createUser("signum", "localhost", USER_PASSWORD, null);

        assertTrue(result.isFailure());
        assertFalse(result.error().contains(USER_PASSWORD), "the password must never leak: "
                + result.error());
        assertTrue(result.error().contains("*****"), "the secret must be masked: " + result.error());
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("grant: per-database and global grants; unknown privileges are rejected")
    void grantTargets() throws Exception {
        service.grant("signum", "localhost", "signum", "ALL PRIVILEGES", null);
        verify(statement).execute("GRANT ALL PRIVILEGES ON DATABASE \"signum\" TO \"signum\"");

        service.grant("signum", "%", "*", "CONNECT, CREATE", null);
        verify(statement).execute("GRANT CONNECT, CREATE ON DATABASE \"postgres\" TO \"signum\"");

        assertThrows(IllegalArgumentException.class,
                () -> service.grant("signum", "localhost", "signum", "FANCY", null));
        assertThrows(IllegalArgumentException.class,
                () -> service.grant("signum", "localhost", "signum", "SELECT, HACK", null));
        assertThrows(IllegalArgumentException.class,
                () -> service.grant("signum", "localhost", "signum", " ", null));
    }

    @Test
    @DisplayName("grant: a server failure masks the admin password")
    void grantFailureMasksAdminPassword() throws Exception {
        doThrow(new SQLException("Connection failed: " + ADMIN_PASSWORD)).when(statement).execute(anyString());
        PostgresProvisioningService.ProvisioningResult result =
                service.grant("signum", "localhost", "signum", "CONNECT", null);
        assertTrue(result.isFailure());
        assertFalse(result.error().contains(ADMIN_PASSWORD));
    }

    @Test
    @DisplayName("provisionUser: partial grant failure keeps the successful grants and reports FAILED")
    void provisionUserPartialFailure() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet()));
        doThrow(new SQLException("Access denied"))
                .when(statement).execute(contains("otherdb"));

        PostgresProvisioningService.ProvisioningResult result = service.provisionUser(
                "signum", "localhost", USER_PASSWORD,
                Map.of("signum", "ALL", "otherdb", "CONNECT"), null);

        assertTrue(result.isFailure(), "the failed grant must surface as a failure");
        assertFalse(result.error().contains(USER_PASSWORD));
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<PostgresProfile.UserGrant>> grants =
                org.mockito.ArgumentCaptor.forClass((Class) List.class);
        verify(profile).addCreatedUser(eq("signum"), eq(USER_PASSWORD), eq("localhost"),
                grants.capture());
        assertEquals(1, grants.getValue().size());
        assertEquals("signum", grants.getValue().get(0).databaseId);
        assertEquals("ALL", grants.getValue().get(0).permissions);
    }

    @Test
    void provisionUserGrantsPrivilegesOnEachSelectedDatabase() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet()));

        var result = service.provisionUser("signum", "localhost", USER_PASSWORD,
                Map.of("first", "ALL", "second", "CONNECT, CREATE"), null);

        assertFalse(result.isFailure());
        verify(statement).execute("GRANT ALL PRIVILEGES ON DATABASE \"first\" TO \"signum\"");
        verify(statement).execute("GRANT CONNECT, CREATE ON DATABASE \"second\" TO \"signum\"");
        verify(profile).addCreatedUser(eq("signum"), eq(USER_PASSWORD), eq("localhost"), any());
    }

    @Test
    void invalidGrantIsRejectedBeforeRoleOrGrantsAreChanged() throws Exception {
        Map<String, String> grants = new java.util.LinkedHashMap<>();
        grants.put("first", "CONNECT");
        grants.put("second", "INVALID");

        assertThrows(IllegalArgumentException.class,
                () -> service.provisionUser("signum", "localhost", USER_PASSWORD, grants, null));
        assertThrows(IllegalArgumentException.class,
                () -> service.provisionUser("signum", "localhost", USER_PASSWORD,
                        Map.of("invalid database", "CONNECT"), null));
        verify(profile, never()).ensureInstanceRunning(any());
        verify(connection, never()).prepareStatement(anyString());
        verify(statement, never()).execute(anyString());
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), any());
    }

    @Test
    void metadataFailureReportsPossibleServerChangesAndFailedGrants() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet()));
        doThrow(new SQLException("Access denied")).when(statement).execute(contains("second"));
        doThrow(new java.io.IOException("metadata conflict " + USER_PASSWORD))
                .when(profile).addCreatedUser(anyString(), anyString(), anyString(), any());

        var result = service.provisionUser("signum", "localhost", USER_PASSWORD,
                Map.of("first", "CONNECT", "second", "CREATE"), null);

        assertTrue(result.isFailure());
        assertTrue(result.serverMayHaveChanged());
        assertTrue(result.error().contains("profile metadata"));
        assertTrue(result.error().contains("second"));
        assertTrue(result.error().contains("Check the server"));
        assertFalse(result.error().contains(USER_PASSWORD));
        verify(statement).execute("CREATE ROLE \"signum\" WITH LOGIN PASSWORD 'secret123'");
        verify(statement).execute("GRANT CONNECT ON DATABASE \"first\" TO \"signum\"");
    }

    @Test
    @DisplayName("listDatabases: template databases are excluded")
    void listDatabasesExcludesTemplates() throws Exception {
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(
                resultSet("postgres", "signum", "app")));

        Set<String> names = service.listDatabases(null);

        assertEquals(Set.of("postgres", "signum", "app"), names);
    }

    @Test
    @DisplayName("testAdminAccess: a rejected login is FAILED and sanitized; a success persists")
    void testAdminAccess() throws Exception {
        PostgresProvisioningService failing = new PostgresProvisioningService(profile,
                (url, user, password) -> {
                    throw new SQLException("password authentication failed for user 'postgres' "
                            + ADMIN_PASSWORD);
                });
        PostgresProvisioningService.ProvisioningResult failed = failing.testAdminAccess(null);
        assertTrue(failed.isFailure());
        assertFalse(failed.error().contains(ADMIN_PASSWORD));
        assertTrue(failed.error().contains("*****"));

        PostgresProvisioningService.ProvisioningResult ok = service.testAdminAccess(null);
        assertEquals(PostgresProvisioningService.Status.EXISTED, ok.status());
        verify(profile).saveToProfileJson(anyMap());
    }

    @Test
    @DisplayName("requireInstanceRunning: running passes; not-running fails — never starting the server")
    void requireInstanceRunningGatesAttachServerOps() throws Exception {
        when(profile.isInstanceRunning()).thenReturn(true);
        PostgresProvisioningService.ProvisioningResult running = service.requireInstanceRunning(null);
        assertFalse(running.isFailure());
        assertFalse(running.serverMayHaveChanged());

        when(profile.isInstanceRunning()).thenReturn(false);
        PostgresProvisioningService.ProvisioningResult stopped = service.requireInstanceRunning(null);
        assertTrue(stopped.isFailure());
        assertFalse(stopped.serverMayHaveChanged());
        assertTrue(stopped.error().contains("not running"));

        verify(profile, never()).ensureInstanceRunning(any());
    }

    @Test
    @DisplayName("connections: the URL binds the profile port and the admin credentials")
    void connectionBinding() throws Exception {
        List<String> urls = new java.util.ArrayList<>();
        List<String> users = new java.util.ArrayList<>();
        List<String> passwords = new java.util.ArrayList<>();
        PostgresProvisioningService bound = new PostgresProvisioningService(profile,
                (url, user, password) -> {
                    urls.add(url);
                    users.add(user);
                    passwords.add(password);
                    return connection;
                });
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> prepared(resultSet()));
        bound.createDatabase("signum", null);

        assertEquals("jdbc:postgresql://127.0.0.1:5432/postgres", urls.get(0));
        assertEquals("postgres", users.get(0));
        assertEquals(ADMIN_PASSWORD, passwords.get(0));
    }

    @Test
    @DisplayName("constructor dependencies are validated")
    void nullDependenciesRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new PostgresProvisioningService(null, (u, p, w) -> null));
        assertThrows(IllegalArgumentException.class,
                () -> new PostgresProvisioningService(profile, null));
    }
}