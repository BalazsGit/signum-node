package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.node.gui.SystemConsoleSubscriber;
import application.utils.config.ModuleIds;
import application.utils.logging.LogScope;
import application.utils.logging.NodeLoggerRegistry;
import application.utils.logging.SystemLogger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import javax.swing.text.DefaultStyledDocument;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MariaDBLogMonitorTest {
    @Test
    void followsUnopenedProfileWithoutDuplicateFollowersAndSurvivesConsoleDisposal(@TempDir Path root)
            throws Exception {
        String name = "test_" + UUID.randomUUID().toString().replace("-", "");
        Path engine = Files.createDirectory(root.resolve("MariaDB"));
        Path profileDir = Files.createDirectory(engine.resolve(name));
        Path metadata = profileDir.resolve("profile.json");
        Files.writeString(metadata, "{}");
        Path data = Files.createDirectory(root.resolve("data"));
        Path log = data.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME);
        Files.writeString(log, "unopened-profile-line\n");
        MariadbProfile profile = mock(MariadbProfile.class);
        when(profile.getProfileName()).thenReturn(name);
        when(profile.getDataPath()).thenReturn(data);

        DefaultStyledDocument document = new DefaultStyledDocument();
        SystemConsoleSubscriber system = new SystemConsoleSubscriber(document, 5000, null);
        SystemLogger.getInstance().addSubscriber(system);
        MariaDBLogMonitor monitor = new MariaDBLogMonitor(engine, ignored -> profile);
        MariaDBConsolePanel console = null;
        try {
            monitor.start();
            awaitText(document, "unopened-profile-line");
            LogScope scope = LogScope.of(ModuleIds.DATABASE, ModuleIds.MARIADB, name);
            assertNotNull(NodeLoggerRegistry.get(scope));

            AtomicReference<MariaDBConsolePanel> holder = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> holder.set(new MariaDBConsolePanel(profile)));
            console = holder.get();
            console.attach(new MariaDBServerTasks(profile));
            Files.writeString(log, "one-copy-only\n", StandardOpenOption.APPEND);
            awaitText(document, "one-copy-only");
            Thread.sleep(700);
            assertEquals(1, text(document).split("one-copy-only", -1).length - 1);

            console.dispose();
            Files.writeString(log, "after-console-close\n", StandardOpenOption.APPEND);
            awaitText(document, "after-console-close");
            assertNotNull(NodeLoggerRegistry.get(scope));

            Files.delete(metadata);
            monitor.reconcile();
            assertNull(NodeLoggerRegistry.get(scope));
            Files.writeString(log, "after-monitor-close\n", StandardOpenOption.APPEND);
            Thread.sleep(700);
            assertFalse(text(document).contains("after-monitor-close"));
        } finally {
            if (console != null) console.dispose();
            monitor.close();
            SystemLogger.getInstance().removeSubscriber(system);
        }
    }

    @Test
    void metadataChangeSwitchesTheMonitoredLogPath(@TempDir Path root) throws Exception {
        String name = "test_" + UUID.randomUUID().toString().replace("-", "");
        Path engine = Files.createDirectory(root.resolve("MariaDB"));
        Path profileDir = Files.createDirectory(engine.resolve(name));
        Path metadata = profileDir.resolve("profile.json");
        Files.writeString(metadata, "{}");
        Path oldData = Files.createDirectory(root.resolve("old"));
        Path newData = Files.createDirectory(root.resolve("new"));
        MariadbProfile oldProfile = mock(MariadbProfile.class);
        MariadbProfile newProfile = mock(MariadbProfile.class);
        when(oldProfile.getProfileName()).thenReturn(name);
        when(newProfile.getProfileName()).thenReturn(name);
        when(oldProfile.getDataPath()).thenReturn(oldData);
        when(newProfile.getDataPath()).thenReturn(newData);
        AtomicReference<MariadbProfile> current = new AtomicReference<>(oldProfile);
        DefaultStyledDocument document = new DefaultStyledDocument();
        SystemConsoleSubscriber system = new SystemConsoleSubscriber(document, 5000, null);
        SystemLogger.getInstance().addSubscriber(system);
        try (MariaDBLogMonitor monitor = new MariaDBLogMonitor(engine, ignored -> current.get())) {
            monitor.reconcile();
            Files.writeString(oldData.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME), "old-path-line\n");
            awaitText(document, "old-path-line");
            current.set(newProfile);
            Files.writeString(metadata, "{\"binaryFolderName\":\"new\"}");
            Files.writeString(newData.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME), "new-path-line\n");
            monitor.reconcile();
            awaitText(document, "new-path-line");
            assertTrue(text(document).contains("old-path-line"));
        } finally {
            SystemLogger.getInstance().removeSubscriber(system);
        }
    }

    @Test
    void temporaryMetadataErrorDoesNotStopAnExistingFollower(@TempDir Path root) throws Exception {
        String name = "test_" + UUID.randomUUID().toString().replace("-", "");
        Path engine = Files.createDirectory(root.resolve("MariaDB"));
        Path profileDir = Files.createDirectory(engine.resolve(name));
        Path metadata = profileDir.resolve("profile.json");
        Files.writeString(metadata, "{}");
        Path data = Files.createDirectory(root.resolve("data"));
        Path log = data.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME);
        MariadbProfile profile = mock(MariadbProfile.class);
        when(profile.getProfileName()).thenReturn(name);
        when(profile.getDataPath()).thenReturn(data);
        DefaultStyledDocument document = new DefaultStyledDocument();
        SystemConsoleSubscriber system = new SystemConsoleSubscriber(document, 5000, null);
        SystemLogger.getInstance().addSubscriber(system);
        try (MariaDBLogMonitor monitor = new MariaDBLogMonitor(engine, ignored -> profile)) {
            monitor.reconcile();
            Files.writeString(metadata, "{broken");
            monitor.reconcile();
            Files.writeString(log, "still-following\n");
            awaitText(document, "still-following");
            assertNotNull(NodeLoggerRegistry.get(LogScope.of(ModuleIds.DATABASE, ModuleIds.MARIADB, name)));
            Files.writeString(metadata, "{\"repaired\":true}");
            monitor.reconcile();
            Files.writeString(log, "after-repair\n", StandardOpenOption.APPEND);
            awaitText(document, "after-repair");
        } finally {
            SystemLogger.getInstance().removeSubscriber(system);
        }
    }

    private static void awaitText(DefaultStyledDocument document, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            SwingUtilities.invokeAndWait(() -> { });
            if (text(document).contains(expected)) return;
            Thread.sleep(20);
        }
        org.junit.jupiter.api.Assertions.fail("Timed out waiting for " + expected);
    }

    private static String text(DefaultStyledDocument document) throws Exception {
        return document.getText(0, document.getLength());
    }
}
