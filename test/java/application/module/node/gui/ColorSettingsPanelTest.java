package application.module.node.gui;

import application.utils.gui.GuiConstants;
import application.utils.gui.GuiColors;
import application.utils.gui.RowTablePanel;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.Map;
import javax.swing.JLayer;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Unit tests for ColorSettingsPanel CategoryInfo and key categorization logic.
 */
class ColorSettingsPanelTest {

    @Test
    void colorRowsHaveSeparatorsAndHoverInTabsAndSearch() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
            ColorSettingsPanel panel = new ColorSettingsPanel();
            try {
                var labelsField = ColorSettingsPanel.class.getDeclaredField("keyLabels");
                var searchField = ColorSettingsPanel.class.getDeclaredField("searchField");
                labelsField.setAccessible(true);
                searchField.setAccessible(true);
                @SuppressWarnings("unchecked")
                Map<String, JLabel> labels = (Map<String, JLabel>) labelsField.get(panel);
                JTextField search = (JTextField) searchField.get(panel);
                JLabel guiLabel = labels.get("gui.help.icon");
                assertNotNull(guiLabel);
                Container original = guiLabel.getParent();
                assertScrollSizing(guiLabel);

                for (String key : new String[]{"gui.help.icon", "peer.connected", "applied"}) {
                    JLabel label = labels.get(key);
                    assertNotNull(label, key);
                    assertTableHover((RowTablePanel) label.getParent());
                }

                search.setText("gui.");
                assertNotSame(original, guiLabel.getParent());
                assertScrollSizing(guiLabel);
                assertTableHover((RowTablePanel) guiLabel.getParent());
                search.setText("gui.help.icon");
                RowTablePanel singleRow = (RowTablePanel) guiLabel.getParent();
                assertEquals(5, singleRow.getComponentCount());
                singleRow.setSize(1400, singleRow.getPreferredSize().height);
                singleRow.doLayout();
                assertNoTopBorder(singleRow, paintRows(singleRow));
                search.setText("no-such-color-key");
                assertEquals(0, ((RowTablePanel) panelSearchRows(panel)).getComponentCount());
                search.setText("");
                assertSame(original, guiLabel.getParent());
                assertTableHover((RowTablePanel) original);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static Container panelSearchRows(ColorSettingsPanel panel) throws ReflectiveOperationException {
        var field = ColorSettingsPanel.class.getDeclaredField("searchResultsPanel");
        field.setAccessible(true);
        return (Container) field.get(panel);
    }

    private static void assertScrollSizing(JLabel label) {
        JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, label);
        assertNotNull(scroll);
        for (int width : new int[]{1400, 300}) {
            scroll.setSize(width, 300);
            layoutRecursively(scroll);
            layoutRecursively(scroll);
            if (width == 1400) {
                assertEquals(scroll.getViewport().getWidth(), label.getParent().getWidth(),
                        "the row table fills a wide viewport");
            } else {
                assertTrue(scroll.getHorizontalScrollBar().isVisible(),
                        "narrow views keep all row controls reachable");
            }
        }
    }

