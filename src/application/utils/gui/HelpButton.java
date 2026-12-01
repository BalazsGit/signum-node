package application.utils.gui;

import application.module.appearance.gui.AppearancePanel;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

public class HelpButton extends JButton {

    /**
     * When {@code true}, {@link #updateUI()} no longer re-asserts this button's
     * private flat look (zero margin, empty border, its own palette icon, hand
     * cursor) after a Look-and-Feel change. It is set by hosts that restyle the
     * button themselves on every L&F change — e.g. the appearance profile toolbar,
     * which applies {@code ConfigurationUtils.styleProfileIconButton} (standard
     * button margin + a symmetric {@link HoverScaleIcon} grow pair). Without this
     * opt-in the {@code HelpButton} reversion wins at runtime, collapsing the
     * standard margin (the ? glyph slides under the profile selector) and
     * replacing the grow-on-hover icon with a plain one.
     */
    private boolean externallyStyled;

    public HelpButton() {
        super();
        init();
    }

    /**
     * Marks this button as externally styled so that {@link #updateUI()} does not
     * revert its margin/border/icon/cursor to the flat zero-margin look. The
     * caller is then responsible for (re)applying the desired styling on every
     * L&F change (e.g. via {@code ConfigurationUtils.styleProfileIconButton}).
     *
     * @param externallyStyled {@code true} to preserve externally-applied styling
     *                         across L&F changes; {@code false} (the default) to
     *                         keep reverting to the flat look.
     */
    public void setExternallyStyled(boolean externallyStyled) {
        this.externallyStyled = externallyStyled;
    }

    private void init() {
        setMargin(new java.awt.Insets(0, 0, 0, 0));
        setBorderPainted(false);
        setFocusPainted(false);
        setContentAreaFilled(false);
        setBorder(BorderFactory.createEmptyBorder());
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        updateIcon();

        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopup(e);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopup(e);
                }
            }

            private void showPopup(MouseEvent e) {
                JPopupMenu popup = new JPopupMenu();
                JMenuItem changeColorItem = new JMenuItem("Change Color...");
                changeColorItem.addActionListener(
                        ae -> ContextMenuUtils.showColorChooserDialog(HelpButton.this, "gui.help.icon"));
                popup.add(changeColorItem);

                AppearancePanel appearancePanel = AppearancePanel.getInstance();
                if (appearancePanel != null) {
                    popup.addSeparator();
                    ContextMenuUtils.buildProfileMenu(popup, appearancePanel);
                }

                popup.show(e.getComponent(), e.getX(), e.getY());
            }
        });
    }

    private void updateIcon() {
        // P8 (delete-repro fix): jiconfont re-creates the underlying Font from raw
        // bytes on EVERY buildIcon call (no internal cache); ~200 HelpButtons in a
        // single NodeConfigurationPanel therefore cost ~200 font/temp-file round-
        // trips on the EDT. The icon is a pure function of (code, size, color), so
        // share one built instance across all identical buttons.
        setIcon(IconFontCache.buildIcon(FontAwesome.QUESTION_CIRCLE, GuiConstants.getHelpIconSize(),
                GuiColors.getHelpIcon()));
    }

    @Override
    public void updateUI() {
        super.updateUI();
        // Re-apply properties that might be reset by LookAndFeel change. Skipped
        // when the host styles the button itself (setExternallyStyled) so the
        // host's profile-toolbar look (standard margin + HoverScaleIcon) survives.
        if (externallyStyled) {
            return;
        }
        setMargin(new java.awt.Insets(0, 0, 0, 0));
        setBorderPainted(false);
        setFocusPainted(false);
        setContentAreaFilled(false);
        setBorder(BorderFactory.createEmptyBorder());
        updateIcon();
    }
}