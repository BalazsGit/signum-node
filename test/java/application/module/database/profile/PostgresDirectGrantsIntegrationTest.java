package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Opt-in integration tests; the target must be an explicitly marked disposable cluster. */
@EnabledIfEnvironmentVariable(named = "SIGNUM_POSTGRES_ACL_TEST", matches = "true")
class PostgresDirectGrantsIntegrationTest {
    private PostgresProfile profile;
    private PostgresProfile.UserInfo user;
    private PostgresProvisioningService service;
    private String url;
    private String admin;
    private String password;
    private String database;
    private String role;
    private final List<String> databases = new ArrayList<>();
    private final List<String> roles = new ArrayList<>();
    private final List<PostgresProfile.DatabaseInfo> managedDatabases = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        Path data = Path.of(required("SIGNUM_POSTGRES_ACL_DATA")).toRealPath();
        if (!Files.isRegularFile(data.resolve(".signum-acl-isolated-test"))) {
            throw new IllegalStateException("The PostgreSQL data directory is not marked as a disposable ACL test.");
        }
        String port = required("SIGNUM_POSTGRES_ACL_PORT");
        admin = required("SIGNUM_POSTGRES_ACL_ADMIN");
        password = required("SIGNUM_POSTGRES_ACL_PASSWORD");
        url = "jdbc:postgresql://127.0.0.1:" + port + "/postgres";
        try (Connection connection = open(); Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SHOW data_directory")) {
            assertTrue(result.next());
            assertEquals(data, Path.of(result.getString(1)).toRealPath());
        }
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        role = "acl_role_" + suffix;
        database = "acl_db_" + suffix;
        execute("CREATE ROLE " + quoted(role));
        roles.add(role);
        createDatabase(database, null);
        user = new PostgresProfile.UserInfo("managed-user", role, "unchanged-password", "localhost");
        managedDatabases.add(new PostgresProfile.DatabaseInfo("managed-db", database, "", ""));
        profile = mock(PostgresProfile.class);
        when(profile.getProfileName()).thenReturn("isolated-test");
        when(profile.getPort()).thenReturn(port);
        when(profile.getAdminUsername()).thenReturn(admin);
        when(profile.getAdminPassword()).thenReturn(password);
        when(profile.getDataPath()).thenReturn(data);
        when(profile.getCreatedUsers()).thenReturn(List.of(user));
        when(profile.getCreatedDatabases()).thenReturn(managedDatabases);
        service = new PostgresProvisioningService(profile, DriverManager::getConnection);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (String name : databases) execute("DROP DATABASE " + quoted(name));
        for (String name : roles) execute("DROP ROLE " + quoted(name));
    }

    @Test
    void savesAndRevokesOnlyDirectPermissionsWithoutChangingPassword() throws Exception {
        user.grants.add(new PostgresProfile.UserGrant("unrelated-db", "CONNECT"));
        var empty = service.loadDirectGrants(role);
        assertTrue(empty.databases().get(0).permissions().isEmpty());

        assertFalse(service.updateDirectGrants(empty, Map.of(database, "CONNECT, CREATE")).isFailure());
        var granted = service.loadDirectGrants(role);
        assertEquals(java.util.Set.of("CONNECT", "CREATE"), granted.databases().get(0).permissions());
        verify(profile).addCreatedUser(eq(role), eq("unchanged-password"), eq("localhost"),
                argThat(grants -> grants.stream().anyMatch(grant -> "unrelated-db".equals(grant.databaseId))
                        && grants.stream().anyMatch(grant -> "managed-db".equals(grant.databaseId))));

        assertFalse(service.updateDirectGrants(granted, Map.of(database, "")).isFailure());
        assertTrue(service.loadDirectGrants(role).databases().get(0).permissions().isEmpty());
        assertTrue(queryBoolean("SELECT has_database_privilege(" + literal(role) + ", " + literal(database)
                + ", 'CONNECT')"));
        assertTrue(queryBoolean("SELECT rolpassword IS NULL FROM pg_catalog.pg_authid WHERE rolname = "
                + literal(role)));
    }

    @Test
    void rejectsServerDriftAndLockContentionWithoutChangingGrants() throws Exception {
        var baseline = service.loadDirectGrants(role);
        execute("GRANT CREATE ON DATABASE " + quoted(database) + " TO " + quoted(role));
        var drift = service.updateDirectGrants(baseline, Map.of(database, "CONNECT"));
        assertTrue(drift.isFailure());
        assertFalse(drift.serverMayHaveChanged());
        assertEquals(java.util.Set.of("CREATE"), service.loadDirectGrants(role).databases().get(0).permissions());

        var current = service.loadDirectGrants(role);
        try (Connection locker = open(); Statement statement = locker.createStatement()) {
            locker.setAutoCommit(false);
            statement.execute("LOCK TABLE pg_catalog.pg_database IN SHARE ROW EXCLUSIVE MODE NOWAIT");
            var locked = service.updateDirectGrants(current, Map.of(database, "CONNECT"));
            assertTrue(locked.isFailure());
            assertFalse(locked.serverMayHaveChanged());
            locker.rollback();
        }
        assertEquals(java.util.Set.of("CREATE"), service.loadDirectGrants(role).databases().get(0).permissions());
    }

    @Test
    void catalogLocksBlockConcurrentGrantRevokeAndRoleChangesFromAnotherDatabase() throws Exception {
        execute("GRANT CONNECT ON DATABASE " + quoted(database) + " TO " + quoted(role));
        String otherUrl = url.substring(0, url.lastIndexOf('/') + 1) + database;
        try (Connection locker = open(); Statement lock = locker.createStatement();
                Connection concurrent = DriverManager.getConnection(otherUrl, admin, password);
                Statement sql = concurrent.createStatement()) {
            locker.setAutoCommit(false);
            lock.execute("LOCK TABLE pg_catalog.pg_authid IN SHARE MODE NOWAIT");
            lock.execute("LOCK TABLE pg_catalog.pg_database IN SHARE ROW EXCLUSIVE MODE NOWAIT");
            sql.execute("SET lock_timeout = '500ms'");
            for (String command : List.of(
                    "GRANT CREATE ON DATABASE " + quoted(database) + " TO " + quoted(role),
                    "REVOKE CONNECT ON DATABASE " + quoted(database) + " FROM " + quoted(role) + " RESTRICT",
                    "ALTER ROLE " + quoted(role) + " LOGIN")) {
                SQLException failure = assertThrows(SQLException.class, () -> sql.execute(command));
                assertEquals("55P03", failure.getSQLState());
            }
            locker.rollback();
        }
        assertEquals(java.util.Set.of("CONNECT"), service.loadDirectGrants(role).databases().get(0).permissions());
    }

    @Test
    void rejectsAnotherGrantorAndGrantOptions() throws Exception {
        execute("GRANT CREATE ON DATABASE " + quoted(database) + " TO " + quoted(role) + " WITH GRANT OPTION");
        var grantOption = service.loadDirectGrants(role);
        assertTrue(grantOption.databases().get(0).grants().stream().anyMatch(
                PostgresProvisioningService.DirectGrant::grantable));
        assertFalse(grantOption.databases().get(0).editable());
        assertTrue(service.updateDirectGrants(grantOption, Map.of(database, "")).isFailure());
        execute("REVOKE CREATE ON DATABASE " + quoted(database) + " FROM " + quoted(role) + " RESTRICT");

        String grantor = role + "_grantor";
        execute("CREATE ROLE " + quoted(grantor));
        roles.add(grantor);
        execute("GRANT CONNECT ON DATABASE " + quoted(database) + " TO " + quoted(grantor) + " WITH GRANT OPTION");
        execute("SET ROLE " + quoted(grantor) + "; GRANT CONNECT ON DATABASE " + quoted(database)
                + " TO " + quoted(role) + "; RESET ROLE");
        var otherGrantor = service.loadDirectGrants(role);
        assertFalse(otherGrantor.databases().get(0).editable());
        assertTrue(service.updateDirectGrants(otherGrantor, Map.of(database, "")).isFailure());
        assertEquals(java.util.Set.of("CONNECT"), service.loadDirectGrants(role).databases().get(0).permissions());
    }

    @Test
    void rejectsRoleAndDatabaseReplacementEvenWhenNamesMatch() throws Exception {
        var roleBaseline = service.loadDirectGrants(role);
        execute("DROP ROLE " + quoted(role));
        execute("CREATE ROLE " + quoted(role));
        assertTrue(service.updateDirectGrants(roleBaseline, Map.of(database, "CREATE")).isFailure());

        var databaseBaseline = service.loadDirectGrants(role);
        execute("DROP DATABASE " + quoted(database));
        execute("CREATE DATABASE " + quoted(database));
        assertTrue(service.updateDirectGrants(databaseBaseline, Map.of(database, "CREATE")).isFailure());
        assertTrue(service.loadDirectGrants(role).databases().get(0).permissions().isEmpty());
    }

    @Test
    void refusesToLoadForNonSuperuser() throws Exception {
        String limited = role + "_limited";
        execute("CREATE ROLE " + quoted(limited) + " LOGIN PASSWORD 'isolated-test-password'");
        roles.add(limited);
        execute("GRANT pg_read_all_settings TO " + quoted(limited));
        when(profile.getAdminUsername()).thenReturn(limited);
        when(profile.getAdminPassword()).thenReturn("isolated-test-password");
        SQLException failure = assertThrows(SQLException.class, () -> service.loadDirectGrants(role));
        assertTrue(failure.getMessage().contains("superuser"));
    }

    @Test
    void rollsBackEarlierChangesWhenAnotherDatabaseIsNotEditable() throws Exception {
        String ownedDatabase = database + "_owned";
        createDatabase(ownedDatabase, role);
        managedDatabases.add(new PostgresProfile.DatabaseInfo("owned-db", ownedDatabase, "", ""));
        var baseline = service.loadDirectGrants(role);
        assertFalse(baseline.databases().get(1).editable());
        var result = service.updateDirectGrants(baseline, Map.of(database, "CREATE", ownedDatabase, ""));
        assertTrue(result.isFailure());
        assertFalse(result.serverMayHaveChanged());
        assertTrue(service.loadDirectGrants(role).databases().get(0).permissions().isEmpty());
    }

    @Test
    void reportsCommittedSqlWhenMetadataSaveFails() throws Exception {
        var baseline = service.loadDirectGrants(role);
        doThrow(new IOException("test metadata conflict")).when(profile)
                .addCreatedUser(anyString(), anyString(), anyString(), anyList());
        var result = service.updateDirectGrants(baseline, Map.of(database, "CREATE"));
        assertTrue(result.isFailure());
        assertTrue(result.serverMayHaveChanged());
        assertTrue(result.error().contains("server permissions changed"));
        assertEquals(java.util.Set.of("CREATE"), service.loadDirectGrants(role).databases().get(0).permissions());
    }

    @Test
    void realMetadataPreservesIdsOtherGrantsAndUnknownFields(
            @org.junit.jupiter.api.io.TempDir Path root) throws Exception {
        execute("GRANT CONNECT ON DATABASE " + quoted(database) + " TO " + quoted(role));
        Path directory = root.resolve("PostgreSQL").resolve("profile");
        Files.createDirectories(directory);
        Path file = directory.resolve("profile.json");
        Files.writeString(file, """
                {"custom":"keep",
                 "createdDatabases":[{"id":"db1","name":"%s","customDb":"keep"}],
                 "createdUsers":[{"id":"u1","username":"%s","password":"old","host":"localhost",
                   "customUser":"keep","grants":[
                     {"databaseId":"db1","permissions":"CONNECT","customGrant":"keep"},
                     {"databaseId":"other","permissions":"CONNECT","customOther":"keep"}]}]}
                """.formatted(database, role));
        try (var paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            PostgresProfile actual = spy(PostgresProfile.loadExisting("profile"));
            doReturn(profile.getDataPath()).when(actual).getDataPath();
            doReturn(profile.getPort()).when(actual).getPort();
            doReturn(admin).when(actual).getAdminUsername();
            doReturn(password).when(actual).getAdminPassword();
            PostgresProvisioningService real = new PostgresProvisioningService(actual, DriverManager::getConnection);
            var baseline = real.loadDirectGrants(role);
            String original = Files.readString(file);
            String external = original.replace("\"old\"", "\"external\"");
            Files.writeString(file, external);
            var conflict = real.updateDirectGrants(baseline, Map.of(database, "CREATE"));
            assertTrue(conflict.isFailure());
            assertFalse(conflict.serverMayHaveChanged());
            assertEquals(external, Files.readString(file));
            assertEquals(java.util.Set.of("CONNECT"), service.loadDirectGrants(role).databases().get(0).permissions());
            Files.writeString(file, original);
            assertFalse(real.updateDirectGrants(baseline, Map.of(database, "CREATE")).isFailure());
            var json = com.google.gson.JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            var savedUser = json.getAsJsonArray("createdUsers").get(0).getAsJsonObject();
            var grants = savedUser.getAsJsonArray("grants");
            assertEquals("keep", json.get("custom").getAsString());
            assertEquals("u1", savedUser.get("id").getAsString());
            assertEquals("old", savedUser.get("password").getAsString());
            assertEquals("keep", savedUser.get("customUser").getAsString());
            assertEquals("CREATE", grants.get(0).getAsJsonObject().get("permissions").getAsString());
            assertEquals("keep", grants.get(0).getAsJsonObject().get("customGrant").getAsString());
            assertEquals("other", grants.get(1).getAsJsonObject().get("databaseId").getAsString());
            assertEquals("keep", grants.get(1).getAsJsonObject().get("customOther").getAsString());
        }
    }

    private void createDatabase(String name, String owner) throws SQLException {
        execute("CREATE DATABASE " + quoted(name) + (owner == null ? "" : " OWNER " + quoted(owner)));
        databases.add(name);
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, admin, password);
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private boolean queryBoolean(String sql) throws SQLException {
        try (Connection connection = open(); Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getBoolean(1);
        }
    }

    private static String quoted(String value) {
        return PostgresSqlIdentifiers.quoteIdentifier(value);
    }

    private static String literal(String value) {
        return PostgresSqlIdentifiers.quoteString(value);
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }
}
