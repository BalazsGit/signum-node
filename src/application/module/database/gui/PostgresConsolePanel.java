package application.module.database.gui;

import application.module.database.profile.PostgresProfile;
import application.module.database.profile.PostgresState;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.gui.console.ConsoleInputPosition;
import application.utils.gui.console.ConsolePanelConfiguration;
import application.utils.gui.console.UnifiedConsolePanel;
import application.utils.logging.ProfileLogger;

import javax.swing.JPanel;
import java.awt.BorderLayout;

/**
 * PostgreSQL console tab (P2 parity) — the Node-style replacement of the
 * legacy bespoke console, the PostgreSQL counterpart of
 * {@link MariaDBConsolePanel}.
 * <p>
 * This panel is a thin facade over the shared {@link UnifiedConsolePanel},
 * fed by the {@link PostgresConsoleSubscriber} adapter. Reusing the Node
 * console gives PostgreSQL the standard filter header, live find /
 * highlight / navigation, smart auto-scroll with the floating
 * scroll-to-bottom button and the shared command input — without cloning
 * the Node UI or coupling PostgreSQL to a Node profile or logger.
 * </p>
 * <p>
 * <b>Log bus (node P8/F1 parity):</b> every line of the stream flows through
 * the profile's {@link ProfileLogger} ({@code database/postgresql/<profile>}
 * scope, via {@link NodeLoggerRegistry}) — exactly like the MariaDB console's
 * ProfileLogger wiring. The bus feeds this console's subscriber (with
 * history replay for a re-opened tab) and — through the logger's forward —
 * the {@code SystemLogger}, so the PostgreSQL console output is visible in
 * the <b>System Console</b> with the module + profile identity, and the
 * registry entry lists the profile in the System Console's "Show profiles"
 * selector.
 * </p>
 * <p>
 * <b>Honest levels:</b> the PostgreSQL daemon log lines carry their own
 * severity markers ({@code ERROR:}, {@code FATAL:}, {@code WARNING:}); the
 * console honors those markers (ERROR / WARN) and treats everything else
 * (lifecycle, unmarked daemon lines, command output) as INFO. The level
 * checkboxes are therefore a REAL filter for this stream — no fabricated
 * taxonomy. The Node-only Profile/Module sections are hidden (a single
 * PostgreSQL profile has neither).
 * </p>
 *
 * @see UnifiedConsolePanel
 * @see PostgresConsoleSubscriber
 * @see ProfileLogger
 */
public class PostgresConsolePanel extends JPanel {

    /** The daemon log file name relative to the profile data path. */
    public static final String DAEMON_LOG_NAME = "postgresql.log";

    private final PostgresProfile profile;
    private final UnifiedConsolePanel unified;
    private final PostgresConsoleSubscriber subscriber;

    /**
     * The profile's log bus ({@code database/postgresql/<profile>}) — the
     * single funnel of every console line: GUI subscriber + System Console
     * forward + Show-profiles registry entry. Acquired from the
     * {@link NodeLoggerRegistry} (node P8/F1 parity) and shared with the
     * module's profile-log monitor.
     */
    private final ProfileLogger profileLogger;
    private final PostgresProfileLogs.Lease logs;

    private PostgresServerTasks attachedTasks;
    private PostgresServerTasks.Listener attachedListener;
    private volatile boolean disposed = false;

    /**
     * Creates the console for the given profile with the default sink limit.
     *
     * @param profile the PostgreSQL profile whose output is displayed (never
     *                null, profile name required — it keys the log bus)
     * @throws IllegalArgumentException if the profile name is null or empty
     */
    public PostgresConsolePanel(PostgresProfile profile) {
        this(profile, PostgresConsoleSubscriber.DEFAULT_MAX_LINES);
    }

    /**
     * Creates the console for the given profile.
     *
     * @param profile  the PostgreSQL profile whose output is displayed (never
     *                 null, profile name required — it keys the log bus)
     * @param maxLines the maximum number of lines kept in the sink (older lines are trimmed)
     * @throws IllegalArgumentException if {@code profile} is null or its name is null/empty
     */
    public PostgresConsolePanel(PostgresProfile profile, int maxLines) {
        super(new BorderLayout());
        if (profile == null) {
            throw new IllegalArgumentException("profile must not be null");
        }
        String profileName = profile.getProfileName();
        if (profileName == null || profileName.isEmpty()) {
            throw new IllegalArgumentException("the profile name is required (log bus key)");
        }
        int limit = Math.max(100, maxLines);
        this.profile = profile;

        // Log bus (node P8/F1 parity): the ProfileLogger is the single funnel —
        // it feeds this console (subscriber), forwards every line to the System
        // Console (SystemLogger), and its registry entry is what lists the
        // profile in the System Console's "Show profiles" selector.
        this.logs = PostgresProfileLogs.acquire(profile);
        this.profileLogger = logs.logger();

        // Level checkboxes: REAL for this stream — the daemon lines carry their
        // own ERROR:/WARNING: markers (honest levels), everything else is INFO.
        // The Node-only Profile/Module sections stay hidden (a single PostgreSQL
        // profile has neither). The live search and the shared command input
        // remain.
        ConsolePanelConfiguration config = ConsolePanelConfiguration.profileConsole("PostgreSQL")
                .withShowLevelFilter(true)
                .withShowProfileFilter(false)
                .withShowModuleFilter(false)
                .withShowCommandInput(true)
                .withCommandPosition(ConsoleInputPosition.BOTTOM)
                .withCommandHandler(this::sendCommand)
                .withMaxLines(limit);

        this.unified = new UnifiedConsolePanel(config,
                doc -> new PostgresConsoleSubscriber(doc, limit, null));
        this.subscriber = (PostgresConsoleSubscriber) unified.getSubscriber();
        // Subscribe the GUI sink to the bus (idempotent; replays the buffered
        // history so a re-opened tab shows the recent output — node parity).
        profileLogger.addSubscriber(subscriber);
        add(unified, BorderLayout.CENTER);
    }


