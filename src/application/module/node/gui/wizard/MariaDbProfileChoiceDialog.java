package application.module.node.gui.wizard;

import application.utils.gui.GuiColors;
import application.utils.gui.GuiFontManager;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Window;

/**
 * The modal choice offered when a host wants a new <b>MariaDB</b> database
 * profile: install and manage a <b>local</b> MariaDB instance (the full
 * {@link MariaDBProfileWizard}: download, install, initialize, databases,
 * users, summary — recommended) or only record the connection to an
 * <b>existing</b> MariaDB server ({@link ServerDatabaseProfileWizard}).
 * <p>
 * The dialog shows the two options as radio entries with a one-line
 * description under each label (the shared {@code NewProfileChoiceDialog}
 * style); confirming with {@code OK} returns the selected {@link Choice},
 * {@code Cancel} (or closing the window) returns {@code null}.
 * </p>
 */
public final class MariaDbProfileChoiceDialog {

    /** The MariaDB creation path selected in the dialog. */
    public enum Choice {
        /** Download, install and manage a local MariaDB instance (recommended). */
        INSTALL_LOCAL,
        /** Record the connection to an existing MariaDB server (no local install). */
        EXISTING_SERVER
    }

    /** The dialog's window title (tests locate it by this exact text). */
    public static final String TITLE = "New MariaDB Profile";

    private MariaDbProfileChoiceDialog() {
        // static utility
    }

    /**
     * Shows the modal MariaDB choice dialog owned by the given parent.
     *
     * @param parent the parent component (may be {@code null})
     * @return the selected {@link Choice} when accepted, or {@code null} when cancelled
     */
    public static Choice show(Component parent) {
        return show(parent, "MariaDB");
    }

    /**
     * Shows the modal choice dialog for the given engine, owned by the given
     * parent. The dialog text (title, question and option labels) carries the
     * engine's display name, so the same dialog serves MariaDB and PostgreSQL.
     *
     * @param parent      the parent component (may be {@code null})
     * @param engineName  the engine's display name (e.g. {@code MariaDB},
     *                    {@code PostgreSQL})
     * @return the selected {@link Choice} when accepted, or {@code null} when cancelled
     */
    public static Choice show(Component parent, String engineName) {
        final Choice[] result = {null};
        JDialog dialog = new JDialog(ownerOf(parent), "New " + engineName + " Profile", java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setResizable(false);
        dialog.getContentPane().setLayout(new BoxLayout(dialog.getContentPane(), BoxLayout.Y_AXIS));
        dialog.getContentPane().add(buildContent(result, engineName));
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        dialog.dispose();
        return result[0];
    }

    /**
     * Builds the dialog body: the bold title, the question, the two offered
     * options (radio entries with a one-line description under each label)
     * and the OK / Cancel row. OK records the selected {@link Choice} into
     * {@code result[0]} and closes the dialog; Cancel (or the window close)
     * leaves it null.
     */
    static Component buildContent(Choice[] result) {
        return buildContent(result, "MariaDB");
    }

    /**
     * Builds the dialog body for the given engine (see {@link #buildContent(Choice[])}).
     *
     * @param result      the holder recording the confirmed choice
     * @param engineName  the engine's display name (drives the title and labels)
     */
    static Component buildContent(Choice[] result, String engineName) {
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(16, 20, 8, 20));

        JLabel title = new JLabel("New " + engineName + " Profile");
        GuiFontManager.applyDefaultFont(title);
        title.setFont(GuiFontManager.getBoldScaledDefaultFont(1.4f));
        content.add(title);
        content.add(Box.createVerticalStrut(12));

        JLabel description = new JLabel("How would you like to set up the " + engineName + " profile?");
        GuiFontManager.applyDefaultFont(description);
        content.add(description);
        content.add(Box.createVerticalStrut(12));

        final Choice[] selectedChoice = {null};
        ButtonGroup group = new ButtonGroup();
        JRadioButton first = addOption(content, group, Choice.INSTALL_LOCAL, selectedChoice,
                "Install & manage a local " + engineName + " (recommended)",
                "Downloads and installs " + engineName + ", then creates the databases and users.");
        addOption(content, group, Choice.EXISTING_SERVER, selectedChoice,
                "Connect to an existing " + engineName + " server",
                "Only records the connection (host, port, user) — no local installation.");
        first.setSelected(true);
        selectedChoice[0] = (Choice) first.getClientProperty("choice");

        content.add(Box.createVerticalStrut(8));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton ok = new JButton("OK");
        JButton cancel = new JButton("Cancel");
        ok.addActionListener(e -> {
            result[0] = selectedChoice[0];
            ((Window) SwingUtilities.windowForComponent(content)).setVisible(false);
        });
        cancel.addActionListener(e -> {
            result[0] = null;
            ((Window) SwingUtilities.windowForComponent(content)).setVisible(false);
        });
        buttons.add(ok);
        buttons.add(cancel);
        content.add(buttons);
        return content;
    }

    private static JRadioButton addOption(JPanel content, ButtonGroup group, Choice choice,
            Choice[] selectedHolder, String label, String detail) {
        JRadioButton radio = new JRadioButton(label);
        radio.putClientProperty("choice", choice);
        GuiFontManager.applyDefaultFont(radio);
        radio.addActionListener(e -> {
            if (radio.isSelected()) {
                selectedHolder[0] = choice;
            }
        });
        group.add(radio);
        content.add(radio);

        JLabel detailLabel = new JLabel(detail);
        GuiFontManager.applyDefaultFont(detailLabel);
        java.awt.Font font = detailLabel.getFont();
        detailLabel.setFont(font.deriveFont(java.awt.Font.PLAIN, font.getSize() - 1f));
        detailLabel.setForeground(GuiColors.getSeparator());
        detailLabel.setBorder(BorderFactory.createEmptyBorder(0, 26, 6, 0));
        content.add(detailLabel);
        return radio;
    }

    /** The modal owner window for the parent component (walking up to the frame). */
    private static Window ownerOf(Component parent) {
        if (parent == null) {
            return null;
        }
        Window owner = SwingUtilities.windowForComponent(parent);
        while (owner instanceof JDialog) {
            Window next = ((JDialog) owner).getOwner();
            if (next == null) {
                break;
            }
            owner = next;
        }
        return owner;
    }
}