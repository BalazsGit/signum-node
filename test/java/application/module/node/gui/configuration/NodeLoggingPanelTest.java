package application.module.node.gui.configuration;

import application.module.logging.LoggingAssignmentStore;
import application.module.logging.LoggingProfileRepository;
import application.module.logging.gui.ModuleLoggingProfilePanel;
import application.module.node.logging.NodeLoggingProvider;
import application.utils.config.ModuleIds;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.SearchMatchPanel;
import application.utils.logging.ModuleLoggingProfile;
import application.utils.logging.ModuleLoggingProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JLayer;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.border.TitledBorder;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * Tests for {@link NodeLoggingPanel} — the thin node adapter over {@link ModuleLoggingProfilePanel}.
 * <p>
 * Verifies the composition (the adapter IS-A core panel), that the value-typed editor assigns the
 * correct control type per key (log level → classic combo, free value → editable combo), and that
 * the core extension methods ({@code addExtraField}, {@code setHelpSupplier}, {@code enableSearch}) take effect.
 * Construction is pumped on the EDT (the same pattern as {@code LoggingPanelTest}).
 * </p>
 */
@DisplayName("NodeLoggingPanel Tests")
class NodeLoggingPanelTest {

    private static void onEdt(Runnable action) {
        try {
            SwingUtilities.invokeAndWait(action);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static NodeLoggingPanel newPanel() {
        final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
        onEdt(() -> holder[0] = new NodeLoggingPanel(() -> { }));
        return holder[0];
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
                    // The editor now sits inside the row's value cell (editor +
                    // per-row "Remove key" trash icon) — unwrap the cell.
                    if (next instanceof Container cell) {
                        for (Component inner : cell.getComponents()) {
                            if (inner instanceof JComboBox || inner instanceof JTextField) {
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

    @Test
    @DisplayName("is a ModuleLoggingProfilePanel; getCorePanel() returns itself")
    void composition() {
        NodeLoggingPanel panel = newPanel();
        assertInstanceOf(ModuleLoggingProfilePanel.class, panel);
        assertSame(panel, panel.getCorePanel());
    }

    @Test
    @DisplayName("file logging rows are value-typed (level classic combo, free values editable)")
    void valueTypedEditor() {
        NodeLoggingPanel panel = newPanel();
        // The node.fileLog.level row carries a log4j2 level default (INFO), so makeEditor()
        // renders it as a classic (non-editable) combo over the predefined level list.
        JComboBox<?> level = assertInstanceOf(JComboBox.class, editorForLabel(panel, "node.fileLog.level"), "level should be a combo");
        assertFalse(level.isEditable(), "the node.fileLog.level editor is a classic (non-editable) combo over the predefined level list");
        JComboBox<?> dir = assertInstanceOf(JComboBox.class, editorForLabel(panel, "node.fileLog.dir"), "dir should be an editable combo (no plain text field)");
        assertTrue(dir.isEditable(), "the node.fileLog.dir editor is an editable combo");
        JComboBox<?> max = assertInstanceOf(JComboBox.class, editorForLabel(panel, "node.fileLog.max"), "max should be an editable combo (no plain text field)");
        assertTrue(max.isEditable(), "the node.fileLog.max editor is an editable combo");
    }

    @Test
    void nodeRowsHaveHorizontalSeparatorsAfterFiltering() {
        NodeLoggingPanel panel = newPanel();
        onEdt(() -> {
            JComponent editor = editorForLabel(panel, "node.fileLog.max");
            JPanel grid = (JPanel) editor.getParent().getParent();
            SearchMatchPanel search = (SearchMatchPanel) findTitled(panel, "Search");
            assertNotNull(search);

            assertRowSeparators(grid);
            search.setSearchText("node.fileLog.");
            assertTrue(grid.getComponentCount() > 2);
            assertRowSeparators(grid);
            search.setSearchText("node.fileLog.max");
            assertEquals(2, grid.getComponentCount());
            assertRowSeparators(grid);
            search.setSearchText("no-such-logging-key");
            assertEquals(0, grid.getComponentCount());
            BufferedImage empty = paintGrid(grid);
            assertEquals(0, empty.getRGB(0, 0), "an empty result has no table border");
        });
    }

    @Test
    void sharedLoggingRowsHaveSeparatorsAndHover() {
        onEdt(() -> {
            for (boolean twoState : new boolean[]{false, true}) {
                ModuleLoggingProfilePanel panel = new ModuleLoggingProfilePanel(null, new TestProvider(), twoState);
                JComponent editor = editorForLabel(panel, "test.level");
                JPanel grid = (JPanel) editor.getParent().getParent();
                JLayer<?> layer = (JLayer<?>) grid.getParent();
                assertRowSeparators(grid);
                layoutRecursively(grid);

                Component first = grid.getComponent(0);
                Component second = grid.getComponent(2);
                int gapX = first.getWidth() + 1;
                int firstY = first.getY() + first.getHeight() / 2;
                int secondY = second.getY() + second.getHeight() / 2;
                dispatchLayerMouseEvent(layer, new MouseEvent(first, MouseEvent.MOUSE_ENTERED,
                        1, 0, 1, 1, 0, false));
                BufferedImage hovered = paintGrid(grid);
                assertEquals(GuiColors.getHoverRow().getRGB(), hovered.getRGB(gapX, firstY));
                assertEquals(0, hovered.getRGB(gapX, secondY), "only the hovered row is highlighted");

                dispatchLayerMouseEvent(layer, new MouseEvent(second, MouseEvent.MOUSE_MOVED,
                        2, 0, 1, 1, 0, false));
                hovered = paintGrid(grid);
                assertEquals(0, hovered.getRGB(gapX, firstY));
                assertEquals(GuiColors.getHoverRow().getRGB(), hovered.getRGB(gapX, secondY));

                dispatchLayerMouseEvent(layer, new MouseEvent(second, MouseEvent.MOUSE_EXITED,
                        3, 0, 1, 1, 0, false));
                assertEquals(0, paintGrid(grid).getRGB(gapX, secondY), "leaving clears the highlight");

                dispatchLayerMouseEvent(layer, new MouseEvent(editor, MouseEvent.MOUSE_MOVED,
                        4, 0, 1, 1, 0, false));
                int editorRow = java.util.Arrays.asList(grid.getComponents()).indexOf(editor.getParent()) / 2;
                Component editorLabel = grid.getComponent(editorRow * 2);
                int editorY = editorLabel.getY() + editorLabel.getHeight() / 2;
                assertEquals(GuiColors.getHoverRow().getRGB(), paintGrid(grid).getRGB(gapX, editorY),
                        "hover also works over an editor");

                dispatchLayerMouseEvent(layer, new MouseEvent(editor, MouseEvent.MOUSE_EXITED,
                        5, 0, 1, 1, 0, false));
                SearchMatchPanel search = (SearchMatchPanel) findTitled(panel, "Search");
                search.setSearchText("test.level");
                assertEquals(2, grid.getComponentCount());
                BufferedImage filtered = paintGrid(grid);
                int filteredGapX = grid.getComponent(0).getWidth() + 1;
                assertEquals(0, filtered.getRGB(filteredGapX, grid.getComponent(0).getY() + 1),
                        "filtering clears a stale hover");
                assertRowSeparators(grid);
            }
        });
    }

    @Test
    void hoverFollowsScrollingAndCurrentTheme() {
        NodeLoggingPanel panel = newPanel();
        onEdt(() -> {
            panel.setSize(800, 300);
            layoutRecursively(panel);
            layoutRecursively(panel);
            JComponent editor = editorForLabel(panel, "node.fileLog.max");
            JPanel grid = (JPanel) editor.getParent().getParent();
            JLayer<?> layer = (JLayer<?>) grid.getParent();
            javax.swing.JScrollPane scroll = (javax.swing.JScrollPane) findTitled(panel, "Logging Levels")
                    .getComponent(0);
            Component first = grid.getComponent(0);
            Component second = grid.getComponent(2);
            dispatchLayerMouseEvent(layer, new MouseEvent(first, MouseEvent.MOUSE_ENTERED,
                    1, 0, 1, first.getHeight() / 2, 0, false));
            int gapX = first.getWidth() + 1;
            int secondY = second.getY() + second.getHeight() / 2;
            scroll.getViewport().setViewPosition(new java.awt.Point(0, second.getY() - first.getY()));
            assertTrue(scroll.getViewport().getViewPosition().y > 0);
            assertEquals(GuiColors.getHoverRow().getRGB(), paintGrid(grid).getRGB(gapX, secondY),
                    "the hover follows the stationary pointer while scrolling");

            Color previous = javax.swing.UIManager.getColor("Table.selectionBackground");
            try {
                javax.swing.UIManager.put("Table.selectionBackground", Color.MAGENTA);
                assertEquals(GuiColors.getHoverRow().getRGB(), paintGrid(grid).getRGB(gapX, secondY),
                        "the hover uses the current theme");
            } finally {
                javax.swing.UIManager.put("Table.selectionBackground", previous);
            }
        });
    }

    @Test
    void hoverReceivesMouseEventsFromRowChildren() {
        onEdt(() -> {
            ModuleLoggingProfilePanel panel = new ModuleLoggingProfilePanel(new TestProvider());
            JComponent editor = editorForLabel(panel, "test.level");
            JPanel grid = (JPanel) editor.getParent().getParent();
            JLayer<?> layer = (JLayer<?>) grid.getParent();
            paintGrid(grid);
            layoutRecursively(grid);
            Component label = grid.getComponent(0);
            int gapX = label.getWidth() + 1;
            int y = label.getY() + label.getHeight() / 2;
            layer.addNotify();
            try {
                label.dispatchEvent(new MouseEvent(label, MouseEvent.MOUSE_ENTERED,
                        1, 0, 1, 1, 0, false));
                assertEquals(GuiColors.getHoverRow().getRGB(), paintGrid(grid).getRGB(gapX, y));
                label.dispatchEvent(new MouseEvent(label, MouseEvent.MOUSE_EXITED,
                        2, 0, 1, 1, 0, false));
                assertEquals(0, paintGrid(grid).getRGB(gapX, y));
            } finally {
                layer.removeNotify();
            }
        });
    }

    private static <T extends Component> void dispatchLayerMouseEvent(JLayer<T> layer, MouseEvent event) {
        layer.getUI().eventDispatched(event, layer);
    }

    private static void assertRowSeparators(JPanel grid) {
        BufferedImage image = paintGrid(grid);
        Color color = javax.swing.UIManager.getColor("Table.gridColor");
        int expected = (color != null ? color : GuiColors.getSeparator()).getRGB();
        assertEquals(0, image.getRGB(0, 0), "the first row has no top border");
        assertEquals(0, image.getRGB(grid.getWidth() - 1, 0), "no top border at the right edge");
        assertEquals(expected, image.getRGB(grid.getWidth() - 1, grid.getHeight() - 1),
                "bottom border spans the whole row");
        for (int i = 2; i < grid.getComponentCount(); i += 2) {
            Component previous = grid.getComponent(i - 2);
            Component next = grid.getComponent(i);
            int y = (previous.getY() + previous.getHeight() + next.getY()) / 2;
            assertEquals(expected, image.getRGB(0, y), "separator starts at the left edge");
            assertEquals(expected, image.getRGB(grid.getWidth() - 1, y), "separator reaches the right edge");
        }
    }

    private static BufferedImage paintGrid(JPanel grid) {
        grid.setSize(800, Math.max(1, grid.getPreferredSize().height));
        grid.doLayout();
        BufferedImage image = new BufferedImage(grid.getWidth(), grid.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            grid.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    @Test
    void loggingRowsShrinkUntilTheirContentNeedsHorizontalScrolling() {
        javax.swing.LookAndFeel[] previous = new javax.swing.LookAndFeel[1];
        onEdt(() -> {
            previous[0] = javax.swing.UIManager.getLookAndFeel();
            assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
        });
        try {
            NodeLoggingPanel panel = newPanel();
            onEdt(() -> {
                Container frame = findTitled(panel, "Logging Levels");
                javax.swing.JScrollPane scroll = (javax.swing.JScrollPane) frame.getComponent(0);
                Component view = scroll.getViewport().getView();
                String longKey = "application.module.node.db.store.DerivedTableManager.level";
                int previousX = -1;
                int previousWidth = -1;
                int previousPanelWidth = -1;
                for (int width : new int[]{1000, 725, 550, 725, 1000}) {
                    panel.setSize(width, 700);
                    layoutRecursively(panel);
                    layoutRecursively(panel);
                    assertFalse(scroll.getHorizontalScrollBar().isVisible(),
                            "the rows should fit at " + width + ": viewport=" + scroll.getViewport().getExtentSize()
                                    + ", view minimum=" + view.getMinimumSize());
                    JComponent editor = editorForLabel(panel, longKey);
                    assertNotNull(editor);
                    int editorX = SwingUtilities.convertPoint(editor, 0, 0, view).x;
                    if (previousX >= 0) {
                        assertEquals(previousX, editorX, "the label-to-input gap must not change on resize");
                        assertEquals(Integer.compare(width, previousPanelWidth),
                                Integer.compare(editor.getWidth(), previousWidth),
                                "the input must absorb the width change");
                    }
                    previousX = editorX;
                    previousWidth = editor.getWidth();
                    previousPanelWidth = width;
                    Container row = editor.getParent().getParent();
                    JLabel label = null;
                    for (Component component : row.getComponents()) {
                        if (component instanceof JLabel candidate && longKey.equals(baseLabel(candidate.getText()))) {
                            label = candidate;
                            break;
                        }
                    }
                    assertNotNull(label);
                    assertTrue(label.getWidth() >= label.getPreferredSize().width, "the full label must remain readable");
                    assertEquals(GuiConstants.KEY_VALUE_GAP,
                            editorX - SwingUtilities.convertPoint(label, label.getWidth(), 0, view).x,
                            "the key and value columns must use the shared gap");
                    assertTrue(editor.getWidth() >= 80, "the value editor must remain usable");
                    Component info = editor.getParent().getComponent(2);
                    int rightEdge = SwingUtilities.convertPoint(info, info.getWidth(), 0, view).x;
                    assertTrue(rightEdge <= scroll.getViewport().getWidth(), "row actions must not be clipped");
                    JButton add = findButtonByTooltip(panel, "Add key");
                    assertNotNull(add);
                    assertEquals(SwingUtilities.convertPoint(editor.getParent().getComponent(1), 0, 0, view).x,
                            SwingUtilities.convertPoint(add, 0, 0, view).x,
                            "the add and remove buttons must remain aligned");
                }
                panel.setSize(340, 700);
                layoutRecursively(panel);
                layoutRecursively(panel);
                assertTrue(scroll.getHorizontalScrollBar().isVisible(),
                        "the scrollbar must appear when the full label and controls no longer fit");
                scroll.getHorizontalScrollBar().setValue(scroll.getHorizontalScrollBar().getMaximum());
                assertTrue(scroll.getViewport().getViewPosition().x + scroll.getViewport().getWidth() >= view.getWidth(),
                        "horizontal scrolling must reveal the right edge");
                panel.setSize(725, 700);
                panel.addExtraField("test.long", "long.logger.name.".repeat(12), "INFO");
                view.invalidate();
                layoutRecursively(panel);
                layoutRecursively(panel);
                assertTrue(scroll.getHorizontalScrollBar().isVisible(),
                        "an unusually long added label must remain scrollable: view=" + view.getSize()
                                + ", minimum=" + view.getMinimumSize() + ", preferred=" + view.getPreferredSize());
                scroll.getHorizontalScrollBar().setValue(scroll.getHorizontalScrollBar().getMaximum());
                assertTrue(scroll.getViewport().getViewPosition().x + scroll.getViewport().getWidth() >= view.getWidth(),
                        "the added row's controls must remain reachable");
            });
        } finally {
            onEdt(() -> {
                try {
                    javax.swing.UIManager.setLookAndFeel(previous[0]);
                } catch (javax.swing.UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    @Test
    @DisplayName("core addExtraField adds a new editor row")
    void addExtraField() {
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> {
            ModuleLoggingProfilePanel core = new ModuleLoggingProfilePanel(new TestProvider());
            core.addExtraField("custom.key", "Custom Key", "INFO");
            holder[0] = core;
        });
        List<String> labels = allLabels(holder[0]);
        assertTrue(labels.contains("Custom Key"), "extra field row present; labels=" + labels);
    }

    @Test
    @DisplayName("core setHelpSupplier enables the Help button")
    void helpSupplier() {
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> {
            ModuleLoggingProfilePanel core = new ModuleLoggingProfilePanel(new TestProvider());
            javax.swing.JPanel content = application.utils.gui.HelpDialog.content();
            content.add(application.utils.gui.HelpDialog.paragraph("help"));
            core.setHelpSupplier(() -> content);
            holder[0] = core;
        });
        JButton help = findButtonByTooltip(holder[0], "Help");
        assertNotNull(help, "Help button present");
        assertTrue(help.isEnabled(), "Help button enabled after setHelpSupplier");
    }

    @Test
    @DisplayName("the live row search is on by default (enableSearch stays idempotent)")
    void searchIsOnByDefault() {
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        final int[] before = new int[1];
        onEdt(() -> {
            ModuleLoggingProfilePanel core = new ModuleLoggingProfilePanel(new TestProvider());
            assertNotNull(findTitled(core, "Search"),
                    "the 'Search' titled box must be visible straight after construction (default-on)");
            before[0] = countVisibleTextFields(core);
            core.enableSearch(); // idempotent: the constructor already enabled it
            holder[0] = core;
        });
        assertEquals(before[0], countVisibleTextFields(holder[0]),
                "enableSearch must not add a second search field (the search is on by default)");
    }

    @Test
    @DisplayName("unsaved rows carry the trailing star (saved/applied rows do not)")
    void unsavedRowIsStarred() {
        NodeLoggingPanel panel = newPanel();
        // With the virtual 'Default' entry selected, any change is unsaved.
        JComboBox<?> level = assertInstanceOf(JComboBox.class, editorForLabel(panel, "node.fileLog.level"));
        Object current = level.getSelectedItem();
        String other = "INFO".equals(String.valueOf(current)) ? "WARN" : "INFO";
        onEdt(() -> level.setSelectedItem(other));
        List<String> labels = allLabels(panel);
        assertTrue(labels.stream().anyMatch(l -> l != null && l.startsWith("node.fileLog.level") && l.endsWith("*")),
                "the changed row carries the trailing star; labels=" + labels);
        assertFalse(labels.stream().anyMatch(l -> l != null && l.startsWith("node.fileLog.max") && l.endsWith("*")),
                "an untouched row must not be starred; labels=" + labels);
        assertFalse(labels.stream().anyMatch(l -> l != null && l.contains(" (=")),
                "the node tab row labels omit the '(=value)' suffix (the four-state model keeps no init snapshot); labels=" + labels);
    }

    @Test
    @DisplayName("the applied profile (per-node assignment SSOT) is selected by default in the profile menu")
    void appliedProfileIsSelectedByDefault() throws Exception {
        LoggingAssignmentStore store = new LoggingAssignmentStore();
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String node = "zz-applied-default-node";
        String profile = "zz-applied-default-" + System.nanoTime();
        try {
            repo.create(ModuleIds.NODE, profile, new Properties());
            store.setAssignmentForModule(node, ModuleIds.NODE, profile);

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            final Object[] selected = new Object[1];
            onEdt(() -> {
                holder[0] = new NodeLoggingPanel(node, () -> { });
                // Read the selection on the EDT (a Swing model read is not
                // thread-safe off the EDT and can return a stale index under
                // load): the value the panel actually ends up with.
                selected[0] = holder[0].getProfileCombo().getSelectedItem();
            });
            assertEquals(profile, selected[0],
                    "the applied profile is pre-selected in the profile menu");
        } finally {
            try {
                store.clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repo.delete(ModuleIds.NODE, profile);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("without any applied profile the reserved 'default' profile is the selection")
    void defaultEntrySelectedWhenNothingApplied() {
        // A fresh node profile (no per-node assignment): the selection is the
        // reserved 'default' profile (the built-in default's on-disk entry —
        // the two-layer architecture has no virtual "Default" menu entry).
        // Guard: the reserved profile must be listed in this environment.
        String node = "zz-default-sel-node-" + System.nanoTime();
        final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
        onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));
        JComboBox<String> combo = holder[0].getProfileCombo();
        String reserved = LoggingProfileRepository.RESERVED_PROFILE_NAME;
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (reserved.equals(combo.getItemAt(i))) {
                assertEquals(reserved, combo.getSelectedItem(),
                        "nothing applied — the reserved 'default' profile (the built-in default's on-disk entry) is selected");
                return;
            }
        }
        if (combo.getItemCount() > 0) {
            assertEquals(combo.getItemAt(0), combo.getSelectedItem(),
                    "the reserved profile is not listed — the first listed profile stands (no module-marker leak)");
        }
    }

    @Test
    @DisplayName("an unassigned node profile marks the virtual 'Default' entry as applied — the module marker never leaks into the node tab")
    void unassignedNodeProfileMarksDefaultAsApplied() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        LoggingAssignmentStore store = new LoggingAssignmentStore();
        String profile = "zz-node-tab-no-leak-" + System.nanoTime();
        String node = "zz-node-tab-no-leak-node";
        String previousMarker = null;
        boolean hadMarker = false;
        try {
            try {
                previousMarker = repo.getApplied(ModuleIds.NODE);
                hadMarker = previousMarker != null;
            } catch (Exception ignored) {
                // unreadable marker — treat as absent
            }
            // The MODULE tab shows this profile as the applied one...
            repo.create(ModuleIds.NODE, profile, new Properties());
            repo.setApplied(ModuleIds.NODE, profile);

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));
            NodeLoggingPanel panel = holder[0];

            // ...but the node tab (no per-node assignment) shows the built-in
            // default: the reserved 'default' profile (the two-layer
            // architecture has no virtual "Default" menu entry).
            String reserved = LoggingProfileRepository.RESERVED_PROFILE_NAME;
            boolean reservedListed = false;
            for (int i = 0; i < panel.getProfileCombo().getItemCount(); i++) {
                if (reserved.equals(panel.getProfileCombo().getItemAt(i))) {
                    reservedListed = true;
                    break;
                }
            }
            assertEquals(reservedListed ? reserved : panel.getProfileCombo().getItemAt(0),
                    panel.getProfileCombo().getSelectedItem(),
                    "an unassigned node profile keeps the built-in default selected — "
                            + "the module's applied profile is NOT pre-selected");

            // NB: the renderer is a DefaultListCellRenderer (itself a JLabel) —
            // every render call returns the SAME label, so each assertion must
            // run immediately after its render call.
            @SuppressWarnings("unchecked")
            ListCellRenderer<String> renderer = (ListCellRenderer<String>) panel.getProfileCombo().getRenderer();
            JList<String> list = new JList<>();
            JLabel defaultCell = (JLabel) renderer.getListCellRendererComponent(list, reserved, -1, false, false);
            assertNotNull(defaultCell.getIcon(),
                    "the reserved 'default' entry is marked assigned (the node runs with the built-in default)");
            assertEquals(GuiColors.getApplied(), defaultCell.getForeground(),
                    "the assigned 'default' entry is painted with the applied color");
            javax.swing.Icon assignedGlyph = defaultCell.getIcon();
            JLabel moduleAppliedCell = (JLabel) renderer.getListCellRendererComponent(list, profile, -1, false, false);
            assertNotNull(moduleAppliedCell.getIcon(),
                    "every entry carries its assignment icon (a gray circle while unassigned)");
            assertNotEquals(assignedGlyph, moduleAppliedCell.getIcon(),
                    "the module's applied profile is NOT marked assigned on the node tab");
            assertNotEquals(GuiColors.getApplied(), moduleAppliedCell.getForeground(),
                    "the unassigned module-applied profile is not painted with the applied color");
        } finally {
            try {
                repo.setApplied(ModuleIds.NODE, hadMarker ? previousMarker : null);
            } catch (Exception ignored) {
                // best-effort restore
            }
            try {
                repo.delete(ModuleIds.NODE, profile);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                store.clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("applying the virtual 'Default' profile CLEARS the node's custom assignment (no literal 'Default' in the SSOT)")
    void applyingDefaultClearsThePerNodeAssignment() {
        LoggingAssignmentStore store = new LoggingAssignmentStore();
        String node = "zz-default-clear-node";
        try {
            store.setAssignmentForModule(node, ModuleIds.NODE, "someprofile");

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));
            holder[0].persistPerNodeAssignment(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY);

            // Read via a FRESH store (the app's access pattern: a new
            // LoggingAssignmentStore per operation) — a long-lived store
            // instance caches the ProfileData it first loaded.
            assertNull(new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "applying the virtual 'Default' entry clears the node's assignment, so the runtime "
                            + "falls back to the built-in logging-default");
        } finally {
            try {
                store.clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("profile menu: selected and applied text colors stay visible; assignment icons remain independent")
    void profileMenuKeepsStatusColorsWhileHighlighted() throws Exception {
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-menu-color-node-" + System.nanoTime();
        String target = "zz-menu-color-target-" + System.nanoTime();
        String other = "zz-menu-color-other-" + System.nanoTime();
        try {
            repository.create(ModuleIds.NODE, target, new Properties());
            repository.create(ModuleIds.NODE, other, new Properties());

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));
            NodeLoggingPanel panel = holder[0];
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> {
                assertEquals(GuiColors.getApplied(), combo.getForeground(),
                        "the initially assigned profile uses the same applied color as its dropdown row");
                int style = combo.getFont().getStyle();
                assertTrue((style & Font.BOLD) != 0, "the initially used profile is bold");
                assertTrue((style & Font.ITALIC) != 0, "the default profile is italic");
            });
            onEdt(() -> combo.setSelectedItem(other));
            onEdt(() -> {
                assertEquals(GuiColors.getSelected(), combo.getForeground(),
                        "an unassigned selected profile uses the same selected color as its dropdown row");
            });

            @SuppressWarnings("unchecked")
            ListCellRenderer<String> renderer = (ListCellRenderer<String>) combo.getRenderer();
            JList<String> list = new JList<>();
            JList<String> options = new JList<>();

            JLabel selectedUnhighlighted = (JLabel) renderer.getListCellRendererComponent(list, other, -1, false, false);
            assertEquals(GuiColors.getSelected(), selectedUnhighlighted.getForeground(),
                    "the selected (loaded) profile uses the selected color");
            JLabel selectedHighlighted = (JLabel) renderer.getListCellRendererComponent(options, other, -1, true, false);
            assertEquals(GuiColors.getSelected(), selectedHighlighted.getForeground(),
                    "the selected profile keeps the selected color while highlighted");
            assertEquals(options.getSelectionBackground(), selectedHighlighted.getBackground(),
                    "the highlighted selected profile keeps the normal selection background");

            // The assigned entry (no explicit assignment: the reserved
            // 'default') keeps its applied (green) color while highlighted
            // (the database/Sqlite convention).
            String reserved = LoggingProfileRepository.RESERVED_PROFILE_NAME;
            JLabel assignedHighlighted = (JLabel) renderer.getListCellRendererComponent(options, reserved, -1, true, false);
            assertEquals(GuiColors.getApplied(), assignedHighlighted.getForeground(),
                    "the initially assigned and applied profile keeps its applied (green) text while highlighted");

            onEdt(() -> editorText(editorForLabel(panel, "node.fileLog.max")).setText("6"));
            onEdt(() -> { });
            JLabel dirtySelection = (JLabel) renderer.getListCellRendererComponent(
                    list, other, -1, false, false);
            assertTrue(dirtySelection.getText().endsWith(" *"),
                    "the selected profile's collapsed value carries a star when its editor has unsaved changes");
        } finally {
            try {
                repository.delete(ModuleIds.NODE, target);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, other);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                new LoggingAssignmentStore().clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("the node startup profile and logging values combine bold and italic cues")
    void startupProfileAndValuesUseInitializationCues() throws Exception {
            LoggingProfileRepository repository = new LoggingProfileRepository();
            LoggingAssignmentStore assignments = new LoggingAssignmentStore();
            String node = "zz-style-node-" + System.nanoTime();
            String profile = "zz-style-logging-" + System.nanoTime();
            String defaultLevel = new NodeLoggingProvider().getProfile().getDefaults().get("node.level");
            Properties values = new Properties();
            values.setProperty("node.level", "TRACE");
            repository.create(ModuleIds.NODE, profile, values);
            assignments.setAssignmentForModule(node, ModuleIds.NODE, profile);
            try {
                final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
                onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));
                NodeLoggingPanel panel = holder[0];
                JComboBox<String> profiles = panel.getProfileCombo();
                JComboBox<?> level = assertInstanceOf(JComboBox.class, editorForLabel(panel, "node.level"));

                onEdt(() -> {
                    assertEquals(profile, profiles.getSelectedItem());
                    assertTrue((profiles.getFont().getStyle() & Font.BOLD) != 0,
                            "the profile used at initialization is bold");
                    assertFalse((profiles.getFont().getStyle() & Font.ITALIC) != 0,
                            "a non-default profile is not italic");
                    assertTrue((level.getFont().getStyle() & Font.BOLD) != 0,
                            "the initialization logging value is bold");
                    assertFalse((level.getFont().getStyle() & Font.ITALIC) != 0,
                            "a non-default logging value is not italic");
                });

                onEdt(() -> level.setSelectedItem(defaultLevel));
                onEdt(() -> { });
                int defaultStyle = level.getFont().getStyle();
                assertTrue((defaultStyle & Font.ITALIC) != 0,
                        "the built-in logging default is italic");
                assertFalse((defaultStyle & Font.BOLD) != 0,
                        "a value different from the startup value is not bold");
            } finally {
                assignments.clearAssignment(node);
                repository.delete(ModuleIds.NODE, profile);
            }
        }

    @Test
    @DisplayName("the profile menu's icon zone toggles the assignment without changing the selection (auto-apply + tooltip)")
    void iconClickTogglesAssignmentWithoutChangingSelection() throws Exception {
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-icon-toggle-node-" + System.nanoTime();
        String target = "zz-icon-toggle-target-" + System.nanoTime();
        String other = "zz-icon-toggle-other-" + System.nanoTime();
        int[] applyCount = { 0 };
        try {
            repository.create(ModuleIds.NODE, target, new Properties());
            repository.create(ModuleIds.NODE, other, new Properties());

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> applyCount[0]++));
            NodeLoggingPanel panel = holder[0];
            JComboBox<String> combo = panel.getProfileCombo();

            // The click handling lives on the popup's list (the cell renderer
            // is one shared component for every row — a per-cell listener
            // would accumulate on every render and hit the wrong row). The
            // constructor already bound it (no L&F change in the test).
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

            onEdt(() -> combo.setSelectedItem(other));
            int targetRow = indexOfItem(combo, target);
            int otherRow = indexOfItem(combo, other);
            assertNotEquals(-1, targetRow, "the created profile is listed in the menu");
            assertNotEquals(-1, otherRow, "the created profile is listed in the menu");

            // The tooltip follows the render (the shared cell label is
            // re-rendered per row).
            @SuppressWarnings("unchecked")
            ListCellRenderer<String> renderer = (ListCellRenderer<String>) combo.getRenderer();
            @SuppressWarnings("rawtypes")
            JList rawList = list;
            JLabel cell = (JLabel) renderer.getListCellRendererComponent(rawList, target, targetRow, false, false);
            assertTrue(cell.getToolTipText().contains("assign this logging profile to this node profile"),
                    "an unassigned profile offers 'Assign' in the icon tooltip");
            assertTrue(cell.getToolTipText().contains("updated effective logging settings immediately"),
                    "the unassigned icon tooltip states the effect of changing the assignment");

            int iconX = list.getInsets().left + 5; // inside the icon zone (<= 20 px)
            java.awt.Rectangle targetBounds = list.getCellBounds(targetRow, targetRow);
            assertNotNull(targetBounds, "the popup list must lay out the rows after setSize");
            int y = targetBounds.y + targetBounds.height / 2;

            // A press+click INSIDE the icon zone toggles the assignment…
            clickRow(list, iconX, y);
            assertEquals(target, new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "the icon click records the per-node assignment in the SSOT");
            assertEquals(1, applyCount[0], "the icon click auto-applies the new effective profile");
            assertEquals(other, combo.getSelectedItem(),
                    "the icon click does NOT change the profile selection");
            assertNotEquals(targetRow, list.getSelectedIndex(),
                    "an icon click does NOT select the row (the press is consumed before the basic list UI selects it)");
            cell = (JLabel) renderer.getListCellRendererComponent(rawList, target, targetRow, false, false);
            assertTrue(cell.getToolTipText().contains("Assigned to this node profile."),
                    "the assigned profile is described independently of runtime-applied state");
            assertTrue(cell.getToolTipText().contains("remove the assignment"),
                    "the assigned profile offers 'Remove' in the icon tooltip");

            // …and a second icon click removes the assignment (back to the built-in default).
            clickRow(list, iconX, y);
            assertNull(new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "the second icon click clears the assignment (the node runs with the built-in default)");
            assertEquals(2, applyCount[0], "leassigning auto-applies too (the effective profile changed back)");
            assertEquals(other, combo.getSelectedItem(),
                    "removing the assignment does not change the profile selection either");

            // A click OUTSIDE the icon zone keeps the core's normal selection behavior.
            // The panel's handler deliberately does nothing for the name zone (the L&F's own
            // row selection proceeds), so the only side effects it must NOT introduce are the
            // icon-toggle ones: no SSOT assignment change and no auto-apply. The L&F's own
            // visual row-selection on a name click is exercised in the visible app (a synthetic
            // click on a non-showing popup list is not processed by the L&F headlessly).
            clickRow(list, list.getInsets().left + 100, y);
            assertNull(new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "a click on the profile name (outside the icon zone) does not touch the assignment");
            assertEquals(2, applyCount[0], "a name click does not auto-apply");
            assertEquals(other, combo.getSelectedItem(),
                    "a name click (outside the icon zone) does not switch the profile selection");
        } finally {
            try {
                new LoggingAssignmentStore().clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, target);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, other);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("the (default) entry's check icon clears the node's logging assignment (appearance toggle logic)")
    void defaultEntryIconClickClearsThePerNodeAssignment() throws Exception {
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-default-icon-node-" + System.nanoTime();
        String target = "zz-default-icon-target-" + System.nanoTime();
        int[] applyCount = { 0 };
        try {
            repository.create(ModuleIds.NODE, target, new Properties());
            // The node profile carries an explicit assignment: the (default)
            // entry is NOT in effect, so clicking its icon must DELETE the
            // assignment (the appearance module's toggleAssignment logic: the
            // default entry is the fallback).
            new LoggingAssignmentStore().setAssignmentForModule(node, ModuleIds.NODE, target);

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> applyCount[0]++));
            NodeLoggingPanel panel = holder[0];
            JComboBox<String> combo = panel.getProfileCombo();

            final JList<?>[] listHolder = new JList<?>[1];
            onEdt(() -> {
                JList<?> list = panel.getBoundAssignmentIconClickList();
                assertNotNull(list, "the popup list must be reachable for the app's L&F");
                list.setSize(200, 10000);
                listHolder[0] = list;
            });
            JList<?> list = listHolder[0];

            int defaultRow = indexOfItem(combo, ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY);
            assertNotEquals(-1, defaultRow, "the virtual (default) entry is listed in the menu");
            int iconX = list.getInsets().left + 5; // inside the icon zone (<= 20 px)
            java.awt.Rectangle bounds = list.getCellBounds(defaultRow, defaultRow);
            assertNotNull(bounds, "the popup list must lay out the rows after setSize");
            int y = bounds.y + bounds.height / 2;

            // The (default) entry's icon click deletes the assignment: the node
            // falls back to the built-in default.
            clickRow(list, iconX, y);
            assertNull(new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "the (default) entry's icon click clears the per-node assignment");
            assertEquals(1, applyCount[0], "clearing the assignment auto-applies");

            // A second click is a no-op: the built-in default is already in effect.
            clickRow(list, iconX, y);
            assertNull(new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "the assignment stays cleared");
            assertEquals(1, applyCount[0], "a no-op click does not auto-apply");
        } finally {
            try {
                new LoggingAssignmentStore().clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, target);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("the collapsed profile combo's icon zone toggles the selected profile's assignment (check on/off) without opening the dropdown")
    void collapsedComboIconZoneTogglesSelectedAssignment() throws Exception {
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-collapsed-icon-node-" + System.nanoTime();
        String target = "zz-collapsed-icon-target-" + System.nanoTime();
        int[] applyCount = { 0 };
        try {
            repository.create(ModuleIds.NODE, target, new Properties());

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> applyCount[0]++));
            NodeLoggingPanel panel = holder[0];
            JComboBox<String> combo = panel.getProfileCombo();

            // The collapsed-combo toggle is bound by the constructor; re-bind
            // explicitly so the test also proves the re-bind is clean (nothing
            // accumulates and the selected profile is what gets toggled).
            onEdt(() -> panel.bindCollapsedComboIconToggle(combo));

            // Select the profile whose assignment we toggle on the collapsed combo.
            onEdt(() -> combo.setSelectedItem(target));
            assertEquals(target, combo.getSelectedItem(),
                    "the target profile is selected on the collapsed combo");

            int iconX = combo.getInsets().left + 5; // inside the icon zone (<= 20 px)
            int y = 5;

            // A press+click INSIDE the collapsed combo's icon zone assigns the
            // selected profile and does NOT change the selection (the dropdown
            // stays closed — the press is consumed before the L&F opens it).
            clickCombo(combo, iconX, y);
            assertEquals(target, new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "the collapsed icon click records the per-node assignment in the SSOT");
            assertEquals(1, applyCount[0], "the collapsed icon click auto-applies the new effective profile");
            assertEquals(target, combo.getSelectedItem(),
                    "the collapsed icon click does NOT change the profile selection");

            // A second icon click removes the assignment (back to the built-in default).
            clickCombo(combo, iconX, y);
            assertNull(new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "the second collapsed icon click clears the assignment (built-in default)");
            assertEquals(2, applyCount[0], "de-assigning auto-applies too (the effective profile changed back)");
            assertEquals(target, combo.getSelectedItem(),
                    "removing the assignment does not change the profile selection either");
        } finally {
            try {
                new LoggingAssignmentStore().clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, target);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    /** The index of the given item in the combo's model (JComboBox has no indexOf). */
    private static int indexOfItem(JComboBox<String> combo, String item) {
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

    /** A press + release + click at (x, y) on the collapsed profile combo. */
    private static void clickCombo(JComboBox<String> combo, int x, int y) {
        long when = System.currentTimeMillis();
        onEdt(() -> {
            combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_PRESSED, when, 0, x, y, 1, false));
            combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_RELEASED, when, 0, x, y, 1, false));
            combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_CLICKED, when, 0, x, y, 1, false));
        });
    }

    @Test
    @DisplayName("the per-node assigned profile values are applied-colored regardless of a shared baseline")
    void assignedProfileUsesItsSavedValuesAsAppliedBaseline() throws Exception {
        LoggingAssignmentStore store = new LoggingAssignmentStore();
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-applied-baseline-node-" + System.nanoTime();
        String profile = "zz-applied-baseline-profile-" + System.nanoTime();
        Properties values = new Properties();
        values.setProperty("node.fileLog.level", "WARN");
        Properties sharedBaseline = new Properties();
        sharedBaseline.setProperty("node.fileLog.level", "INFO");
        try {
            repository.create(ModuleIds.NODE, profile, values);
            repository.rememberAppliedBaseline(ModuleIds.NODE, profile, sharedBaseline);
            store.setAssignmentForModule(node, ModuleIds.NODE, profile);
            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));

            assertEquals(profile, new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "the selected profile is recorded as this node's assignment");
            assertEquals("INFO", repository.loadAppliedBaseline(ModuleIds.NODE, profile)
                            .getProperty("node.fileLog.level"),
                    "the shared module-level baseline is not overwritten by a per-node assignment");
            JComboBox<?> fileLevel = assertInstanceOf(JComboBox.class, editorForLabel(holder[0], "node.fileLog.level"));
            assertEquals(GuiColors.getApplied(), fileLevel.getForeground(),
                    "the assigned profile's saved WARN value matches its per-node applied baseline, "
                            + "regardless of the module-level INFO baseline");
        } finally {
            try {
                store.clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, profile);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("node-profile dropdowns use the four-state model: no init states, no init filters")
    void nodeProfileDropdownsUseTheFourStateModel() throws Exception {
        LoggingAssignmentStore store = new LoggingAssignmentStore();
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-four-state-node-" + System.nanoTime();
        String appliedProfile = "zz-four-state-applied-" + System.nanoTime();
        String savedProfile = "zz-four-state-saved-" + System.nanoTime();
        Properties appliedValues = new Properties();
        appliedValues.setProperty("node.fileLog.level", "INFO");
        Properties savedValues = new Properties();
        savedValues.setProperty("node.fileLog.level", "WARN");
        try {
            repository.create(ModuleIds.NODE, appliedProfile, appliedValues);
            repository.create(ModuleIds.NODE, savedProfile, savedValues);
            store.setAssignmentForModule(node, ModuleIds.NODE, appliedProfile);

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> {
                holder[0] = new NodeLoggingPanel(node, () -> { });
                holder[0].getProfileCombo().setSelectedItem(savedProfile);
            });
            NodeLoggingPanel panel = holder[0];

            // The four-state model keeps no init snapshot: the core's
            // init-state filter checkboxes are hidden on the node tab.
            JCheckBox savedInitFilter = findCheckBox(panel, "Saved Init");
            assertNotNull(savedInitFilter, "the 'Saved Init' checkbox still exists in the tree");
            assertFalse(savedInitFilter.isVisible(), "the node tab hides the Saved Init filter");
            JCheckBox unsavedInitFilter = findCheckBox(panel, "Unsaved Init");
            assertNotNull(unsavedInitFilter, "the 'Unsaved Init' checkbox still exists in the tree");
            assertFalse(unsavedInitFilter.isVisible(), "the node tab hides the Unsaved Init filter");

            JComboBox<?> fileLevel = assertInstanceOf(JComboBox.class, editorForLabel(panel, "node.fileLog.level"));
            @SuppressWarnings("unchecked")
            ListCellRenderer<Object> renderer = (ListCellRenderer<Object>) fileLevel.getRenderer();

            // WARN is saved in the selected profile but the node's effective
            // profile carries INFO -> SAVED (never the removed Saved Init).
            JLabel warningOption = (JLabel) renderer.getListCellRendererComponent(
                    new JList<>(), "WARN", -1, false, false);
            assertEquals(GuiColors.getSaved(), warningOption.getForeground(),
                    "a value saved in the profile but not in the effective profile is SAVED (no init state)");
            assertEquals(new JList<>().getBackground(), warningOption.getBackground(),
                    "the SAVED option keeps the normal dropdown background");
            assertEquals(GuiColors.getSaved(), findLabel(panel, "node.fileLog.level").getForeground(),
                    "the current row reflects its SAVED state");

            // INFO is the effective profile's value: not saved in the selected
            // profile but matching the applied reference -> UNSAVED_APPLIED.
            assertEquals(GuiColors.getUnsavedApplied(),
                    ((JLabel) renderer.getListCellRendererComponent(new JList<>(), "INFO", -1, false, false)).getForeground(),
                    "the effective profile's value is UNSAVED_APPLIED in the selected profile's dropdown");

            // Edit + save a different level, then revert: the value matches
            // NEITHER baseline -> plain UNSAVED (never the removed Unsaved Init).
            onEdt(() -> fileLevel.setSelectedItem("ERROR"));
            onEdt(findButtonByTooltip(panel, "Save<br>")::doClick);
            onEdt(() -> fileLevel.setSelectedItem("WARN"));
            assertEquals(GuiColors.getUnsaved(), findLabel(panel, "node.fileLog.level *").getForeground(),
                    "a value matching neither saved nor applied reference is plain UNSAVED (no init state)");
            assertEquals(GuiColors.getUnsaved(), fileLevel.getForeground(),
                    "the node logging editor uses the UNSAVED palette color");
            assertEquals(GuiColors.getUnsaved(),
                    renderer.getListCellRendererComponent(new JList<>(), "WARN", -1, false, false)
                            .getForeground(),
                    "the dropdown option uses the UNSAVED color after saved diverges");
        } finally {
            try {
                store.clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, appliedProfile);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, savedProfile);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("the node tab keeps the init filters hidden even after a Refresh (the mode-based filter layout re-runs)")
    void initFiltersStayHiddenAfterRefresh() {
        NodeLoggingPanel panel = newPanel();

        // Precondition: the four-state model hides the init filters at construction.
        JCheckBox savedInit = findCheckBox(panel, "Saved Init");
        JCheckBox unsavedInit = findCheckBox(panel, "Unsaved Init");
        assertNotNull(savedInit, "the 'Saved Init' checkbox exists in the tree");
        assertNotNull(unsavedInit, "the 'Unsaved Init' checkbox exists in the tree");
        assertFalse(savedInit.isVisible(), "the node tab hides the Saved Init filter initially");
        assertFalse(unsavedInit.isVisible(), "the node tab hides the Unsaved Init filter initially");

        // A Refresh re-runs the mode-based filter layout (updateStatusFilterForMode),
        // which used to resurrect the unreachable init boxes.
        JButton refresh = findButtonByTooltip(panel, "Refresh<br>");
        assertNotNull(refresh, "the Refresh toolbar button is present");
        onEdt(refresh::doClick);

        assertFalse(savedInit.isVisible(),
                "the node tab keeps the Saved Init filter hidden after a Refresh");
        assertFalse(unsavedInit.isVisible(),
                "the node tab keeps the Unsaved Init filter hidden after a Refresh");
    }


    @Test
    @DisplayName("the node tab applies directly without the redundant confirmation dialog")
    void applyAppliesDirectlyWithoutConfirmation() throws Exception {
        // The node-tab Apply is a purely non-destructive, runtime-only push (no
        // save, no assignment change, no restart decision) and the button tooltip
        // already states exactly what it does — so, like the system tab, the
        // intermediate confirmation dialog is skipped. A headless run would blow
        // up on a JOptionPane confirmation, so reaching applyCount == 1 proves the
        // dialog was skipped and the runtime push happened.
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String target = "zz-apply-direct-target-" + System.nanoTime();
        int[] applyCount = { 0 };
        try {
            repository.create(ModuleIds.NODE, target, new Properties());
            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel("zz-apply-direct-node", () -> applyCount[0]++));
            NodeLoggingPanel panel = holder[0];

            // An UNAPPLIED selection makes Apply meaningful (the enabled-state
            // rule): the virtual (default) entry is the applied baseline while
            // nothing is assigned, so select a real profile instead.
            onEdt(() -> panel.getProfileCombo().setSelectedItem(target));
            JButton apply = findButtonByTooltip(panel, "Apply<br>");
            assertNotNull(apply, "the Apply button is present");
            assertTrue(apply.isEnabled(), "Apply is enabled for an unapplied selection");

            onEdt(apply::doClick);
            assertEquals(1, applyCount[0], "Apply applied directly without an intermediate confirmation");
            // A second Apply is likewise direct (no dialog accumulates).
            onEdt(apply::doClick);
            assertEquals(2, applyCount[0], "every Apply pushes the runtime state directly");
        } finally {
            try {
                repository.delete(ModuleIds.NODE, target);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("the node Apply tooltip states runtime apply + no assignment change + check-icon assignment (P2.4)")
    void applyTooltipStatesNodeScope() {
        NodeLoggingPanel panel = newPanel();
        JButton apply = findButtonByTooltip(panel, "Apply<br>");
        assertNotNull(apply, "the Apply button is present");
        String tooltip = apply.getToolTipText();
        assertTrue(tooltip.contains("Apply<br><br>Applies the current logging levels of the selected profile"),
                "the tooltip opens with the runtime-apply statement");
        assertTrue(tooltip.contains("without saving and without changing the node's logging assignment"),
                "the tooltip states the apply is runtime-only and does not change the assignment");
        assertTrue(tooltip.contains("A running node applies the change immediately (no restart)"),
                "the tooltip states that a running node applies the change live (P2.4: no restart)");
        assertTrue(tooltip.contains("a stopped node is not started"),
                "the tooltip states that a stopped node is not started");
        assertTrue(tooltip.contains("use the check icon in the profile menu"),
                "the tooltip points to the check icon as the assignment mechanism");
        assertFalse(tooltip.contains("Links the selected logging profile"),
                "the old link-to-the-node wording is gone");
        assertFalse(tooltip.contains("restarts the node"),
                "the P2.4 tooltip no longer promises a restart");
    }

    @Test
    @DisplayName("Apply pushes the current editor values to the applied baseline (runtime only) without changing the assignment")
    void applySetsAppliedBaselineToEditorValuesWithoutAssigning() throws Exception {
        LoggingAssignmentStore store = new LoggingAssignmentStore();
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-apply-baseline-node-" + System.nanoTime();
        String profile = "zz-apply-baseline-profile-" + System.nanoTime();
        Properties saved = new Properties();
        saved.setProperty("node.fileLog.level", "INFO");
        try {
            repository.create(ModuleIds.NODE, profile, saved);
            store.setAssignmentForModule(node, ModuleIds.NODE, profile);
            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));
            NodeLoggingPanel panel = holder[0];
            JComboBox<?> fileLevel = assertInstanceOf(JComboBox.class, editorForLabel(panel, "node.fileLog.level"));
            // Make the row dirty (unsaved): the editor now differs from the saved INFO value.
            onEdt(() -> fileLevel.setSelectedItem("WARN"));
            onEdt(() -> panel.applyLoggingProfile(profile));
            // After Apply the applied baseline is the editor value (WARN): the dirty row reads
            // unsaved-applied (not plain unsaved), and the node's assignment is unchanged.
            assertEquals(GuiColors.getUnsavedApplied(), fileLevel.getForeground(),
                    "a dirty row reads unsaved-applied after a runtime Apply (the editor value becomes the applied baseline)");
            assertEquals(profile, new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "Apply does not change the node's logging assignment");
        } finally {
            try {
                store.clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, profile);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("runtime-applied profile color is independent of the node profile assignment")
    void runtimeAppliedProfileColorIsIndependentOfAssignment() throws Exception {
        LoggingAssignmentStore store = new LoggingAssignmentStore();
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-applied-color-node-" + System.nanoTime();
        String assigned = "zz-applied-color-assigned-" + System.nanoTime();
        String applied = "zz-applied-color-runtime-" + System.nanoTime();
        try {
            repository.create(ModuleIds.NODE, assigned, new Properties());
            repository.create(ModuleIds.NODE, applied, new Properties());
            store.setAssignmentForModule(node, ModuleIds.NODE, assigned);

            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));
            NodeLoggingPanel panel = holder[0];
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> {
                combo.setSelectedItem(applied);
                panel.applyLoggingProfile(applied);
                assertEquals(GuiColors.getApplied(), combo.getForeground(),
                        "the selected profile becomes green after runtime Apply");
            });
            assertEquals(assigned, new LoggingAssignmentStore().getAssignment(node).get(ModuleIds.NODE),
                    "runtime Apply leaves the node profile's assignment unchanged");

            @SuppressWarnings("unchecked")
            ListCellRenderer<String> renderer = (ListCellRenderer<String>) combo.getRenderer();
            onEdt(() -> {
                JList<String> list = new JList<>();
                JLabel assignedCell = (JLabel) renderer.getListCellRendererComponent(
                        list, assigned, -1, false, false);
                javax.swing.Icon assignmentIcon = assignedCell.getIcon();
                JLabel appliedCell = (JLabel) renderer.getListCellRendererComponent(
                        list, applied, -1, false, false);
                assertEquals(GuiColors.getApplied(), appliedCell.getForeground(),
                        "the runtime-applied profile name is green even when it is not assigned");
                assertNotEquals(assignmentIcon, appliedCell.getIcon(),
                        "the assignment check remains on the assigned profile, not the applied profile");
            });
        } finally {
            try {
                store.clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, assigned);
                repository.delete(ModuleIds.NODE, applied);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("bound panel: an editable combo's status tooltip survives an L&F (updateUI) pass")
    void editableComboStatusTooltipSurvivesLafPass() {
        final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
        onEdt(() -> holder[0] = new NodeLoggingPanel("zz-laf-node", () -> { }));
        NodeLoggingPanel panel = holder[0];

        // F0-F4 (log4j2): the JUL "handlers" row no longer exists (the handlers L0 default was removed).
        // Exercise the same "editable combo's tooltip survives an L&F pass" behavior on another
        // non-level editable row instead.
        JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorForLabel(panel, "node.fileLog.dir"),
                "the 'node.fileLog.dir' row (a non-level value) is an editable combo");
        assertTrue(combo.isEditable(), "the non-level rows are editable combos");
        JTextField original = editorTextFieldOf((JComponent) combo.getEditor().getEditorComponent());
        assertNotNull(original, "the editable combo carries an editor text field");
        assertNotNull(original.getToolTipText(),
                "the editor field starts with the status tooltip (the hover tooltip of the row)");
        assertEquals(combo.getToolTipText(), original.getToolTipText(),
                "the field and the combo carry the same status tooltip");

        // Simulate an L&F / theme update pass: the walk hits the panel first
        // and then its descendants — an editable combo's updateUI() REPLACES
        // its editor text field (FlatLaf), so the tooltip styled onto the old
        // field would be lost (no status tooltip on hover in the profile
        // logging tab).
        onEdt(() -> {
            panel.updateUI();
            updateUiRecursively(panel);
        });
        // Pump the deferred re-style the panel scheduled after the pass.
        onEdt(() -> { });

        JTextField fresh = editorTextFieldOf((JComponent) combo.getEditor().getEditorComponent());
        assertNotNull(fresh, "the editable combo still carries an editor text field");
        assertEquals(combo.getToolTipText(), fresh.getToolTipText(),
                "after the L&F pass the (possibly replaced) editor field carries the same status tooltip");
        assertNotNull(fresh.getToolTipText(), "the status tooltip survives the L&F pass");
        assertTrue(fresh.getToolTipText().contains("Status: "),
                "the surviving tooltip is the status one: " + fresh.getToolTipText());
        if (original != fresh) {
            assertEquals(original.getForeground(), fresh.getForeground(),
                    "the state font color survives on the replaced editor field");
        }
    }

    /** The (first) text field inside the given component tree (a combo's editor text). */
    private static JTextField editorTextFieldOf(JComponent component) {
        if (component instanceof JTextField textField) {
            return textField;
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                if (child instanceof JComponent) {
                    JTextField found = editorTextFieldOf((JComponent) child);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    /** Recursively applies the updateUI() pass an L&F change walks the tree with. */
    private static void updateUiRecursively(JComponent component) {
        component.updateUI();
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (child instanceof JComponent jc) {
                    updateUiRecursively(jc);
                }
            }
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────

    private static int countVisibleTextFields(Container root) {
        int[] n = {0};
        countTextFields(root, n);
        return n[0];
    }

    private static void countTextFields(Container c, int[] n) {
        for (Component child : c.getComponents()) {
            if (child instanceof JTextField && child.isVisible()) {
                n[0]++;
            }
            if (child instanceof Container) {
                countTextFields((Container) child, n);
            }
        }
    }

    private static JButton findButtonByTooltip(Container root, String part) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JButton) {
                if (part.equals(((JButton) child).getToolTipText())
                        || (((JButton) child).getToolTipText() != null
                                && ((JButton) child).getToolTipText().contains(part))) {
                    return (JButton) child;
                }
            } else if (child instanceof Container) {
                JButton found = findButtonByTooltip((Container) child, part);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("row coloring: an untouched row is never 'unsaved' (it is saved/applied)")
    void untouchedRowIsNotUnsaved() {
        NodeLoggingPanel panel = newPanel();
        JLabel label = findLabel(panel, "node.fileLog.max");
        assertNotNull(label, "node.fileLog.max row label present");
        assertNotEquals(GuiColors.getUnsaved(), label.getForeground(),
                "an untouched row (value == default/saved) must not be colored unsaved");
    }

    @Test
    @DisplayName("row coloring: editing a row turns it 'unsaved' (the unsaved color)")
    void editedRowBecomesUnsaved() {
        final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
        onEdt(() -> {
            NodeLoggingPanel p = new NodeLoggingPanel(() -> { }); // already on the EDT
            JComponent editor = editorForLabel(p, "node.fileLog.max"); // editable combo, default "5"
            editorText(editor).setText("6");
            holder[0] = p;
        });
        onEdt(() -> { });
        JLabel label = findLabel(holder[0], "node.fileLog.max");
        assertEquals(GuiColors.getUnsaved(), label.getForeground(), "an edited row is colored unsaved");
    }

    @Test
    @DisplayName("the 'Show values' filter hides rows of the unchecked state")
    void showValuesFilterHidesUnsavedRows() {
        final NodeLoggingPanel[] panelHolder = new NodeLoggingPanel[1];
        final JCheckBox[] boxHolder = new JCheckBox[1];
        onEdt(() -> {
            NodeLoggingPanel p = new NodeLoggingPanel(() -> { }); // already on the EDT
            editorText(editorForLabel(p, "node.fileLog.max")).setText("6"); // make it unsaved
            panelHolder[0] = p;
            boxHolder[0] = findCheckBox(p, "Unsaved");
        });
        assertNotNull(boxHolder[0], "the 'Unsaved' filter checkbox is present");

        final JCheckBox box = boxHolder[0];
        // doClick() (a simulated user click) — a programmatic setSelected does
        // not fire the ActionEvent that drives the row re-render.
        onEdt(box::doClick); // uncheck → hide unsaved rows
        assertFalse(hasLabel(panelHolder[0], "node.fileLog.max"),
                "the unsaved row is hidden while 'Unsaved' is off");

        onEdt(box::doClick); // check again → show them
        assertTrue(hasLabel(panelHolder[0], "node.fileLog.max"),
                "the row reappears when the filter is switched back on");
    }

    @Test
    @DisplayName("typing updates the node row state and Show values visibility on the next EDT turn")
    void showValuesStateRefreshesAfterTyping() {
        final NodeLoggingPanel[] panelHolder = new NodeLoggingPanel[1];
        final JCheckBox[] unsavedFilter = new JCheckBox[1];
        onEdt(() -> {
            NodeLoggingPanel panel = new NodeLoggingPanel(() -> { });
            panelHolder[0] = panel;
            unsavedFilter[0] = findCheckBox(panel, "Unsaved");
            unsavedFilter[0].doClick();
            editorText(editorForLabel(panel, "node.fileLog.max")).setText("6");
        });
        onEdt(() -> { });

        assertFalse(hasLabel(panelHolder[0], "node.fileLog.max"),
                "the row becomes hidden as soon as typing makes it UNSAVED while that state is filtered out");
        onEdt(unsavedFilter[0]::doClick);
        assertTrue(hasLabel(panelHolder[0], "node.fileLog.max"),
                "re-enabling the state filter immediately reveals the updated row");
    }

    private static boolean hasLabel(Container root, String text) {
        return allLabels(root).stream().anyMatch(t2 -> baseLabel(text).equals(baseLabel(t2)));
    }

    /** The text component carrying a row editor's value (a plain field, or the EDITOR TEXT of an editable combo). */
    private static JTextField editorText(JComponent editor) {
        if (editor instanceof JTextField textField) {
            return textField;
        }
        if (editor instanceof JComboBox<?> combo) {
            JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
            JTextField textField = editorTextComponent(editorComponent);
            assertNotNull(textField, "the combo's editor text is present");
            return textField;
        }
        throw new AssertionError("no text editor: " + editor);
    }

    private static JTextField editorTextComponent(JComponent component) {
        if (component instanceof JTextField textField) {
            return textField;
        }
        if (component instanceof Container) {
            for (Component child : component.getComponents()) {
                if (child instanceof JComponent) {
                    JTextField found = editorTextComponent((JComponent) child);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("search row: Show values / Search left-aligned with uniform gaps; profile combo at the toolbar row's right end")
    void searchRowAlignment() {
        NodeLoggingPanel panel = newPanel();
        onEdt(() -> {
            panel.enableSearch(); // idempotent: the constructor already enabled it
            panel.setSize(900, 600);
            layoutRecursively(panel);
        });

        Container searchBox = findTitled(panel, "Search");
        Container showValues = findTitled(panel, "Show values");
        Container levelsFrame = findTitled(panel, "Logging Levels");
        assertNull(findTitled(panel, "Profile"),
                "the former 'Profile' titled box must be gone (the selector is a plain combo on the toolbar row)");
        assertNotNull(searchBox, "the 'Search' titled box is present");
        assertNotNull(showValues, "the 'Show values' titled box is present");
        assertNotNull(levelsFrame, "the 'Logging Levels' titled frame is present");

        // The search row carries the node configuration panel's search-row
        // left margin: the row's FIRST box (the "Show values" filter) starts
        // 10px right of the "Logging Levels" frame (the frame runs flush,
        // like the configuration tab's tab area).
        assertEquals(horizontalPosition(panel, showValues) - horizontalPosition(panel, levelsFrame), 10,
                "the search row's first box must start 10px right of the 'Logging Levels' frame (the configuration panel's search-row left margin)");

        // The row order: the "Show values" state filter first and the
        // "Search" box second (the profile selector left this row — it now
        // sits on the toolbar row above, at the RIGHT end after the buttons).
        assertTrue(horizontalPosition(panel, showValues) < horizontalPosition(panel, searchBox),
                "the search row order must be Show values, Search");
        // Uniform 4px gap between the two boxes.
        assertEquals(4, horizontalPosition(panel, searchBox)
                        - (horizontalPosition(panel, showValues) + showValues.getWidth()),
                "the gap between Show values and Search must be the row's uniform 4px gap");
        // Uniform heights across the row's titled boxes.
        assertEquals(searchBox.getHeight(), showValues.getHeight(),
                "the Search and Show values boxes must have the same height");

        // The profile combo: the LAST element of the toolbar row (after the
        // buttons), on the same row, at the shared toolbar row gap.
        JComboBox<String> profile = panel.getProfileCombo();
        Container toolbarRow = (Container) profile.getParent();
        int last = toolbarRow.getComponentCount() - 1;
        assertSame(profile, toolbarRow.getComponent(last),
                "the profile combo must be the LAST element of the toolbar row");
        Component previous = toolbarRow.getComponent(last - 1);
        assertInstanceOf(JButton.class, previous,
                "the element before the profile combo must be a toolbar button");
        assertTrue(horizontalPosition(panel, previous) + previous.getWidth() <= horizontalPosition(panel, profile),
                "the profile combo must sit to the RIGHT of the toolbar buttons");
        assertTrue(Math.abs(verticalPosition(panel, profile) - verticalPosition(panel, previous)) <= 24,
                "the profile combo must sit on the SAME row as the toolbar buttons");
        assertEquals(ConfigurationUtils.PROFILE_TOOLBAR_GAP,
                horizontalPosition(panel, profile) - (horizontalPosition(panel, previous) + previous.getWidth()),
                "the gap between the toolbar buttons and the profile combo must be the shared toolbar row gap");
    }

    /** The first container carrying a TitledBorder with exactly the given title (may be null). */
    private static Container findTitled(Container root, String title) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JComponent jcomponent && jcomponent instanceof Container) {
                Container container = jcomponent;
                if (jcomponent.getBorder() instanceof TitledBorder border && title.equals(border.getTitle())) {
                    return container;
                }
                Container found = findTitled(container, title);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** The y position of {@code c} relative to {@code root} (walking up the parents). */
    private static int verticalPosition(Container root, Component c) {
        int y = c.getY();
        Component p = c.getParent();
        while (p != null && p != root) {
            y += p.getY();
            p = p.getParent();
        }
        return y;
    }

    /** The x position of {@code c} relative to {@code root} (walking up the parents). */
    private static int horizontalPosition(Container root, Component c) {
        int x = c.getX();
        Component p = c.getParent();
        while (p != null && p != root) {
            x += p.getX();
            p = p.getParent();
        }
        return x;
    }

    /** Forces a full layout pass over the component tree (mirrors the core panel's test). */
    private static void layoutRecursively(Container c) {
        c.doLayout();
        for (Component child : c.getComponents()) {
            if (child instanceof Container nested) {
                layoutRecursively(nested);
            }
        }
    }

    /**
     * Whether the label shows the row name, ignoring the trailing unsaved star
     * and the "(=...)" initial-value annotation (so a row is found by its plain
     * label regardless of its unsaved / initial-value state).
     */
    private static boolean labelMatches(JLabel label, String text) {
        return baseLabel(text).equals(baseLabel(label.getText()));
    }

    /** A row's base label text: star and "(=...)" initial-value annotation stripped. */
    private static String baseLabel(String text) {
        if (text == null) {
            return "";
        }
        int p = text.indexOf(" (=");
        if (p >= 0) {
            text = text.substring(0, p);
        }
        if (text.endsWith(" *")) {
            text = text.substring(0, text.length() - 2);
        }
        return text;
    }

    private static JLabel findLabel(Container root, String text) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JLabel && labelMatches((JLabel) child, text)) {
                return (JLabel) child;
            }
            if (child instanceof Container) {
                JLabel found = findLabel((Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JCheckBox findCheckBox(Container root, String text) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JCheckBox cb && text.equals(cb.getText())) {
                return cb;
            }
            if (child instanceof Container) {
                JCheckBox found = findCheckBox((Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("the profile selector is hidden while empty and reappears as soon as an item is added")
    void profileSelectorHiddenWhenEmpty() {
        NodeLoggingPanel panel = newPanel();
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
        LoggingAssignmentStore store = new LoggingAssignmentStore();
        LoggingProfileRepository repository = new LoggingProfileRepository();
        String node = "zz-node-tooltip-node-" + System.nanoTime();
        String profile = "zz-node-tooltip-profile-" + System.nanoTime();
        try {
            repository.create(ModuleIds.NODE, profile, new Properties());
            final NodeLoggingPanel[] holder = new NodeLoggingPanel[1];
            onEdt(() -> holder[0] = new NodeLoggingPanel(node, () -> { }));
            NodeLoggingPanel panel = holder[0];
            JComboBox<String> combo = panel.getProfileCombo();

            // Open popup: hover the icon zone of the created (unassigned) profile's row —
            // row 0 may be the reserved 'default' entry (which reads "assigned" while
            // unassigned), so target the created profile's row explicitly.
            final JList<?>[] listHolder = new JList<?>[1];
            final int[] rowHolder = new int[1];
            onEdt(() -> {
                JList<?> list = panel.getBoundAssignmentIconClickList();
                assertNotNull(list, "the popup list must be reachable for the app's L&F");
                list.setSize(200, 10000);
                listHolder[0] = list;
                rowHolder[0] = indexOf(combo, profile);
            });
            JList<?> list = listHolder[0];
            int profileRow = rowHolder[0];
            int iconX = list.getInsets().left + 5; // inside the icon zone (<= 20 px)
            onEdt(() -> {
                java.awt.Rectangle bounds = list.getCellBounds(profileRow, profileRow);
                int y = bounds.y + bounds.height / 2;
                list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_MOVED,
                        System.currentTimeMillis(), 0, iconX, y, 0, false));
            });
            assertNotNull(list.getToolTipText(), "hovering the icon zone sets the popup list's tooltip");
            assertTrue(list.getToolTipText().contains("assign this logging profile to this node profile"),
                    "the unassigned row's tooltip offers 'Assign'; tooltip=" + list.getToolTipText());

            // Collapsed combo: select the created (unassigned) profile, then hover the icon zone.
            onEdt(() -> combo.setSelectedItem(profile));
            onEdt(() -> {
                int x = combo.getInsets().left + 5;
                combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_MOVED,
                        System.currentTimeMillis(), 0, x, 10, 0, false));
            });
            assertNotNull(combo.getToolTipText(), "hovering the collapsed combo's icon zone sets its tooltip");
            assertTrue(combo.getToolTipText().contains("assign this logging profile to this node profile"),
                    "the collapsed combo's tooltip offers 'Assign'; tooltip=" + combo.getToolTipText());
        } finally {
            try {
                store.clearAssignment(node);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repository.delete(ModuleIds.NODE, profile);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    // ── Test fixture ───────────────────────────────────────────────────

    /** The index of the given item in the combo, or -1. */
    private static int indexOf(JComboBox<String> combo, String item) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (item.equals(combo.getItemAt(i))) {
                return i;
            }
        }
        return -1;
    }

    static final class TestProvider extends ModuleLoggingProvider {
        @Override
        public ModuleLoggingProfile getProfile() {
            return new ModuleLoggingProfile() {
                @Override public String getModuleId() { return "test-mod"; }
                @Override public String getDisplayName() { return "Test Module"; }
                @Override public String getDescription() { return "test provider"; }
                @Override public Map<String, String> getDefaults() {
                    return Map.of(
                            "test.level", "INFO",
                            "test.handler", "java.util.logging.ConsoleHandler");
                }
            };
        }
    }
}
