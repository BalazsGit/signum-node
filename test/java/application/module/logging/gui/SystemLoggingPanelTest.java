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
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
    @DisplayName("the system Apply message is the short form: profile + global context, then the runtime outcome")
    void applyMessageStatesSystemScope() {
        SystemLoggingPanel panel = newPanel();
        String msg = panel.systemApplyMessage("myprofile", false);
        assertTrue(msg.startsWith("Apply the current values of logging profile 'myprofile' to the global (system)"),
                "the message names the profile and the global (system) context; msg=" + msg);
        assertTrue(msg.contains("runtime only"), "the message states the apply is runtime-only");
        assertTrue(msg.contains("assignment unchanged"), "the message states Apply does not change the assignment");
        assertTrue(msg.contains("no restart"), "the message states that no restart is needed");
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
    @DisplayName("profile menu: the assigned system profile is painted applied (green) with a check; others a gray circle")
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

            // The assigned profile (target) is painted with the applied (green) color.
            JLabel assignedCell = (JLabel) renderer.getListCellRendererComponent(list, target, -1, false, false);
            assertEquals(GuiColors.getApplied(), assignedCell.getForeground(),
                    "the assigned system profile is painted applied (green)");
            // NB: the renderer is a DefaultListCellRenderer (itself a JLabel) — every
            // render call returns the SAME label, so capture the glyph now, before the
            // next render overwrites it.
            javax.swing.Icon assignedGlyph = assignedCell.getIcon();
            assertNotNull(assignedGlyph, "the assigned profile carries its assignment icon");

            // An unassigned profile (other, the selected one) is painted saved (yellow).
            JLabel otherCell = (JLabel) renderer.getListCellRendererComponent(list, other, -1, false, false);
            assertEquals(GuiColors.getSaved(), otherCell.getForeground(),
                    "the selected (loaded) unassigned profile is painted saved (yellow)");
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
            assertTrue(list.getToolTipText().contains("assign this logging profile to the system"),
                    "the unassigned row's tooltip offers 'Assign'; tooltip=" + list.getToolTipText());

            // Collapsed combo: select the created (unassigned) profile, then hover the icon zone.
            onEdt(() -> combo.setSelectedItem(profile));
            onEdt(() -> {
                int x = combo.getInsets().left + 5;
                combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_MOVED,
                        System.currentTimeMillis(), 0, x, 10, 0, false));
            });
            assertNotNull(combo.getToolTipText(), "hovering the collapsed combo's icon zone sets its tooltip");
            assertTrue(combo.getToolTipText().contains("assign this logging profile to the system"),
                    "the collapsed combo's tooltip offers 'Assign'; tooltip=" + combo.getToolTipText());
        } finally {
            restoreSystemAppliedMarker(previous);
            deleteSystemProfileQuietly(profile);
        }
    }
}