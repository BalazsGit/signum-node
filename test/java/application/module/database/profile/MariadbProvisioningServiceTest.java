package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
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
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;

/**
 * Behavior tests for {@link MariadbProvisioningService} against a fake
 * {@link MariadbProvisioningService.ConnectionFactory} and a mocked
 * {@code Statement}: verifies the exact SQL emitted, the idempotent
 * already-exists paths, the persistence-after-success ordering, partial
 * failure handling and the secret sanitization of error details.
 */
@DisplayName("MariadbProvisioningService")
class MariadbProvisioningServiceTest {

    private static final String ADMIN_PASSWORD = "adminpw";
    private static final String USER_PASSWORD = "secret123";

    private MariadbProfile profile;
    private Connection connection;
    private Statement statement;
    private MariadbProvisioningService service;

    @BeforeEach
    void setUp() throws Exception {
        profile = mock(MariadbProfile.class);
        connection = mock(Connection.class);
        statement = mock(Statement.class);
        when(profile.getProfileName()).thenReturn("wiz");
        when(profile.getPort()).thenReturn("3306");
        when(profile.getAdminUsername()).thenReturn("root");
        when(profile.getAdminPassword()).thenReturn(ADMIN_PASSWORD);
        doNothing().when(profile).ensureInstanceRunning(any());
        when(connection.createStatement()).thenReturn(statement);
        when(connection.isValid(5)).thenReturn(true);
        service = new MariadbProvisioningService(profile, (url, user, password) -> connection);
    }

    /** A single-column mock result set returning {@code values} in order. */
    private static ResultSet resultSet(String... values) throws java.sql.SQLException {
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

    private void allowSafeAdminChange() throws Exception {
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.RUNNING);
        when(statement.executeQuery("SELECT @@SESSION.sql_mode"))
                .thenAnswer(inv -> resultSet("NO_AUTO_CREATE_USER"));
        when(connection.prepareStatement("SET SESSION sql_mode = ?")).thenReturn(mock(PreparedStatement.class));
    }

    @Test
    void changesAdminOnlyAfterSafeSessionAndPersistsAfterServerSuccess() throws Exception {
        allowSafeAdminChange();
        String password = "new'\\password";
        var result = service.changeAdminCredentials("new_admin", password);
        assertFalse(result.isFailure());
        var order = inOrder(statement, profile);
        order.verify(statement).execute("RENAME USER 'root'@'localhost' TO 'new_admin'@'localhost'");
        order.verify(statement).execute("ALTER USER 'new_admin'@'localhost' IDENTIFIED BY 'new\\'\\\\password'");
        order.verify(profile).saveToProfileJson(Map.of("adminUsername", "new_admin", "adminPassword", password));
        order.verify(profile).setAdminUsername("new_admin");
        order.verify(profile).setAdminPassword(password);
        verify(profile, never()).ensureInstanceRunning(any());
    }

