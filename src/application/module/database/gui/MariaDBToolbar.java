package application.module.database.gui;

import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.HoverScaleIcon;
import application.utils.gui.IconFontCache;
import application.utils.gui.SpinnerIcon;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.FlowLayout;

/**
 * The Start / Stop / Restart action toolbar of a MariaDB profile panel — the
 * MariaDB counterpart of the node's {@code NodeToolbar} (plan §5 P1).
 * <p>
 * All three actions delegate to the profile's {@link MariaDBServerTasks}
 * bridge (single SSOT; the three duplicated monolith workers are gone), and
 * the button enable state is driven by the <b>pushed</b> instance state —
 * the toolbar subscribes via {@link #attach(MariaDBServerTasks)} and never
 * polls.
 * </p>
 * <p>
 * Enable matrix (documented in {@code MariaDBToolbarStateTest}):
 * <pre>
 *   STOPPED      → Start; (Stop, Restart — nothing installed yet)
 *   READY        → Start, Restart; (Stop — not running)
 *   RUNNING      → Stop, Restart; (Start — already running)
 *   FAILED       → Start, Retry; (Stop — not running)
 *   busy states  → all disabled + spinner on the in-flight button
 * </pre>
 * </p>
 */
@SuppressWarnings("serial")
public class MariaDBToolbar extends JPanel {

    private static final int BUTTON_GAP = 8;
    /** Vertical inset of a toolbar icon button (NodeToolbar parity: 2 px). */
    private static final int BUTTON_INSET_Y = 2;
    /** Horizontal inset of a toolbar icon button (NodeToolbar parity: 6 px). */
    private static final int BUTTON_INSET_X = 6;

    private final JButton startButton;
    private final JButton stopButton;
    private final JButton restartButton;

    private MariaDBServerTasks tasks;

    /** Spinner animation for the in-flight action (node {@code NodeToolbar} parity). */
    private Timer spinnerTimer;
    private SpinnerIcon spinnerIcon;
    private JButton spinnerHost;

    public MariaDBToolbar() {
        setLayout(new FlowLayout(FlowLayout.LEFT, BUTTON_GAP, 0));
        setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
        setOpaque(true);

        startButton = createActionButton(DatabaseActionIcon.START,
                "Start the MariaDB instance", this::start);
        stopButton = createActionButton(DatabaseActionIcon.STOP,
                "Stop the MariaDB instance", this::stop);
        restartButton = createActionButton(DatabaseActionIcon.RESTART,
                "Restart the MariaDB instance", this::restart);

        add(stopButton);
        add(startButton);
        add(restartButton);

        updateButtonStates(MariaDBServerTasks.State.STOPPED);
    }

    /**
     * Creates an icon-only action button in the node toolbar's style
     * ({@code NodeToolbar.createIconButton} parity): transparent — no content
     * area fill, no background — the standard 2/6 px inset border, and the
     * shared grow-on-hover effect ({@link HoverScaleIcon}: the glyph grows
     * ~40% on rollover, the colour is unchanged, and no layout shift).
     */
    private JButton createActionButton(DatabaseActionIcon icon, String tooltip, Runnable action) {
        JButton button = new JButton();
        installActionIcon(button, icon, GuiConstants.getToolBarIconSize());
        button.setToolTipText(tooltip);
        button.setFocusPainted(false);
        button.setBorder(BorderFactory.createEmptyBorder(
                BUTTON_INSET_Y, BUTTON_INSET_X, BUTTON_INSET_Y, BUTTON_INSET_X));
        button.setOpaque(false);
        button.setContentAreaFilled(false);
        button.addActionListener(e -> action.run());
        return button;
    }

    /** Installs the normal + grown-hover icon pair of an action (node parity). */
    private static void installActionIcon(JButton button, DatabaseActionIcon icon, float iconSize) {
        Color color = icon.color();
        HoverScaleIcon.install(button,
                IconFontCache.buildIcon(icon.glyph(), iconSize, color),
                IconFontCache.buildIcon(icon.glyph(), iconSize * HoverScaleIcon.DEFAULT_SCALE, color));
    }

    /**
     * Binds this toolbar to the given tasks bridge: subscribes to the state
     * pushes and renders the current state. Re-attaching replaces the
     * previous subscription.
     *
     * @param tasks the tasks bridge to drive this toolbar (never null)
     * @throws IllegalArgumentException if {@code tasks} is null
     */
    public void attach(MariaDBServerTasks tasks) {
        if (tasks == null) {
            throw new IllegalArgumentException("tasks must not be null");
        }
        if (this.tasks != null) {
            this.tasks.removeListener(stateListener);
        }
        this.tasks = tasks;
        tasks.addListener(stateListener);
        updateButtonStates(tasks.getState());
    }

    private final MariaDBServerTasks.Listener stateListener = new MariaDBServerTasks.Listener() {
        @Override
        public void onStateChanged(MariaDBServerTasks.State previous, MariaDBServerTasks.State current) {
            SwingUtilities.invokeLater(() -> updateButtonStates(current));
        }
    };

    /** Starts the instance (delegates to the attached tasks bridge). */
    public void start() {
        if (tasks != null) {
            tasks.start();
        }
    }

    /** Stops the instance (delegates to the attached tasks bridge). */
    public void stop() {
        if (tasks != null) {
            tasks.stop();
        }
    }

    /** Restarts the instance (delegates to the attached tasks bridge). */
    public void restart() {
        if (tasks != null) {
            tasks.restart();
        }
    }