    // ── wiring ─────────────────────────────────────────────────────────────

    /**
     * Subscribes this console to the tasks bridge: state transitions, progress
     * messages and log lines are appended as they happen (EDT-safe).
     * Attaching the same bridge twice is a no-op; attaching a different bridge
     * replaces the previous subscription.
     *
     * @param tasks the bridge whose output should flow into this console (null = no-op)
     */
    public void attach(PostgresServerTasks tasks) {
        if (disposed || tasks == null) {
            return;
        }
        if (attachedTasks == tasks) {
            return;
        }
        if (attachedTasks != null) {
            attachedTasks.removeListener(attachedListener);
        }
        PostgresServerTasks.Listener listener = new PostgresServerTasks.Listener() {
            @Override
            public void onStateChanged(PostgresState previous, PostgresState current) {
                profileLogger.info("[state] " + current);
            }

            @Override
            public void onProgress(String message, int percent) {
                profileLogger.info(message + (percent >= 0 ? " (" + percent + "%)" : ""));
            }

            @Override
            public void onLog(String line) {
                profileLogger.info(line);
            }

            @Override
            public void onDaemonLog(String line) {
                // The profile log follower provides these lines (avoiding duplication).
            }
        };
        attachedTasks = tasks;
        attachedListener = listener;
        tasks.addListener(listener);
        logs.startFollowing();
    }

    // ── sink API ───────────────────────────────────────────────────────────

    /** Appends a plain output line (EDT-safe; dropped once disposed). */
    public void appendLine(String line) {
        if (!disposed && line != null) {
            profileLogger.info(line);
        }
    }

    /** Appends an error line in the console's ERROR color (dropped once disposed). */
    public void appendError(String line) {
        if (!disposed && line != null) {
            profileLogger.error(line);
        }
    }


    /**
     * Runs a client command against the profile through the {@code PostgresProfile}
     * SSOT on a background thread. Input is deliberately not echoed because
     * arbitrary SQL may contain credentials; output lines are appended to the
     * sink. Blank input is ignored.
     *
     * @param cmd the command to send
     */
    public void sendCommand(String cmd) {
        if (disposed || cmd == null || cmd.isBlank()) {
            return;
        }
        String trimmed = cmd.trim();
        profileLogger.info("PostgreSQL client command submitted (input omitted)");
        Thread worker = new Thread(() -> {
            try {
                profile.runClientCommand(trimmed, new DatabaseConfigurationUtils.ProgressListener() {
                    @Override
                    public void onProgress(String message, int progress) {
                        // client-command progress is not tracked
                    }

                    @Override
                    public void onLog(String line) {
                        profileLogger.info(line);
                    }
                });
            } catch (RuntimeException e) {
                profileLogger.error("PostgreSQL client command failed");
            }
        }, "postgres-console-command");
        worker.start();
    }

    /** The full console text (for tests and copy). */
    public String getText() {
        return unified.getTextPane().getText();
    }

    /** Clears the console output (document + retained history + pending batch). */
    public void clear() {
        if (!disposed) {
            subscriber.clear();
        }
    }

    /** The underlying shared console panel (filter header, search, scroll, command input). */
    public UnifiedConsolePanel getUnifiedPanel() {
        return unified;
    }

    /** The PostgreSQL output subscriber (for direct sink assertions in tests). */
    public PostgresConsoleSubscriber getSubscriber() {
        return subscriber;
    }

    /** The profile whose output is displayed. */
    public PostgresProfile getProfile() {
        return profile;
    }

    /**
     * Detaches this console from the shared log bus without stopping monitoring
     * while another owner still needs it.
     */
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        if (attachedTasks != null) {
            attachedTasks.removeListener(attachedListener);
        }
        profileLogger.removeSubscriber(subscriber);
        logs.close();
        unified.dispose();
    }
}

