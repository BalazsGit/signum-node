package application.module.database.gui;

import application.module.database.profile.PostgresProfile;
import application.module.database.profile.PostgresState;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiFontManager;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;
import java.awt.BorderLayout;
import java.awt.FlowLayout;

/**
 * PostgreSQL console tab — the PostgreSQL counterpart of {@link MariaDBConsolePanel}.
 * <p>
 * A simple {@link JTextPane}-based console (output + command input) that gives
 * PostgreSQL the same console appearance as the MariaDB console, while the
 * state machine is engine-specific (a {@link PostgresProfile} +
 * {@link PostgresServerTasks}) so it is fully isolated from the MariaDB console
 * (no shared mutable state).
 * </p>
 *
 * @see PostgresServerTasks
 */
@SuppressWarnings("serial")
public class PostgresConsolePanel extends JPanel {

    private final PostgresProfile profile;
    private final JTextPane textPane;
    private final JTextField commandField;

    private PostgresServerTasks attachedTasks;
    private PostgresServerTasks.Listener attachedListener;
    private volatile boolean disposed = false;

    /**
     * Creates the console for the given profile.
     *
     * @param profile the PostgreSQL profile whose output is displayed (never null)
     * @throws IllegalArgumentException if {@code profile} is null
     */
    public PostgresConsolePanel(PostgresProfile profile) {
        super(new BorderLayout(0, 6));
        if (profile == null) {
            throw new IllegalArgumentException("profile must not be null");
        }
        this.profile = profile;

        this.textPane = new JTextPane();
        this.textPane.setEditable(false);
        GuiFontManager.applyDefaultFont(this.textPane);
        DefaultCaret caret = (DefaultCaret) this.textPane.getCaret();
        caret.setUpdatePolicy(DefaultCaret.ALWAYS_UPDATE);

        JScrollPane scroll = new JScrollPane(this.textPane);
        scroll.setBorder(BorderFactory.createLineBorder(GuiColors.getSeparator()));
        add(scroll, BorderLayout.CENTER);

        this.commandField = new JTextField();
        GuiFontManager.applyDefaultFont(this.commandField);
        this.commandField.addActionListener(e -> sendCommand(commandField.getText()));
        JButton sendButton = new JButton("Send");
        GuiFontManager.applyDefaultFont(sendButton);
        sendButton.addActionListener(e -> sendCommand(commandField.getText()));
        JPanel inputRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        inputRow.add(this.commandField);
        inputRow.add(sendButton);
        add(inputRow, BorderLayout.SOUTH);
    }

    /**
     * Subscribes this console to the tasks bridge: state transitions, progress
     * messages and log lines are appended as they happen (EDT-safe).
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

            @Override
            public void onDaemonLog(String line) {
                // The profile log follower provides these lines (avoiding duplication).
            }
        };
        attachedTasks = tasks;
        attachedListener = listener;
        tasks.addListener(listener);
    }
    /** Appends a plain output line (EDT-safe; dropped once disposed). */
    public void appendLine(String line) {
        if (disposed || line == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> appendText(line));
    }

    /** Appends an error line (EDT-safe; dropped once disposed). */
    public void appendError(String line) {
        if (disposed || line == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> appendText(line));
    }

    /** Appends a line of text to the console (EDT). */
    private void appendText(String line) {
        try {
            textPane.getDocument().insertString(textPane.getDocument().getLength(),
                    line + System.lineSeparator(), null);
        } catch (BadLocationException e) {
            // ignore — the document is stable
        }
    }

    /**
     * Runs a client command against the profile through the {@code PostgresProfile}
     * SSOT on a background thread. Blank input is ignored.
     *
     * @param cmd the command to send
     */
    public void sendCommand(String cmd) {
        if (disposed || cmd == null || cmd.isBlank()) {
            return;
        }
        String trimmed = cmd.trim();
        appendLine("PostgreSQL client command submitted (input omitted)");
        commandField.setText("");
        Thread worker = new Thread(() -> {
            try {
                profile.runClientCommand(trimmed, new DatabaseConfigurationUtils.ProgressListener() {
                    @Override
                    public void onProgress(String message, int progress) {
                        // client-command progress is not tracked
                    }

                    @Override
                    public void onLog(String line) {
                        appendLine(line);
                    }
                });
            } catch (RuntimeException e) {
                appendError("PostgreSQL client command failed: " + e.getMessage());
            }
        }, "postgres-console-command");
        worker.start();
    }

    /** The full console text (for tests and copy). */
    public String getText() {
        return textPane.getText();
    }

    /** Clears the console output. */
    public void clear() {
        if (!disposed) {
            textPane.setText("");
        }
    }

    /** The profile whose output is displayed. */
    public PostgresProfile getProfile() {
        return profile;
    }

    /** Detaches this console from the tasks bridge (idempotent). */
    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        if (attachedTasks != null) {
            attachedTasks.removeListener(attachedListener);
        }
    }
}

