package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;

/**
 * Credential-safety tests for {@link MariadbProfile} (redesign plan §3.1.1):
 * the administrator password must travel through the {@code MYSQL_PWD}
 * environment variable (never the command line), and any output — client
 * error lines or exception messages — that would echo the password must be
 * redacted before it reaches a listener.
 */
class MariadbProfilePasswordSafetyTest {

    private static final String PASSWORD = "s3cr3t-Pass";
    private static final String MASKED = "********";

    @Test
    void clientCommandPassesPasswordViaEnvironmentAndRedactsOutput() throws Exception {
        Path root = newRoot();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
                MockedStatic<DatabaseConfigurationUtils> database =
                        mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
            stubBaseDir(paths, root);
            MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
            doReturn(MariadbProfile.InstanceStatus.RUNNING).when(profile).inspectInstance();
            doReturn("3307").when(profile).getPort();
            doReturn("admin").when(profile).getAdminUsername();
            doReturn(PASSWORD).when(profile).getAdminPassword();
            createBinaries(profile);

            AtomicReference<List<String>> commandRef = new AtomicReference<>();
            AtomicReference<Map<String, String>> envRef = new AtomicReference<>();
            database.when(() -> DatabaseConfigurationUtils.executeExternalProcess(anyList(), any(),
                    eq("SQL"), any(), any())).thenAnswer(invocation -> {
                commandRef.set(invocation.getArgument(0));
                envRef.set(invocation.getArgument(4));
                DatabaseConfigurationUtils.ProgressListener listener = invocation.getArgument(3);
                // The mysql client's error output quotes its own credentials:
                listener.onLog("Access denied for user 'admin'@'localhost' using password: " + PASSWORD);
                return null;
            });

            CapturedListener received = new CapturedListener();
            profile.runClientCommand("SHOW STATUS", received.listener());

            assertFalse(commandRef.get().stream().anyMatch(arg -> arg.contains(PASSWORD)),
                    "the password must not appear on the command line: " + commandRef.get());
            assertEquals(PASSWORD, envRef.get().get("MYSQL_PWD"),
                    "the credential must travel through the MYSQL_PWD environment variable");
            assertEquals(List.of("Access denied for user 'admin'@'localhost' using password: " + MASKED),
                    received.lines(), "client output echoing the password must be redacted");
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void clientCommandRedactsExceptionMessages() throws Exception {
        Path root = newRoot();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
                MockedStatic<DatabaseConfigurationUtils> database =
                        mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
            stubBaseDir(paths, root);
            MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
            doReturn(MariadbProfile.InstanceStatus.RUNNING).when(profile).inspectInstance();
            doReturn("3307").when(profile).getPort();
            doReturn("admin").when(profile).getAdminUsername();
            doReturn(PASSWORD).when(profile).getAdminPassword();
            createBinaries(profile);

            database.when(() -> DatabaseConfigurationUtils.executeExternalProcess(anyList(), any(),
                    eq("SQL"), any(), any()))
                    .thenThrow(new IOException("spawn failed with password " + PASSWORD));

            CapturedListener received = new CapturedListener();
            profile.runClientCommand("SHOW STATUS", received.listener());

            assertEquals(List.of("Command failed: spawn failed with password " + MASKED),
                    received.lines(), "exception messages must be redacted before reaching the listener");
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void stopInstancePassesPasswordViaEnvironment() throws Exception {
        Path root = newRoot();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
                MockedStatic<DatabaseConfigurationUtils> database =
                        mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
            stubBaseDir(paths, root);
            MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
            // first call (pre-check) says RUNNING, the wait-loop calls say STOPPED
            AtomicInteger inspections = new AtomicInteger();
            doAnswer(invocation -> inspections.incrementAndGet() == 1
                    ? MariadbProfile.InstanceStatus.RUNNING : MariadbProfile.InstanceStatus.STOPPED).when(profile).inspectInstance();
            doReturn("3307").when(profile).getPort();
            doReturn("admin").when(profile).getAdminUsername();
            doReturn(PASSWORD).when(profile).getAdminPassword();
            createBinaries(profile);

            AtomicReference<List<String>> commandRef = new AtomicReference<>();
            AtomicReference<Map<String, String>> envRef = new AtomicReference<>();
            database.when(() -> DatabaseConfigurationUtils.executeExternalProcess(anyList(), any(),
                    eq("MariaDB Stop"), any(), any())).thenAnswer(invocation -> {
                commandRef.set(invocation.getArgument(0));
                envRef.set(invocation.getArgument(4));
                return null;
            });

            profile.stopInstance(new CapturedListener().listener());

            assertFalse(commandRef.get().stream().anyMatch(arg -> arg.contains(PASSWORD)),
                    "the password must not appear on the mysqladmin command line: " + commandRef.get());
            assertEquals(PASSWORD, envRef.get().get("MYSQL_PWD"),
                    "the credential must travel through the MYSQL_PWD environment variable");
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void redactSecretMasksOccurrencesAndIsNullSafe() {
        assertEquals("user password: " + MASKED,
                DatabaseConfigurationUtils.redactSecret("user password: " + PASSWORD, PASSWORD));
        assertEquals(PASSWORD, DatabaseConfigurationUtils.redactSecret(PASSWORD, null), "null secret = no-op");
        assertEquals(PASSWORD, DatabaseConfigurationUtils.redactSecret(PASSWORD, ""), "empty secret = no-op");
        assertNull(DatabaseConfigurationUtils.redactSecret(null, PASSWORD), "null text = null");
    }

    // ── test fixtures ─────────────────────────────────────────────────────

    private static Path newRoot() {
        return Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
    }

    private static void stubBaseDir(MockedStatic<PathUtils> paths, Path root) {
        paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
    }

    /** Creates the {@code bin/mysql(.exe)} and {@code bin/mysqladmin(.exe)} clients the profile expects. */
    private static void createBinaries(MariadbProfile profile) throws IOException {
        Path bin = profile.getBinPath();
        Files.createDirectories(bin);
        Files.writeString(bin.resolve("mysql"), "");
        Files.writeString(bin.resolve("mysql.exe"), "");
        Files.writeString(bin.resolve("mysqladmin"), "");
        Files.writeString(bin.resolve("mysqladmin.exe"), "");
    }

    /** A {@code ProgressListener} that records every line it receives. */
    private record CapturedListener(List<String> lines, DatabaseConfigurationUtils.ProgressListener listener) {
        CapturedListener() {
            List<String> captured = new ArrayList<>();
            this(captured, new DatabaseConfigurationUtils.ProgressListener() {
                @Override
                public void onProgress(String message, int progress) {
                    // progress lines are not part of the redaction surface
                }

                @Override
                public void onLog(String line) {
                    captured.add(line);
                }

                @Override
                public void onDaemonLog(String line) {
                    captured.add(line);
                }
            });
        }
    }

    private static void deleteRoot(Path root) throws IOException {
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
