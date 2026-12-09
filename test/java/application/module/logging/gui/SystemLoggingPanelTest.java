package application.module.logging.gui;

import application.module.logging.LoggingProfileRepository;
import application.utils.config.ModuleIds;
import application.utils.gui.GuiColors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link SystemLoggingPanel} — the thin system (JVM-global) adapter over
 * {@link ModuleLoggingProfilePanel}. Mirrors the {@code NodeLoggingPanelTest}:
 * composition, the four-state model (the init filters are hidden — no init snapshot),
 * the value-typed editors of the system's L0 rows, the system-scoped Apply message and
 * tooltip, and the check-icon assignment state. Construction is pumped on the EDT (the
 * same pattern as {@code LoggingPanelTest}).
 * <p>
 * The assignment tests create short-lived profiles on the DEFAULT conf root (the panel
 * reads {@code conf/system/logging/profile.json} via {@link LoggingProfileRepository})
 * and restore the previous applied marker, so they never leak state into the app.
 * </p>
 */
@DisplayName("SystemLoggingPanel Tests")
class SystemLoggingPanelTest {

    private static void onEdt(Runnable action) {
        try {
            SwingUtilities.invokeAndWait(action);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static SystemLoggingPanel newPanel() {
        final SystemLoggingPanel[] holder = new SystemLoggingPanel[1];
        onEdt(() -> holder[0] = new SystemLoggingPanel());
        return holder[0];
    }

    /** The previous system applied marker (null while none), for test cleanup. */
    private static String previousSystemAppliedMarker() {
        try {
            return new LoggingProfileRepository().getApplied(ModuleIds.SYSTEM);
        } catch (Exception e) {
            return null;
        }
    }

    private static void restoreSystemAppliedMarker(String marker) {
        try {
            new LoggingProfileRepository().setApplied(ModuleIds.SYSTEM, marker);
        } catch (Exception ignored) {
            // best-effort restore
        }
    }

    private static void deleteSystemProfileQuietly(String profile) {
        try {
            new LoggingProfileRepository().delete(ModuleIds.SYSTEM, profile);
        } catch (Exception ignored) {
            // best-effort cleanup
        }
    }

    /** The index of the given item in the combo, or -1. */
    private static int indexOf(JComboBox<String> combo, String item) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (item.equals(combo.getItemAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** A press + release + click on the popup list (the L&F's and the panel's handlers all see it). */
    private static void clickRow(JList<?> list, int x, int y) {
        long when = System.currentTimeMillis();
        onEdt(() -> {
            list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_PRESSED, when, 0, x, y, 1, false));
            list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_RELEASED, when, 0, x, y, 1, false));
            list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_CLICKED, when, 0, x, y, 1, false));
        });
    }

    private static List<String> allLabels(Container root) {
        List<String> out = new ArrayList<>();
        collectLabels(root, out);
        return out;
    }

    private static void collectLabels(Container c, List<String> out) {
        for (Component child : c.getComponents()) {
            if (child instanceof JLabel) {
                out.add(((JLabel) child).getText());
            }
            if (child instanceof Container) {
                collectLabels((Container) child, out);
            }
        }
    }

    private static JComponent editorForLabel(Container root, String label) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JLabel) {
                if (baseLabel(label).equals(baseLabel(((JLabel) child).getText())) && i + 1 < root.getComponentCount()) {
                    JComponent next = (JComponent) root.getComponent(i + 1);
                    // The editor sits inside the row's value cell (editor + per-row
                    // "Remove key" trash icon) — unwrap the cell.
                    if (next instanceof Container cell) {
                        for (Component inner : cell.getComponents()) {
                            if (inner instanceof JComboBox || inner instanceof javax.swing.JTextField) {
                                return (JComponent) inner;
                            }
                        }
                    }
                    return next;
                }
            } else if (child instanceof Container) {
                JComponent found = editorForLabel((Container) child, label);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** The (first) text field inside the given component tree (a combo's editor text, may be null). */
    private static javax.swing.JTextField findTextField(JComponent component) {
        if (component instanceof javax.swing.JTextField textField) {
            return textField;
        }
        if (component instanceof Container) {
            for (Component child : component.getComponents()) {
                if (child instanceof JComponent) {
                    javax.swing.JTextField found = findTextField((JComponent) child);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    /** The editor text field of an editable value combo (may be null). */
    private static javax.swing.JTextField textFieldOf(JComboBox<?> combo) {
        return findTextField((JComponent) combo.getEditor().getEditorComponent());
    }

    private interface ComponentConsumer {
        void accept(Component component);
    }

    private static void walk(Container root, ComponentConsumer consumer) {
        for (Component child : root.getComponents()) {
            consumer.accept(child);
            if (child instanceof Container) {
                walk((Container) child, consumer);
            }
        }
    }

    private static JLabel findLabel(Container root, String text) {
        final JLabel[] holder = new JLabel[1];
        walk(root, c -> {
            if (holder[0] == null && c instanceof JLabel
                    && baseLabel(text).equals(baseLabel(((JLabel) c).getText()))) {
                holder[0] = (JLabel) c;
            }
        });
        return holder[0];
    }

    private static JCheckBox findCheckBox(Container root, String text) {
        final JCheckBox[] holder = new JCheckBox[1];
        walk(root, c -> {
            if (holder[0] == null && c instanceof JCheckBox && text.equals(((JCheckBox) c).getText())) {
                holder[0] = (JCheckBox) c;
            }
        });
        return holder[0];
    }

    private static JButton findButtonByTooltip(Container root, String tooltipFragment) {
        final JButton[] holder = new JButton[1];
        walk(root, c -> {
            if (holder[0] == null && c instanceof JButton) {
                String tooltip = ((JButton) c).getToolTipText();
                if (tooltip != null && tooltip.contains(tooltipFragment)) {
                    holder[0] = (JButton) c;
                }
            }
        });
        return holder[0];
    }

    /** Strips the trailing " *" (unsaved) and the "(=value)" init suffix from a row label. */
    private static String baseLabel(String label) {
        if (label == null) {
            return "";
        }
        String out = label;
        int eq = out.indexOf(" (=");
        if (eq > 0) {
            out = out.substring(0, eq);
        }
        if (out.endsWith(" *")) {
            out = out.substring(0, out.length() - 2);
        }
        return out;
    }

    @Test
    @DisplayName("is a ModuleLoggingProfilePanel; getCorePanel() returns itself")
    void composition() {
        SystemLoggingPanel panel = newPanel();
        assertInstanceOf(ModuleLoggingProfilePanel.class, panel);
        assertSame(panel, panel.getCorePanel());
    }

    @Test
    @DisplayName("the system tab keeps no init snapshot: the init-state filters are hidden")
    void fourStateModelHidesInitFilters() {
        SystemLoggingPanel panel = newPanel();
        JCheckBox savedInitFilter = findCheckBox(panel, "Saved Init");
        assertNotNull(savedInitFilter, "the 'Saved Init' checkbox still exists in the tree");
        assertFalse(savedInitFilter.isVisible(), "the system tab hides the Saved Init filter");
        JCheckBox unsavedInitFilter = findCheckBox(panel, "Unsaved Init");
        assertNotNull(unsavedInitFilter, "the 'Unsaved Init' checkbox still exists in the tree");
        assertFalse(unsavedInitFilter.isVisible(), "the system tab hides the Unsaved Init filter");
    }

    @Test
    @DisplayName("the virtual Default uses the applied axis: the two boxes read Not applied / Applied")
    void defaultSelectionUsesAppliedAxis() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "sys-default-2state-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        repo.create(ModuleIds.SYSTEM, profile, new Properties());
        try {
            SystemLoggingPanel panel = newPanel();
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> combo.setSelectedItem("(default)"));
            JCheckBox notApplied = findCheckBox(panel, "Not applied");
            assertNotNull(notApplied, "the 'Not applied' box is present");
            assertTrue(notApplied.isVisible(), "the 'Not applied' box is visible for the virtual Default");
            JCheckBox applied = findCheckBox(panel, "Applied");
            assertNotNull(applied, "the 'Applied' box is present");
            assertTrue(applied.isVisible(), "the 'Applied' box is visible for the virtual Default");
            JCheckBox unsavedApplied = findCheckBox(panel, "Unsaved Applied");
            assertNotNull(unsavedApplied, "the 'Unsaved Applied' box still exists in the tree");
            assertFalse(unsavedApplied.isVisible(), "the 'Unsaved Applied' box is hidden for the virtual Default");
            JCheckBox saved = findCheckBox(panel, "Saved");
            assertNotNull(saved, "the 'Saved' box still exists in the tree");
            assertFalse(saved.isVisible(), "the 'Saved' box is hidden for the virtual Default");
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("a real (file-backed) profile keeps all four 'Show values' boxes")
    void realProfileKeepsFourShowValuesBoxes() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "sys-real-4state-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        repo.create(ModuleIds.SYSTEM, profile, new Properties());
        try {
            SystemLoggingPanel panel = newPanel();
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> combo.setSelectedItem(profile));
            JCheckBox unsavedApplied = findCheckBox(panel, "Unsaved Applied");
            assertNotNull(unsavedApplied, "the 'Unsaved Applied' box is present");
            assertTrue(unsavedApplied.isVisible(), "the Unsaved Applied box is visible for a real profile");
            JCheckBox saved = findCheckBox(panel, "Saved");
            assertNotNull(saved, "the 'Saved' box is present");
            assertTrue(saved.isVisible(), "the Saved box is visible for a real profile");
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("the value cue: italic = the L0 default, bold = the app-startup value")
    void valueEntryStyleDefaultAndStartup() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "sys-style-" + System.nanoTime();
        Properties props = new Properties();
        props.setProperty("level", "WARN"); // differs from the L0 default (INFO)
        repo.create(ModuleIds.SYSTEM, profile, props);
        String previous = previousSystemAppliedMarker();
        repo.setApplied(ModuleIds.SYSTEM, profile); // the system starts with this profile
        try {
            SystemLoggingPanel panel = newPanel(); // the profile is the effective (startup) profile
            assertEquals(Font.PLAIN, panel.valueEntryStyle("level", "ERROR"),
                    "a value that is neither the default nor the startup value is plain");
            assertEquals(Font.ITALIC, panel.valueEntryStyle("level", "INFO"),
                    "the built-in (L0) default value is italic");
            assertEquals(Font.BOLD, panel.valueEntryStyle("level", "WARN"),
                    "the value the app loaded with at startup is bold");
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("the virtual Default rows derive the applied two-state (the state reads Applied / Not applied)")
    void defaultSelectionRowsUseAppliedAxis() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "sys-default-rowstate-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        repo.create(ModuleIds.SYSTEM, profile, new Properties());
        try {
            SystemLoggingPanel panel = newPanel();
            onEdt(() -> panel.getProfileCombo().setSelectedItem("(default)"));
            JComponent editor = editorForLabel(panel, "level");
            String tooltip = editor.getToolTipText();
            assertNotNull(tooltip, "the level editor exposes its state on hover");
            assertTrue(tooltip.contains("Applied") || tooltip.contains("Not applied"),
                    "the virtual Default row state reads on the applied axis; tooltip=" + tooltip);
            assertFalse(tooltip.contains("Status: Saved") || tooltip.contains("Status: Unsaved"),
                    "no saved-axis state name for the virtual Default; tooltip=" + tooltip);
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("the value combo cell carries the value cue (italic for the L0 default value)")
    void valueComboCellCarriesValueCue() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "sys-valuecue-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        repo.create(ModuleIds.SYSTEM, profile, new Properties());
        try {
            SystemLoggingPanel panel = newPanel();
            onEdt(() -> panel.getProfileCombo().setSelectedItem("(default)")); // level = the L0 default (INFO)
            JComboBox<?> level = assertInstanceOf(JComboBox.class, editorForLabel(panel, "level"),
                    "the level editor is a combo");
            String value = (String) level.getSelectedItem();
            @SuppressWarnings("unchecked")
            javax.swing.ListCellRenderer<String> renderer = (javax.swing.ListCellRenderer<String>) level.getRenderer();
            javax.swing.JList<String> list = new javax.swing.JList<>();
            JLabel cell = (JLabel) renderer.getListCellRendererComponent(list, value, -1, false, false);
            assertTrue(cell.getFont().isItalic(),
                    "the L0 default value ('" + value + "') is rendered italic in the value combo; font=" + cell.getFont());
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("the system L0 rows are value-typed (level classic combo, console buffer editable)")
    void valueTypedEditor() {
        SystemLoggingPanel panel = newPanel();
        // The global root level carries a log4j2 level default (INFO), so makeEditor()
        // renders it as a classic (non-editable) combo over the predefined level list.
        JComboBox<?> level = assertInstanceOf(JComboBox.class, editorForLabel(panel, "level"),
                "the global root level editor must be a combo");
        assertFalse(level.isEditable(), "the level editor is a classic (non-editable) combo");
        JComboBox<?> max = assertInstanceOf(JComboBox.class, editorForLabel(panel, "console.maxLines"),
                "the console buffer editor must be an editable combo");
        assertTrue(max.isEditable(), "the console.buffer editor is an editable combo");
    }

    @Test
    @DisplayName("typing a value away from the default re-derives the row: unsaved (white) + the star, the stale italic cue is cleared")
    void typingAValueMakesTheRowUnsaved() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "sys-typed-unsaved-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        // Empty profile: console.maxLines falls back to the L0 default (1500) on both
        // the saved and the applied axis — the row loads clean (not unsaved).
        repo.create(ModuleIds.SYSTEM, profile, new Properties());
        try {
            SystemLoggingPanel panel = newPanel();
            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, "console.maxLines"),
                    "the console buffer editor must be an editable combo");
            javax.swing.JTextField field = textFieldOf(combo);
            assertNotNull(field, "the editable combo exposes its editor text field");
            assertEquals("1500", field.getText(), "the row loads with the L0 default value");
            assertTrue(field.getFont().isItalic(), "the default (1500) value reads italic; font=" + field.getFont());
            JLabel label = findLabel(panel, "console.maxLines");
            assertNotNull(label, "the row label exists");
            assertFalse(label.getText().endsWith(" *"), "the unedited row is not unsaved; label=" + label.getText());
            // The reported bug: editing 1500 -> 15002 left the row "saved" and non-white.
            // The document event must re-derive the row to UNSAVED (the unsaved color
            // + the star) and clear the stale italic cue (15002 is neither the default
            // nor the startup value).
            onEdt(() -> field.setText("15002"));
            onEdt(() -> { });
            assertEquals("15002", field.getText());
            assertTrue(label.getText().endsWith(" *"), "the edited row is unsaved (star); label=" + label.getText());
            assertEquals(GuiColors.getUnsaved(), field.getForeground(),
                    "the changed value reads unsaved (white); color=" + field.getForeground());
            assertEquals(GuiColors.getUnsaved(), label.getForeground(),
                    "the row label reads unsaved (white); color=" + label.getForeground());
            assertFalse(field.getFont().isItalic(), "the stale italic cue is cleared; font=" + field.getFont());
            assertFalse(field.getFont().isBold(), "15002 is not this profile's initialized value; font=" + field.getFont());
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("live no-profile mode: typing in the editable combo re-derives the row to not-applied immediately")
    void noProfileTypingInEditableComboUpdatesStateImmediately() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String previous = previousSystemAppliedMarker();
        repo.setApplied(ModuleIds.SYSTEM, null); // the live environment: no assignment
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(repo.listProfiles(ModuleIds.SYSTEM).isEmpty(),
                    "requires the live no-profile environment (no system logging profiles on disk)");
            SystemLoggingPanel panel = newPanel();
            assertEquals("(default)", panel.getProfileCombo().getSelectedItem(),
                    "the virtual (default) entry is selected while no profile is assigned");
            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, "console.maxLines"),
                    "the console buffer editor is an editable combo");
            assertTrue(combo.isEditable(), "the console buffer editor is editable");
            javax.swing.JTextField field = textFieldOf(combo);
            JLabel label = findLabel(panel, "console.maxLines");
            assertNotNull(label, "the row label exists");
            // The untouched row matches the running (L0) baseline -> Applied (green).
            assertEquals(GuiColors.getApplied(), label.getForeground(),
                    "the untouched row reads applied; color=" + label.getForeground());
            // The reported bug: typing did not refresh the row's state immediately.
            onEdt(() -> field.setText("15002"));
            onEdt(() -> { });
            assertEquals("15002", field.getText());
            assertEquals(GuiColors.getUnsaved(), label.getForeground(),
                    "the state must refresh immediately on typing; color=" + label.getForeground());
            assertTrue(label.getText().endsWith(" *"),
                    "the edited row carries the unsaved star; label=" + label.getText());
            // And typing back to the baseline re-reads applied immediately.
            onEdt(() -> field.setText("1500"));
            onEdt(() -> { });
            assertEquals(GuiColors.getApplied(), label.getForeground(),
                    "restoring the baseline value re-reads applied immediately; color=" + label.getForeground());
        } finally {
            restoreSystemAppliedMarker(previous);
        }
    }

    @Test
    @DisplayName("no-profile (default): the unsaved star tracks the SAVED (L0) baseline, not the applied (running) one")
    void noProfileUnsavedStarTracksSavedNotApplied() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String previous = previousSystemAppliedMarker();
        repo.setApplied(ModuleIds.SYSTEM, null); // the live environment: no assignment
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(repo.listProfiles(ModuleIds.SYSTEM).isEmpty(),
                    "requires the live no-profile environment (no system logging profiles on disk)");
            SystemLoggingPanel panel = newPanel();
            assertEquals("(default)", panel.getProfileCombo().getSelectedItem(),
                    "the virtual (default) entry is selected while no profile is assigned");
            String key = "console.maxLines";
            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, key),
                    "the console buffer editor is an editable combo");
            javax.swing.JTextField field = textFieldOf(combo);
            String savedValue = field.getText();
            // The loaded editor value is the L0 (saved) baseline. Diverge the APPLIED
            // (running) baseline from it: the row now DIFFERS from the running
            // configuration (not applied) while still EQUALING the saved (L0) default.
            Properties divergentApplied = new Properties();
            divergentApplied.setProperty(key, "99999"); // deliberately not the L0 default
            onEdt(() -> panel.overrideAppliedBaseline(divergentApplied));
            onEdt(panel::reevaluateRowStates);
            JLabel label = findLabel(panel, key);
            assertNotNull(label, "the row label exists after the re-render");
            @SuppressWarnings("unchecked")
            javax.swing.ListCellRenderer<String> profileRenderer =
                    (javax.swing.ListCellRenderer<String>) panel.getProfileCombo().getRenderer();
            javax.swing.JList<String> profileList = new javax.swing.JList<>();
            onEdt(() -> {
                JLabel profileCell = (JLabel) profileRenderer.getListCellRendererComponent(
                        profileList, "(default)", -1, false, false);
                assertFalse(profileCell.getText().endsWith(" *"),
                        "the profile has no star when editor values equal the saved L0 defaults, "
                                + "even though one row is not applied");
            });
            // Not applied (it differs from the running baseline): the unsaved color...
            assertEquals(GuiColors.getUnsaved(), label.getForeground(),
                    "a row differing from the running baseline reads not-applied; color=" + label.getForeground());
            // ...but it EQUALS the saved (L0) default, so it must NOT carry the star.
            assertFalse(label.getText().endsWith(" *"),
                    "a row equal to the saved default carries no star while not applied; label=" + label.getText());
            // Editing to the applied value: it now EQUALS the running configuration
            // (applied, green) while DIFFERING from the saved (L0) default -> the star.
            onEdt(() -> field.setText("99999"));
            onEdt(() -> { });
            assertEquals(GuiColors.getApplied(), label.getForeground(),
                    "a row matching the running baseline reads applied; color=" + label.getForeground());
            assertTrue(label.getText().endsWith(" *"),
                    "a row differing from the saved default carries the star while applied; label=" + label.getText());
            onEdt(() -> {
                JComboBox<?> profileCombo = panel.getProfileCombo();
                JLabel profileCell = (JLabel) profileRenderer.getListCellRendererComponent(
                        profileList, "(default)", -1, false, false);
                assertTrue(profileCell.getText().endsWith(" *"),
                        "the collapsed selection's renderer immediately marks the dirty virtual default");
                assertEquals(profileCell.getForeground(), profileCombo.getForeground(),
                        "the closed combo and its selected popup row show the same applied/selected color");
            });
            onEdt(() -> field.setText(savedValue));
            onEdt(() -> { });
            onEdt(() -> {
                JLabel profileCell = (JLabel) profileRenderer.getListCellRendererComponent(
                        profileList, "(default)", -1, false, false);
                assertFalse(profileCell.getText().endsWith(" *"),
                        "reverting to the saved L0 value immediately removes the collapsed star");
            });
        } finally {
            restoreSystemAppliedMarker(previous);
        }
    }

    @Test
    @DisplayName("no-profile (default): 'Reset to Saved' is active and reverts the editor to the hardcoded L0 default")
    void noProfileResetToSavedRevertsToHardcodedDefault() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String previous = previousSystemAppliedMarker();
        repo.setApplied(ModuleIds.SYSTEM, null); // no assignment -> virtual (default) entry
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(repo.listProfiles(ModuleIds.SYSTEM).isEmpty(),
                    "requires the live no-profile environment (no system logging profiles on disk)");
            SystemLoggingPanel panel = newPanel();
            assertEquals("(default)", panel.getProfileCombo().getSelectedItem(),
                    "the virtual (default) entry is selected while no profile is assigned");

            // "Reset to Saved" is active on (default): its saved baseline is the
            // built-in L0 default, so it doubles as "reset to the hardcoded default".
            JButton resetSaved = findButtonByTooltip(panel, "Reset to Saved<br>");
            assertNotNull(resetSaved, "the 'Reset to Saved' button exists");
            assertTrue(resetSaved.isEnabled(),
                    "'Reset to Saved' is enabled on the (default) entry (it resets to the L0 default)");

            // Edit a row away from its L0 value, then "Reset to Saved" reverts it.
            String key = "console.maxLines";
            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, key),
                    "the console buffer editor is an editable combo");
            javax.swing.JTextField field = textFieldOf(combo);
            String l0Value = field.getText(); // the hardcoded L0 default
            onEdt(() -> field.setText("424242"));
            assertEquals("424242", field.getText(), "the row is edited away from the L0 value");
            onEdt(resetSaved::doClick);
            assertEquals(l0Value, field.getText(),
                    "'Reset to Saved' reverts the (default) row to the hardcoded L0 value");
        } finally {
            restoreSystemAppliedMarker(previous);
        }
    }


    /** Lays the panel out recursively (the appearance test's geometry pattern). */
    private static void layoutRecursively(javax.swing.JComponent component) {
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (child instanceof javax.swing.JComponent inner) {
                    layoutRecursively(inner);
                }
            }
            container.doLayout();
        }
        component.validate();
    }

    @Test
    @DisplayName("the COLLAPSED profile selector carries the appearance cues (italic for (default), bold for the startup profile)")
    void collapsedProfileSelectorCarriesFontCues() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String previous = previousSystemAppliedMarker();
        // The cue is applied ON TOP of the L&F base font (the test JVM's base style
        // may itself carry style bits — compare the cue bits relatively).
        java.awt.Font base = javax.swing.UIManager.getFont("ComboBox.font");
        int baseCue = base == null ? 0 : base.getStyle() & (Font.ITALIC | Font.BOLD);
        try {
            // Case 1 — the live environment: no profile assigned, the app started with
            // the built-in default, so (default) is BOTH the default (italic) and the
            // startup (bold) profile -> the collapsed selector carries both cues.
            repo.setApplied(ModuleIds.SYSTEM, null);
            SystemLoggingPanel panel = newPanel();
            assertEquals("(default)", panel.getProfileCombo().getSelectedItem(),
                    "(default) is selected while unassigned");
            int cue = panel.getProfileCombo().getFont().getStyle() & (Font.ITALIC | Font.BOLD);
            assertEquals(baseCue | Font.ITALIC | Font.BOLD, cue,
                    "the collapsed (default) entry carries the italic + bold cues; font="
                            + panel.getProfileCombo().getFont());

            // Case 2 — a profile assigned at startup: the collapsed selector carries
            // the bold (startup) cue for it, and NO cue for any other profile.
            String startup = "sys-collapsed-startup-" + System.nanoTime();
            String other = "sys-collapsed-other-" + System.nanoTime();
            repo.create(ModuleIds.SYSTEM, startup, new Properties());
            repo.create(ModuleIds.SYSTEM, other, new Properties());
            repo.setApplied(ModuleIds.SYSTEM, startup);
            try {
                SystemLoggingPanel started = newPanel();
                assertEquals(startup, started.getProfileCombo().getSelectedItem(),
                        "the assigned-at-startup profile is pre-selected");
                int startupCue = started.getProfileCombo().getFont().getStyle() & (Font.ITALIC | Font.BOLD);
                assertEquals(baseCue | Font.BOLD, startupCue,
                        "the collapsed startup profile carries only the bold cue; font="
                                + started.getProfileCombo().getFont());
                onEdt(() -> started.getProfileCombo().setSelectedItem(other));
                int plainCue = started.getProfileCombo().getFont().getStyle() & (Font.ITALIC | Font.BOLD);
                assertEquals(baseCue, plainCue,
                        "a non-startup profile carries no cue (reverts to the base font); font="
                                + started.getProfileCombo().getFont());
            } finally {
                repo.setApplied(ModuleIds.SYSTEM, null);
                deleteSystemProfileQuietly(startup);
                deleteSystemProfileQuietly(other);
            }
        } finally {
            restoreSystemAppliedMarker(previous);
        }
    }

    @Test
    @DisplayName("the collapsed profile selector's size never changes with the selected profile's cue (the appearance-module width stability)")
    void collapsedProfileSelectorSizeStableAcrossCueFonts() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String previous = previousSystemAppliedMarker();
        try {
            repo.setApplied(ModuleIds.SYSTEM, null);
            SystemLoggingPanel panel = newPanel();
            assertEquals("(default)", panel.getProfileCombo().getSelectedItem(),
                    "(default) is selected while unassigned");
            onEdt(() -> {
                panel.setSize(900, 600);
                layoutRecursively(panel);
            });
            JComboBox<String> combo = panel.getProfileCombo();
            java.awt.Dimension pinned = combo.getPreferredSize();
            java.awt.Font base = javax.swing.UIManager.getFont("ComboBox.font");
            int[] styles = {java.awt.Font.PLAIN, java.awt.Font.BOLD, java.awt.Font.ITALIC,
                    java.awt.Font.BOLD | java.awt.Font.ITALIC};
            for (int style : styles) {
                onEdt(() -> combo.setFont(base.deriveFont(style)));
                assertEquals(pinned, combo.getPreferredSize(),
                        "the combo's preferred size must stay pinned for font style " + style);
            }
        } finally {
            restoreSystemAppliedMarker(previous);
        }
    }

    @Test
    @DisplayName("FlatLaf: the editable combo keeps its document listener across a value-combo model rebuild (state refreshes on typing)")
    void flatLafModelRebuildKeepsEditorListener() throws Exception {
        final javax.swing.LookAndFeel[] previous = new javax.swing.LookAndFeel[1];
        onEdt(() -> {
            previous[0] = javax.swing.UIManager.getLookAndFeel();
            try {
                javax.swing.UIManager.setLookAndFeel("com.formdev.flatlaf.FlatDarkLaf");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String prevMarker = previousSystemAppliedMarker();
        repo.setApplied(ModuleIds.SYSTEM, null);
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(repo.listProfiles(ModuleIds.SYSTEM).isEmpty(),
                    "requires the live no-profile environment (no system logging profiles on disk)");
            SystemLoggingPanel panel = newPanel();
            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, "console.maxLines"),
                    "the console buffer editor is an editable combo");
            javax.swing.JTextField before = textFieldOf(combo);
            assertNotNull(before, "the editable combo exposes its editor text field");
            // Trigger the structural re-evaluation that swaps the value combo's model
            // (a profile switch / refresh does this in the live app).
            onEdt(panel::reevaluateRowStates);
            javax.swing.JTextField after = textFieldOf(combo);
            assertNotNull(after, "the combo still exposes an editor text field after the rebuild");
            assertSame(before, after, "the L&F replaced the editor text field on the model swap - "
                    + "the document listener is now on a detached field and typing no longer refreshes the row state");
        } finally {
            restoreSystemAppliedMarker(prevMarker);
            onEdt(() -> {
                try {
                    if (previous[0] != null) {
                        javax.swing.UIManager.setLookAndFeel(previous[0].getClass().getName());
                    }
                } catch (Exception ignored) {
                    // best-effort L&F restore
                }
            });
        }
    }

    @Test
    @DisplayName("FlatLaf (the live app's L&F): typing in the editable combo re-derives the row to not-applied immediately")
    void flatLafNoProfileTypingUpdatesStateImmediately() throws Exception {
        final javax.swing.LookAndFeel[] previous = new javax.swing.LookAndFeel[1];
        onEdt(() -> {
            previous[0] = javax.swing.UIManager.getLookAndFeel();
            try {
                javax.swing.UIManager.setLookAndFeel("com.formdev.flatlaf.FlatDarkLaf");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String prevMarker = previousSystemAppliedMarker();
        repo.setApplied(ModuleIds.SYSTEM, null);
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(repo.listProfiles(ModuleIds.SYSTEM).isEmpty(),
                    "requires the live no-profile environment (no system logging profiles on disk)");
            SystemLoggingPanel panel = newPanel();
            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, "console.maxLines"),
                    "the console buffer editor is an editable combo");
            javax.swing.JTextField field = textFieldOf(combo);
            // The live sequence: a structural re-evaluation happens (profile machinery
            // refreshes — it re-renders the grid, so the row label is a fresh instance),
            // then the user types — the LIVE row's state must still refresh immediately.
            onEdt(panel::reevaluateRowStates);
            JLabel liveLabel = findLabel(panel, "console.maxLines");
            assertNotNull(liveLabel, "the row label exists after the re-render");
            onEdt(() -> field.setText("15002"));
            onEdt(() -> { });
            assertEquals("15002", field.getText());
            assertEquals(GuiColors.getUnsaved(), liveLabel.getForeground(),
                    "the state must refresh immediately on typing (FlatLaf); color=" + liveLabel.getForeground());
            assertTrue(liveLabel.getText().endsWith(" *"),
                    "the edited row carries the unsaved star; label=" + liveLabel.getText());
        } finally {
            restoreSystemAppliedMarker(prevMarker);
            onEdt(() -> {
                try {
                    if (previous[0] != null) {
                        javax.swing.UIManager.setLookAndFeel(previous[0].getClass().getName());
                    }
                } catch (Exception ignored) {
                    // best-effort L&F restore
                }
            });
        }
    }

    @Test
    @DisplayName("FlatLaf: after an L&F updateUI() walk (editor field replacement) typing still refreshes the state immediately")
    void flatLafTypingAfterUiWalkUpdatesStateImmediately() throws Exception {
        final javax.swing.LookAndFeel[] previous = new javax.swing.LookAndFeel[1];
        onEdt(() -> {
            previous[0] = javax.swing.UIManager.getLookAndFeel();
            try {
                javax.swing.UIManager.setLookAndFeel("com.formdev.flatlaf.FlatDarkLaf");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String prevMarker = previousSystemAppliedMarker();
        repo.setApplied(ModuleIds.SYSTEM, null);
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(repo.listProfiles(ModuleIds.SYSTEM).isEmpty(),
                    "requires the live no-profile environment (no system logging profiles on disk)");
            SystemLoggingPanel panel = newPanel();
            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, "console.maxLines"),
                    "the console buffer editor is an editable combo");
            javax.swing.JTextField before = textFieldOf(combo);
            // The live app runs L&F/font update walks (theme or font apply): an
            // editable combo's updateUI() REPLACES its editor text field.
            onEdt(() -> javax.swing.SwingUtilities.updateComponentTreeUI(panel));
            javax.swing.JTextField live = textFieldOf(combo);
            assertNotNull(live, "the combo still exposes an editor text field after the UI walk");
            onEdt(() -> live.setText("15002"));
            JLabel liveLabel = findLabel(panel, "console.maxLines");
            assertEquals("15002", live.getText());
            assertEquals(GuiColors.getUnsaved(), liveLabel.getForeground(),
                    "the state must refresh immediately on typing after an L&F UI walk; color="
                            + liveLabel.getForeground() + " (field replaced=" + (before != live) + ")");
        } finally {
            restoreSystemAppliedMarker(prevMarker);
            onEdt(() -> {
                try {
                    if (previous[0] != null) {
                        javax.swing.UIManager.setLookAndFeel(previous[0].getClass().getName());
                    }
                } catch (Exception ignored) {
                    // best-effort L&F restore
                }
            });
        }
    }

    @Test
    @DisplayName("the classic level combo's COLLAPSED text carries the value cue (italic for the L0 default value)")
    void classicComboCollapsedTextCarriesValueCue() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "sys-collapsed-cue-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        repo.create(ModuleIds.SYSTEM, profile, new Properties()); // level falls back to the L0 default (INFO)
        try {
            SystemLoggingPanel panel = newPanel();
            JComboBox<?> level = assertInstanceOf(JComboBox.class, editorForLabel(panel, "level"),
                    "the level editor is a combo");
            assertFalse(level.isEditable(), "the level editor is a classic (non-editable) combo");
            assertEquals("INFO", level.getSelectedItem(), "the level row loads with the L0 default value");
            // FlatLaf paints the closed combo's value with the combo's OWN font, so
            // the collapsed (not just the dropdown) text must carry the cue here.
            assertTrue(level.getFont().isItalic(),
                    "the collapsed level combo shows the L0 default value italic; font=" + level.getFont());
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("the editable value combo's dropdown offers the saved, applied and L0 default values (styled by the per-profile cue)")
    void valueDropdownOffersBaselineAndCueValues() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String startup = "sys-dl-startup-" + System.nanoTime();
        String other = "sys-dl-other-" + System.nanoTime();
        Properties startupProps = new Properties();
        startupProps.setProperty("console.maxLines", "1200");
        repo.create(ModuleIds.SYSTEM, startup, startupProps);
        Properties otherProps = new Properties();
        otherProps.setProperty("console.maxLines", "1500"); // the L0 default value
        repo.create(ModuleIds.SYSTEM, other, otherProps);
        String previous = previousSystemAppliedMarker();
        repo.setApplied(ModuleIds.SYSTEM, startup); // the app STARTS WITH 1200
        try {
            SystemLoggingPanel panel = newPanel();
            onEdt(() -> panel.getProfileCombo().setSelectedItem(other)); // open the OTHER profile (1500)
            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, "console.maxLines"),
                    "the console buffer editor must be an editable combo");
            List<String> items = new ArrayList<>();
            for (int i = 0; i < combo.getItemCount(); i++) {
                items.add((String) combo.getItemAt(i));
            }
            assertTrue(items.contains("1500"),
                    "the saved/current (and L0 default) value is in the dropdown; items=" + items);
            assertTrue(items.contains("1200"),
                    "the applied baseline (the startup profile's value) is in the dropdown; items=" + items);
            // The value cue (bold = this profile's OWN initialized value, italic =
            // the L0 default) is per-profile, not one app-startup snapshot: with the
            // OTHER profile (1500) open, 1500 is both the L0 default and this
            // profile's own initialized value -> bold + italic. 1200 is the applied
            // baseline of a DIFFERENT (startup) profile: neither this profile's
            // initialized value nor the L0 default -> no value cue.
            assertEquals(Font.BOLD | Font.ITALIC, panel.valueEntryStyle("console.maxLines", "1500"),
                    "1500 (the L0 default and this profile's own initialized value) reads bold + italic");
            assertEquals(Font.PLAIN, panel.valueEntryStyle("console.maxLines", "1200"),
                    "1200 (the applied baseline of the other startup profile) carries no value cue");
            // The cue is painted onto the dropdown cell (1500 keeps bold + italic).
            @SuppressWarnings("unchecked")
            javax.swing.ListCellRenderer<String> renderer = (javax.swing.ListCellRenderer<String>) combo.getRenderer();
            javax.swing.JList<String> list = new javax.swing.JList<>();
            JLabel defaultCell = (JLabel) renderer.getListCellRendererComponent(list, "1500", -1, false, false);
            assertTrue(defaultCell.getFont().isBold() && defaultCell.getFont().isItalic(),
                    "the L0 default / this profile's initialized value paints bold + italic in the dropdown; font=" + defaultCell.getFont());
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(startup);
            deleteSystemProfileQuietly(other);
        }
    }

    @Test
    @DisplayName("the system Apply has no confirmation dialog (a runtime-only push applies directly)")
    void applySkipsConfirmationDialog() {
        SystemLoggingPanel panel = newPanel();
        assertTrue(panel.isApplyConfirmationDisabled(),
                "the system Apply is a non-destructive, runtime-only push, so the redundant "
                        + "confirmation dialog is skipped and it applies directly");
    }

    @Test
    @DisplayName("the system Apply tooltip states runtime apply + no assignment change + check-icon assignment")
    void applyTooltipStatesSystemScope() {
        SystemLoggingPanel panel = newPanel();
        JButton apply = findButtonByTooltip(panel, "Applies the current logging levels of the selected profile");
        assertNotNull(apply, "the Apply button is present");
        String tooltip = apply.getToolTipText();
        assertTrue(tooltip.contains("global (system) logging context"),
                "the tooltip names the global (system) context");
        assertTrue(tooltip.contains("no restart"), "the tooltip states the apply is live (no restart)");
        assertTrue(tooltip.contains("check icon in the profile menu"),
                "the tooltip points to the check icon as the assignment mechanism");
    }

    @Test
    @DisplayName("the applied profile (the system applied marker) is selected by default in the profile menu")
    void appliedProfileIsSelectedByDefault() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "zz-system-applied-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        try {
            repo.create(ModuleIds.SYSTEM, profile, new java.util.Properties());
            repo.setApplied(ModuleIds.SYSTEM, profile);

            final SystemLoggingPanel[] holder = new SystemLoggingPanel[1];
            onEdt(() -> holder[0] = new SystemLoggingPanel());
            assertEquals(profile, holder[0].getProfileCombo().getSelectedItem(),
                    "the applied system profile is pre-selected in the profile menu");
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("without any applied profile the first listed profile is the selection (no 'Default' entry)")
    void noAppliedProfileFallsBackToFirstListed() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "zz-system-fallback-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        try {
            repo.create(ModuleIds.SYSTEM, profile, new java.util.Properties());
            repo.setApplied(ModuleIds.SYSTEM, null); // nothing assigned

            final SystemLoggingPanel[] holder = new SystemLoggingPanel[1];
            onEdt(() -> holder[0] = new SystemLoggingPanel());
            JComboBox<String> combo = holder[0].getProfileCombo();
            assertTrue(combo.getItemCount() > 0, "at least the created profile is listed");
            assertEquals(combo.getItemAt(0), combo.getSelectedItem(),
                    "nothing assigned — the first listed profile stands (no 'Default' entry)");
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }

    @Test
    @DisplayName("profile menu: assignment icons and runtime-applied text color are shown independently")
    void profileMenuRendererColors() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String target = "zz-system-render-target-" + System.nanoTime();
        String other = "zz-system-render-other-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        try {
            repo.create(ModuleIds.SYSTEM, target, new java.util.Properties());
            repo.create(ModuleIds.SYSTEM, other, new java.util.Properties());
            repo.setApplied(ModuleIds.SYSTEM, target); // target is the assigned profile

            final SystemLoggingPanel[] holder = new SystemLoggingPanel[1];
            onEdt(() -> holder[0] = new SystemLoggingPanel());
            SystemLoggingPanel panel = holder[0];
            onEdt(() -> panel.getProfileCombo().setSelectedItem(other)); // view 'other'

            @SuppressWarnings("unchecked")
            javax.swing.ListCellRenderer<String> renderer =
                    (javax.swing.ListCellRenderer<String>) panel.getProfileCombo().getRenderer();
            javax.swing.JList<String> list = new javax.swing.JList<>();

            // Before a different profile is runtime-applied, the startup assignment
            // is also the applied profile.
            JLabel assignedCell = (JLabel) renderer.getListCellRendererComponent(list, target, -1, false, false);
            assertEquals(GuiColors.getApplied(), assignedCell.getForeground(),
                    "the assigned system profile is painted applied (green)");
            // NB: the renderer is a DefaultListCellRenderer (itself a JLabel) — every
            // render call returns the SAME label, so capture the glyph now, before the
            // next render overwrites it.
            javax.swing.Icon assignedGlyph = assignedCell.getIcon();
            assertNotNull(assignedGlyph, "the assigned profile carries its assignment icon");

            // An unassigned profile (other, the selected one) uses the selected color.
            JLabel otherCell = (JLabel) renderer.getListCellRendererComponent(list, other, -1, false, false);
            assertEquals(GuiColors.getSelected(), otherCell.getForeground(),
                    "the selected unassigned profile uses the selected color");
            assertNotNull(otherCell.getIcon(), "every entry carries its assignment icon (a gray circle while unassigned)");
            assertNotEquals(assignedGlyph, otherCell.getIcon(),
                    "the assigned and unassigned entries use different icons (check vs. circle)");
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(target);
            deleteSystemProfileQuietly(other);
        }
    }

    @Test
    @DisplayName("the collapsed profile combo paints the runtime-applied profile green and another selection yellow")
    void collapsedProfileComboForegroundMatchesStatus() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String target = "zz-system-collapsed-target-" + System.nanoTime();
        String other = "zz-system-collapsed-other-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        try {
            repo.create(ModuleIds.SYSTEM, target, new Properties());
            repo.create(ModuleIds.SYSTEM, other, new Properties());
            repo.setApplied(ModuleIds.SYSTEM, target); // target is assigned

            final SystemLoggingPanel[] holder = new SystemLoggingPanel[1];
            onEdt(() -> holder[0] = new SystemLoggingPanel());
            SystemLoggingPanel panel = holder[0];
            JComboBox<String> combo = panel.getProfileCombo();

            // Before a runtime Apply, the assigned profile is the runtime-applied profile.
            onEdt(() -> combo.setSelectedItem(target));
            assertEquals(GuiColors.getApplied(), combo.getForeground(),
                    "the collapsed selector shows the runtime-applied profile in green");

            // An unassigned profile, when selected, paints the selected color.
            onEdt(() -> combo.setSelectedItem(other));
            assertEquals(GuiColors.getSelected(), combo.getForeground(),
                    "the collapsed selector shows an unassigned (loaded) profile in the selected color");
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(target);
            deleteSystemProfileQuietly(other);
        }
    }

    @Test
    @DisplayName("runtime-applied profile color is independent of the system startup assignment")
    void runtimeAppliedProfileColorIsIndependentOfAssignment() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String assigned = "zz-system-runtime-assigned-" + System.nanoTime();
        String applied = "zz-system-runtime-applied-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        try {
            repo.create(ModuleIds.SYSTEM, assigned, new Properties());
            repo.create(ModuleIds.SYSTEM, applied, new Properties());
            repo.setApplied(ModuleIds.SYSTEM, assigned);

            SystemLoggingPanel panel = newPanel();
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> {
                combo.setSelectedItem(applied);
                assertEquals(GuiColors.getSelected(), combo.getForeground(),
                        "before Apply, a selected but unassigned profile uses the selected color");
                panel.markRuntimeAppliedProfile(applied);
                assertEquals(GuiColors.getApplied(), combo.getForeground(),
                        "after Apply, the selected runtime-applied profile is green");
            });
            assertEquals(assigned, new LoggingProfileRepository().getApplied(ModuleIds.SYSTEM),
                    "the runtime-applied profile does not change the startup assignment");

            @SuppressWarnings("unchecked")
            javax.swing.ListCellRenderer<String> renderer =
                    (javax.swing.ListCellRenderer<String>) combo.getRenderer();
            onEdt(() -> {
                javax.swing.JList<String> list = new javax.swing.JList<>();
                JLabel assignedCell = (JLabel) renderer.getListCellRendererComponent(
                        list, assigned, -1, false, false);
                javax.swing.Icon assignmentIcon = assignedCell.getIcon();
                JLabel appliedCell = (JLabel) renderer.getListCellRendererComponent(
                        list, applied, -1, false, false);
                assertEquals(GuiColors.getApplied(), appliedCell.getForeground(),
                        "the applied profile name is green even when it is not assigned");
                assertNotEquals(assignmentIcon, appliedCell.getIcon(),
                        "the assignment check remains on the assigned profile");
            });
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(assigned);
            deleteSystemProfileQuietly(applied);
        }
    }

    @Test
    @DisplayName("clicking the (default) profile's check icon moves the assignment onto (default) (clears the explicit pointer) without changing the selection")
    void defaultIconClickMovesAssignmentToDefault() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String target = "zz-system-default-click-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        try {
            repo.create(ModuleIds.SYSTEM, target, new Properties());
            repo.setApplied(ModuleIds.SYSTEM, target); // target is the assigned (checked) profile

            SystemLoggingPanel panel = newPanel();
            JComboBox<String> combo = panel.getProfileCombo();
            assertEquals(target, combo.getSelectedItem(),
                    "the combo starts on the assigned (target) profile");

            // The click handling lives on the popup's list (the cell renderer
            // is one shared component for every row). The constructor already
            // bound it (no L&F change in the test).
            final JList<?>[] listHolder = new JList<?>[1];
            onEdt(() -> {
                JList<?> list = panel.getBoundAssignmentIconClickList();
                assertNotNull(list, "the popup list must be reachable for the app's L&F");
                // a laid-out size (tall enough for every row) so the list's
                // locationToIndex works headless
                list.setSize(200, 10000);
                listHolder[0] = list;
            });
            JList<?> list = listHolder[0];

            int defaultRow = indexOf(combo, ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY);
            assertNotEquals(-1, defaultRow, "the (default) profile is listed");
            int iconX = list.getInsets().left + 5; // inside the icon zone (<= 20 px)
            java.awt.Rectangle defaultBounds = list.getCellBounds(defaultRow, defaultRow);
            assertNotNull(defaultBounds, "the popup list must lay out the rows after setSize");
            int y = defaultBounds.y + defaultBounds.height / 2;

            // A press+click INSIDE the (default) row's icon zone clears the explicit
            // assignment — the check moves onto (default) (the cross-module contract:
            // (default) is checkable, exactly one row is checked at all times).
            clickRow(list, iconX, y);
            assertNull(repo.getApplied(ModuleIds.SYSTEM),
                    "the (default) icon click clears the explicit assignment (the check moves onto (default))");
            assertEquals(target, combo.getSelectedItem(),
                    "the (default) icon click does NOT change the profile selection");
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(target);
        }
    }

    @Test
    @DisplayName("the profile combo paints the app-startup (launch) profile bold, like the appearance module")
    void profileComboStartupProfileIsBold() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String launch = "zz-system-launch-" + System.nanoTime();
        String other = "zz-system-launch-other-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        try {
            repo.create(ModuleIds.SYSTEM, launch, new Properties());
            repo.create(ModuleIds.SYSTEM, other, new Properties());
            repo.setApplied(ModuleIds.SYSTEM, launch); // the app starts with 'launch'

            final SystemLoggingPanel[] holder = new SystemLoggingPanel[1];
            onEdt(() -> holder[0] = new SystemLoggingPanel());
            JComboBox<String> combo = holder[0].getProfileCombo();
            @SuppressWarnings("unchecked")
            javax.swing.ListCellRenderer<String> renderer = (javax.swing.ListCellRenderer<String>) combo.getRenderer();
            javax.swing.JList<String> list = new javax.swing.JList<>();

            // The renderer is a single shared label — capture the font right after each render.
            JLabel launchCell = (JLabel) renderer.getListCellRendererComponent(list, launch, -1, false, false);
            assertTrue(launchCell.getFont().isBold(),
                    "the app-startup (launch) profile is painted bold; font=" + launchCell.getFont());
            JLabel otherCell = (JLabel) renderer.getListCellRendererComponent(list, other, -1, false, false);
            assertFalse(otherCell.getFont().isBold(),
                    "a non-startup profile is not bold; font=" + otherCell.getFont());
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(launch);
            deleteSystemProfileQuietly(other);
        }
    }

    @Test
    @DisplayName("the profile selector is hidden while empty and reappears as soon as an item is added")
    void profileSelectorHiddenWhenEmpty() {
        SystemLoggingPanel panel = newPanel();
        JComboBox<String> combo = panel.getProfileCombo();
        onEdt(() -> { }); // drain the initial deferred visibility update
        // Clear the combo: the selector hides (a blank entry is meaningless).
        onEdt(() -> combo.removeAllItems());
        onEdt(() -> { }); // pump the deferred visibility update
        assertFalse(combo.isVisible(), "an empty profile selector is hidden (no blank entry)");
        // Add an item: the selector reappears.
        onEdt(() -> combo.addItem("zz-empty-combo-test"));
        onEdt(() -> { }); // pump the deferred visibility update
        assertTrue(combo.isVisible(), "a non-empty profile selector is visible");
    }

    @Test
    @DisplayName("the assignment tooltip appears on hover over the check icon (open popup and collapsed combo)")
    void assignmentTooltipOnHover() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String profile = "zz-system-tooltip-" + System.nanoTime();
        String previous = previousSystemAppliedMarker();
        try {
            repo.create(ModuleIds.SYSTEM, profile, new java.util.Properties());
            repo.setApplied(ModuleIds.SYSTEM, null); // nothing assigned

            final SystemLoggingPanel[] holder = new SystemLoggingPanel[1];
            onEdt(() -> holder[0] = new SystemLoggingPanel());
            SystemLoggingPanel panel = holder[0];
            JComboBox<String> combo = panel.getProfileCombo();

            // Open popup: hover the icon zone of the created (unassigned) profile's row —
            // row 0 may be the reserved 'default' entry (which reads "assigned" while
            // unassigned), so target the created profile's row explicitly.
            final javax.swing.JList<?>[] listHolder = new javax.swing.JList<?>[1];
            final int[] rowHolder = new int[1];
            onEdt(() -> {
                javax.swing.JList<?> list = panel.getBoundAssignmentIconClickList();
                assertNotNull(list, "the popup list must be reachable for the app's L&F");
                list.setSize(200, 10000);
                listHolder[0] = list;
                rowHolder[0] = indexOf(combo, profile);
            });
            javax.swing.JList<?> list = listHolder[0];
            int profileRow = rowHolder[0];
            int iconX = list.getInsets().left + 5; // inside the icon zone (<= 20 px)
            onEdt(() -> {
                java.awt.Rectangle bounds = list.getCellBounds(profileRow, profileRow);
                int y = bounds.y + bounds.height / 2;
                list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_MOVED,
                        System.currentTimeMillis(), 0, iconX, y, 0, false));
            });
            assertNotNull(list.getToolTipText(), "hovering the icon zone sets the popup list's tooltip");
            assertTrue(list.getToolTipText().contains("select this logging profile for system startup"),
                    "the unassigned row's tooltip offers 'Assign'; tooltip=" + list.getToolTipText());

            // Collapsed combo: select the created (unassigned) profile, then hover the icon zone.
            onEdt(() -> combo.setSelectedItem(profile));
            onEdt(() -> {
                int x = combo.getInsets().left + 5;
                combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_MOVED,
                        System.currentTimeMillis(), 0, x, 10, 0, false));
            });
            assertNotNull(combo.getToolTipText(), "hovering the collapsed combo's icon zone sets its tooltip");
            assertTrue(combo.getToolTipText().contains("select this logging profile for system startup"),
                    "the collapsed combo's tooltip offers 'Assign'; tooltip=" + combo.getToolTipText());
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }
}
