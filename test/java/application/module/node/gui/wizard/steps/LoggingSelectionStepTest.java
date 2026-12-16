package application.module.node.gui.wizard.steps;

import application.module.node.gui.wizard.WizardContext;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.BorderLayout;
import java.awt.Color;
import java.util.List;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link LoggingSelectionStep} (G5) — the logging-profile selection, driven
 * through the step's injectable hook (the profile-name listing is stubbed, so the
 * tests never touch the real {@code ./conf} tree).
 */
@DisplayName("LoggingSelectionStep (G5: logging profile selection)")
class LoggingSelectionStepTest {

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @Test
    @DisplayName("id / title / header icon")
    void identity() {
        LoggingSelectionStep step = new LoggingSelectionStep();
        assertEquals("logging-selection", step.getId());
        assertEquals("Logging", step.getTitle());
        assertEquals(FontAwesome.COG, step.getHeaderIcon());
    }

    @Test
    @DisplayName("the combo lists the default entry first, then the existing profiles")
    void comboListsDefaultThenProfiles() {
        LoggingSelectionStep step = stubbedStep(List.of("verbose", "quiet"));
        step.onEnter(new WizardContext());
        assertEquals(LoggingSelectionStep.DEFAULT_ENTRY, step.getProfileCombo().getItemAt(0));
        assertEquals("verbose", step.getProfileCombo().getItemAt(1));
        assertEquals("quiet", step.getProfileCombo().getItemAt(2));
    }

    @Test
    @DisplayName("onExit mirrors the selected profile into the context")
    void onExitMirrorsSelection() {
        LoggingSelectionStep step = stubbedStep(List.of("verbose"));
        WizardContext ctx = new WizardContext();
        step.onEnter(ctx);
        step.getProfileCombo().setSelectedItem("verbose");
        step.onExit(ctx);
        assertEquals("verbose", ctx.getSelectedLoggingProfileName());
    }

    @Test
    @DisplayName("the default entry mirrors a null selection (the default seeding applies)")
    void defaultEntryMirrorsNull() {
        LoggingSelectionStep step = stubbedStep(List.of("verbose"));
        WizardContext ctx = new WizardContext();
        step.onEnter(ctx);
        step.getProfileCombo().setSelectedIndex(0);
        step.onExit(ctx);
        assertNull(ctx.getSelectedLoggingProfileName());
    }

    @Test
    @DisplayName("the create button opens the new-profile flow (injected), adds and selects the created profile")
    void createButtonAddsAndSelects() {
        LoggingSelectionStep step = stubbedStep(List.of("quiet"));
        step.setProfileCreator(() -> "verbose2");
        WizardContext ctx = new WizardContext();
        step.onEnter(ctx);
        step.getCreateButton().doClick();
        assertEquals("verbose2", step.getProfileCombo().getSelectedItem());
        step.onExit(ctx);
        assertEquals("verbose2", ctx.getSelectedLoggingProfileName());
    }

    @Test
    @DisplayName("a cancelled create (null) keeps the current selection")
    void cancelledCreateKeepsSelection() {
        LoggingSelectionStep step = stubbedStep(List.of("quiet"));
        step.setProfileCreator(() -> null);
        WizardContext ctx = new WizardContext();
        step.onEnter(ctx);
        step.getCreateButton().doClick();
        assertEquals(LoggingSelectionStep.DEFAULT_ENTRY, step.getProfileCombo().getSelectedItem());
    }

    @Test
    @DisplayName("logging is never auto-skipped (the node always gets a logging assignment)")
    void neverAutoSkips() {
        assertFalse(new LoggingSelectionStep().autoSkip(new WizardContext()));
    }

