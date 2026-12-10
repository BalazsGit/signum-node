package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * the {@code MariadbProfile} SSOT, and the daemon log tail reader.
 */
class MariaDBConsolePanelTest {

    @TempDir
    static Path tempDir;

    private MariadbProfile profile;
    private MariaDBConsolePanel console;
    private MariaDBServerTasks tasks;

    @BeforeEach
    void setUp() throws Exception {
        profile = mock(MariadbProfile.class);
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
        flushEdt();
        assertTrue(console.getText().contains("hello"), "the appended line is visible");

        console.clear();
        flushEdt();
        assertEquals("", console.getText(), "clear empties the sink");
    }

    @Test
    void sinkTrimsToLimit() throws Exception {
        MariaDBConsolePanel small = new MariaDBConsolePanel(profile, 100);
        try {
            for (int i = 0; i < 150; i++) {
                small.appendLine("line-" + i);
            }
            flushEdt();
            String[] lines = small.getText().split("\n");
            assertEquals(100, lines.length, "the sink keeps at most maxLines lines");
            assertTrue(lines[lines.length - 1].contains("line-149"), "the newest lines survive the trim");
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
        when(profile.isReady()).thenReturn(false);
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
    void sendCommandDelegatesToProfileAndStreamsOutput() throws Exception {
        doAnswer(inv -> {
            DatabaseConfigurationUtils.ProgressListener l = inv.getArgument(1);
            l.onLog("OK");
            return null;
        }).when(profile).runClientCommand(anyString(), any(DatabaseConfigurationUtils.ProgressListener.class));

        console.sendCommand("  SHOW STATUS  ");

        verify(profile, timeout(3000)).runClientCommand(org.mockito.ArgumentMatchers.eq("SHOW STATUS"),
                any(DatabaseConfigurationUtils.ProgressListener.class));
        flushEdt();
        String text = console.getText();
        assertTrue(text.contains("> SHOW STATUS"), "the command is echoed with the '> ' prefix");
        assertTrue(text.contains("OK"), "the command output streams into the sink");
    }

    @Test
    void sendCommandIgnoresBlank() throws Exception {
        console.sendCommand("   ");
        flushEdt();
        assertFalse(console.getText().contains(">"), "blank commands are not sent or echoed");
    }

    // ── daemon log tail ──────────────────────────────────────────────────────

    @Test
    void loadLogTailReportsMissingFile() throws Exception {
        int appended = console.loadLogTail(10);
        flushEdt();
        assertEquals(0, appended, "no file → no lines");
        assertTrue(console.getText().contains("[tail]"), "a tail marker explains the situation");
    }

    @Test
    void loadLogTailReadsLastNLines() throws Exception {
        Path log = tempDir.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME);
        List<String> lines = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            lines.add("daemon-line-" + i);
        }
        Files.write(log, lines);

        int appended = console.loadLogTail(3);
        flushEdt();

        assertEquals(3, appended, "exactly the requested tail size is appended");
        String text = console.getText();
        assertTrue(text.contains("daemon-line-10"), "the newest lines are present");
        assertFalse(text.contains("daemon-line-1\n"), "lines before the tail window are not appended");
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