package application.module.database.gui;

import application.module.database.profile.PostgresState;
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
import java.awt.FlowLayout;

/**
 * The Start / Stop / Restart action toolbar of a PostgreSQL profile panel — the
 * PostgreSQL counterpart of {@link MariaDBToolbar}.
 * <p>
 * All three actions delegate to the profile's {@link PostgresServerTasks}
 * bridge (single SSOT), and the button enable state is driven by the <b>pushed</b>
 * instance state — the toolbar subscribes via {@link #attach(PostgresServerTasks)}
 * and never polls. It uses the shared stateless helpers ({@code GuiColors},
 * {@code GuiConstants}, {@code HoverScaleIcon}, {@code IconFontCache},
 * {@code SpinnerIcon}, {@link DatabaseActionIcon}) so it is visually identical
 * to the MariaDB toolbar, while the state machine and the tasks bridge are
 * engine-specific (no shared mutable state with the MariaDB GUI).
 * </p>
 * <p>
 * Enable matrix (parity with {@link MariaDBToolbar}):
 * <pre>
 *   STOPPED      → Start; (Stop, Restart — nothing installed yet)
 *   READY        → Start, Restart; (Stop — not running)
 *   RUNNING      → Stop, Restart; (Start — already running)
 *   FAILED       → Start, Restart; (Stop — not running)
 *   busy states  → all disabled + spinner on the in-flight button
 * </pre>
 * </p>
 */
@SuppressWarnings("serial")
public class PostgresToolbar extends JPanel {

    /** Gap between toolbar buttons (MariaDBToolbar parity). */
    private static final int BUTTON_GAP = 8;
    /** Vertical inset of a toolbar icon button (NodeToolbar parity: 2 px). */
    private static final int BUTTON_INSET_Y = 2;
    /** Horizontal inset of a toolbar icon button (NodeToolbar parity: 6 px). */
    private static final int BUTTON_INSET_X = 6;

    private final JButton startButton;
    private final JButton stopButton;
    private final JButton restartButton;

    private PostgresServerTasks tasks;

    /** Spinner animation for the in-flight action (NodeToolbar parity). */
    private Timer spinnerTimer;
    private SpinnerIcon spinnerIcon;
    private JButton spinnerHost;

    public PostgresToolbar() {
        setLayout(new FlowLayout(FlowLayout.LEFT, BUTTON_GAP, 0));
        setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
        setOpaque(true);

        startButton = createActionButton(DatabaseActionIcon.START,
                "Start the PostgreSQL instance", this::start);
        stopButton = createActionButton(DatabaseActionIcon.STOP,
                "Stop the PostgreSQL instance", this::stop);
        restartButton = createActionButton(DatabaseActionIcon.RESTART,
                "Restart the PostgreSQL instance", this::restart);

        add(stopButton);
        add(startButton);
        add(restartButton);

        updateButtonStates(PostgresState.STOPPED);
    }

    /** Creates an icon-only action button in the node toolbar's style. */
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
        java.awt.Color color = icon.color();
        HoverScaleIcon.install(button,
                IconFontCache.buildIcon(icon.glyph(), iconSize, color),
                IconFontCache.buildIcon(icon.glyph(), iconSize * HoverScaleIcon.DEFAULT_SCALE, color));
    }

    /**
     * Binds this toolbar to the given tasks bridge: subscribes to the state
     * pushes and renders the current state. Re-attaching replaces the previous
     * subscription.
     *
     * @param tasks the tasks bridge to drive this toolbar (never null)
     * @throws IllegalArgumentException if {@code tasks} is null
     */
    public void attach(PostgresServerTasks tasks) {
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

    private final PostgresServerTasks.Listener stateListener = new PostgresServerTasks.Listener() {
        @Override
        public void onStateChanged(PostgresState previous, PostgresState current) {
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
     * (the SSOT of the toolbar appearance; node parity). Safe to call from the EDT.
     *
     * @param state the current instance state (never null)
     */
    public void updateButtonStates(PostgresState state) {
        float iconSize = GuiConstants.getToolBarIconSize();
        switch (state) {
            case RUNNING -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                startButton.setEnabled(false);
                startButton.setToolTipText("The PostgreSQL instance is already running");
                stopButton.setEnabled(true);
                stopButton.setToolTipText("Stop the PostgreSQL instance");
                restartButton.setEnabled(true);
                restartButton.setToolTipText("Restart the PostgreSQL instance");
            }
            case FAILED -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                startButton.setEnabled(true);
                startButton.setToolTipText("Start the PostgreSQL instance (last attempt failed)");
                stopButton.setEnabled(false);
                stopButton.setToolTipText("Start the PostgreSQL instance first");
                restartButton.setEnabled(true);
                restartButton.setToolTipText("Restart the PostgreSQL instance");
            }
            case PORT_IN_USE, UNVERIFIED -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                String reason = state == PostgresState.PORT_IN_USE
                        ? "Another PostgreSQL data directory is using this port"
                        : "The server identity could not be verified; check the port and administrator credentials";
                for (JButton button : new JButton[]{startButton, stopButton, restartButton}) {
                    button.setEnabled(false);
                    button.setToolTipText(reason);
                }
            }
            case STARTING -> {
                startSpinnerOn(startButton);
                allBusyButtons(iconSize, "Starting the PostgreSQL instance...");
            }
            case STOPPING -> {
                startSpinnerOn(stopButton);
                allBusyButtons(iconSize, "Stopping the PostgreSQL instance...");
            }
            case RESTARTING -> {
                startSpinnerOn(restartButton);
                allBusyButtons(iconSize, "Restarting the PostgreSQL instance...");
            }
            case READY -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                startButton.setEnabled(true);
                startButton.setToolTipText("Start the PostgreSQL instance");
                stopButton.setEnabled(false);
                stopButton.setToolTipText("Start the PostgreSQL instance first");
                restartButton.setEnabled(true);
                restartButton.setToolTipText("Restart the PostgreSQL instance");
            }
            default -> {
                stopSpinner();
                installActionIcon(startButton, DatabaseActionIcon.START, iconSize);
                startButton.setEnabled(true);
                startButton.setToolTipText("Start the PostgreSQL instance");
                stopButton.setEnabled(false);
                stopButton.setToolTipText("Start the PostgreSQL instance first");
                restartButton.setEnabled(false);
                restartButton.setToolTipText("Install and start the PostgreSQL instance first");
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
        host.setIcon(spinner);
        host.setRolloverIcon(spinner);
        host.setDisabledIcon(spinner);
    }

    private void stopSpinner() {
        if (spinnerTimer != null) {
            spinnerTimer.stop();
        }
        if (spinnerHost != null) {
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

