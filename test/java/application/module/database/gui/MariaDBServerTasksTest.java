package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static application.module.database.gui.MariaDBServerTasks.State;

/**
 * Golden tests for the {@link MariaDBServerTasks} background-task bridge
 * (P1, plan §5): the Start/Stop/Restart delegation to the
 * {@link MariadbProfile} lifecycle SSOT, the pushed state transitions
 * (stopped→starting→running, stopped→stopping→ready/stopped, failure→failed)
 * and the busy guard — all verified headless with a mocked profile, exactly
 * the contract the legacy modal workers made untestable.
 */
class MariaDBServerTasksTest {

    private static final long TIMEOUT_MS = 10_000L;

    private static MariadbProfile profile(String name) throws IOException {
        MariadbProfile profile = mock(MariadbProfile.class);
        when(profile.getProfileName()).thenReturn(name);
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.STOPPED);
        return profile;
    }

    private static boolean awaitState(MariaDBServerTasks tasks, State expected, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (tasks.getState() == expected) {
                return true;
            }
            Thread.sleep(25);
        }
        return tasks.getState() == expected;
    }

    @Test
    void constructorRejectsNullProfile() {
        assertThrows(IllegalArgumentException.class, () -> new MariaDBServerTasks(null));
    }

    @Test
    void refreshDerivesStoppedWhenNotInstalled() throws Exception {
        MariaDBServerTasks tasks = new MariaDBServerTasks(profile("golden-refresh"));
        tasks.refresh();
        assertEquals(State.STOPPED, tasks.getState());
    }

    @Test
    void refreshDerivesReadyWhenInstalled() throws Exception {
        MariadbProfile profile = profile("golden-ready");
        when(profile.isStartable()).thenReturn(true);
        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.refresh();
        assertEquals(State.READY, tasks.getState());
    }

    @Test
    void refreshDerivesRunningWhenInstanceResponds() throws Exception {
        MariadbProfile profile = profile("golden-running");
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.RUNNING);
        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.refresh();
        assertEquals(State.RUNNING, tasks.getState());
    }

    @Test
    void refreshReportsPortConflictWithoutStartingTheServer() throws Exception {
        MariadbProfile profile = profile("conflict");
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.PORT_IN_USE);
        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.refresh();
        assertEquals(State.PORT_IN_USE, tasks.getState());
        org.mockito.Mockito.verify(profile, org.mockito.Mockito.never()).ensureInstanceRunning(any());
    }

    @Test
    void refreshReportsUnverifiableServerOrInspectionFailure() throws Exception {
        MariadbProfile profile = profile("unknown");
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.UNVERIFIED)
                .thenThrow(new IOException("configuration unavailable"));
        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.refresh();
        assertEquals(State.UNVERIFIED, tasks.getState());
        tasks.refresh();
        assertEquals(State.UNVERIFIED, tasks.getState());
        assertEquals("configuration unavailable", tasks.getLastError());
    }

    @Test
    void slowRefreshDoesNotOverwriteANewerStart() throws Exception {
        MariadbProfile profile = profile("slow-refresh");
        CountDownLatch inspecting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(profile.inspectInstance()).thenAnswer(invocation -> {
            inspecting.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return MariadbProfile.InstanceStatus.PORT_IN_USE;
        });
        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        Thread refresher = new Thread(tasks::refresh);
        refresher.start();
        try {
            assertTrue(inspecting.await(5, TimeUnit.SECONDS));
            tasks.start();
            assertTrue(awaitState(tasks, State.RUNNING, TIMEOUT_MS));
        } finally {
            release.countDown();
            refresher.join(5000);
        }
        assertEquals(State.RUNNING, tasks.getState());
    }

    @Test
    void startDelegatesToEnsureInstanceRunningAndPushesRunning() throws Exception {
        MariadbProfile profile = profile("golden-start");
        doAnswer(invocation -> {
            DatabaseConfigurationUtils.ProgressListener listener = invocation.getArgument(0);
            if (listener != null) {
                listener.onProgress("Starting MariaDB instance...", 42);
                listener.onLog("mariadbd: ready");
            }
            return null;
        }).when(profile).ensureInstanceRunning(any());

        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        AtomicInteger lastPercent = new AtomicInteger();
        java.util.List<String> logs = new java.util.ArrayList<>();
        tasks.addListener(new MariaDBServerTasks.Listener() {
            @Override
            public void onStateChanged(MariaDBServerTasks.State previous, MariaDBServerTasks.State current) {
                // not asserted in this test
            }

            @Override
            public void onProgress(String message, int percent) {
                lastPercent.set(percent);
            }

            @Override
            public void onLog(String line) {
                logs.add(line);
            }
        });

        tasks.start();
        assertTrue(awaitState(tasks, State.RUNNING, TIMEOUT_MS),
                "expected RUNNING, got " + tasks.getState());

        verify(profile).ensureInstanceRunning(any());
        assertEquals(42, lastPercent.get());
        assertTrue(logs.contains("mariadbd: ready"));
        assertFalse(tasks.isBusy());
        assertNull(tasks.getLastError());
    }

    @Test
    void stopDelegatesToStopInstanceAndDerivesReady() throws Exception {
        MariadbProfile profile = profile("golden-stop-ready");
        // Emulate the real side effect: the instance is running until the
        // (successful) stop, then the port probe must fail.
        java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean(true);
        when(profile.inspectInstance()).thenAnswer(invocation -> running.get()
                ? MariadbProfile.InstanceStatus.RUNNING : MariadbProfile.InstanceStatus.STOPPED);
        when(profile.isStartable()).thenReturn(true);
        doAnswer(invocation -> {
            running.set(false);
            return null;
        }).when(profile).stopInstance(any());

        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.refresh();
        assertEquals(State.RUNNING, tasks.getState());

        tasks.stop();
        assertTrue(awaitState(tasks, State.READY, TIMEOUT_MS),
                "expected READY (installed profile), got " + tasks.getState());

        verify(profile).stopInstance(any());
        assertFalse(tasks.isBusy());
    }

    @Test
    void stopOfNotInstalledProfileDerivesStopped() throws Exception {
        MariadbProfile profile = profile("golden-stop-stopped");
        doAnswer(invocation -> null).when(profile).stopInstance(any());

        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.stop();
        assertTrue(awaitState(tasks, State.STOPPED, TIMEOUT_MS),
                "expected STOPPED (not installed), got " + tasks.getState());

        verify(profile).stopInstance(any());
    }

    @Test
    void restartDelegatesToRestartInstanceAndPushesRunning() throws Exception {
        MariadbProfile profile = profile("golden-restart");
        doAnswer(invocation -> null).when(profile).restartInstance(any());

        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.restart();
        assertTrue(awaitState(tasks, State.RUNNING, TIMEOUT_MS),
                "expected RUNNING, got " + tasks.getState());

        verify(profile).restartInstance(any());
    }

    @Test
    void failedStartPushesFailedStateWithLastError() throws Exception {
        MariadbProfile profile = profile("golden-fail");
        doThrow(new IOException("mariadbd: access denied"))
                .when(profile).ensureInstanceRunning(any());

        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.start();
        assertTrue(awaitState(tasks, State.FAILED, TIMEOUT_MS),
                "expected FAILED, got " + tasks.getState());

        assertEquals("mariadbd: access denied", tasks.getLastError());
        assertFalse(tasks.isBusy());
    }

    @Test
    void busyGuardIgnoresFurtherActionsWhileOneIsInFlight() throws Exception {
        MariadbProfile profile = profile("golden-busy");
        CountDownLatch hold = new CountDownLatch(1);
        AtomicInteger invocations = new AtomicInteger();
        doAnswer(invocation -> {
            invocations.incrementAndGet();
            hold.await(10, TimeUnit.SECONDS);
            return null;
        }).when(profile).ensureInstanceRunning(any());

        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        tasks.start();
        assertEquals(State.STARTING, tasks.getState());
        assertTrue(tasks.isBusy());

        // While the start is in flight every other action must be ignored.
        tasks.start();
        tasks.stop();
        tasks.restart();
        tasks.refresh();

        hold.countDown();
        assertTrue(awaitState(tasks, State.RUNNING, TIMEOUT_MS),
                "expected RUNNING after release, got " + tasks.getState());
        assertEquals(1, invocations.get(), "the in-flight action must run exactly once");
    }

    @Test
    void stateListenersAreNotifiedOnTransitions() throws Exception {
        MariadbProfile profile = profile("golden-listeners");
        doAnswer(invocation -> null).when(profile).ensureInstanceRunning(any());

        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        AtomicInteger transitions = new AtomicInteger();
        MariaDBServerTasks.Listener listener = (previous, current) -> transitions.incrementAndGet();
        tasks.addListener(listener);

        tasks.start();
        assertTrue(awaitState(tasks, State.RUNNING, TIMEOUT_MS));
        // STOPPED → STARTING → RUNNING (the outcome broadcast is delivered on
        // the EDT — wait for it rather than asserting immediately).
        assertTrue(awaitCount(transitions, 2, TIMEOUT_MS),
                "expected 2 transitions, got " + transitions.get());

        tasks.removeListener(listener);
        tasks.stop();
        assertTrue(awaitState(tasks, State.STOPPED, TIMEOUT_MS));
        awaitCount(transitions, 2, TIMEOUT_MS); // absorb the in-flight EDT broadcast
        assertEquals(2, transitions.get(), "a removed listener must not be notified");
    }

    /**
     * Waits until the counter reaches the expected value (pumping the EDT —
     * the listener broadcasts are delivered there and may lag behind the
     * worker-thread state commit).
     *
     * @param counter  the counter to watch
     * @param expected the expected (minimum) value
     * @param timeoutMs the maximum time to wait
     * @return true when the counter reached the expected value
     */
    private static boolean awaitCount(AtomicInteger counter, int expected, long timeoutMs)
            throws InterruptedException, java.lang.reflect.InvocationTargetException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (counter.get() >= expected) {
                return true;
            }
            SwingUtilities.invokeAndWait(() -> {
            });
            Thread.sleep(25);
        }
        return counter.get() >= expected;
    }
}