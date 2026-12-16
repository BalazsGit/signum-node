package application.module.database.profile;

import application.module.database.gui.MariaDBConsolePanel;
import application.module.database.gui.MariaDBServerTasks;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.ServerSocket;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Opt-in integration tests. SIGNUM_MARIADB_TEST_BASE must name an unpacked
 * Windows MariaDB distribution; each run initializes its own temporary server.
 */
class MariadbDirectGrantIntegrationTest {
    @TempDir static Path temporary;
    private static Process server;
    private static int port;
    private static String rootPassword;
    private static Path data;
    private MariadbProfile profile;
    private MariadbProvisioningService service;
    private List<MariadbProfile.UserInfo> users;
    private String user;
    private String database;
    private String decoy;

    @BeforeAll
    static void startIsolatedServer() throws Exception {
        String baseValue = System.getenv("SIGNUM_MARIADB_TEST_BASE");
        Assumptions.assumeTrue(baseValue != null && !baseValue.isBlank(),
                "Set SIGNUM_MARIADB_TEST_BASE to an unpacked MariaDB distribution.");
        Path base = Path.of(baseValue).toAbsolutePath().normalize();
        Path bin = base.resolve("bin");
        Path install = bin.resolve("mariadb-install-db.exe");
        if (!Files.exists(install)) install = bin.resolve("mysql_install_db.exe");
        assertTrue(Files.isRegularFile(install), "MariaDB initialization tool is missing");
        Path daemon = bin.resolve("mariadbd.exe");
        assertTrue(Files.isRegularFile(daemon), "MariaDB server is missing");
        data = temporary.resolve("data");
        rootPassword = UUID.randomUUID().toString();
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        Process init = new ProcessBuilder(install.toString(), "--datadir=" + data,
                "--port=" + port, "--password=" + rootPassword)
                .redirectErrorStream(true).redirectOutput(temporary.resolve("init.log").toFile()).start();
        if (!init.waitFor(90, TimeUnit.SECONDS)) {
            init.destroyForcibly();
            init.waitFor(10, TimeUnit.SECONDS);
            fail("MariaDB initialization timed out");
        }
        assertEquals(0, init.exitValue(), "MariaDB initialization failed; see temporary init.log");
        server = new ProcessBuilder(daemon.toString(), "--no-defaults", "--basedir=" + base,
                "--datadir=" + data, "--bind-address=127.0.0.1", "--port=" + port,
                "--log-warnings=2", "--console")
                .redirectErrorStream(true).redirectOutput(temporary.resolve("server.log").toFile()).start();
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        SQLException last = null;
        while (System.nanoTime() < deadline && server.isAlive()) {
            try (Connection conn = admin(); Statement stmt = conn.createStatement();
                    ResultSet rs = stmt.executeQuery("SELECT @@datadir, @@port")) {
                assertTrue(rs.next());
                assertEquals(data.toAbsolutePath().normalize(), Path.of(rs.getString(1)).toAbsolutePath().normalize());
                assertEquals(port, rs.getInt(2));
                return;
            } catch (SQLException ex) {
                last = ex;
                Thread.sleep(100);
            }
        }
        fail("The isolated MariaDB server did not start", last);
    }

    @AfterAll
    static void stopIsolatedServer() throws Exception {
        if (server != null && server.isAlive()) {
            server.destroy();
            if (!server.waitFor(10, TimeUnit.SECONDS)) {
                server.destroyForcibly();
                assertTrue(server.waitFor(10, TimeUnit.SECONDS));
            }
        }
    }

    private static Connection admin() throws SQLException {
        return DriverManager.getConnection("jdbc:mariadb://127.0.0.1:" + port + "/mysql", "root", rootPassword);
    }

