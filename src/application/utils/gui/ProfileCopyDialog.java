package application.utils.gui;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import net.miginfocom.swing.MigLayout;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Modal "Copy Configuration" dialog shared by the profile-action toolbars
 * (node configuration, module logging and appearance).
 * <p>
 * Lists the available profiles; the profile currently loaded into the editor is
 * highlighted in green so the user can always copy back from it (reverting a
 * copy). Choosing a source profile and pressing <b>Copy</b> returns that profile
 * name; cancelling returns {@code null}.
 * </p>
 */
public final class ProfileCopyDialog {

    private ProfileCopyDialog() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Shows the modal "Copy Configuration" dialog (the plain form — the current
     * profile is highlighted green, no launch/default font cues).
     *
     * @param parent         the parent component (the dialog is owned by its window)
     * @param profiles       the available profile names
     * @param currentProfile the profile currently loaded into the editor (shown green); may be {@code null}
     * @return the selected source profile name, or {@code null} when cancelled
     */
    public static String show(Component parent, List<String> profiles, String currentProfile) {
        return show(parent, profiles, currentProfile, null, null);
    }

    /**
     * Shows the modal "Copy Configuration" dialog with the profile-list font cues
     * (matching the profile-combo convention): the profile the app started with
     * (the launch profile) is painted <b>bold</b>, the built-in default profile is
     * painted <i>italic</i>, and the profile currently loaded into the editor is
     * highlighted in green.
     *
     * @param parent             the parent component (the dialog is owned by its window)
     * @param profiles           the available profile names
     * @param currentProfile     the profile currently loaded into the editor (shown green); may be {@code null}
     * @param launchProfile      the profile the app started with (painted bold); may be {@code null}
     * @param defaultProfileName the built-in default profile name (painted italic); may be {@code null}
     * @return the selected source profile name, or {@code null} when cancelled
     */
    public static String show(Component parent, List<String> profiles, String currentProfile,
                              String launchProfile, String defaultProfileName) {
        final Window owner = SwingUtilities.windowForComponent(parent);
        final AtomicReference<String> result = new AtomicReference<>(null);

        List<String> entries = new java.util.ArrayList<>(profiles);
        JComboBox<String> combo = new JComboBox<>(entries.toArray(new String[0]));
        combo.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXXXX");
        // The collapsed (closed) selector is painted by FlatLaf from the combo's OWN
        // foreground (not the renderer), so the L&F default is captured before the
        // selected profile's status color overrides it.
        final Color defaultForeground = combo.getForeground();
        combo.setRenderer(new ListCellRenderer<String>() {
            @Override
            public Component getListCellRendererComponent(JList<? extends String> list, String value,
                    int index, boolean isSelected, boolean cellHasFocus) {
                JLabel label = new JLabel(value == null ? "" : value);
                label.setOpaque(true);
                label.setBackground(isSelected ? list.getSelectionBackground() : list.getBackground());
                // Font cues (the profile-combo convention): the launch profile the app
                // started with is bold, the built-in default profile is italic (a
                // profile that is both is bold-italic). Derived from the list's font
                // and re-derived per row so no bold/italic leaks onto the other rows.
                Font baseFont = list.getFont();
                if (baseFont == null) {
                    baseFont = UIManager.getFont("List.font");
                }
                label.setFont(baseFont.deriveFont(profileCellStyle(value, launchProfile, defaultProfileName)));
                // The current profile's applied (green) status color is applied
                // in BOTH the selected and the unselected state — it stays
                // visible even while the item is highlighted in the open
                // dropdown (the profile combo convention): only the background
                // follows the selection state. Non-current rows use the captured
                // L&F default (not list.getForeground(), which FlatLaf syncs to the
                // combo's status color while the collapsed selector is tinted).
                label.setForeground(value != null && value.equals(currentProfile)
                        ? GuiColors.getApplied()
                        : (isSelected ? list.getSelectionForeground() : defaultForeground));
                return label;
            }
        });
        if (currentProfile != null) {
            combo.setSelectedItem(currentProfile);
        }
        updateCollapsedComboForeground(combo, currentProfile, defaultForeground);
        combo.addActionListener(e -> updateCollapsedComboForeground(combo, currentProfile, defaultForeground));

        JButton copyBtn = new JButton("Copy",
                IconFontSwing.buildIcon(FontAwesome.CLIPBOARD, GuiConstants.getHelpIconSize(),
                        GuiColors.getButtonIcon()));
        JButton cancelBtn = new JButton("Cancel");

        JPanel content = new JPanel(new MigLayout("insets 15, wrap 1, fillx", "[grow]", "[]"));
        content.add(new JLabel(IconFontSwing.buildIcon(FontAwesome.CLIPBOARD, 32, GuiColors.getButtonIcon())));
        JLabel titleLabel = new JLabel("Copy configuration from profile");
        titleLabel.setFont(GuiFontManager.getBoldDefaultFont());
        content.add(titleLabel);
        content.add(combo, "growx, gaptop 5");
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(copyBtn);
        buttons.add(cancelBtn);
        content.add(buttons, "gaptop 15");

        JDialog dialog = new JDialog(owner, "Copy configuration",
                Dialog.ModalityType.APPLICATION_MODAL);
        GuiFontManager.applyFontToTree(dialog, UIManager.getFont("Label.font"));
        dialog.getContentPane().add(content);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.getRootPane().setDefaultButton(copyBtn);
        ((JComponent) dialog.getContentPane()).registerKeyboardAction(
                e -> dialog.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0, false),
                JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);

        copyBtn.addActionListener(e -> {
            result.set((String) combo.getSelectedItem());
            dialog.dispose();
        });
        cancelBtn.addActionListener(e -> dialog.dispose());

        dialog.setVisible(true);
        return result.get();
    }

    /**
     * The font style for a profile entry in the copy dialog's list (the profile-combo
     * convention): the launch profile (the app's startup profile) is bold, the built-in
     * default profile is italic, and a profile that is both is bold-italic.
     *
     * @param value              the profile entry (may be {@code null})
     * @param launchProfile      the app's startup profile (bold); may be {@code null}
     * @param defaultProfileName the built-in default profile name (italic); may be {@code null}
     * @return the {@link Font} style bits (0 = plain)
     */
    static int profileCellStyle(String value, String launchProfile, String defaultProfileName) {
        int style = Font.PLAIN;
        if (value != null && value.equals(launchProfile)) {
            style |= Font.BOLD;
        }
        if (value != null && value.equals(defaultProfileName)) {
            style |= Font.ITALIC;
        }
        return style;
    }

    /**
     * Paints the copy dialog's COLLAPSED profile selector in the same status color its
     * selected entry carries in the open dropdown: the current profile (highlighted
     * green in the list) in the applied (green) color, any other selected profile in
     * the L&F default color. FlatLaf reads the closed combo's text from the combo's
     * own {@code foreground} (not the renderer), so the color is set on the combo here.
     *
     * @param combo             the profile combo
     * @param currentProfile    the profile currently loaded into the editor (shown green); may be {@code null}
     * @param defaultForeground the captured L&F default foreground (for non-current profiles)
     */
    static void updateCollapsedComboForeground(JComboBox<String> combo, String currentProfile,
                                               Color defaultForeground) {
        String selected = (String) combo.getSelectedItem();
        combo.setForeground(selected != null && selected.equals(currentProfile)
                ? GuiColors.getApplied()
                : defaultForeground);
    }
}