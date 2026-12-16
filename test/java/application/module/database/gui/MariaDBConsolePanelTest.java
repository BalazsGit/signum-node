package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.ConsoleFilterHeader;
import application.module.node.gui.SystemConsoleSubscriber;
import application.utils.config.ModuleIds;
import application.utils.gui.CustomDrawingComponent;
import application.utils.gui.console.ConsoleInputPanel;
import application.utils.gui.console.ConsolePanelConfiguration;
import application.utils.gui.console.UnifiedConsolePanel;
import application.utils.logging.NodeLoggerRegistry;
import application.utils.logging.ProfileLogger;
import application.utils.logging.SystemLogger;
import application.utils.logging.event.LevelFilter;
import application.utils.logging.event.LogLevel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import javax.swing.JPanel;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for the {@link MariaDBConsolePanel} (P2, plan §3.3): the lifecycle
 * output sink (push from the {@link MariaDBServerTasks} bridge), the sink
 * semantics (append / clear / trim / dispose), the command-input delegation to
 * the {@code MariadbProfile} SSOT, the honest daemon-severity levels, and the
 * profile log-bus registration (node P8/F1 parity).
 */
class MariaDBConsolePanelTest {

    @TempDir
    Path tempDir;

    private MariadbProfile profile;
    private MariaDBConsolePanel console;
    private MariaDBServerTasks tasks;