    @BeforeEach
    void setUp() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        user = "u" + suffix;
        database = "a_" + suffix;
        decoy = "aX" + suffix;
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE DATABASE `" + database + "`");
            stmt.execute("CREATE DATABASE `" + decoy + "`");
            stmt.execute("CREATE TABLE `" + database + "`.sample (id INT)");
            stmt.execute("CREATE TABLE `" + decoy + "`.sample (id INT)");
        }
        users = new ArrayList<>();
        profile = mock(MariadbProfile.class);
        when(profile.getProfileName()).thenReturn("isolated-test");
        when(profile.getAdminUsername()).thenReturn("root");
        when(profile.getCreatedUsers()).thenAnswer(invocation -> new ArrayList<>(users));
        when(profile.getCreatedDatabases()).thenReturn(List.of());
        when(profile.getAdminPassword()).thenReturn(rootPassword);
        doAnswer(invocation -> {
            String name = invocation.getArgument(0);
            String password = invocation.getArgument(1);
            String host = invocation.getArgument(2);
            List<MariadbProfile.UserGrant> grants = invocation.getArgument(3);
            users.removeIf(existing -> existing.username.equals(name) && existing.host.equalsIgnoreCase(host));
            MariadbProfile.UserInfo info = new MariadbProfile.UserInfo("id", name, password, host);
            info.grants.addAll(grants);
            users.add(info);
            return null;
        }).when(profile).addCreatedUser(anyString(), anyString(), anyString(), anyList());
        doAnswer(invocation -> {
            users.get(0).grants = new ArrayList<>(invocation.getArgument(2));
            return null;
        }).when(profile).updateUserGrants(anyString(), anyString(), anyList());
        doAnswer(invocation -> {
            String id = invocation.getArgument(0);
            users.removeIf(info -> info.id.equals(id));
            return null;
        }).when(profile).removeUser(anyString());
        service = new MariadbProvisioningService(profile, (url, username, password) -> admin());
    }

    @Test
    void identifiesTheConfiguredInstanceAndRefusesToManageAnotherOnTheSamePort() throws Exception {
        when(profile.getPort()).thenReturn(Integer.toString(port));
        when(profile.getBaseDir()).thenReturn(temporary);
        when(profile.getDataPath()).thenReturn(data);
        when(profile.getConfigPath()).thenReturn(temporary.resolve("profile.ini"));
        when(profile.readConfigFileValues()).thenReturn(Map.of());
        when(profile.inspectInstance()).thenCallRealMethod();
        doCallRealMethod().when(profile).ensureInstanceRunning(any());
        doCallRealMethod().when(profile).stopInstance(any());

        assertEquals(MariadbProfile.InstanceStatus.RUNNING, profile.inspectInstance());
        when(profile.getDataPath()).thenReturn(temporary.resolve("other-data"));
        assertEquals(MariadbProfile.InstanceStatus.PORT_IN_USE, profile.inspectInstance());
        assertThrows(IOException.class, () -> profile.ensureInstanceRunning(null));
        assertThrows(IOException.class, () -> profile.stopInstance(null));
        try (Connection connection = admin()) {
            assertTrue(connection.isValid(2), "the other server must remain running");
        }
        when(profile.getAdminPassword()).thenReturn("incorrect-password");
        assertEquals(MariadbProfile.InstanceStatus.UNVERIFIED, profile.inspectInstance());
    }

    @Test
    void consoleFollowsRealServerOutputForAnAlreadyRunningInstance() throws Exception {
        Path config = temporary.resolve("console-profile.ini");
        Files.writeString(config, "[mysqld]\n");
        when(profile.getDataPath()).thenReturn(data);
        when(profile.getBaseDir()).thenReturn(temporary);
        when(profile.getConfigPath()).thenReturn(config);
        when(profile.readConfigFileValues()).thenReturn(Map.of(
                MariadbProfile.CFG_LOG_ERROR, temporary.resolve("server.log").toString()));
        MariaDBConsolePanel console = new MariaDBConsolePanel(profile);
        try {
            console.attach(new MariaDBServerTasks(profile));
            awaitConsole(console, "ready for connections");
            String unknownUser = "log_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            assertThrows(SQLException.class, () -> DriverManager.getConnection(
                    "jdbc:mariadb://127.0.0.1:" + port + "/mysql", unknownUser, "incorrect"));
            awaitConsole(console, unknownUser);
        } finally {
            console.dispose();
        }
    }

    @Test
    void managedInstanceStartsIsVerifiedAndCanBeStopped() throws Exception {
        Path base = Path.of(System.getenv("SIGNUM_MARIADB_TEST_BASE")).toAbsolutePath().normalize();
        Path managedData = temporary.resolve("managed-data");
        Path config = temporary.resolve("managed.ini");
        Path pidFile = managedData.resolve("managed.pid");
        int managedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            managedPort = socket.getLocalPort();
        }
        Path bin = base.resolve("bin");
        Path install = bin.resolve("mariadb-install-db.exe");
        if (!Files.exists(install)) install = bin.resolve("mysql_install_db.exe");
        Process init = new ProcessBuilder(install.toString(), "--datadir=" + managedData,
                "--port=" + managedPort, "--password=" + rootPassword)
                .redirectErrorStream(true).redirectOutput(temporary.resolve("managed-init.log").toFile()).start();
        if (!init.waitFor(90, TimeUnit.SECONDS)) {
            init.destroyForcibly();
            init.waitFor(10, TimeUnit.SECONDS);
            fail("Managed MariaDB initialization timed out");
        }
        assertEquals(0, init.exitValue());
        String dataValue = managedData.toString().replace("\\", "\\\\");
        String pidValue = pidFile.toString().replace("\\", "\\\\");
        Files.writeString(config, "[mysqld]\ndatadir=\"" + dataValue + "\"\nport="
                + managedPort + "\nbind-address=127.0.0.1\npid-file=\"" + pidValue + "\"\n");
        MariadbProfile managed = spy(MariadbProfile.forInstallation(null));
        doReturn(Integer.toString(managedPort)).when(managed).getPort();
        doReturn(base).when(managed).getBaseDir();
        doReturn(managedData).when(managed).getDataPath();
        doReturn(config).when(managed).getConfigPath();
        doReturn(bin).when(managed).getBinPath();
        doReturn(bin.resolve("mariadbd.exe")).when(managed).getDaemonExecutablePath();
        doReturn(Map.of(MariadbProfile.CFG_DATADIR, managedData.toString())).when(managed).readConfigFileValues();
        managed.setAdminPassword(rootPassword);
        try {
            managed.ensureInstanceRunning((message, percent) -> {});
            assertEquals(MariadbProfile.InstanceStatus.RUNNING, managed.inspectInstance());
            assertTrue(Files.readString(managedData.resolve("mariadb_daemon.log")).contains("ready for connections"));
            managed.stopInstance((message, percent) -> {});
            assertEquals(MariadbProfile.InstanceStatus.STOPPED, managed.inspectInstance());
        } finally {
            if (Files.exists(pidFile)) {
                long pid = Long.parseLong(Files.readString(pidFile).trim());
                ProcessHandle handle = ProcessHandle.of(pid).orElse(null);
                if (handle != null && handle.isAlive()) {
                    assertEquals(bin.resolve("mariadbd.exe").toString().toLowerCase(java.util.Locale.ROOT),
                            handle.info().command().orElse("").toLowerCase(java.util.Locale.ROOT));
                    handle.destroyForcibly();
                    handle.onExit().get(10, TimeUnit.SECONDS);
                }
            }
        }
    }

    private static void awaitConsole(MariaDBConsolePanel console, String expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            java.util.concurrent.atomic.AtomicReference<String> text = new java.util.concurrent.atomic.AtomicReference<>();
            javax.swing.SwingUtilities.invokeAndWait(() -> text.set(console.getText()));
            if (text.get().contains(expected)) return;
            Thread.sleep(100);
        }
        fail("The server console did not contain: " + expected);
    }

    @Test
    void deletingAccountRemovesOnlySelectedHostAndKeepsDatabases() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE USER '" + user + "'@'%' IDENTIFIED BY 'other'");
            stmt.execute("GRANT INSERT ON `" + database.replace("_", "\\_") + "`.* TO '" + user + "'@'%'");
        }
        MariadbProvisioningService.ProvisioningResult result = service.deleteUser(user, "localhost", false, null);
        assertFalse(result.isFailure(), result.error());
        assertTrue(users.isEmpty());
        try (Connection conn = admin(); Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SHOW GRANTS FOR '" + user + "'@'%'")) {
            boolean insertStillPresent = false;
            while (rs.next()) insertStillPresent |= rs.getString(1).contains("GRANT INSERT ON");
            assertTrue(insertStillPresent);
        }
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            assertThrows(SQLException.class, () -> stmt.executeQuery(
                    "SHOW GRANTS FOR '" + user + "'@'localhost'"));
            assertDoesNotThrow(() -> stmt.executeQuery("SELECT * FROM `" + database + "`.sample").close());
        }
    }

    @Test
    void inspectionFindsVisibleDefinersOnlyForTheSelectedHost() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE USER '" + user + "'@'%' IDENTIFIED BY 'other'");
            stmt.execute("CREATE DEFINER='" + user + "'@'localhost' VIEW `" + database + "`.v AS SELECT 1 AS n");
            stmt.execute("CREATE DEFINER='" + user + "'@'localhost' PROCEDURE `" + database + "`.p() SELECT 1");
            stmt.execute("CREATE DEFINER='" + user + "'@'localhost' TRIGGER `" + database
                    + "`.t BEFORE INSERT ON `" + database + "`.sample FOR EACH ROW SET NEW.id = NEW.id");
            stmt.execute("CREATE DEFINER='" + user + "'@'localhost' EVENT `" + database
                    + "`.e ON SCHEDULE AT CURRENT_TIMESTAMP + INTERVAL 1 DAY DO SELECT 1");
            stmt.execute("CREATE DEFINER='" + user + "'@'%' VIEW `" + decoy + "`.other AS SELECT 1 AS n");
        }
        MariadbProvisioningService.DefinerInspection result = service.inspectDefiners(user, "localhost", null);
        assertTrue(result.failures().isEmpty(), result.failures().toString());
        assertTrue(result.objects().contains("VIEWS: " + database + ".v"));
        assertTrue(result.objects().contains("ROUTINES: " + database + ".p"));
        assertTrue(result.objects().contains("TRIGGERS: " + database + ".t"));
        assertTrue(result.objects().contains("EVENTS: " + database + ".e"));
        assertFalse(result.objects().stream().anyMatch(value -> value.contains(decoy)));
    }

    @Test
    void deletingAccountPersistsRemovalInRealProfileJson() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        try (org.mockito.MockedStatic<application.utils.io.PathUtils> paths = mockStatic(
                application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> application.utils.io.PathUtils.resolvePath(
                    application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(temporary.resolve("delete-profiles"));
            MariadbProfile actual = spy(MariadbProfile.forInstallation("json-test"));
            actual.setInstalledVersion("11.4");
            actual.setInstanceInitialized(true);
            actual.addCreatedUser(user, "pw", "localhost",
                    List.of(new MariadbProfile.UserGrant(database, "SELECT")));
            doNothing().when(actual).ensureInstanceRunning(any());
            MariadbProvisioningService withFile = new MariadbProvisioningService(actual,
                    (url, username, password) -> admin());
            assertFalse(withFile.deleteUser(user, "localhost", false, null).isFailure());
            MariadbProfile reloaded = new MariadbProfile("json-test");
            assertTrue(reloaded.getCreatedUsers().isEmpty());
            assertFalse(reloaded.hasProvisioningRecords());
            // Installed + initialized ⇒ startable; provisioning no longer gates it (plan §5.1)
            assertTrue(reloaded.isStartable());
            try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
                assertThrows(SQLException.class, () -> stmt.executeQuery(
                        "SHOW GRANTS FOR '" + user + "'@'localhost'"));
                assertDoesNotThrow(() -> stmt.executeQuery("SELECT * FROM `" + database + "`.sample").close());
            }
        }
    }

    @Test
    void deletingAlreadyMissingAccountCleansOnlyProfileEntry() throws Exception {
        assertFalse(service.provisionUser(user, "%", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        MariadbProfile.UserInfo missing = new MariadbProfile.UserInfo("missing", user, "pw", "localhost");
        when(profile.getCreatedUsers()).thenReturn(List.of(missing));
        assertFalse(service.deleteUser(user, "localhost", false, null).isFailure());
        verify(profile).removeUser("missing");
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            assertDoesNotThrow(() -> stmt.executeQuery("SHOW GRANTS FOR '" + user + "'@'%'").close());
        }
    }

    @Test
    void failedMetadataCleanupNeverDropsARecreatedAccountOnRecovery() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        org.mockito.Mockito.doThrow(new java.io.IOException("metadata write failure"))
                .doAnswer(inv -> {
                    users.clear();
                    return null;
                }).when(profile).removeUser("id");
        MariadbProvisioningService.ProvisioningResult failed = service.deleteUser(user, "localhost", false, null);
        assertTrue(failed.isFailure());
        assertTrue(failed.serverMayHaveChanged());
        assertEquals(1, users.size());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE USER '" + user + "'@'localhost' IDENTIFIED BY 'replacement'");
        }
        MariadbProvisioningService.ProvisioningResult blocked = service.deleteUser(user, "localhost", true, null);
        assertTrue(blocked.isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SHOW GRANTS FOR '" + user + "'@'localhost'")) {
            assertTrue(rs.next());
        }
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP USER '" + user + "'@'localhost'");
        }
        assertFalse(service.deleteUser(user, "localhost", true, null).isFailure());
        assertTrue(users.isEmpty());
    }

    @Test
    void escapedDatabaseScopeIsIsolatedAndCanBeReducedOrRemoved() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false, Map.of(database, "ALL"), null).isFailure());
        try (Connection conn = DriverManager.getConnection(
                "jdbc:mariadb://127.0.0.1:" + port + "/" + database, user, "pw");
                Statement stmt = conn.createStatement()) {
            assertDoesNotThrow(() -> stmt.executeQuery("SELECT * FROM `" + database + "`.sample").close());
            assertThrows(SQLException.class, () -> stmt.executeQuery("SELECT * FROM `" + decoy + "`.sample"));
        }
        assertFalse(service.provisionUser(user, "localhost", "ignored", false,
                Map.of(database, "SELECT"), null).isFailure());
        assertEquals(List.of("SELECT"), directPrivileges());
        assertFalse(service.provisionUser(user, "localhost", "ignored", false, Map.of(), null).isFailure());
        assertTrue(directPrivileges().isEmpty());
        assertEquals("pw", users.get(0).password);
    }

    @Test
    void externalPrivilegeDriftBlocksChangesWithoutAlteringServer() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        MariadbProvisioningService.DirectGrantInspection initial =
                service.inspectDirectGrants(user, "localhost", Map.of(database, "SELECT"), List.of(database), null);
        assertTrue(initial.differences().isEmpty());
        assertTrue(initial.additionalScopes().isEmpty());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("GRANT INSERT ON `" + database.replace("_", "\\_") + "`.* TO '" + user + "'@'localhost'");
            stmt.execute("GRANT SELECT ON `" + decoy + "`.* TO '" + user + "'@'localhost'");
        }
        MariadbProvisioningService.DirectGrantInspection drift =
                service.inspectDirectGrants(user, "localhost", Map.of(database, "SELECT"), List.of(database), null);
        assertEquals(1, drift.differences().size());
        assertTrue(drift.differences().get(0).contains("INSERT"));
        assertTrue(drift.additionalScopes().stream().anyMatch(scope -> scope.equalsIgnoreCase(decoy)));
        MariadbProvisioningService.ProvisioningResult result = service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "UPDATE"), null);
        assertTrue(result.isFailure());
        assertTrue(result.error().contains("differ"));
        assertFalse(result.serverMayHaveChanged());
        assertEquals(List.of("INSERT", "SELECT"), directPrivileges());
    }

    @Test
    void serverRefreshUpdatesProfileWithoutChangingAccountOrUnrelatedHost() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        users.get(0).grants.get(0).databaseId = "database-id";
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("database-id", database, "", "")));
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("GRANT INSERT ON `" + database.replace("_", "\\_") + "`.* TO '" + user + "'@'localhost'");
        }
        MariadbProvisioningService.DirectGrantInspection result =
                service.refreshProfileDirectGrants(user, "localhost", List.of(database), null);
        assertEquals("SELECT, INSERT", result.serverGrants().get(database));
        assertEquals("database-id", users.get(0).grants.get(0).databaseId);
        assertEquals("SELECT, INSERT", users.get(0).grants.get(0).permissions);
        assertEquals("pw", users.get(0).password);
        assertEquals(List.of("INSERT", "SELECT"), directPrivileges());
        assertFalse(service.provisionUser(user, "localhost", "ignored", false,
                Map.of(database, "SELECT"), null).isFailure());
        assertEquals(List.of("SELECT"), directPrivileges());
    }

    @Test
    void serverRefreshRejectsWildcardWithoutRewritingProfile() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("GRANT SELECT ON `" + database + "`.* TO '" + user + "'@'localhost'");
        }
        assertThrows(SQLException.class,
                () -> service.refreshProfileDirectGrants(user, "localhost", List.of(database), null));
        assertEquals("SELECT", users.get(0).grants.get(0).permissions);
        verify(profile, never()).updateUserGrants(anyString(), anyString(), anyList());
    }

    @Test
    void serverRefreshRejectsUnsupportedPrivilegesWithoutRewritingProfile() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("GRANT TRIGGER ON `" + database.replace("_", "\\_") + "`.* TO '" + user + "'@'localhost'");
        }
        assertThrows(SQLException.class,
                () -> service.refreshProfileDirectGrants(user, "localhost", List.of(database), null));
        assertEquals("SELECT", users.get(0).grants.get(0).permissions);
        verify(profile, never()).updateUserGrants(anyString(), anyString(), anyList());
    }

    @Test
    void serverRefreshRejectsAllWithGrantOptionWithoutDiscardingPrivilegeInformation() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "ALL"), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("GRANT GRANT OPTION ON `" + database.replace("_", "\\_")
                    + "`.* TO '" + user + "'@'localhost'");
        }
        assertThrows(SQLException.class,
                () -> service.refreshProfileDirectGrants(user, "localhost", List.of(database), null));
        assertEquals("ALL", users.get(0).grants.get(0).permissions);
        verify(profile, never()).updateUserGrants(anyString(), anyString(), anyList());
    }

    @Test
    void serverRefreshPersistsActualValuesToRealProfileJson() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("GRANT INSERT ON `" + database.replace("_", "\\_") + "`.* TO '" + user + "'@'localhost'");
        }
        try (org.mockito.MockedStatic<application.utils.io.PathUtils> paths = mockStatic(
                application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> application.utils.io.PathUtils.resolvePath(
                    application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(temporary.resolve("profiles"));
            MariadbProfile actual = spy(MariadbProfile.forInstallation("json-test"));
            actual.addCreatedUser(user, "pw", "localhost",
                    List.of(new MariadbProfile.UserGrant(database, "SELECT")));
            String id = actual.getCreatedUsers().get(0).id;
            doNothing().when(actual).ensureInstanceRunning(any());
            MariadbProvisioningService withFile = new MariadbProvisioningService(actual,
                    (url, username, password) -> admin());
            withFile.refreshProfileDirectGrants(user, "localhost", List.of(database), null);
            MariadbProfile reloaded = new MariadbProfile("json-test");
            assertEquals(id, reloaded.getCreatedUsers().get(0).id);
            assertEquals("pw", reloaded.getCreatedUsers().get(0).password);
            assertEquals("SELECT, INSERT", reloaded.getCreatedUsers().get(0).grants.get(0).permissions);
        }
    }

    @Test
    void serverRefreshImportsExactAdditionalDatabaseAndGlobalGrants() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("REVOKE SELECT ON `" + database.replace("_", "\\_") + "`.* FROM '" + user + "'@'localhost'");
            stmt.execute("GRANT INSERT ON `" + decoy + "`.* TO '" + user + "'@'localhost'");
            stmt.execute("GRANT SELECT ON *.* TO '" + user + "'@'localhost'");
        }
        MariadbProvisioningService.DirectGrantInspection result =
                service.refreshProfileDirectGrants(user, "localhost", List.of(database), null);
        assertEquals(Map.of(decoy.toLowerCase(java.util.Locale.ROOT), "INSERT", "*", "SELECT"),
                result.serverGrants());
        assertEquals(2, users.get(0).grants.size());
        assertTrue(users.get(0).grants.stream().anyMatch(grant ->
                grant.databaseId.equals("global") && grant.permissions.equals("SELECT")));
        assertTrue(users.get(0).grants.stream().anyMatch(grant ->
                grant.databaseId.equalsIgnoreCase(decoy) && grant.permissions.equals("INSERT")));
    }

    @Test
    void globalAndGrantOptionChangesDoNotRemoveOtherScopes() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT, GRANT OPTION", "*", "SELECT"), null).isFailure());
        assertFalse(service.provisionUser(user, "localhost", "ignored", false,
                Map.of(database, "SELECT"), null).isFailure());
        assertEquals(List.of("SELECT"), directPrivileges());
        try (Connection conn = DriverManager.getConnection(
                "jdbc:mariadb://127.0.0.1:" + port + "/" + database, user, "pw");
                Statement stmt = conn.createStatement()) {
            assertThrows(SQLException.class, () -> stmt.executeQuery("SELECT * FROM `" + decoy + "`.sample"));
        }
        try (Connection conn = admin(); Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SHOW GRANTS FOR '" + user + "'@'localhost'")) {
            while (rs.next()) assertFalse(rs.getString(1).contains("WITH GRANT OPTION"));
        }
    }

    @Test
    void unchangedScopesAndDatabaseIdsArePreserved() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        users.get(0).grants.get(0).databaseId = "database-id";
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("database-id", database, "", "")));
        MariadbProvisioningService.ProvisioningResult result = service.provisionUser(user, "localhost", "ignored",
                false, Map.of(database, "SELECT", decoy, "INSERT"), null);
        assertFalse(result.isFailure(), result.error());
        assertEquals("database-id", users.get(0).grants.stream()
                .filter(grant -> "database-id".equals(grant.databaseId)).findFirst().orElseThrow().databaseId);
        assertEquals(List.of("SELECT"), directPrivileges());
    }

    @Test
    void noBackslashEscapesModeDoesNotCorruptNewPasswordOrScope() throws Exception {
        MariadbProvisioningService specialMode = new MariadbProvisioningService(profile, (url, username, password) -> {
            Connection conn = admin();
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("SET SESSION sql_mode='NO_BACKSLASH_ESCAPES'");
            }
            return conn;
        });
        String password = "test'\\password";
        MariadbProvisioningService.ProvisioningResult result = specialMode.provisionUser(
                user, "localhost", password, false, Map.of(database, "SELECT"), null);
        assertFalse(result.isFailure(), result.error());
        MariadbProvisioningService.DirectGrantInspection inspection =
                specialMode.refreshProfileDirectGrants(user, "localhost", List.of(database), null);
        assertEquals("SELECT", inspection.serverGrants().get(database));
        try (Connection conn = DriverManager.getConnection(
                "jdbc:mariadb://127.0.0.1:" + port + "/" + database, user, password);
                Statement stmt = conn.createStatement()) {
            assertDoesNotThrow(() -> stmt.executeQuery("SELECT * FROM `" + database + "`.sample").close());
            assertThrows(SQLException.class, () -> stmt.executeQuery("SELECT * FROM `" + decoy + "`.sample"));
        }
    }

    @Test
    void changingOneHostDoesNotAlterAnotherHostPattern() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE USER '" + user + "'@'%' IDENTIFIED BY 'other'");
            stmt.execute("GRANT INSERT ON `" + database.replace("_", "\\_") + "`.* TO '" + user + "'@'%'");
        }
        assertFalse(service.provisionUser(user, "localhost", "ignored", false, Map.of(), null).isFailure());
        try (Connection conn = admin(); Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SHOW GRANTS FOR '" + user + "'@'%'")) {
            boolean insertStillPresent = false;
            while (rs.next()) insertStillPresent |= rs.getString(1).contains("GRANT INSERT ON");
            assertTrue(insertStillPresent);
        }
    }

    @Test
    void partialFailureReportsActualServerChangeAndRefusesBlindRetry() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        MariadbProvisioningService failing = new MariadbProvisioningService(profile,
                (url, username, password) -> interceptStatements(admin(), sql -> {
                    if (sql.startsWith("GRANT UPDATE ")) throw new SQLException("Simulated grant failure");
                }));
        MariadbProvisioningService.ProvisioningResult failed = failing.provisionUser(
                user, "localhost", "ignored", false, Map.of(database, "UPDATE"), null);
        assertTrue(failed.isFailure());
        assertTrue(failed.serverMayHaveChanged());
        assertTrue(directPrivileges().isEmpty());
        assertEquals("SELECT", users.get(0).grants.get(0).permissions);
        MariadbProvisioningService.ProvisioningResult retry = service.provisionUser(
                user, "localhost", "ignored", false, Map.of(database, "UPDATE"), null);
        assertTrue(retry.isFailure());
        assertTrue(retry.error().contains("differ"));
        assertTrue(directPrivileges().isEmpty());
    }

    @Test
    void grantDoesNotRecreateAnAccountDeletedConcurrently() throws Exception {
        assertFalse(service.provisionUser(user, "localhost", "pw", false,
                Map.of(database, "SELECT"), null).isFailure());
        MariadbProvisioningService racing = new MariadbProvisioningService(profile,
                (url, username, password) -> interceptStatements(admin(), sql -> {
                    if (sql.startsWith("GRANT UPDATE ")) {
                        try (Connection other = admin(); Statement drop = other.createStatement()) {
                            drop.execute("DROP USER '" + user + "'@'localhost'");
                        }
                    }
                }));
        MariadbProvisioningService.ProvisioningResult failed = racing.provisionUser(
                user, "localhost", "ignored", false, Map.of(database, "SELECT, UPDATE"), null);
        assertTrue(failed.isFailure());
        assertTrue(failed.serverMayHaveChanged());
        try (Connection conn = admin(); java.sql.PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM mysql.user WHERE BINARY User = BINARY ? AND Host = 'localhost'")) {
            ps.setString(1, user);
            try (ResultSet rs = ps.executeQuery()) {
                assertFalse(rs.next(), "GRANT must not silently recreate the deleted account");
            }
        }
    }

    @FunctionalInterface
    private interface StatementHook {
        void beforeExecute(String sql) throws SQLException;
    }

    private static Connection interceptStatements(Connection connection, StatementHook hook) {
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    try {
                        Object result = method.invoke(connection, args);
                        if ("createStatement".equals(method.getName()) && result instanceof Statement statement) {
                            return java.lang.reflect.Proxy.newProxyInstance(Statement.class.getClassLoader(),
                                    new Class<?>[] {Statement.class}, (p, m, a) -> {
                                        if ("execute".equals(m.getName()) && a[0] instanceof String sql) {
                                            hook.beforeExecute(sql);
                                        }
                                        try {
                                            return m.invoke(statement, a);
                                        } catch (java.lang.reflect.InvocationTargetException ex) {
                                            throw ex.getCause();
                                        }
                                    });
                        }
                        return result;
                    } catch (java.lang.reflect.InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                });
    }

    private List<String> directPrivileges() throws SQLException {
        List<String> result = new ArrayList<>();
        try (Connection conn = admin(); java.sql.PreparedStatement ps = conn.prepareStatement(
                "SELECT PRIVILEGE_TYPE FROM information_schema.SCHEMA_PRIVILEGES "
                        + "WHERE BINARY GRANTEE = BINARY ? AND BINARY TABLE_SCHEMA = BINARY ? "
                        + "AND PRIVILEGE_TYPE <> 'USAGE' ORDER BY PRIVILEGE_TYPE")) {
            ps.setString(1, "'" + user + "'@'localhost'");
            ps.setString(2, database.replace("_", "\\_"));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(rs.getString(1));
            }
        }
        return result;
    }
}
