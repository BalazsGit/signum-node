package application.module.node.gui.configuration;

import application.module.node.props.Props;
import application.module.node.profile.NodeProfile;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchPanel;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLayer;
import javax.swing.JSeparator;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Regression test for the misplaced DB.Url row separator: the JDBC row (and
 * the list-property rows) have NO help button in the outer property grid
 * (their ? icon travels inside the input), so the help column is still free
 * on the input row. A plain MigLayout {@code span} separator then lands in
 * that free column — a short horizontal line to the RIGHT of the JDBC card
 * (vertically centered, beside the "Path:" row) — instead of dropping to
 * its own full-width row under the "JDBC URL:" preview.
 * <p>
 * The fix is the {@code span all} separator constraint: MigLayout moves a
 * component whose span exceeds the row's right edge to the start of the next
 * row, where it spans the whole grid width.
 * </p>
 */
class NodeConfigurationPanelRowSeparatorTest {

    private static final String PROFILE = "probe-gap-test";

    /**
     * Same icon-font registration the application performs at startup (see
     * AppearanceModule#init).
     */
    private static void registerFontAwesome() {
        jiconfont.swing.IconFontSwing.register(
                jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    void configurationRowsUseSharedHoverWithoutTopBorderInTabsAndSearch() throws Exception {
        String profile = "row-table-" + UUID.randomUUID();
        Path profileFile = ConfigurationUtils.resolveNodeProfilePath(profile);
        NodeConfigurationPanel[] panel = new NodeConfigurationPanel[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                registerFontAwesome();
                panel[0] = new NodeConfigurationPanel(null, "./conf", null, null, profile);
            });
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> {
                try {
                    Field rowsField = NodeConfigurationPanel.class.getDeclaredField("allPropertyRows");
                    Field searchField = NodeConfigurationPanel.class.getDeclaredField("searchMatchPanel");
                    rowsField.setAccessible(true);
                    searchField.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    List<NodeConfigurationPanel.PropertyRow> rows =
                            (List<NodeConfigurationPanel.PropertyRow>) rowsField.get(panel[0]);
                    NodeConfigurationPanel.PropertyRow api = findRow(rows, Props.API_SERVER.getName());
                    NodeConfigurationPanel.PropertyRow list = findRow(rows, Props.API_ALLOWED.getName());
                    NodeConfigurationPanel.PropertyRow jdbc = findRow(rows, Props.DB_URL.getName());
                    assertTableRow(api, true);
                    assertTableRow(list, false);
                    assertTableRow(jdbc, true);
                    Container original = jdbc.label.getParent();

                    SearchMatchPanel search = (SearchMatchPanel) searchField.get(panel[0]);
                    search.setSearchText(Props.DB_URL.getName());
                    assertTableRow(jdbc, true);
                    search.setSearchText("");
                    assertSame(original, jdbc.label.getParent());
                    assertTableRow(jdbc, true);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            Files.deleteIfExists(profileFile);
        }
    }

    @Test
    void wizardConfigurationUsesSharedRowsInTabsAndSearch() throws Exception {
        String profile = "wizard-row-table-" + UUID.randomUUID();
        NodeConfigurationPanel[] panel = new NodeConfigurationPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            registerFontAwesome();
            NodeProfile virtualProfile = new NodeProfile.Builder(profile).build();
            panel[0] = new NodeConfigurationPanel(null, "./conf", null, null, profile, virtualProfile, null);
        });
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> {
            try {
                Field rowsField = NodeConfigurationPanel.class.getDeclaredField("allPropertyRows");
                Field searchField = NodeConfigurationPanel.class.getDeclaredField("searchMatchPanel");
                rowsField.setAccessible(true);
                searchField.setAccessible(true);
                @SuppressWarnings("unchecked")
                List<NodeConfigurationPanel.PropertyRow> rows =
                        (List<NodeConfigurationPanel.PropertyRow>) rowsField.get(panel[0]);
                NodeConfigurationPanel.PropertyRow api = findRow(rows, Props.API_SERVER.getName());
                assertTableRow(api, true);
                Container original = api.label.getParent();
                SearchMatchPanel search = (SearchMatchPanel) searchField.get(panel[0]);
                search.setSearchText(Props.API_SERVER.getName());
                assertTableRow(api, true);
                search.setSearchText("");
                assertSame(original, api.label.getParent());
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static NodeConfigurationPanel.PropertyRow findRow(
            List<NodeConfigurationPanel.PropertyRow> rows, String key) {
        return rows.stream().filter(row -> row.prop != null && key.equals(row.prop.getName()))
                .findFirst().orElseThrow();
    }

    private static void assertTableRow(NodeConfigurationPanel.PropertyRow row, boolean first) {
        RowTablePanel table = (RowTablePanel) row.label.getParent();
        table.setSize(1000, table.getPreferredSize().height);
        table.doLayout();
        int separatorY = row.separator.getY() + row.separator.getHeight() / 2;
        int top = Math.min(row.label.getY(), row.input.getY());
        if (row.help != null && row.help.isVisible()) {
            top = Math.min(top, row.help.getY());
        }
        int x = row.input.getX() - 1;
        int y = row.input.getY() + row.input.getHeight() / 2;
        Color gridColor = UIManager.getColor("Table.gridColor");
        int expectedGrid = (gridColor != null ? gridColor : GuiColors.getSeparator()).getRGB();
        BufferedImage normal = paintTable(table);
        assertEquals(expectedGrid, normal.getRGB(10, separatorY));
        assertEquals(expectedGrid, normal.getRGB(table.getWidth() - 11, separatorY));
        if (first) {
            assertEquals(table.getBackground().getRGB(), normal.getRGB(10, Math.max(0, top - 3)),
                    "the first row has no top border");
        }

        JLayer<?> layer = (JLayer<?>) table.getParent();
        layer.addNotify();
        try {
            row.input.dispatchEvent(new MouseEvent(row.input, MouseEvent.MOUSE_ENTERED,
                    1, 0, 1, row.input.getHeight() / 2, 0, false));
            assertEquals(GuiColors.getHoverRow().getRGB(), paintTable(table).getRGB(x, y));
            row.input.dispatchEvent(new MouseEvent(row.input, MouseEvent.MOUSE_EXITED,
                    2, 0, 1, row.input.getHeight() / 2, 0, false));
            assertEquals(normal.getRGB(x, y), paintTable(table).getRGB(x, y));
        } finally {
            layer.removeNotify();
        }
    }

    private static BufferedImage paintTable(RowTablePanel table) {
        BufferedImage image = new BufferedImage(table.getWidth(), table.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            table.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    @Test
    void jdbcRowSeparatorSitsOnItsOwnFullWidthRow() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        registerFontAwesome();
        Path props = Path.of("conf", "node", "profiles", PROFILE + ".properties");
        boolean propsExisted = Files.exists(props) && Files.size(props) > 0;
        if (!propsExisted) {
            Files.createDirectories(props.getParent());
            Files.deleteIfExists(props); // an empty leftover of a crashed run
            Files.writeString(props,
                    "DB.Url=jdbc:sqlite:file:./database/SQLite/" + PROFILE + "/signum.sqlite.db" + System.lineSeparator());
        }

        AtomicReference<Object[]> refs = new AtomicReference<>();
        final Exception[] err = new Exception[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                JFrame owner = new JFrame("row-separator");
                NodeConfigurationPanel panel = new NodeConfigurationPanel(null, "./conf", null, null, PROFILE);
                owner.add(panel);
                owner.setSize(900, 700);
                owner.setVisible(true);
                refs.set(new Object[] { panel, owner });
            } catch (Throwable t) {
                err[0] = new RuntimeException(t);
            }
        });
        if (err[0] != null)
            throw err[0];
        NodeConfigurationPanel panel = (NodeConfigurationPanel) refs.get()[0];
        JFrame owner = (JFrame) refs.get()[1];
        try {
            JTabbedPane tabs = categoryTabs(panel);
            selectDatabaseTab(tabs);
            JComponent wrapper = awaitJdbcWrapper(panel);
            assertNotNull(wrapper, "the DB.Url row wrapper must exist");
            settle();

            // The tab panel that directly contains the wrapper (the row
            // separator is its direct child, right after the wrapper — the
            // JDBC row adds no help button in the OUTER grid).
            Container tabPanel = wrapper.getParent();
            JSeparator separator = null;
            for (int i = 0; i < tabPanel.getComponentCount() - 1; i++) {
                if (tabPanel.getComponent(i) == wrapper) {
                    separator = (JSeparator) tabPanel.getComponent(i + 1);
                    break;
                }
            }
            assertNotNull(separator, "the component after the JDBC wrapper must be the row separator");

            // The bug: the separator sat in the free help column of the
            // INPUT row (a short line right of the card, beside "Path:").
            // The fix: it must start a NEW row under the wrapper and span
            // the full grid width.
            int wrapperBottom = wrapper.getY() + wrapper.getHeight();
            int separatorTop = separator.getY();
            assertTrue(separatorTop >= wrapperBottom,
                    "the separator must start a NEW row under the JDBC card (separatorTop=" + separatorTop
                            + " < wrapperBottom=" + wrapperBottom + " means it sat in the free help column)");
            // Full-width: the separator spans the WHOLE grid (all columns,
            // starting at the label column) — it must start at or left of
            // the input column and be at least as wide as the input itself
            // (the bug rendered it as a short line of the free help column
            // alone, to the right of the card).
            assertTrue(separator.getX() <= wrapper.getX(),
                    "the separator must start at or left of the input column (separator.x=" + separator.getX()
                            + ", wrapper.x=" + wrapper.getX() + ")");
            assertTrue(separator.getWidth() >= wrapper.getWidth(),
                    "the separator must span at least the input width (separator=" + separator.getWidth()
                            + ", wrapper=" + wrapper.getWidth() + ")");
        } finally {
            SwingUtilities.invokeAndWait(owner::dispose);
            if (!propsExisted)
                Files.deleteIfExists(props);
        }
    }

    private static JTabbedPane categoryTabs(NodeConfigurationPanel panel) throws Exception {
        final JTabbedPane[] out = new JTabbedPane[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                Field f = NodeConfigurationPanel.class.getDeclaredField("categoryTabbedPane");
                f.setAccessible(true);
                out[0] = (JTabbedPane) f.get(panel);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        return out[0];
    }

    private static void selectDatabaseTab(JTabbedPane tabs) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int i = 0; i < tabs.getTabCount(); i++) {
                if ("Database".equals(tabs.getTitleAt(i)))
                    tabs.setSelectedIndex(i);
            }
        });
    }

    private static JComponent awaitJdbcWrapper(NodeConfigurationPanel panel) throws Exception {
        JTabbedPane tabs = categoryTabs(panel);
        for (int i = 0; i < 150; i++) {
            JComponent[] out = new JComponent[1];
            SwingUtilities.invokeAndWait(() -> {
                for (int t = 0; t < tabs.getTabCount(); t++) {
                    if (!"Database".equals(tabs.getTitleAt(t)))
                        continue;
                    findWrapper(tabs.getComponentAt(t), out);
                    if (out[0] != null)
                        return;
                }
            });
            if (out[0] != null)
                return out[0];
            Thread.sleep(100);
        }
        return null;
    }

    /**
     * The row wrapper: the container that directly holds the database-URL
     * source selector (searched at any depth — the tab page sits
     * inside JScrollPane -> JViewport).
     */
    private static void findWrapper(Component c, JComponent[] out) {
        if (c instanceof Container cc) {
            for (Component inner : cc.getComponents())
                if (inner instanceof LinkedDbModeSelector) {
                    out[0] = (JComponent) cc;
                    return;
                }
            for (Component k : cc.getComponents())
                findWrapper(k, out);
        }
    }

    /** Sleep + EDT sync so pending revalidate/layout passes settle. */
    private static void settle() throws Exception {
        for (int i = 0; i < 2; i++) {
            Thread.sleep(300);
            SwingUtilities.invokeAndWait(() -> {
                // no-op: EDT sync barrier
            });
        }
    }
}
