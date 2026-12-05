package application.utils.gui;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import java.awt.FlowLayout;
import java.awt.Window;

/**
 * The shared modal <b>New Profile</b> choice dialog for hosts that offer both
 * the setup wizard and empty-profile creation.
 *
 * <p>The dialog shows a large New Profile icon in the corner (the same glyph
 * the profile toolbars use, at double the toolbar icon size) and the two
 * creation options as radio entries — <b>Launch Setup Wizard</b> (the guided
 * node setup flow) and <b>New Empty Profile</b> (a profile pre-filled with
 * the application default values). Confirming with
 * {@code OK} returns the selected {@link Choice}; {@code Cancel} (or closing
 * the window) returns {@code null}.</p>
 */
public final class NewProfileChoiceDialog {

    /** The creation path selected in the dialog. */
    public enum Choice {
        /** The guided setup wizard (step by step: database, connection, node settings). */
        WIZARD,
        /** A new empty profile pre-filled with the application default values. */
        EMPTY
    }

    /** The dialog's window title (tests locate it by this exact text). */
    public static final String TITLE = "New Profile";

    private NewProfileChoiceDialog() {
        // static utility
    }

    /**
     * Shows the modal New Profile choice dialog owned by the given parent.
     *
     * @param parent the parent component (may be {@code null})
     * @return the selected {@link Choice} when accepted, or {@code null} when cancelled
     */
    public static Choice show(Component parent) {
        return show(parent, "Launch Setup Wizard",
                "Guided step-by-step setup: choose the database, the connection and the node settings.");
    }

    /**
     * Shows the shared choice dialog with host-specific wizard copy.
     *
     * @param parent       the parent component
     * @param wizardLabel  the wizard radio-option label
     * @param wizardDetail the wizard radio-option description
     * @return the selected choice, or {@code null} if cancelled
     */
    public static Choice show(Component parent, String wizardLabel, String wizardDetail) {
        final Choice[] result = { null };
        JDialog dialog = new JDialog(ownerOf(parent), TITLE, java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setResizable(false);
        dialog.getContentPane().setLayout(new BoxLayout(dialog.getContentPane(), BoxLayout.Y_AXIS));
        dialog.getContentPane().add(buildContent(wizardLabel, wizardDetail, result));
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        dialog.dispose();
        return result[0];
    }

    /**
     * Builds the dialog body: the large New Profile icon in the corner, the
     * bold title, the option description, the offered options (radio entries
     * with a one-line description under each label) and the OK / Cancel row.
     * OK records the selected {@link Choice} into {@code result[0]} and
     * closes the dialog; Cancel (or the window close) leaves it null.
     */
    static Component buildContent(Choice[] result) {
        return buildContent("Launch Setup Wizard",
                "Guided step-by-step setup: choose the database, the connection and the node settings.", result);
    }

    static Component buildContent(String wizardLabel, String wizardDetail, Choice[] result) {
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(16, 20, 8, 20));

        // Header: the large New Profile glyph (double the toolbar icon size)
        // in the corner next to the bold title.
        Icon icon = ProfileActionIcon.NEW_PROFILE.normal(GuiConstants.getToolBarIconSize() * 2f);
        JLabel iconLabel = new JLabel(icon);
        iconLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 12));

        JLabel title = new JLabel(TITLE);
        GuiFontManager.applyDefaultFont(title);
        title.setFont(GuiFontManager.getBoldScaledDefaultFont(1.4f));

        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        header.setOpaque(false);
        header.add(iconLabel);
        header.add(title);
        content.add(header);
        content.add(Box.createVerticalStrut(12));

        JLabel description = new JLabel("How would you like to create the new profile?");
        GuiFontManager.applyDefaultFont(description);
        content.add(description);
        content.add(Box.createVerticalStrut(12));

        final Choice[] selectedChoice = { null };
        javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
        JRadioButton first = addOption(content, group, Choice.WIZARD, selectedChoice,
                wizardLabel, wizardDetail);
        addOption(content, group, Choice.EMPTY, selectedChoice,
                "New Empty Profile",
                "Create a profile pre-filled with the application default values.");
        first.setSelected(true);
        selectedChoice[0] = (Choice) first.getClientProperty("choice");

        content.add(Box.createVerticalStrut(8));

        // The accept / cancel row for the selected option.
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        javax.swing.JButton ok = new javax.swing.JButton("OK");
        javax.swing.JButton cancel = new javax.swing.JButton("Cancel");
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

    private static JRadioButton addOption(JPanel content, javax.swing.ButtonGroup group, Choice choice,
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
        Font font = detailLabel.getFont();
        detailLabel.setFont(font.deriveFont(Font.PLAIN, font.getSize() - 1f));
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