    /**
     * Renders the button enable matrix + spinner for the given instance state
     * (the SSOT of the toolbar appearance; node {@code NodeToolbar.updateButtonStates}
     * parity). Safe to call from the EDT; no-op-safe for unknown states.
     *
     * @param state the current instance state (never null)
     */
    public void updateButtonStates(MariaDBServerTasks.State state) {
        float iconSize = GuiConstants.getToolBarIconSize();
        switch (state) {
            case RUNNING -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                startButton.setEnabled(false);
                startButton.setToolTipText("The MariaDB instance is already running");
                stopButton.setEnabled(true);
                stopButton.setToolTipText("Stop the MariaDB instance");
                restartButton.setEnabled(true);
                restartButton.setToolTipText("Restart the MariaDB instance");
            }
            case FAILED -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                startButton.setEnabled(true);
                startButton.setToolTipText("Start the MariaDB instance (last attempt failed)");
                stopButton.setEnabled(false);
                stopButton.setToolTipText("Start the MariaDB instance first");
                restartButton.setEnabled(true);
                restartButton.setToolTipText("Restart the MariaDB instance");
            }
            case PORT_IN_USE, UNVERIFIED -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                String reason = state == MariaDBServerTasks.State.PORT_IN_USE
                        ? "Another MariaDB data directory is using this port"
                        : "The server identity could not be verified; check the port and administrator credentials";
                for (JButton button : new JButton[]{startButton, stopButton, restartButton}) {
                    button.setEnabled(false);
                    button.setToolTipText(reason);
                }
            }
            case STARTING -> {
                startSpinnerOn(startButton);
                allBusyButtons(iconSize, "Starting the MariaDB instance...");
            }
            case STOPPING -> {
                startSpinnerOn(stopButton);
                allBusyButtons(iconSize, "Stopping the MariaDB instance...");
            }
            case RESTARTING -> {
                startSpinnerOn(restartButton);
                allBusyButtons(iconSize, "Restarting the MariaDB instance...");
            }
            case READY -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                startButton.setEnabled(true);
                startButton.setToolTipText("Start the MariaDB instance");
                stopButton.setEnabled(false);
                stopButton.setToolTipText("Start the MariaDB instance first");
                restartButton.setEnabled(true);
                restartButton.setToolTipText("Restart the MariaDB instance");
            }
            // STOPPED (and anything unknown) → Start only (nothing installed yet).
            default -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                startButton.setEnabled(true);
                startButton.setToolTipText("Start the MariaDB instance");
                stopButton.setEnabled(false);
                stopButton.setToolTipText("Start the MariaDB instance first");
                restartButton.setEnabled(false);
                restartButton.setToolTipText("Install and start the MariaDB instance first");
            }
        }
    }

    /** All buttons disabled with neutral tooltips while a task is in flight. */
    private void allBusyButtons(float iconSize, String tooltip) {
        for (JButton button : new JButton[]{startButton, stopButton, restartButton}) {
            button.setEnabled(false);
            button.setToolTipText(tooltip);
        }
    }

    /**
     * Starts the animated spinner on the given button (50 ms timer, 30° per
     * tick — node parity) and parks the button's fixed bounding box so the
     * spinner does not shift the layout.
     */
    private void startSpinnerOn(JButton host) {
        stopSpinner();
        int size = Math.max(12, (int) Math.ceil(GuiConstants.getToolBarIconSize()));
        if (spinnerIcon == null) {
            spinnerIcon = new SpinnerIcon(size, GuiColors.getTransition());
        }
        if (spinnerTimer == null) {
            spinnerTimer = new Timer(50, e -> {
                spinnerIcon.advance(30f);
                spinnerHost.repaint();
            });
        }
        spinnerHost = host;
        spinnerTimer.start();

        // Keep the button's fixed (hover) bounding box so the transition spinner
        // does not resize the button and shift the layout (node parity).
        Icon spinner = HoverScaleIcon.box(GuiConstants.getToolBarIconSize() * HoverScaleIcon.DEFAULT_SCALE,
                spinnerIcon);
        // The button is DISABLED while the task is in flight, so Swing paints its
        // disabledIcon (and rolloverIcon on hover) — set all three to the animated
        // spinner so it stays visible and rotating in every state (node parity).
        host.setIcon(spinner);
        host.setRolloverIcon(spinner);
        host.setDisabledIcon(spinner);
    }

    private void stopSpinner() {
        if (spinnerTimer != null) {
            spinnerTimer.stop();
        }
        if (spinnerHost != null) {
            // Restore the semantic (normal + hover) icon pair of the host button.
            restoreActionIcon(spinnerHost);
            spinnerHost = null;
        }
    }

    /** Restores a button's semantic icon pair (normal + grown hover), undoing the spinner. */
    private void restoreActionIcon(JButton button) {
        float iconSize = GuiConstants.getToolBarIconSize();
        if (button == startButton) {
            installActionIcon(button, DatabaseActionIcon.START, iconSize);
        } else if (button == stopButton) {
            installActionIcon(button, DatabaseActionIcon.STOP, iconSize);
        } else {
            installActionIcon(button, DatabaseActionIcon.RESTART, iconSize);
        }
    }

    /**
     * Stops the spinner animation. Called from the owning panel's dispose
     * (JComponent has no instance-level dispose hook), so the animation Timer
     * cannot outlive the toolbar (node parity).
     */
    public void dispose() {
        stopSpinner();
    }

    // ------------------------------------------------------------------
    // Test/diagnostic hooks (package-private)
    // ------------------------------------------------------------------

    boolean isSpinnerRunning() {
        return spinnerTimer != null && spinnerTimer.isRunning();
    }

    JButton spinnerHostButton() {
        return spinnerHost;
    }

    JButton getStartButton() {
        return startButton;
    }

    JButton getStopButton() {
        return stopButton;
    }

    JButton getRestartButton() {
        return restartButton;
    }
}