    @Test
    void adminChangeRefusesStoppedServerAndStaleMetadataWithoutSql() throws Exception {
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.STOPPED);
        assertFalse(service.changeAdminCredentials("root", "new").serverMayHaveChanged());
        doThrow(new java.io.IOException("metadata changed")).when(profile)
                .verifyMetadataBaseline(Set.of("adminUsername", "adminPassword"));
        assertFalse(service.changeAdminCredentials("root", "new").serverMayHaveChanged());
        verify(connection, never()).createStatement();
        verify(profile, never()).ensureInstanceRunning(any());
    }

    @Test
    void invalidAdminConnectionDoesNotSaveCredentials() throws Exception {
        when(connection.isValid(5)).thenReturn(false);
        assertTrue(service.testAdminAccess(null).isFailure());
        verify(profile, never()).saveToProfileJson(anyMap());
    }

    @Test
    void adminChangeReportsUncertainServerAndMetadataFailuresWithoutLeakingSecrets() throws Exception {
        allowSafeAdminChange();
        String password = "new'\\password";
        doThrow(new SQLException("failed SQL " + password)).when(statement)
                .execute(contains("ALTER USER"));
        var failed = service.changeAdminCredentials("new_admin", password);
        assertTrue(failed.isFailure());
        assertTrue(failed.serverMayHaveChanged());
        assertFalse(failed.error().contains(password));
        verify(profile, never()).saveToProfileJson(anyMap());

        org.mockito.Mockito.reset(statement);
        when(statement.executeQuery("SELECT @@SESSION.sql_mode"))
                .thenAnswer(inv -> resultSet("NO_AUTO_CREATE_USER"));
        doThrow(new java.io.IOException("cannot save " + password)).when(profile).saveToProfileJson(anyMap());
        var unsaved = service.changeAdminCredentials("new_admin", password);
        assertTrue(unsaved.isFailure());
        assertTrue(unsaved.serverMayHaveChanged());
        assertTrue(unsaved.error().contains("server credentials changed"));
        assertFalse(unsaved.error().contains(password));
        verify(profile, never()).setAdminPassword(anyString());
    }

    @Test
    void committedProvisioningUpdatesTheHostingProfileWithoutAdoptingUnrelatedChanges(@TempDir Path root)
            throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile host = new MariadbProfile("committed-test");
            MariadbProfile editor = spy(new MariadbProfile("committed-test"));
            MariadbProfile external = new MariadbProfile("committed-test");
            external.saveToProfileJson(Map.of("installedVersion", "11.4"));
            doNothing().when(editor).ensureInstanceRunning(any());
            when(statement.executeQuery("SHOW DATABASES")).thenAnswer(inv -> resultSet());
            MariadbProvisioningService synced = new MariadbProvisioningService(
                    editor, (url, user, password) -> connection, host::acceptCommittedProvisioningMetadata);
            assertFalse(synced.createDatabase("test_db", null).isFailure());
            assertEquals("test_db", host.getCreatedDatabases().get(0).name);
            host.verifyMetadataBaseline(Set.of("createdDatabases"));
            assertThrows(java.io.IOException.class, () -> host.verifyMetadataBaseline(Set.of("installedVersion")));
        }
    }

    @Test
    void definerInspectionReportsPartialFailureAndKeepsOtherResults() throws Exception {
        ResultSet rows = mock(ResultSet.class);
        when(rows.next()).thenReturn(true, false);
        when(rows.getString(1)).thenReturn("node_db");
        when(rows.getString(2)).thenReturn("view_name");
        when(connection.prepareStatement(anyString())).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (sql.contains("information_schema.TRIGGERS")) throw new SQLException("access denied " + ADMIN_PASSWORD);
            return prepared(sql.contains("information_schema.VIEWS") ? rows : resultSet());
        });
        MariadbProvisioningService.DefinerInspection result = service.inspectDefiners("node", "localhost", null);
        assertEquals(List.of("VIEWS: node_db.view_name"), result.objects());
        assertEquals(List.of("Could not inspect TRIGGERS."), result.failures());
        assertFalse(result.toString().contains(ADMIN_PASSWORD));
    }

    @Test
    @DisplayName("permissionsToSql: the token → SQL mapping (SSOT)")
    void permissionsMapping() {
        assertEquals("USAGE", MariadbProvisioningService.permissionsToSql(null));
        assertEquals("USAGE", MariadbProvisioningService.permissionsToSql("  "));
        assertEquals("ALL PRIVILEGES", MariadbProvisioningService.permissionsToSql("ALL"));
        assertEquals("ALL PRIVILEGES",
                MariadbProvisioningService.permissionsToSql("all privileges"));
        assertEquals("SELECT, INSERT",
                MariadbProvisioningService.permissionsToSql("select, insert"));
        assertEquals("SELECT", MariadbProvisioningService.permissionsToSql("select,"));
    }

    @Test
    void wizardRejectsInvalidDatabaseGrantBeforeChangingAccount() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> service.provisionUser(
                "node", "localhost", USER_PASSWORD, false, Map.of("node;data", "SELECT"), null));
        verify(profile, never()).ensureInstanceRunning(any());
        verify(statement, never()).execute(anyString());
    }

    @Test
    void grantFailureMasksAdminPassword() throws Exception {
        doThrow(new SQLException("Connection failed: " + ADMIN_PASSWORD)).when(statement).execute(anyString());
        MariadbProvisioningService.ProvisioningResult result =
                service.grant("node", "localhost", "signum", "SELECT", null);
        assertTrue(result.isFailure());
        assertFalse(result.error().contains(ADMIN_PASSWORD));
    }

    @Test
    @DisplayName("createDatabase: a fresh database is created, then the profile records it")
    void createDatabaseFresh() throws Exception {
        ResultSet onlySystem = resultSet("mysql");
        when(statement.executeQuery("SHOW DATABASES")).thenReturn(onlySystem);

        MariadbProvisioningService.ProvisioningResult result = service.createDatabase(" signum ", null);

        assertEquals(MariadbProvisioningService.Status.CREATED, result.status());
        assertEquals("signum", result.name());
        org.mockito.InOrder order = inOrder(statement, profile);
        order.verify(statement).execute("CREATE DATABASE IF NOT EXISTS `signum`");
        order.verify(profile).addCreatedDatabase("signum", "", "");
        order.verify(profile).saveToProfileJson(anyMap());
    }

    @Test
    @DisplayName("renameDatabase: creates the new schema, moves the tables atomically, drops the old one")
    void renameDatabaseMovesTables() throws Exception {
        when(statement.executeQuery("SHOW DATABASES")).thenAnswer(inv -> resultSet("mysql", "olddb"));
        ResultSet noObjects = mock(ResultSet.class);
        when(noObjects.next()).thenReturn(true);
        when(noObjects.getLong(1)).thenReturn(0L);
        PreparedStatement objectsQuery = prepared(noObjects);
        PreparedStatement tablesQuery = prepared(resultSet("t1", "t2"));
        when(connection.prepareStatement(org.mockito.ArgumentMatchers.contains("information_schema.VIEWS")))
                .thenReturn(objectsQuery);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers.contains("information_schema.TABLES")))
                .thenReturn(tablesQuery);

        MariadbProvisioningService.ProvisioningResult result = service.renameDatabase("olddb", "newdb", null);

        assertEquals(MariadbProvisioningService.Status.CREATED, result.status());
        org.mockito.InOrder order = inOrder(statement);
        order.verify(statement).execute("CREATE DATABASE `newdb`");
        order.verify(statement).execute("RENAME TABLE `olddb`.`t1` TO `newdb`.`t1`, "
                + "`olddb`.`t2` TO `newdb`.`t2`");
        order.verify(statement).execute("DROP DATABASE `olddb`");
    }

    @Test
    @DisplayName("renameDatabase: an existing target name fails without touching the server")
    void renameDatabaseTargetExists() throws Exception {
        when(statement.executeQuery("SHOW DATABASES")).thenAnswer(inv -> resultSet("mysql", "olddb", "newdb"));

        MariadbProvisioningService.ProvisioningResult result = service.renameDatabase("olddb", "newdb", null);

        assertEquals(MariadbProvisioningService.Status.FAILED, result.status());
        verify(statement, never()).execute(anyString());
    }

    @Test
    @DisplayName("createDatabase: an existing database is detected, no CREATE is issued")
    void createDatabaseExisting() throws Exception {
        ResultSet withExisting = resultSet("mysql", "information_schema", "Signum");
        when(statement.executeQuery("SHOW DATABASES")).thenReturn(withExisting);

        MariadbProvisioningService.ProvisioningResult result = service.createDatabase("signum", null);

        assertEquals(MariadbProvisioningService.Status.EXISTED, result.status());
        verify(statement, never()).execute(anyString());
        verify(profile).addCreatedDatabase("signum", "", "");
        verify(profile).saveToProfileJson(anyMap());
    }

    @Test
    @DisplayName("createDatabase: an invalid name throws before any SQL is issued")
    void createDatabaseInvalidName() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> service.createDatabase("drop table x", null));
        assertThrows(IllegalArgumentException.class,
                () -> service.createDatabase("information_schema", null));
        verify(connection, never()).createStatement();
    }

    @Test
    @DisplayName("createDatabases: a batch continues past a failure and reports each outcome")
    void createDatabasesPartialFailure() throws Exception {
        ResultSet onlySystem = resultSet("mysql");
        when(statement.executeQuery("SHOW DATABASES")).thenReturn(onlySystem);
        doThrow(new SQLException("Access denied"))
                .when(statement).execute(contains("badname"));

        List<MariadbProvisioningService.ProvisioningResult> results =
                service.createDatabases(List.of("good", "badname"), null);

        assertEquals(2, results.size());
        assertFalse(results.get(0).isFailure(), "the first database must be created");
        assertTrue(results.get(1).isFailure(), "the failed database must be reported");
        // Only the successful database may be recorded in the profile model.
        verify(profile).addCreatedDatabase("good", "", "");
        verify(profile, never()).addCreatedDatabase("badname", "", "");
    }

    @Test
    @DisplayName("createUser: idempotent CREATE + ALTER with the quoted password")
    void createUserSql() throws Exception {
        PreparedStatement exists = prepared(resultSet("1"));
        when(connection.prepareStatement(anyString())).thenReturn(exists);
        // the user-exists probe returns a row → EXISTED

        MariadbProvisioningService.ProvisioningResult result =
                service.createUser("signum", "localhost", USER_PASSWORD, null);

        assertEquals(MariadbProvisioningService.Status.EXISTED, result.status());
        assertEquals("signum@localhost", result.name());
        org.mockito.InOrder order = inOrder(statement);
        order.verify(statement).execute(
                "CREATE USER IF NOT EXISTS 'signum'@'localhost' IDENTIFIED BY 'secret123'");
        order.verify(statement).execute(
                "ALTER USER 'signum'@'localhost' IDENTIFIED BY 'secret123'");
    }

    @Test
    @DisplayName("createUser: a server failure yields a sanitized FAILED result (no password)")
    void createUserFailureIsSanitized() throws Exception {
        PreparedStatement missing = prepared(resultSet());
        when(connection.prepareStatement(anyString())).thenReturn(missing);
        // the user-exists probe returns no rows → CREATE is attempted and fails
        doThrow(new SQLException(
                "Access denied for 'signum'@'localhost' (using password: 'secret123')"))
                .when(statement).execute(contains("CREATE USER"));

        MariadbProvisioningService.ProvisioningResult result =
                service.createUser("signum", "localhost", USER_PASSWORD, null);

        assertTrue(result.isFailure());
        assertFalse(result.error().contains(USER_PASSWORD), "the password must never leak: "
                + result.error());
        assertTrue(result.error().contains("*****"), "the secret must be masked: "
                + result.error());
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    @DisplayName("grant: per-database and global grants; unknown privileges are rejected")
    void grantTargets() throws Exception {
        service.grant("signum", "localhost", "signum", "ALL PRIVILEGES", null);
        verify(statement).execute("GRANT ALL PRIVILEGES ON `signum`.* TO 'signum'@'localhost'");

        service.grant("signum", "%", "*", "SELECT, INSERT", null);
        verify(statement).execute("GRANT SELECT, INSERT ON *.* TO 'signum'@'%'");

        assertThrows(IllegalArgumentException.class,
                () -> service.grant("signum", "localhost", "signum", "FANCY", null));
        assertThrows(IllegalArgumentException.class,
                () -> service.grant("signum", "localhost", "signum", "SELECT, HACK", null));
        assertThrows(IllegalArgumentException.class,
                () -> service.grant("signum", "localhost", "signum", " ", null));
    }

    @Test
    @DisplayName("provisionUser: partial grant failure keeps the successful grants and reports FAILED")
    void provisionUserPartialFailure() throws Exception {
        PreparedStatement missing = prepared(resultSet());
        when(connection.prepareStatement(anyString())).thenReturn(missing);
        doThrow(new SQLException("Access denied"))
                .when(statement).execute(contains("otherdb"));

        MariadbProvisioningService.ProvisioningResult result = service.provisionUser(
                "signum", "localhost", USER_PASSWORD,
                Map.of("signum", "ALL", "otherdb", "SELECT"), null);

        assertTrue(result.isFailure(), "the failed grant must surface as a failure");
        assertFalse(result.error().contains(USER_PASSWORD));
        // Only the successful grant may be recorded in the profile model.
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<MariadbProfile.UserGrant>> grants =
                org.mockito.ArgumentCaptor.forClass((Class) List.class);
        verify(profile).addCreatedUser(eq("signum"), eq(USER_PASSWORD), eq("localhost"),
                grants.capture());
        assertEquals(1, grants.getValue().size());
        assertEquals("signum", grants.getValue().get(0).databaseId);
        assertEquals("ALL", grants.getValue().get(0).permissions);
    }

    @Test
    void createdDatabaseAndVerifiedCredentialsSurviveReload(@TempDir Path databaseDir) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(databaseDir);
            MariadbProfile savedProfile = spy(new MariadbProfile("persisted"));
            doNothing().when(savedProfile).ensureInstanceRunning(any());
            savedProfile.setAdminUsername("administrator");
            savedProfile.setAdminPassword("new-password");
            ResultSet databases = resultSet("mysql");
            when(statement.executeQuery("SHOW DATABASES")).thenReturn(databases);
            MariadbProvisioningService savedService =
                    new MariadbProvisioningService(savedProfile, (url, user, password) -> connection);

            assertEquals(MariadbProvisioningService.Status.CREATED,
                    savedService.createDatabase("signum", null).status());
            assertEquals(MariadbProvisioningService.Status.EXISTED, savedService.testAdminAccess(null).status());

            MariadbProfile reloaded = new MariadbProfile("persisted");
            assertEquals("signum", reloaded.getCreatedDatabases().get(0).name);
            assertEquals("administrator", reloaded.getAdminUsername());
            assertEquals("new-password", reloaded.getAdminPassword());
        }
    }

    @Test
    void provisioningWithoutPasswordChangePreservesExistingAccountAndMetadata() throws Exception {
        prepareSafeAccount(true);
        when(profile.getCreatedUsers()).thenReturn(List.of(
                new MariadbProfile.UserInfo("id", "signum", "previous", "localhost")));

        MariadbProvisioningService.ProvisioningResult result =
                service.provisionUser("signum", "localhost", "", false, Map.of(), null);

        assertEquals(MariadbProvisioningService.Status.EXISTED, result.status());
        verify(statement, never()).execute(anyString());
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void provisioningWithoutPasswordChangeStopsIfAccountCheckFails() throws Exception {
        prepareSafeAccount(true);
        when(connection.prepareStatement(org.mockito.ArgumentMatchers.startsWith("SELECT Host FROM mysql.user"))).thenThrow(
                new SQLException("account lookup denied: " + ADMIN_PASSWORD + " " + USER_PASSWORD));

        MariadbProvisioningService.ProvisioningResult result =
                service.provisionUser("signum", "localhost", USER_PASSWORD, false, Map.of("signum", "ALL"), null);

        assertTrue(result.isFailure());
        assertFalse(result.error().contains(ADMIN_PASSWORD));
        assertFalse(result.error().contains(USER_PASSWORD));
        verify(statement, never()).execute(anyString());
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void provisioningStopsIfSafeSqlModeWasNotApplied() throws Exception {
        prepareSafeAccount(false);
        when(statement.executeQuery("SELECT @@SESSION.sql_mode")).thenAnswer(inv -> resultSet("STRICT_TRANS_TABLES"));
        MariadbProvisioningService.ProvisioningResult result =
                service.provisionUser("signum", "localhost", USER_PASSWORD, false, Map.of("signum", "ALL"), null);
        assertTrue(result.isFailure());
        assertFalse(result.serverMayHaveChanged());
        assertTrue(result.error().contains("safe session SQL mode"));
        verify(statement, never()).execute(anyString());
    }

    @Test
    void provisioningDoesNotGrantPrivilegesToAnUnrecognizedExistingAccount() throws Exception {
        prepareSafeAccount(true);

        MariadbProvisioningService.ProvisioningResult result =
                service.provisionUser("signum", "localhost", USER_PASSWORD, false, Map.of("signum", "ALL"), null);

        assertTrue(result.isFailure());
        assertTrue(result.error().contains("not recorded"));
        verify(statement, never()).execute(anyString());
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void provisioningRejectsServerPrivilegeDriftWithoutChangingAccount() throws Exception {
        prepareSafeAccount(true);
        MariadbProfile.UserInfo user = new MariadbProfile.UserInfo("user-id", "signum", "previous", "localhost");
        user.grants.add(new MariadbProfile.UserGrant("db-id", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(user));
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("db-id", "signum", "", "")));

        MariadbProvisioningService.ProvisioningResult result =
                service.provisionUser("signum", "localhost", "", false, Map.of("signum", "SELECT"), null);

        assertTrue(result.isFailure());
        assertTrue(result.error().contains("differ"));
        verify(statement, never()).execute(anyString());
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void provisioningDoesNotRecreateProfileAccountMissingOnServer() throws Exception {
        prepareSafeAccount(false);
        MariadbProfile.UserInfo user = new MariadbProfile.UserInfo("user-id", "signum", "previous", "localhost");
        user.grants.add(new MariadbProfile.UserGrant("db-id", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(user));
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("db-id", "signum", "", "")));

        MariadbProvisioningService.ProvisioningResult result =
                service.provisionUser("signum", "localhost", "", false, Map.of("signum", "ALL"), null);
        assertTrue(result.isFailure());
        assertTrue(result.error().contains("no longer exists"));
        verify(statement, never()).execute(anyString());
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), anyList());
    }

    @Test
    void deletingUnrecordedOrAdministratorAccountNeverExecutesSql() throws Exception {
        MariadbProvisioningService.ProvisioningResult missing = service.deleteUser("node", "localhost", false, null);
        assertTrue(missing.isFailure());
        MariadbProfile.UserInfo admin = new MariadbProfile.UserInfo("id", "root", "", "localhost");
        when(profile.getCreatedUsers()).thenReturn(List.of(admin));
        MariadbProvisioningService.ProvisioningResult protectedAdmin =
                service.deleteUser("root", "localhost", false, null);
        assertTrue(protectedAdmin.isFailure());
        verify(statement, never()).execute(anyString());
        verify(profile, never()).removeUser(anyString());
    }

    @Test
    void deletingDuplicateProfileAccountIsRefused() throws Exception {
        when(profile.getCreatedUsers()).thenReturn(List.of(
                new MariadbProfile.UserInfo("first", "signum", "", "localhost"),
                new MariadbProfile.UserInfo("second", "signum", "", "localhost")));
        MariadbProvisioningService.ProvisioningResult result =
                service.deleteUser("signum", "localhost", false, null);
        assertTrue(result.isFailure());
        assertFalse(result.serverMayHaveChanged());
        verify(statement, never()).execute(anyString());
        verify(profile, never()).removeUser(anyString());
    }

    @Test
    void deletingActiveAdministratorIsBlockedEvenWhenConfiguredNameDiffers() throws Exception {
        prepareSafeAccount(true);
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", "", "localhost");
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        when(statement.executeQuery("SELECT CURRENT_USER()")).thenAnswer(inv -> resultSet("signum@localhost"));
        MariadbProvisioningService.ProvisioningResult result =
                service.deleteUser("signum", "localhost", false, null);
        assertTrue(result.isFailure());
        assertFalse(result.serverMayHaveChanged());
        verify(statement, never()).execute(contains("DROP USER"));
        verify(profile, never()).removeUser(anyString());
    }

    @Test
    void deleteFailureMasksSecretsAndRequiresNonDestructiveRecovery() throws Exception {
        prepareSafeAccount(true);
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", USER_PASSWORD, "localhost");
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        when(statement.executeQuery("SELECT CURRENT_USER()")).thenAnswer(inv -> resultSet("root@localhost"));
        doThrow(new SQLException("failure " + ADMIN_PASSWORD + " " + USER_PASSWORD)).when(statement)
                .execute("DROP USER 'signum'@'localhost'");
        MariadbProvisioningService.ProvisioningResult result =
                service.deleteUser("signum", "localhost", false, null);
        assertTrue(result.isFailure());
        assertTrue(result.serverMayHaveChanged());
        assertFalse(result.error().contains(ADMIN_PASSWORD));
        assertFalse(result.error().contains(USER_PASSWORD));
        MariadbProvisioningService.ProvisioningResult retry =
                service.deleteUser("signum", "localhost", true, null);
        assertTrue(retry.isFailure());
        verify(statement, org.mockito.Mockito.times(1)).execute("DROP USER 'signum'@'localhost'");
        verify(profile, never()).removeUser(anyString());
    }

    @Test
    void profileFailureWithAlreadyMissingAccountAlsoRequiresSafeRecovery() throws Exception {
        prepareSafeAccount(false);
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", "", "localhost");
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        doThrow(new java.io.IOException("metadata error")).when(profile).removeUser("id");
        MariadbProvisioningService.ProvisioningResult result =
                service.deleteUser("signum", "localhost", false, null);
        assertTrue(result.isFailure());
        assertTrue(result.serverMayHaveChanged());
        verify(statement, never()).execute(contains("DROP USER"));
    }

    @Test
    void provisioningWithoutPasswordChangeDoesNotAlterAccountCreatedByRace() throws Exception {
        prepareSafeAccount(false);
        doThrow(new SQLException("account exists")).when(statement)
                .execute("CREATE USER 'signum'@'localhost' IDENTIFIED BY 'secret123'");

        MariadbProvisioningService.ProvisioningResult result =
                service.provisionUser("signum", "localhost", USER_PASSWORD, false, Map.of("signum", "ALL"), null);

        assertTrue(result.isFailure());
        verify(statement, never()).execute(contains("ALTER USER"));
        verify(statement, never()).execute(contains("GRANT "));
        verify(profile, never()).addCreatedUser(anyString(), anyString(), anyString(), anyList());
    }

    private void prepareSafeAccount(boolean exists) throws Exception {
        AtomicInteger modeReads = new AtomicInteger();
        when(statement.executeQuery("SELECT @@SESSION.sql_mode")).thenAnswer(inv -> resultSet(
                modeReads.getAndIncrement() == 0 ? "STRICT_TRANS_TABLES" : "STRICT_TRANS_TABLES,NO_AUTO_CREATE_USER"));
        when(statement.executeQuery("SELECT @@lower_case_table_names")).thenAnswer(inv -> {
            ResultSet mode = mock(ResultSet.class);
            when(mode.next()).thenReturn(true, false);
            when(mode.getInt(1)).thenReturn(0);
            return mode;
        });
        when(statement.executeQuery(org.mockito.ArgumentMatchers.startsWith("SHOW GRANTS FOR ")))
                .thenAnswer(inv -> resultSet());
        when(connection.prepareStatement(org.mockito.ArgumentMatchers.startsWith("SET SESSION sql_mode")))
                .thenReturn(mock(PreparedStatement.class));
        when(connection.prepareStatement(org.mockito.ArgumentMatchers.startsWith("SELECT Host FROM mysql.user")))
                .thenAnswer(inv -> prepared(exists ? resultSet("localhost") : resultSet()));
        when(connection.prepareStatement(org.mockito.ArgumentMatchers.startsWith(
                "SELECT PRIVILEGE_TYPE, IS_GRANTABLE FROM information_schema.")))
                .thenAnswer(inv -> prepared(resultSet()));
    }

    @Test
    @DisplayName("listDatabases: system schemas are excluded")
    void listDatabasesExcludesSystem() throws Exception {
        ResultSet schemas = resultSet(
                "mysql", "information_schema", "performance_schema", "sys", "signum", "app");
        when(statement.executeQuery("SHOW DATABASES")).thenReturn(schemas);

        Set<String> names = service.listDatabases(null);

        assertEquals(Set.of("signum", "app"), names);
    }

    @Test
    @DisplayName("testAdminAccess: a rejected login is FAILED and sanitized; a success persists")
    void testAdminAccess() throws Exception {
        MariadbProvisioningService failing = new MariadbProvisioningService(profile,
                (url, user, password) -> {
                    throw new SQLException("Access denied for 'root'@'localhost' (using password: '"
                            + ADMIN_PASSWORD + "')");
                });
        MariadbProvisioningService.ProvisioningResult failed = failing.testAdminAccess(null);
        assertTrue(failed.isFailure());
        assertFalse(failed.error().contains(ADMIN_PASSWORD));
        assertTrue(failed.error().contains("*****"));

        MariadbProvisioningService.ProvisioningResult ok = service.testAdminAccess(null);
        assertEquals(MariadbProvisioningService.Status.EXISTED, ok.status());
        verify(profile).saveToProfileJson(anyMap());
    }

    @Test
    @DisplayName("requireInstanceRunning: RUNNING passes; STOPPED/PORT_IN_USE/UNVERIFIED fail — never starting the server")
    void requireInstanceRunningGatesAttachServerOps() throws Exception {
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.RUNNING);
        MariadbProvisioningService.ProvisioningResult running = service.requireInstanceRunning(null);
        assertFalse(running.isFailure());
        assertFalse(running.serverMayHaveChanged());

        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.STOPPED);
        MariadbProvisioningService.ProvisioningResult stopped = service.requireInstanceRunning(null);
        assertTrue(stopped.isFailure());
        assertFalse(stopped.serverMayHaveChanged());
        assertTrue(stopped.error().contains("not running"));

        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.PORT_IN_USE);
        assertTrue(service.requireInstanceRunning(null).isFailure());
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.UNVERIFIED);
        assertTrue(service.requireInstanceRunning(null).isFailure());

        // The gate is a pure read: it must never auto-start the server.
        verify(profile, never()).ensureInstanceRunning(any());
    }

    @Test
    @DisplayName("connections: the URL binds the profile port and the admin credentials")
    void connectionBinding() throws Exception {
        List<String> urls = new ArrayList<>();
        List<String> users = new ArrayList<>();
        List<String> passwords = new ArrayList<>();
        MariadbProvisioningService bound = new MariadbProvisioningService(profile,
                (url, user, password) -> {
                    urls.add(url);
                    users.add(user);
                    passwords.add(password);
                    return connection;
                });
        ResultSet onlySystem = resultSet("mysql");
        when(statement.executeQuery("SHOW DATABASES")).thenReturn(onlySystem);
        bound.createDatabase("signum", null);

        assertEquals("jdbc:mariadb://127.0.0.1:3306/mysql", urls.get(0));
        assertEquals("root", users.get(0));
        assertEquals(ADMIN_PASSWORD, passwords.get(0));
    }

    @Test
    @DisplayName("constructor dependencies are validated")
    void nullDependenciesRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new MariadbProvisioningService(null, (u, p, w) -> null));
        assertThrows(IllegalArgumentException.class,
                () -> new MariadbProvisioningService(profile, null));
    }
}