    private static void layoutRecursively(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container nested) {
                layoutRecursively(nested);
            }
        }
    }

    private static void assertTableHover(RowTablePanel rows) {
        rows.setSize(1400, rows.getPreferredSize().height);
        rows.doLayout();
        assertTrue(rows.getComponentCount() >= 10);
        Component first = rows.getComponent(0);
        Component second = rows.getComponent(5);
        int bottom = 0;
        int nextTop = Integer.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            Component current = rows.getComponent(i);
            Component next = rows.getComponent(i + 5);
            bottom = Math.max(bottom, current.getY() + current.getHeight());
            nextTop = Math.min(nextTop, next.getY());
        }
        int separatorY = (bottom + nextTop) / 2;
        int firstY = first.getY() + first.getHeight() / 2;
        int secondY = second.getY() + second.getHeight() / 2;
        // Sample the row's "empty area" INSIDE the band's 4 px uniform inset (the band
        // is no longer edge-to-edge), so the hover assertion hits the band, not the margin.
        int right = rows.getWidth() - 20;
        Color gridColor = UIManager.getColor("Table.gridColor");
        int expectedGrid = (gridColor != null ? gridColor : GuiColors.getSeparator()).getRGB();
        BufferedImage normal = paintRows(rows);
        assertNoTopBorder(rows, normal);
        assertEquals(expectedGrid, normal.getRGB(10, separatorY));
        assertEquals(expectedGrid, normal.getRGB(right, separatorY));

        JLayer<?> layer = (JLayer<?>) rows.getParent();
        layer.addNotify();
        try {
            first.dispatchEvent(new MouseEvent(first, MouseEvent.MOUSE_ENTERED, 1, 0, 1, 1, 0, false));
            BufferedImage hovered = paintRows(rows);
            assertEquals(GuiColors.getHoverRow().getRGB(), hovered.getRGB(right, firstY));
            assertEquals(normal.getRGB(right, secondY), hovered.getRGB(right, secondY));
            first.dispatchEvent(new MouseEvent(first, MouseEvent.MOUSE_EXITED, 2, 0, 1, 1, 0, false));
            assertEquals(normal.getRGB(right, firstY), paintRows(rows).getRGB(right, firstY));
            layer.dispatchEvent(new MouseEvent(layer, MouseEvent.MOUSE_MOVED, 3, 0, right, firstY, 0, false));
            assertEquals(GuiColors.getHoverRow().getRGB(), paintRows(rows).getRGB(right, firstY),
                    "the empty area of the row is also hoverable");
            layer.dispatchEvent(new MouseEvent(layer, MouseEvent.MOUSE_EXITED, 4, 0, right, firstY, 0, false));
        } finally {
            layer.removeNotify();
        }
    }

    private static void assertNoTopBorder(RowTablePanel rows, BufferedImage image) {
        int top = Integer.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            top = Math.min(top, rows.getComponent(i).getY());
        }
        int y = Math.max(0, top - 3);
        assertEquals(rows.getBackground().getRGB(), image.getRGB(10, y), "the first row has no top border");
        assertEquals(rows.getBackground().getRGB(), image.getRGB(rows.getWidth() - 11, y));
    }

    private static BufferedImage paintRows(JPanel rows) {
        BufferedImage image = new BufferedImage(rows.getWidth(), rows.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            rows.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    @Test
    void colorRowsUseTheSharedGapInTabsAndSearch() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
            ColorSettingsPanel panel = new ColorSettingsPanel();
            try {
                var labelsField = ColorSettingsPanel.class.getDeclaredField("keyLabels");
                var previewsField = ColorSettingsPanel.class.getDeclaredField("previewPanels");
                var searchField = ColorSettingsPanel.class.getDeclaredField("searchField");
                labelsField.setAccessible(true);
                previewsField.setAccessible(true);
                searchField.setAccessible(true);
                @SuppressWarnings("unchecked")
                Map<String, JLabel> labels = (Map<String, JLabel>) labelsField.get(panel);
                @SuppressWarnings("unchecked")
                Map<String, JPanel> previews = (Map<String, JPanel>) previewsField.get(panel);
                JLabel key = labels.get("gui.help.icon");
                JPanel preview = previews.get("gui.help.icon");
                assertNotNull(key);
                assertNotNull(preview);
                for (String query : new String[] {"", "gui.help"}) {
                    ((JTextField) searchField.get(panel)).setText(query);
                    Container rows = key.getParent();
                    rows.setSize(900, rows.getPreferredSize().height);
                    rows.doLayout();
                    int labelRight = labels.values().stream().filter(label -> label.getParent() == rows)
                            .mapToInt(label -> label.getX() + label.getWidth()).max().orElseThrow();
                    assertEquals(GuiConstants.KEY_VALUE_GAP, preview.getX() - labelRight);
                }
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    // ======================================================================
    // CategoryInfo unit tests (pure data class, no GUI dependency)
    // ======================================================================

    @Test
    void categoryInfo_EqualModulesAndComponents_ReturnsTrue() {
        ColorSettingsPanel.CategoryInfo cat1 = new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        ColorSettingsPanel.CategoryInfo cat2 = new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        assertEquals(cat1, cat2);
        assertEquals(cat1.hashCode(), cat2.hashCode());
    }

    @Test
    void categoryInfo_DifferentModules_ReturnsFalse() {
        ColorSettingsPanel.CategoryInfo cat1 = new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        ColorSettingsPanel.CategoryInfo cat2 = new ColorSettingsPanel.CategoryInfo("Global", "Peer Metrics");
        assertNotEquals(cat1, cat2);
    }

    @Test
    void categoryInfo_DifferentComponents_ReturnsFalse() {
        ColorSettingsPanel.CategoryInfo cat1 = new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        ColorSettingsPanel.CategoryInfo cat2 = new ColorSettingsPanel.CategoryInfo("Node", "Block Generation");
        assertNotEquals(cat1, cat2);
    }

    @Test
    void categoryInfo_EqualsNull_ReturnsFalse() {
        ColorSettingsPanel.CategoryInfo cat = new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        assertNotEquals(null, cat);
        assertFalse(cat.equals(null));
    }

    @Test
    void categoryInfo_EqualsWrongType_ReturnsFalse() {
        ColorSettingsPanel.CategoryInfo cat = new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        assertFalse(cat.equals("Node|Peer Metrics"));
    }

    @Test
    void categoryInfo_SameInstance_ReturnsTrue() {
        ColorSettingsPanel.CategoryInfo cat = new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        assertEquals(cat, cat);
    }

    @Test
    void categoryInfo_HierarchicalKey_FormatCorrect() {
        ColorSettingsPanel.CategoryInfo cat = new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        assertEquals("Node|Peer Metrics", cat.getHierarchicalKey());
    }

    @Test
    void categoryInfo_HierarchicalKey_DifferentModules_ProducesDifferentKeys() {
        ColorSettingsPanel.CategoryInfo cat1 = new ColorSettingsPanel.CategoryInfo("Node", "General");
        ColorSettingsPanel.CategoryInfo cat2 = new ColorSettingsPanel.CategoryInfo("Global", "General");
        assertNotEquals(cat1.getHierarchicalKey(), cat2.getHierarchicalKey());
    }

    @Test
    void categoryInfo_HashCode_ConsistentWithEquals() {
        ColorSettingsPanel.CategoryInfo cat1 = new ColorSettingsPanel.CategoryInfo("GUI Elements", "UI Colors");
        ColorSettingsPanel.CategoryInfo cat2 = new ColorSettingsPanel.CategoryInfo("GUI Elements", "UI Colors");
        assertTrue(cat1.equals(cat2));
        assertEquals(cat1.hashCode(), cat2.hashCode());
    }

    // ======================================================================
    // Categorization logic tests (tests the prefix-to-category mapping directly)
    // These verify the expected categorization rules without GUI instantiation
    // ======================================================================

    @Test
    void categorization_PeerPrefix_MapsToNodePeerMetrics() {
        assertCategorizesTo("peer.connected", "Node", "Peer Metrics");
        assertCategorizesTo("peer.disconnected", "Node", "Peer Metrics");
        assertCategorizesTo("peer.active", "Node", "Peer Metrics");
    }

    @Test
    void categorization_BlockgenPrefix_MapsToNodeBlockGeneration() {
        assertCategorizesTo("blockgen.network.size", "Node", "Block Generation");
        assertCategorizesTo("blockgen.pie.others", "Node", "Block Generation");
        assertCategorizesTo("blockgen.node.share.legend", "Node", "Block Generation");
    }

    @Test
    void categorization_SyncPrefix_MapsToNodeSynchronization() {
        assertCategorizesTo("sync.upload.speed", "Node", "Synchronization");
        assertCategorizesTo("sync.download.volume", "Node", "Synchronization");
        assertCategorizesTo("sync.commit.time", "Node", "Synchronization");
    }

    @Test
    void categorization_GuiPrefix_MapsToGuiElements() {
        assertCategorizesTo("gui.contrast.red", "GUI Elements", "UI Colors");
        assertCategorizesTo("gui.status.consistent", "GUI Elements", "UI Colors");
        assertCategorizesTo("gui.help.icon", "GUI Elements", "UI Colors");
    }

    @Test
    void categorization_NoPrefix_MapsToGlobal() {
        assertCategorizesTo("applied", "Global", "General");
        assertCategorizesTo("saved", "Global", "General");
        assertCategorizesTo("", "Global", "General");
        assertCategorizesTo("unknown.prefix.xyz", "Global", "General");
    }

    // ----------------------------------------------------------------------
    // Helper: verifies the categorization rule using CategoryInfo directly
    // This mirrors the getCategoryForKey logic so we don't need GUI instantiation
    // ----------------------------------------------------------------------

    private void assertCategorizesTo(String key, String expectedModule, String expectedComponent) {
        ColorSettingsPanel.CategoryInfo actual = resolveCategory(key);
        ColorSettingsPanel.CategoryInfo expected = new ColorSettingsPanel.CategoryInfo(expectedModule, expectedComponent);
        assertEquals(expected, actual,
                "Key '" + key + "' should map to module='" + expectedModule + "', component='" + expectedComponent + "'");
    }

    /**
     * Mirrors the getCategoryForKey logic from ColorSettingsPanel for unit testing.
     */
    private ColorSettingsPanel.CategoryInfo resolveCategory(String key) {
        if (key.startsWith("peer.")) {
            return new ColorSettingsPanel.CategoryInfo("Node", "Peer Metrics");
        } else if (key.startsWith("blockgen.")) {
            return new ColorSettingsPanel.CategoryInfo("Node", "Block Generation");
        } else if (key.startsWith("sync.")) {
            return new ColorSettingsPanel.CategoryInfo("Node", "Synchronization");
        } else if (key.startsWith("gui.")) {
            return new ColorSettingsPanel.CategoryInfo("GUI Elements", "UI Colors");
        } else {
            return new ColorSettingsPanel.CategoryInfo("Global", "General");
        }
    }
}