    @Test
    @DisplayName("the content is top-anchored (no blank gap between the description and the combo row)")
    void contentIsTopAnchored() {
        LoggingSelectionStep step = new LoggingSelectionStep();
        javax.swing.JPanel root = (javax.swing.JPanel) step.getPanel();
        // The step root is a BorderLayout: the content must sit at NORTH
        // (top-anchored), not CENTER — a centered BoxLayout would hand the
        // dialog's extra height to the stretchable text panes, opening a
        // visible gap above the control row (the other steps' structure).
        java.awt.BorderLayout layout = (java.awt.BorderLayout) root.getLayout();
        assertNotNull(layout.getLayoutComponent(BorderLayout.NORTH),
                "the step content must be top-anchored (BorderLayout.NORTH)");
        assertNull(layout.getLayoutComponent(BorderLayout.CENTER),
                "the step content must not be centered (BorderLayout.CENTER)");
    }

    @Test
    @DisplayName("the (default) entry renders italic in the popup; real profiles stay plain")
    void defaultEntryIsItalicInPopup() {
        LoggingSelectionStep step = stubbedStep(List.of("verbose"));
        step.onEnter(new WizardContext());
        javax.swing.JList<String> list = new javax.swing.JList<>();
        list.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 12));
        @SuppressWarnings({"unchecked", "rawtypes"})
        javax.swing.ListCellRenderer renderer = step.getProfileCombo().getRenderer();

        javax.swing.JLabel defaultCell = (javax.swing.JLabel) renderer.getListCellRendererComponent(
                list, LoggingSelectionStep.DEFAULT_ENTRY, 0, false, false);
        assertEquals(LoggingSelectionStep.DEFAULT_ENTRY, defaultCell.getText());
        assertTrue(defaultCell.getFont().isItalic(),
                "the virtual (default) entry must read italic (the profile-combo convention)");

        @SuppressWarnings("unchecked")
        javax.swing.JLabel profileCell = (javax.swing.JLabel) renderer.getListCellRendererComponent(
                list, "verbose", 1, false, false);
        assertEquals("verbose", profileCell.getText());
        assertFalse(profileCell.getFont().isItalic(),
                "the italic cue must not leak onto the real profile rows");
    }

    @Test
    @DisplayName("the collapsed selector shows the italic cue only for the (default) selection")
    void collapsedStyleFollowsSelection() {
        LoggingSelectionStep step = stubbedStep(List.of("verbose"));
        javax.swing.JComboBox<String> combo = step.getProfileCombo();
        combo.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 12));
        WizardContext ctx = new WizardContext();
        step.onEnter(ctx); // (default) is selected initially
        assertTrue(combo.getFont().isItalic(), "(default) selection must read italic (collapsed)");
        combo.setSelectedItem("verbose");
        assertFalse(combo.getFont().isItalic(), "a real profile selection must read plain (collapsed)");
        combo.setSelectedItem(LoggingSelectionStep.DEFAULT_ENTRY);
        assertTrue(combo.getFont().isItalic(), "re-selecting (default) must restore the italic cue");
    }

    @Test
    void selectedColorFollowsFlagSelectionAndControlState() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            boolean previous = ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR;
            try {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                LoggingSelectionStep step = stubbedStep(List.of("verbose", "quiet"));
                step.onEnter(new WizardContext());
                JComboBox<String> combo = step.getProfileCombo();
                JList<String> list = new JList<>();
                list.setForeground(Color.BLACK);
                list.setSelectionForeground(Color.MAGENTA);
                assertEquals(GuiColors.getSelected(), combo.getForeground());
                JLabel defaultCell = (JLabel) combo.getRenderer().getListCellRendererComponent(
                        list, LoggingSelectionStep.DEFAULT_ENTRY, 0, false, false);
                assertEquals(GuiColors.getSelected(), defaultCell.getForeground());
                assertTrue(defaultCell.getFont().isItalic());
                JLabel hovered = (JLabel) combo.getRenderer().getListCellRendererComponent(
                        list, "verbose", 1, true, false);
                assertEquals(Color.MAGENTA, hovered.getForeground());

                combo.setSelectedItem("verbose");
                assertFalse(combo.getFont().isItalic());
                assertEquals(GuiColors.getSelected(), combo.getRenderer()
                        .getListCellRendererComponent(list, "verbose", 1, false, false).getForeground());
                assertEquals(UIManager.getColor("List.foreground"), combo.getRenderer()
                        .getListCellRendererComponent(list, LoggingSelectionStep.DEFAULT_ENTRY, 0, false, false)
                        .getForeground());
                combo.updateUI();
                assertEquals(GuiColors.getSelected(), combo.getForeground());
                assertEquals(GuiColors.getSelected(), combo.getRenderer()
                        .getListCellRendererComponent(list, "verbose", 1, false, false).getForeground());

                combo.setEnabled(false);
                assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
                combo.setEnabled(true);
                combo.setEditable(true);
                assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
                combo.setEditable(false);
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = false;
                combo.setSelectedItem("quiet");
                assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
                assertEquals(Color.BLACK, combo.getRenderer()
                        .getListCellRendererComponent(list, "quiet", 2, false, false).getForeground());
                combo.setSelectedIndex(-1);
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                combo.setEnabled(false);
                combo.setEnabled(true);
                assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
            } finally {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = previous;
            }
        });
    }

    @Test
    @DisplayName("the settings gear is hidden for (default) and visible for a real profile")
    void settingsGearFollowsSelection() {
        LoggingSelectionStep step = stubbedStep(List.of("verbose", "quiet"));
        WizardContext ctx = new WizardContext();
        step.onEnter(ctx); // (default) is selected initially
        javax.swing.JButton gear = step.getLoggingConfigButton();
        assertNotNull(gear);
        assertFalse(gear.isVisible(), "the gear has no logging profile to configure for (default)");
        step.getProfileCombo().setSelectedItem("verbose");
        assertTrue(gear.isVisible(), "the gear appears while a real logging profile is selected");
        step.getProfileCombo().setSelectedItem(LoggingSelectionStep.DEFAULT_ENTRY);
        assertFalse(gear.isVisible(), "the gear hides again for (default)");
    }

    @Test
    @DisplayName("the settings gear tooltip names the logging-profile configuration")
    void settingsGearTooltip() {
        LoggingSelectionStep step = new LoggingSelectionStep();
        String tooltip = step.getLoggingConfigButton().getToolTipText();
        assertNotNull(tooltip);
        assertTrue(tooltip.contains("logging profile configuration"),
                "the gear tooltip must name the logging-profile configuration surface: " + tooltip);
    }

    @Test
    @DisplayName("the settings gear opens the configuration surface for the selected profile")
    void settingsGearOpensSelectedProfileConfig() {
        LoggingSelectionStep step = stubbedStep(List.of("verbose", "quiet"));
        WizardContext ctx = new WizardContext();
        step.onEnter(ctx);
        java.util.List<String> opened = new java.util.ArrayList<>();
        java.awt.Component[] parents = new java.awt.Component[1];
        step.setProfileConfigOpener((parent, name) -> {
            parents[0] = parent;
            opened.add(name);
        });
        step.getProfileCombo().setSelectedItem("quiet");
        step.getLoggingConfigButton().doClick();
        assertEquals(List.of("quiet"), opened, "the opener must receive the selected profile name");
        assertSame(step.getPanel(), parents[0], "the opener must receive the step panel as parent");
    }

    @Test
    @DisplayName("the settings gear is a no-op while (default) is selected (no profile to configure)")
    void settingsGearNoOpForDefault() {
        LoggingSelectionStep step = stubbedStep(List.of("verbose"));
        WizardContext ctx = new WizardContext();
        step.onEnter(ctx);
        java.util.List<String> opened = new java.util.ArrayList<>();
        step.setProfileConfigOpener((parent, name) -> opened.add(name));
        step.getLoggingConfigButton().doClick();
        assertTrue(opened.isEmpty(), "(default) has no profile file — the opener must not fire");
    }

    /** A step whose file I/O is fully stubbed (the profile-name listing). */
    private static LoggingSelectionStep stubbedStep(List<String> names) {
        LoggingSelectionStep step = new LoggingSelectionStep();
        step.setProfileNames(() -> names);
        return step;
    }
}