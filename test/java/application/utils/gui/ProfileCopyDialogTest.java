package application.utils.gui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Color;
import java.awt.Font;

import javax.swing.JComboBox;

/**
 * Unit tests for {@link ProfileCopyDialog#profileCellStyle(String, String, String)} —
 * the font-style cues for the copy dialog's profile list (the profile-combo
 * convention): the launch (startup) profile is bold, the built-in default profile
 * is italic, both when it is both, and plain otherwise.
 */
class ProfileCopyDialogTest {

    @Test
    @DisplayName("an unrelated profile is plain")
    void unrelatedProfileIsPlain() {
        assertEquals(Font.PLAIN, ProfileCopyDialog.profileCellStyle("other", "launch", "(default)"));
    }

    @Test
    @DisplayName("the launch (startup) profile is bold")
    void launchProfileIsBold() {
        assertEquals(Font.BOLD, ProfileCopyDialog.profileCellStyle("launch", "launch", "(default)"));
    }

    @Test
    @DisplayName("the (default) profile is italic")
    void defaultProfileIsItalic() {
        assertEquals(Font.ITALIC, ProfileCopyDialog.profileCellStyle("(default)", "launch", "(default)"));
    }

    @Test
    @DisplayName("a profile that is both launch and (default) is bold-italic")
    void launchAndDefaultIsBoldItalic() {
        assertEquals(Font.BOLD | Font.ITALIC,
                ProfileCopyDialog.profileCellStyle("(default)", "(default)", "(default)"));
    }

    @Test
    @DisplayName("a null entry is plain")
    void nullEntryIsPlain() {
        assertEquals(Font.PLAIN, ProfileCopyDialog.profileCellStyle(null, "launch", "(default)"));
    }

    @Test
    @DisplayName("no launch/default cues means every profile is plain")
    void noCuesArePlain() {
        assertEquals(Font.PLAIN, ProfileCopyDialog.profileCellStyle("launch", null, null));
        assertEquals(Font.PLAIN, ProfileCopyDialog.profileCellStyle("(default)", null, null));
    }

    @Test
    @DisplayName("the collapsed combo foreground is the applied (green) color when the current profile is selected")
    void collapsedComboGreenForCurrentProfile() {
        JComboBox<String> combo = new JComboBox<>(new String[]{"a", "b"});
        Color defaultFg = combo.getForeground();
        combo.setSelectedItem("b");
        ProfileCopyDialog.updateCollapsedComboForeground(combo, "b", defaultFg);
        assertEquals(GuiColors.getApplied(), combo.getForeground(),
                "the collapsed selector shows the current profile in the applied (green) color");
    }

    @Test
    @DisplayName("the collapsed combo foreground is the default color when a non-current profile is selected")
    void collapsedComboDefaultForOtherProfile() {
        JComboBox<String> combo = new JComboBox<>(new String[]{"a", "b"});
        Color defaultFg = combo.getForeground();
        combo.setSelectedItem("a");
        ProfileCopyDialog.updateCollapsedComboForeground(combo, "b", defaultFg);
        assertEquals(defaultFg, combo.getForeground(),
                "the collapsed selector shows a non-current profile in the L&F default color");
    }

    @Test
    @DisplayName("the collapsed combo foreground is the default color when nothing is selected")
    void collapsedComboDefaultWhenNoSelection() {
        JComboBox<String> combo = new JComboBox<>(new String[0]);
        Color defaultFg = combo.getForeground();
        ProfileCopyDialog.updateCollapsedComboForeground(combo, "b", defaultFg);
        assertEquals(defaultFg, combo.getForeground(),
                "with no selection the collapsed selector keeps the L&F default color");
    }
}
