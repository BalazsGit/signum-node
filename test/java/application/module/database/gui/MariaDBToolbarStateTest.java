package application.module.database.gui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static application.module.database.gui.MariaDBServerTasks.State;

/**
 * Golden tests for the {@link MariaDBToolbar} (P1, plan §5): the Start/Stop/Restart
 * button enable matrix per instance state, the pending spinner placement, the
 * action delegation to the {@link MariaDBServerTasks} bridge, and the push
 * subscription — the node {@code NodeToolbarMaintenanceStateTest} parity for
 * the MariaDB toolbar.
 */
class MariaDBToolbarStateTest {

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    private static MariaDBToolbar createToolbar() throws Exception {
        final MariaDBToolbar[] holder = new MariaDBToolbar[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new MariaDBToolbar());
        SwingUtilities.invokeAndWait(() -> {
        });
        return holder[0];
    }

    private static MariaDBServerTasks attachedTasks(State state) {
        MariaDBServerTasks tasks = mock(MariaDBServerTasks.class);
        when(tasks.getState()).thenReturn(state);
        return tasks;
    }

    @Test
    void attachRejectsNull() throws Exception {
        MariaDBToolbar toolbar = createToolbar();
        try {
            assertThrows(IllegalArgumentException.class, () -> toolbar.attach(null));
        } finally {
            toolbar.dispose();
        }
    }

    @Test
    void enableMatrixPerState() throws Exception {
        MariaDBToolbar toolbar = createToolbar();
        try {
            // STOPPED → Start only (nothing installed yet).
            toolbar.updateButtonStates(State.STOPPED);
            assertTrue(toolbar.getStartButton().isEnabled());
            assertFalse(toolbar.getStopButton().isEnabled());
            assertFalse(toolbar.getRestartButton().isEnabled());

            // READY (installed, not running) → Start + Restart.
            toolbar.updateButtonStates(State.READY);
            assertTrue(toolbar.getStartButton().isEnabled());
            assertFalse(toolbar.getStopButton().isEnabled());
            assertTrue(toolbar.getRestartButton().isEnabled());

            // RUNNING → Stop + Restart.
            toolbar.updateButtonStates(State.RUNNING);
            assertFalse(toolbar.getStartButton().isEnabled());
            assertTrue(toolbar.getStopButton().isEnabled());
            assertTrue(toolbar.getRestartButton().isEnabled());

            // FAILED → Start + Restart (recovery), no Stop.
            toolbar.updateButtonStates(State.FAILED);
            assertTrue(toolbar.getStartButton().isEnabled());
            assertFalse(toolbar.getStopButton().isEnabled());
            assertTrue(toolbar.getRestartButton().isEnabled());

            for (State unknown : new State[]{State.PORT_IN_USE, State.UNVERIFIED}) {
                toolbar.updateButtonStates(unknown);
                assertFalse(toolbar.getStartButton().isEnabled());
                assertFalse(toolbar.getStopButton().isEnabled());
                assertFalse(toolbar.getRestartButton().isEnabled());
            }

            // Busy states → all disabled.
            for (State busy : new State[]{State.STARTING, State.STOPPING, State.RESTARTING}) {
                toolbar.updateButtonStates(busy);
                assertFalse(toolbar.getStartButton().isEnabled(), busy + ": Start must be disabled");
                assertFalse(toolbar.getStopButton().isEnabled(), busy + ": Stop must be disabled");
                assertFalse(toolbar.getRestartButton().isEnabled(), busy + ": Restart must be disabled");
            }
        } finally {
            toolbar.dispose();
        }
    }

    @Test
    void controlsFollowNodeToolbarOrder() throws Exception {
        MariaDBToolbar toolbar = createToolbar();
        try {
            assertEquals(toolbar.getStopButton(), toolbar.getComponent(0));
            assertEquals(toolbar.getStartButton(), toolbar.getComponent(1));
            assertEquals(toolbar.getRestartButton(), toolbar.getComponent(2));
        } finally {
            toolbar.dispose();
        }
    }

    @Test
    void spinnerFollowsTheInFlightAction() throws Exception {
        MariaDBToolbar toolbar = createToolbar();
        try {
            toolbar.updateButtonStates(State.STARTING);
            assertTrue(toolbar.isSpinnerRunning(), "the spinner must animate while starting");
            assertEquals(toolbar.getStartButton(), toolbar.spinnerHostButton(),
                    "the spinner must host on the Start button while starting");

            toolbar.updateButtonStates(State.STOPPING);
            assertTrue(toolbar.isSpinnerRunning());
            assertEquals(toolbar.getStopButton(), toolbar.spinnerHostButton());

            toolbar.updateButtonStates(State.RESTARTING);
            assertEquals(toolbar.getRestartButton(), toolbar.spinnerHostButton());

            // Leaving the busy states stops the animation.
            toolbar.updateButtonStates(State.RUNNING);
            assertFalse(toolbar.isSpinnerRunning());
            assertNull(toolbar.spinnerHostButton());
        } finally {
            toolbar.dispose();
        }
    }

    @Test
    void actionsDelegateToTheAttachedTasks() throws Exception {
        MariaDBToolbar toolbar = createToolbar();
        MariaDBServerTasks tasks = attachedTasks(State.STOPPED);
        try {
            toolbar.attach(tasks);
            toolbar.start();
            toolbar.stop();
            toolbar.restart();
            verify(tasks).start();
            verify(tasks).stop();
            verify(tasks).restart();
        } finally {
            toolbar.dispose();
        }
    }

    @Test
    void pushStateTransitionsDriveTheButtons() throws Exception {
        MariaDBToolbar toolbar = createToolbar();
        MariaDBServerTasks tasks = attachedTasks(State.STOPPED);
        try {
            toolbar.attach(tasks);
            assertTrue(toolbar.getStartButton().isEnabled(), "attached in STOPPED → Start enabled");

            // A pushed transition must re-render the matrix (push, no polling).
            when(tasks.getState()).thenReturn(State.RUNNING);
            toolbar.updateButtonStates(State.RUNNING);
            assertFalse(toolbar.getStartButton().isEnabled());
            assertTrue(toolbar.getStopButton().isEnabled());
        } finally {
            toolbar.dispose();
        }
    }
}