package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.gui.GuiColors;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * MariaDB console tab (redesign plan §3.3, P2) — the first-class replacement
 * of the legacy monolith's collapsible console.
 * <p>
 * Three content sources, one output sink:
 * </p>
 * <ul>
 *   <li><b>lifecycle output</b> — the {@link MariaDBServerTasks} bridge's
 *       progress / log / state lines are appended as they happen (push, no
 *       polling; the bridge is non-modal so every line reaches this sink);</li>
 *   <li><b>daemon log tail</b> — the last N lines of the server's
 *       {@code mariadb_daemon.log} (see {@link MariadbProfile#getDataPath()}),
 *       loaded on demand via {@link #loadLogTail(int)};</li>
 *   <li><b>command input</b> — {@link #sendCommand(String)} runs a client
 *       command through the {@code MariadbProfile} SSOT
 *       ({@code runClientCommand}) on a background thread, echoing the command
 *       and streaming its output back into the sink.</li>
 * </ul>
 * <p>
 * The panel is deliberately UI-only: no lifecycle logic lives here — state
 * transitions and progress arrive through the tasks bridge's
 * {@link MariaDBServerTasks.Listener}, exactly the node
 * {@code NodeConsolePanel} pattern.
 * </p>
 */
public class MariaDBConsolePanel extends JPanel {

    /** The daemon log file name relative to the profile data path. */
    public static final String DAEMON_LOG_NAME = "mariadb_daemon.log";

    private final MariadbProfile profile;
    private final int maxLines;
    private final JTextPane output;
    private final JTextField commandField;
    private final List<MariaDBServerTasks.Listener> attachedListeners = new CopyOnWriteArrayList<>();
    private int lineCount = 0;
    private boolean disposed = false;

    /**
     * Creates the console for the given profile with the default sink limit
     * (5000 lines).
     *
     * @param profile the MariaDB profile whose output is displayed; must not be null
     */
    public MariaDBConsolePanel(MariadbProfile profile) {
        this(profile, 5000);
    }

    /**
     * Creates the console for the given profile.
     *
     * @param profile  the MariaDB profile whose output is displayed; must not be null
     * @param maxLines the maximum number of lines kept in the sink (older lines are trimmed)
     */
    public MariaDBConsolePanel(MariadbProfile profile, int maxLines) {
        super(new BorderLayout());
        if (profile == null) {
            throw new IllegalArgumentException("profile must not be null");
        }
        this.profile = profile;
        this.maxLines = Math.max(100, maxLines);

        output = new JTextPane();
        output.setEditable(false);
        output.setBackground(javax.swing.UIManager.getColor("TextArea.background"));
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane scroll = new JScrollPane(output);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(scroll, BorderLayout.CENTER);

        JPanel inputRow = new JPanel(new BorderLayout(5, 0));
        inputRow.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        inputRow.add(new JLabel("&#8680;"), BorderLayout.WEST);

        commandField = new JTextField();
        commandField.putClientProperty("JTextField.placeholderText", "Enter MariaDB client command...");
        commandField.addActionListener(e -> sendCommand(commandField.getText()));
        inputRow.add(commandField, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        buttons.setOpaque(false);
        JButton clearButton = new JButton("Clear");
        clearButton.setToolTipText("Clear the console output");
        clearButton.addActionListener(e -> clear());
        buttons.add(clearButton);

        JButton tailButton = new JButton("Load log tail");
        tailButton.setToolTipText("Append the last 200 lines of " + DAEMON_LOG_NAME + " from the profile data path");
        tailButton.addActionListener(e -> loadLogTail(200));
        buttons.add(tailButton);
        inputRow.add(buttons, BorderLayout.EAST);

        add(inputRow, BorderLayout.SOUTH);

        JLabel statusLabel = new JLabel(
                "Console output of the MariaDB server lifecycle, daemon log and client commands.", JLabel.LEFT);
        statusLabel.setForeground(GuiColors.getFaintText());
        add(statusLabel, BorderLayout.NORTH);
    }

    /**
     * Subscribes this console to the tasks bridge: state transitions, progress
     * messages and log lines are appended as they happen (EDT-safe).
     * <p>
     * Attaching the same bridge twice is a no-op (no duplicate lines);
     * attaching a different bridge replaces the previous subscription.
     * </p>
     *
     * @param tasks the bridge whose output should flow into this console
     */
    public void attach(MariaDBServerTasks tasks) {
        if (disposed || tasks == null) {
            return;
        }
        for (MariaDBServerTasks.Listener l : attachedListeners) {
            tasks.removeListener(l);
        }
        attachedListeners.clear();
        MariaDBServerTasks.Listener listener = new MariaDBServerTasks.Listener() {
            @Override
            public void onStateChanged(MariaDBServerTasks.State previous, MariaDBServerTasks.State current) {
                appendLine("[state] " + current);
            }

            @Override
            public void onProgress(String message, int percent) {
                appendLine(message + (percent >= 0 ? " (" + percent + "%)" : ""));
            }

            @Override
            public void onLog(String line) {
                appendLine(line);
            }
        };
        attachedListeners.add(listener);
        tasks.addListener(listener);
    }

    /**
     * Appends a plain output line (EDT-safe, trims to the sink limit,
     * auto-scrolls while the caret is at the end).
     *
     * @param line the line to append; null is ignored
     */
    public void appendLine(String line) {
        append(line == null ? "" : line, null);
    }

    /**
     * Appends an error line in the application's red contrast color.
     *
     * @param line the error line; null is ignored
     */
    public void appendError(String line) {
        append(line == null ? "" : line, GuiColors.getContrastRed());
    }

    private void append(String line, Color color) {
        if (disposed) {
            return;
        }
        if (SwingUtilities.isEventDispatchThread()) {
            doAppend(line, color);
        } else {
            SwingUtilities.invokeLater(() -> doAppend(line, color));
        }
    }

    private void doAppend(String line, Color color) {
        if (disposed) {
            return;
        }
        boolean atEnd = output.getCaretPosition() >= output.getDocument().getLength();
        try {
            SimpleAttributeSet attrs = new SimpleAttributeSet();
            if (color != null) {
                StyleConstants.setForeground(attrs, color);
            }
            output.getDocument().insertString(output.getDocument().getLength(), line + "\n", attrs);
            lineCount++;
            if (lineCount > maxLines) {
                // split without -1: a trailing newline does not create an
                // empty last element, so the kept count is exact.
                String[] lines = output.getText().split("\n");
                StringBuilder kept = new StringBuilder();
                int from = Math.max(0, lines.length - maxLines);
                for (int i = from; i < lines.length; i++) {
                    if (kept.length() > 0) {
                        kept.append('\n');
                    }
                    kept.append(lines[i]);
                }
                output.setText(kept.toString());
                lineCount = maxLines;
            }
            if (atEnd) {
                output.setCaretPosition(output.getDocument().getLength());
            }
        } catch (BadLocationException | RuntimeException e) {
            // the console sink must never crash the UI
        }
    }

    /**
     * Runs a client command against the profile through the
     * {@code MariadbProfile} SSOT on a background thread. The command is
     * echoed as a {@code "> "} line and every output line of the command is
     * appended to the sink.
     *
     * @param cmd the command to send; blank input is ignored
     */
    public void sendCommand(String cmd) {
        if (disposed || cmd == null || cmd.isBlank()) {
            return;
        }
        String trimmed = cmd.trim();
        commandField.setText("");
        appendLine("> " + trimmed);
        Thread worker = new Thread(() -> {
            try {
                profile.runClientCommand(trimmed, new DatabaseConfigurationUtils.ProgressListener() {
                    @Override
                    public void onProgress(String message, int progress) {
                        // progress of a client command is not tracked
                    }

                    @Override
                    public void onLog(String line) {
                        appendLine(line);
                    }
                });
            } catch (RuntimeException | Error e) {
                appendError("Command failed: " + e.getMessage());
            }
        }, "mariadb-console-command");
        worker.start();
    }

    /**
     * Appends the last {@code lines} lines of the daemon log
     * ({@link #DAEMON_LOG_NAME} in the profile data path).
     *
     * @param lines the maximum number of tail lines to append
     * @return the number of lines appended (0 when the log file does not exist)
     */
    public int loadLogTail(int lines) {
        Path logFile = profile.getDataPath().resolve(DAEMON_LOG_NAME);
        if (!Files.isRegularFile(logFile)) {
            appendLine("[tail] " + DAEMON_LOG_NAME + " not found in " + profile.getDataPath());
            return 0;
        }
        try {
            List<String> all = Files.readAllLines(logFile);
            int from = Math.max(0, all.size() - lines);
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < all.size(); i++) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(all.get(i));
            }
            String text = sb.toString();
            appendLine("[tail] last " + (all.size() - from) + " lines of " + DAEMON_LOG_NAME);
            appendRaw(text);
            return all.size() - from;
        } catch (IOException e) {
            appendError("Failed to read " + DAEMON_LOG_NAME + ": " + e.getMessage());
            return 0;
        }
    }

    /** The full console text (for tests and copy). */
    public String getText() {
        return output.getText();
    }

    /** Clears the console output. */
    public void clear() {
        output.setText("");
        lineCount = 0;
    }

    private void appendRaw(String multiline) {
        if (SwingUtilities.isEventDispatchThread()) {
            doAppend(multiline, null);
        } else {
            SwingUtilities.invokeLater(() -> doAppend(multiline, null));
        }
    }

    /**
     * Marks the panel dead: the tasks-bridge subscription is detached and
     * subsequent appends and commands are dropped. The owning
     * {@code MariaDBProfilePanel} calls this when the profile tab is removed.
     */
    public void dispose() {
        attachedListeners.clear();
        disposed = true;
    }
}