    @BeforeEach
    void setUp() throws Exception {
        profile = mock(MariadbProfile.class);
        // The console's log bus is keyed by (module, profile name) — the mock
        // must carry a name (a fresh one per test keeps the buses isolated).
        when(profile.getProfileName()).thenReturn("console-test-profile");
        when(profile.getDataPath()).thenReturn(tempDir);
        AtomicReference<MariaDBConsolePanel> holder = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> holder.set(new MariaDBConsolePanel(profile)));
        console = holder.get();
        tasks = new MariaDBServerTasks(profile);
    }

    @AfterEach
    void tearDown() {
        console.dispose();
    }

    // ── sink semantics ───────────────────────────────────────────────────────

    @Test
    void appendLineAndClear() throws Exception {
        console.appendLine("hello");
        awaitSinkText(console, "hello", 5000);
        assertTrue(console.getText().contains("hello"), "the appended line is visible");

        SwingUtilities.invokeAndWait(console::clear);
        flushEdt();
        assertEquals("", console.getText(), "clear empties the sink");
    }

    @Test
    void sinkTrimsToLimit() throws Exception {
        // Create on the EDT (like the panel under test in setUp) so the shared
        // console's batch/scroll wiring is identical to the active-path console.
        AtomicReference<MariaDBConsolePanel> holder = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> holder.set(new MariaDBConsolePanel(profile, 100)));
        MariaDBConsolePanel small = holder.get();
        try {
            for (int i = 0; i < 150; i++) {
                small.appendLine("line-" + i);
            }
            // The shared console batcher flushes asynchronously; wait for the newest
            // line to land (which also means the trim has run).
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline && !small.getText().contains("line-149")) {
                flushEdt();
                Thread.sleep(20);
            }
            flushEdt();
            String[] lines = small.getText().split("\n");
            assertTrue(lines.length <= 100, "the sink is bounded by maxLines (kept " + lines.length + ")");
            assertTrue(lines.length > 0 && lines[lines.length - 1].contains("line-149"), "the newest lines survive the trim");
            assertFalse(small.getText().contains("line-0\n"), "the oldest lines are trimmed");
        } finally {
            small.dispose();
        }
    }

    @Test
    void disposeDropsAppends() throws Exception {
        console.dispose();
        console.appendLine("after-dispose");
        flushEdt();
        assertFalse(console.getText().contains("after-dispose"),
                "a disposed console drops late output");
    }

    // ── lifecycle output (tasks bridge sink) ─────────────────────────────────

    @Test
    void attachRejectsNullAndDoublesAreNoOps() throws Exception {
        console.attach(null); // must be a silent no-op
        console.attach(tasks);
        console.attach(tasks); // re-attach: no duplicate subscription
        assertFalse(tasks.isBusy());
    }

    @Test
    void attachStreamsLifecycleStateTransitions() throws Exception {
        // stopped profile: not running, not installed → STOPPED baseline.
        when(profile.isInstanceRunning()).thenReturn(false);
        when(profile.isStartable()).thenReturn(false);
        // start() → ensureInstanceRunning (mock void) → success → RUNNING.
        when(profile.isInstanceRunning()).thenAnswer(inv -> true);

        console.attach(tasks);
        tasks.start();
        awaitState(tasks, MariaDBServerTasks.State.RUNNING, 10_000);
        // The listener broadcast is delivered on the EDT (the P1 listener
        // contract) — wait for the sink lines rather than assuming one flush.
        awaitSinkText(console, "[state] STARTING", 5_000);
        awaitSinkText(console, "RUNNING", 5_000);

        String text = console.getText();
        assertTrue(text.contains("[state] STARTING"), "the STARTING transition reaches the sink");
        assertTrue(text.contains("RUNNING"), "the RUNNING transition reaches the sink");
    }

    // ── command input (MariadbProfile SSOT) ─────────────────────────────────

    @Test
    void commandPromptMatchesNodeConsole() throws Exception {
        // P2a: the MariaDB console reuses the Node's ConsoleInputPanel verbatim
        // (via UnifiedConsolePanel), so its prompt is identical to a fresh Node
        // console input by construction — no cloned lookalike.
        SwingUtilities.invokeAndWait(() -> {
            ConsoleInputPanel mariaInput = console.getUnifiedPanel().getInputPanel();
            org.junit.jupiter.api.Assertions.assertInstanceOf(ConsoleInputPanel.class, mariaInput);
            CustomDrawingComponent mariaPrompt = org.junit.jupiter.api.Assertions.assertInstanceOf(
                    CustomDrawingComponent.class,
                    ((BorderLayout) mariaInput.getLayout()).getLayoutComponent(BorderLayout.WEST));
            ConsoleInputPanel nodeInput = new ConsoleInputPanel();
            CustomDrawingComponent nodePrompt = (CustomDrawingComponent)
                    ((BorderLayout) nodeInput.getLayout()).getLayoutComponent(BorderLayout.WEST);
            assertEquals(nodePrompt.getDrawing(), mariaPrompt.getDrawing());
            assertEquals(nodePrompt.getPreferredSize(), mariaPrompt.getPreferredSize());
            assertEquals(nodePrompt.getToolTipText(), mariaPrompt.getToolTipText());
        });
    }

    @Test
    void sendCommandDelegatesToProfileAndStreamsOutput() throws Exception {
        doAnswer(inv -> {
            DatabaseConfigurationUtils.ProgressListener l = inv.getArgument(1);
            l.onLog("OK");
            return null;
        }).when(profile).runClientCommand(anyString(), any(DatabaseConfigurationUtils.ProgressListener.class));

        String secret = "do-not-log-this-password";
        String command = "CREATE USER 'example'@'localhost' IDENTIFIED BY '" + secret + "'";
        console.sendCommand("  " + command + "  ");

        verify(profile, timeout(3000)).runClientCommand(org.mockito.ArgumentMatchers.eq(command),
                any(DatabaseConfigurationUtils.ProgressListener.class));
        // The shared console batcher flushes asynchronously; wait for the sink.
        awaitSinkText(console, "MariaDB client command submitted", 5000);
        awaitSinkText(console, "OK", 5000);
        String text = console.getText();
        assertFalse(text.contains(command), "arbitrary SQL is never echoed into searchable console output");
        assertFalse(text.contains(secret), "credentials embedded in SQL are never echoed into the console");
        assertTrue(text.contains("OK"), "the command output streams into the sink");
    }

    @Test
    void sendCommandIgnoresBlank() throws Exception {
        console.sendCommand("   ");
        flushEdt();
        assertFalse(console.getText().contains(">"), "blank commands are not sent or echoed");
    }

    // ── daemon log following ─────────────────────────────────────────────────

    @Test
    void followsHistoryAndPartialUtf8WithoutReplayingAfterClear() throws Exception {
        Path log = tempDir.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME);
        Files.writeString(log, "old server line\n");
        console.attach(tasks);
        awaitSinkText(console, "old server line", 5000);
        SwingUtilities.invokeAndWait(console::clear);
        byte[] line = "élő sor\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(log, java.util.Arrays.copyOfRange(line, 0, 1),
                java.nio.file.StandardOpenOption.APPEND);
        Thread.sleep(700);
        Files.write(log, java.util.Arrays.copyOfRange(line, 1, line.length),
                java.nio.file.StandardOpenOption.APPEND);
        awaitSinkText(console, "élő sor", 5000);
        assertFalse(console.getText().contains("old server line"));
        assertEquals(1, console.getText().split("élő sor", -1).length - 1);
    }

    @Test
    void followsCreatedTruncatedAndReplacedLogsAndDetaches() throws Exception {
        Path log = tempDir.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME);
        console.attach(tasks);
        Files.writeString(log, "original server output with extra length\n");
        awaitSinkText(console, "original server output", 5000);
        Files.writeString(log, "short\n");
        awaitSinkText(console, "short", 5000);
        Path replacement = tempDir.resolve("replacement.log");
        Files.writeString(replacement, "rotated server output\n");
        Files.move(replacement, log, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        awaitSinkText(console, "rotated server output", 5000);
        console.dispose();
        tasks.start();
        Files.writeString(log, "after disposal\n", java.nio.file.StandardOpenOption.APPEND);
        Thread.sleep(700);
        flushEdt();
        assertFalse(console.getText().contains("after disposal"));
        assertFalse(console.getText().contains("[state] STARTING"));
    }

    @Test
    void daemonCallbackAndFileDoNotDuplicateOutput() throws Exception {
        Path log = tempDir.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME);
        doAnswer(inv -> {
            DatabaseConfigurationUtils.ProgressListener listener = inv.getArgument(0);
            Files.writeString(log, "unique daemon line\n");
            listener.onDaemonLog("unique daemon line");
            return null;
        }).when(profile).ensureInstanceRunning(any());
        console.attach(tasks);
        tasks.start();
        awaitSinkText(console, "unique daemon line", 5000);
        Thread.sleep(700);
        flushEdt();
        assertEquals(1, console.getText().split("unique daemon line", -1).length - 1);
    }

    @Test
    void logFollowingIsOffEdtAndIsolatedBetweenProfiles() throws Exception {
        Path otherDirectory = Files.createDirectory(tempDir.resolve("other"));
        Files.writeString(tempDir.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME), "first profile only\n");
        Files.writeString(otherDirectory.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME), "second profile only\n");
        java.util.concurrent.CountDownLatch checked = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean readOnEdt = new java.util.concurrent.atomic.AtomicBoolean();
        when(profile.getDataPath()).thenAnswer(invocation -> {
            readOnEdt.set(SwingUtilities.isEventDispatchThread());
            checked.countDown();
            return tempDir;
        });
        MariadbProfile other = mock(MariadbProfile.class);
        when(other.getProfileName()).thenReturn("console-other-profile");
        when(other.getDataPath()).thenReturn(otherDirectory);
        MariaDBConsolePanel otherConsole = new MariaDBConsolePanel(other);
        try {
            console.attach(tasks);
            otherConsole.attach(new MariaDBServerTasks(other));
            assertTrue(checked.await(5, java.util.concurrent.TimeUnit.SECONDS));
            awaitSinkText(console, "first profile only", 5000);
            awaitSinkText(otherConsole, "second profile only", 5000);
            assertFalse(readOnEdt.get());
            assertFalse(console.getText().contains("second profile only"));
            assertFalse(otherConsole.getText().contains("first profile only"));
        } finally {
            otherConsole.dispose();
        }
    }

    // ── honest levels + log bus (P2a, plan §3.1.1 + node P8/F1 parity) ──────

    @Test
    void levelFilterHidesInfoAndKeepsErrorDaemonLines() throws Exception {
        // The daemon stream's levels are REAL: the [ERROR]/[Warning] markers of
        // the daemon log lines drive them. An ERROR-only filter must hide the
        // plain (INFO) daemon line and keep the [ERROR] one.
        Path log = tempDir.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME);
        SwingUtilities.invokeAndWait(() -> {
            ConsoleFilterHeader header = console.getUnifiedPanel().getFilterHeader();
            assertNotNull(header, "the filter header must exist");
            header.setSelectedLevels(EnumSet.of(LogLevel.ERROR));
        });
        console.attach(tasks);
        Files.writeString(log, "plain daemon line\n2026-01-01 00:00:00 0 [ERROR] bad thing\n");
        awaitSinkText(console, "bad thing", 5000);
        Thread.sleep(300);
        assertTrue(console.getText().contains("bad thing"), "the [ERROR] daemon line survives the ERROR-only filter");
        assertFalse(console.getText().contains("plain daemon line"),
                "an unmarked (INFO) daemon line is hidden by the ERROR-only filter");
    }

    @Test
    void changingLevelsInvalidatesAlreadyQueuedBatchesWithoutDuplicatingLines() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            console.appendLine("queued-info");
            console.appendError("queued-error");
            console.getSubscriber().flush();
            console.getUnifiedPanel().getFilterHeader().setSelectedLevels(EnumSet.of(LogLevel.ERROR));
        });
        flushEdt();
        assertFalse(console.getText().contains("queued-info"));
        assertEquals(1, console.getText().split("queued-error", -1).length - 1);

        SwingUtilities.invokeAndWait(() -> console.getUnifiedPanel().getFilterHeader()
                .setSelectedLevels(EnumSet.allOf(LogLevel.class)));
        flushEdt();
        assertEquals(1, console.getText().split("queued-info", -1).length - 1);
        assertEquals(1, console.getText().split("queued-error", -1).length - 1);
    }

    @Test
    void clearDiscardsAlreadyScheduledBatchesButKeepsNewLines() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            console.appendLine("before-clear");
            console.getSubscriber().flush();
            console.clear();
            console.appendLine("after-clear");
            console.getSubscriber().flush();
        });
        flushEdt();
        assertFalse(console.getText().contains("before-clear"));
        assertEquals(1, console.getText().split("after-clear", -1).length - 1);
    }

    @Test
    void profileAndSystemFiltersIndependentlyRestoreHiddenDaemonLines() throws Exception {
        AtomicReference<UnifiedConsolePanel> holder = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            UnifiedConsolePanel panel = new UnifiedConsolePanel(
                    ConsolePanelConfiguration.systemConsole().withMaxLines(5000), SystemConsoleSubscriber.class);
            panel.getFilterHeader().setSelectedLevels(EnumSet.of(LogLevel.INFO));
            holder.set(panel);
        });
        UnifiedConsolePanel systemPanel = holder.get();
        StyledDocument document = systemPanel.getTextPane().getStyledDocument();
        SystemConsoleSubscriber system = (SystemConsoleSubscriber) systemPanel.getSubscriber();
        SystemLogger.getInstance().addSubscriber(system);
        try {
            SwingUtilities.invokeAndWait(() -> console.getUnifiedPanel().getFilterHeader()
                    .setSelectedLevels(EnumSet.of(LogLevel.ERROR)));
            console.attach(tasks);
            Files.writeString(tempDir.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME),
                    "profile-filter-info-unique\n2026-01-01 00:00:00 0 [ERROR] profile-filter-error-unique\n");
            awaitSinkText(console, "profile-filter-error-unique", 5000);
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline
                    && !document.getText(0, document.getLength()).contains("profile-filter-info-unique")) {
                flushEdt();
                Thread.sleep(20);
            }
            String systemText = document.getText(0, document.getLength());
            assertTrue(systemText.contains("profile-filter-info-unique"));
            assertFalse(systemText.contains("profile-filter-error-unique"));
            assertFalse(console.getText().contains("profile-filter-info-unique"));

            DefaultStyledDocument replayDocument = new DefaultStyledDocument();
            SystemConsoleSubscriber replay = new SystemConsoleSubscriber(replayDocument, 5000,
                    LevelFilter.including(LogLevel.INFO));
            SystemLogger.getInstance().addSubscriber(replay);
            try {
                SwingUtilities.invokeAndWait(() -> {
                    console.getUnifiedPanel().getFilterHeader().setSelectedLevels(EnumSet.allOf(LogLevel.class));
                    systemPanel.getFilterHeader().setSelectedLevels(EnumSet.allOf(LogLevel.class));
                    replay.setFilter(null);
                });
                systemText = document.getText(0, document.getLength());
                assertTrue(systemText.contains("profile-filter-error-unique"));
                assertTrue(replayDocument.getText(0, replayDocument.getLength())
                        .contains("profile-filter-error-unique"));
                assertTrue(console.getText().contains("profile-filter-info-unique"));
            } finally {
                SystemLogger.getInstance().removeSubscriber(replay);
            }
        } finally {
            SystemLogger.getInstance().removeSubscriber(system);
            systemPanel.dispose();
        }
    }

    @Test
    void consoleLinesReachTheProfileLogBus() throws Exception {
        // Node P8/F1 parity: every console line flows through the profile's
        // ProfileLogger ("database.<profile>") — the registry holds the bus and
        // the forward is what delivers the line to the System Console.
        ProfileLogger bus = NodeLoggerRegistry.get(application.utils.logging.LogScope.of(
                ModuleIds.DATABASE, ModuleIds.MARIADB, "console-test-profile"));
        assertNotNull(bus, "the console registers its profile in the log bus registry");
        console.appendLine("bus-line-123");
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline && !console.getText().contains("bus-line-123")) {
            flushEdt();
            Thread.sleep(20);
        }
        assertTrue(console.getText().contains("bus-line-123"), "the line reaches the GUI sink via the bus");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
        });
    }

    private static void awaitState(MariaDBServerTasks tasks, MariaDBServerTasks.State target,
            long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (target == tasks.getState()) {
                return;
            }
            Thread.sleep(20);
        }
        org.junit.jupiter.api.Assertions.fail("timed out waiting for state " + target
                + " (current: " + tasks.getState() + ")");
    }

    /**
     * Waits until the console sink contains the expected fragment — the
     * listener broadcast is delivered on the EDT, so a single flush may not
     * have run yet.
     */
    private static void awaitSinkText(MariaDBConsolePanel console, String fragment, long timeoutMs)
            throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (console.getText().contains(fragment)) {
                return;
            }
            flushEdt();
            Thread.sleep(20);
        }
        org.junit.jupiter.api.Assertions.fail("timed out waiting for sink text containing '" + fragment
                + "' (sink: " + console.getText() + ")");
    }
}