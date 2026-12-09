package application.module.logging.gui;

import application.api.ModuleContext;
import application.module.logging.LoggingAssignmentStore;
import application.utils.logging.ModuleLoggingProfile;
import application.utils.logging.ModuleLoggingProvider;
import application.utils.gui.TableUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JButton;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the Logging module's {@link AssignmentPanel} (the "Assignments" sub-tab of a
 * module tab: the node-profile â†’ logging-profile association table scoped to one module).
 * Construction is pumped on the EDT (headless-safe); only the read/display surface is
 * asserted â€” the Apply and Delete actions open modal dialogs and are deliberately not
 * exercised in tests.
 */
@DisplayName("AssignmentPanel Tests")
class AssignmentPanelTest {

    /** Sandbox conf root for the push-refresh tests (never the real {@code conf/}). */
    @TempDir
    Path tempConf;

    /** The push-refresh test's sandbox-bound panel (null outside those tests). */
    private AssignmentPanel pushPanel;

    @AfterEach
    void disposePushPanel() {
        if (pushPanel != null) {
            onEdt(pushPanel::dispose);
            pushPanel = null;
        }
    }

    private static void onEdt(Runnable action) {
        try {
            SwingUtilities.invokeAndWait(action);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** Creates the push-refresh test's panel bound to the sandbox conf root. */
    private AssignmentPanel newPushPanel() {
        final AssignmentPanel[] holder = new AssignmentPanel[1];
        onEdt(() -> holder[0] = new AssignmentPanel(new NoOpContext(), new TestProvider("node"), tempConf.toString()));
        pushPanel = holder[0];
        return holder[0];
    }

    /** Writes a node profile file the way the Node module's repository does. */
    private void writeNodeProfile(String name) throws IOException {
        Path dir = tempConf.resolve("node").resolve("profiles");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name + ".properties"), "n=1\n");
    }

    private int pushRowCount() {
        final int[] rows = new int[1];
        onEdt(() -> rows[0] = pushPanel.model().getRowCount());
        return rows[0];
    }

    private String pushCell(int row, int col) {
        final Object[] value = new Object[1];
        onEdt(() -> value[0] = pushPanel.model().getValueAt(row, col));
        return String.valueOf(value[0]);
    }

    private static AssignmentPanel newPanel() {
        final AssignmentPanel[] holder = new AssignmentPanel[1];
        onEdt(() -> holder[0] = new AssignmentPanel(new NoOpContext(), new TestProvider("node")));
        return holder[0];
    }

    private static JTable findTable(Container root) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JTable) {
                return (JTable) child;
            }
            if (child instanceof Container) {
                JTable found = findTable((Container) child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JButton findButton(Container root, String text) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JButton && text.equals(((JButton) child).getText())) {
                return (JButton) child;
            }
            if (child instanceof Container) {
                JButton found = findButton((Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static List<String> columnNames(JTable table) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < table.getColumnCount(); i++) {
            names.add(table.getColumnName(i));
        }
        return names;
    }

    @Test
    @DisplayName("constructs; the table has 'Node profile' and 'Logging profile' columns")
    void constructs() {
        JTable table = findTable(newPanel());
        assertNotNull(table, "assignment table present");
        List<String> names = columnNames(table);
        assertEquals(2, names.size(), "exactly two columns; cols=" + names);
        assertEquals("Node profile", names.get(0));
        assertEquals("Logging profile", names.get(1));
    }

    @Test
    @DisplayName("the toolbar offers Delete selected, Refresh and Apply")
    void toolbarButtons() {
        AssignmentPanel panel = newPanel();
        assertNotNull(findButton(panel, "Delete selected"), "Delete selected button present");
        assertNotNull(findButton(panel, "Refresh"), "Refresh button present");
        assertNotNull(findButton(panel, "Apply (restart node)"), "Apply button present");
    }

    @Test
    @DisplayName("the assignment value is read-only text; the (default) sentinel renders italic and the grid is drawn")
    void assignmentValueIsReadOnlyWithItalicSentinelAndGrid() throws IOException {
        newPushPanel();
        writeNodeProfile("push-node");
        LoggingAssignmentStore.fireProfileChanged();
        onEdt(() -> { });
        assertEquals(1, pushRowCount());

        JTable table = findTable(pushPanel);
        assertNotNull(table, "assignment table present");
        // Read-only: no editable cell — the assignment value is printed as
        // text only (for simplicity); JTable's lazy default editor is inert
        // while the model reports every cell non-editable.
        assertFalse(table.getModel().isCellEditable(0, 1),
                "the assignment value is read-only");
        assertFalse(table.isCellEditable(0, 1), "the table exposes the read-only cell");
        // Bordered grid: both directions enabled (as on the database assignments
        // table) so the associated row values stay unambiguous.
        assertTrue(table.getShowHorizontalLines(), "horizontal grid lines drawn");
        assertTrue(table.getShowVerticalLines(), "vertical grid lines drawn");
        // The shared read-only assignments template (same baseline as the
        // database/SQLite assignments table): uniform row height, no
        // persistent cell selection.
        assertEquals(TableUtils.ASSIGNMENT_ROW_HEIGHT, table.getRowHeight(),
                "the shared assignments row height");
        assertFalse(table.getCellSelectionEnabled(), "no persistent cell selection");
        // The (default) sentinel renders italic (the SSOT font cue).
        javax.swing.JLabel sentinel = (javax.swing.JLabel) renderOnEdt(table, 0, 1);
        assertTrue((sentinel.getFont().getStyle() & java.awt.Font.ITALIC) != 0,
                "the (default) sentinel renders italic");
    }

    @Test
    @DisplayName("the hovered row gets a band distinct from the click selection")
    void hoveredRowGetsItsOwnBandDistinctFromSelection() throws IOException {
        // Neither plain Swing nor FlatLaf ships a built-in row hover for a
        // JTable, so the table installs one: the row under the pointer is
        // painted with a band color distinct from BOTH the plain row
        // background and the click selection.
        newPushPanel();
        writeNodeProfile("push-node");
        LoggingAssignmentStore.fireProfileChanged();
        onEdt(() -> { });
        assertEquals(1, pushRowCount());

        JTable table = findTable(pushPanel);
        java.awt.Color hover = application.utils.gui.GuiColors.getHoverRow();
        java.awt.Color selection = javax.swing.UIManager.getColor("Table.selectionBackground");
        assertNotNull(selection, "the LAF provides a selection background");
        org.junit.jupiter.api.Assertions.assertNotEquals(hover, selection,
                "the hover band must differ from the click selection");

        // Pointer over the row: its cells carry the hover band...
        int rowY = table.getCellRect(0, 0, false).y + 2;
        table.dispatchEvent(new java.awt.event.MouseEvent(table,
                java.awt.event.MouseEvent.MOUSE_MOVED,
                System.currentTimeMillis(), 0, 2, rowY, 0, false));
        assertEquals(hover, renderOnEdt(table, 0, 0).getBackground(),
                "the hovered row is painted with the hover band");

        // ...while a SELECTED row keeps the selection band, never the hover
        // band: the selection stays authoritative on committed rows.
        onEdt(() -> table.setRowSelectionInterval(0, 0));
        org.junit.jupiter.api.Assertions.assertNotEquals(hover,
                renderOnEdt(table, 0, 0).getBackground(),
                "the selected row keeps the selection band");
    }

    @Test
    @DisplayName("the cell look mirrors the database/SQLite reference (no state colors; the band is the renderer's own background)")
    void cellLookMirrorsTheReference() throws IOException {
        // The database/SQLite assignments table is the reference look, and it
        // is authoritative: the logging assignments tab must paint the plain
        // table foreground (NO applied/unsaved state coloring), and the band
        // (hover or click selection) must come from the renderer's own
        // background — non-opaque unless selected — so both paint paths (the
        // standard LAF one here, the custom one on the reference) render the
        // same pixels.
        newPushPanel();
        writeNodeProfile("push-node");
        LoggingAssignmentStore.fireProfileChanged();
        onEdt(() -> { });
        assertEquals(1, pushRowCount());

        JTable table = findTable(pushPanel);
        // Not selected: the plain table foreground/background, non-opaque
        // (the reference ProfileCellRenderer pattern) — no state coloring.
        javax.swing.JComponent plain = (javax.swing.JComponent) renderOnEdt(table, 0, 0);
        assertEquals(table.getForeground(), plain.getForeground(),
                "the node-profile cell uses the plain table foreground (no applied/unsaved color)");
        assertEquals(table.getBackground(), plain.getBackground(),
                "the node-profile cell uses the plain table background");
        assertFalse(plain.isOpaque(), "a non-selected cell is non-opaque (the reference pattern)");

        // An unsaved row keeps the star SIGN but still NO state color on the text.
        String current = pushCell(0, 1);
        onEdt(() -> pushPanel.model().setValueAt(
                "(default)".equals(current) ? "unsaved-probe" : "(default)", 0, 1));
        javax.swing.JComponent unsaved = (javax.swing.JComponent) renderOnEdt(table, 0, 0);
        assertTrue(((javax.swing.JLabel) unsaved).getText().endsWith(" *"),
                "the unsaved row keeps the star sign");
        assertEquals(table.getForeground(), unsaved.getForeground(),
                "the unsaved row keeps the plain table foreground (the star is a sign, not a color)");

        // Selected: the table's selection pair, opaque — the band is painted
        // by the renderer's own background (identical in both paint paths).
        onEdt(() -> table.setRowSelectionInterval(0, 0));
        javax.swing.JComponent selected = (javax.swing.JComponent) renderOnEdt(table, 0, 0);
        assertEquals(table.getSelectionForeground(), selected.getForeground(),
                "the selected cell uses the table selection foreground");
        assertEquals(table.getSelectionBackground(), selected.getBackground(),
                "the selected cell uses the table selection background");
        assertTrue(selected.isOpaque(), "the selected cell paints its own selection band");
    }

    @Test
    @DisplayName("a changed assignment is starred on the node-profile cell; Refresh clears it")
    void changedAssignmentIsStarred() {
        AssignmentPanel panel = newPanel();
        JTable table = findTable(panel);
        javax.swing.table.TableModel model = table.getModel();
        org.junit.jupiter.api.Assumptions.assumeTrue(model.getRowCount() > 0,
                "no node profiles on disk â€” nothing to assign");

        // The model value of the row identity stays CLEAN (the star is
        // display-only, applied by the column renderer).
        String cleanProfile = String.valueOf(model.getValueAt(0, 0));
        assertFalse(cleanProfile.endsWith(" *"), "the model value is not starred");

        // Change the assignment in the model: the rendered cell is starred.
        String current = String.valueOf(model.getValueAt(0, 1));
        String changed = "(default)".equals(current) ? "starred-probe" : "(default)";
        onEdt(() -> model.setValueAt(changed, 0, 1));
        javax.swing.JLabel rendered = (javax.swing.JLabel)
                renderOnEdt(table, 0, 0);
        assertTrue(rendered.getText().endsWith(" *"),
                "the node-profile cell carries the trailing star; got \"" + rendered.getText() + "\"");
        assertEquals(cleanProfile, rendered.getText().replace(" *", ""),
                "the star is a suffix of the clean profile name");

        // Refresh re-reads the store (the change was never persisted): the row
        // reverts to the on-disk value and the star clears.
        onEdt(() -> findButton(panel, "Refresh").doClick());
        javax.swing.JLabel refreshed = (javax.swing.JLabel)
                renderOnEdt(table, 0, 0);
        assertFalse(refreshed.getText().endsWith(" *"),
                "Refresh re-baselines the row â€” no star; got \"" + refreshed.getText() + "\"");
    }

    @Test
    @DisplayName("a newly created node profile appears in the table via the push notification")
    void newNodeProfileAppearsViaPush() throws IOException {
        newPushPanel();
        assertEquals(0, pushRowCount(), "the table starts empty for a fresh conf root");

        // A new node profile appears on disk and the store fires the push.
        writeNodeProfile("push-node");
        LoggingAssignmentStore.fireProfileChanged();
        onEdt(() -> { }); // pump the EDT: the queued refresh runs

        assertEquals(1, pushRowCount(), "the new node profile row must appear without a manual refresh");
        assertEquals("push-node", pushCell(0, 0), "the row holds the node profile name");
        assertEquals("(default)", pushCell(0, 1), "an unassigned profile shows the (default) sentinel");
    }

    @Test
    @DisplayName("an assignment change updates the matching row via the push notification")
    void assignmentChangeUpdatesRowViaPush() throws IOException {
        newPushPanel();
        writeNodeProfile("push-node");
        LoggingAssignmentStore.fireProfileChanged();
        onEdt(() -> { });
        assertEquals("(default)", pushCell(0, 1));

        new LoggingAssignmentStore(tempConf.toString())
                .setAssignmentForModule("push-node", "node", "verbose"); // fires the push
        onEdt(() -> { });

        assertEquals("verbose", pushCell(0, 1), "the assigned logging profile must appear in the row");
    }

    @Test
    @DisplayName("the push refresh never clobbers an unsaved row edit (manual Refresh re-scans)")
    void pushRefreshSkipsUnsavedRows() throws IOException {
        newPushPanel();
        writeNodeProfile("push-node");
        LoggingAssignmentStore.fireProfileChanged();
        onEdt(() -> { });
        assertEquals(1, pushRowCount());

        // A pending (unsaved) cell edit; remember the baseline value.
        final Object[] baseline = new Object[1];
        onEdt(() -> {
            baseline[0] = pushPanel.model().getValueAt(0, 1);
            pushPanel.model().setValueAt("pending-profile", 0, 1);
        });

        writeNodeProfile("push-node-2");
        LoggingAssignmentStore.fireProfileChanged();
        onEdt(() -> { });

        assertEquals(1, pushRowCount(),
                "the automatic refresh must skip the table while it has unsaved changes");
        assertEquals("pending-profile", pushCell(0, 1), "the pending cell edit must not be clobbered");

        // The manual Refresh stays the explicit unconditional re-scan.
        onEdt(() -> findButton(pushPanel, "Refresh").doClick());
        assertEquals(2, pushRowCount(), "the manual refresh re-scans and picks up the new profile");
        assertEquals(String.valueOf(baseline[0]), pushCell(0, 1),
                "the manual refresh re-baselines the cell from the store");
    }

    @Test
    @DisplayName("refreshIfSafe re-scans when no row is unsaved (the sub-tab activation path)")
    void refreshIfSafeRescansWhenClean() throws IOException {
        newPushPanel();
        assertEquals(0, pushRowCount());

        writeNodeProfile("push-node"); // no push — the activation re-scan must catch it
        onEdt(pushPanel::refreshIfSafe);

        assertEquals(1, pushRowCount(), "refreshIfSafe must re-scan a clean table");
    }

    @Test
    @DisplayName("dispose unsubscribes the panel from the push notification")
    void disposeStopsPushRefresh() throws IOException {
        AssignmentPanel disposed = newPushPanel();
        onEdt(disposed::dispose);
        pushPanel = null; // disposePushPanel() must not dispose twice

        writeNodeProfile("push-node");
        LoggingAssignmentStore.fireProfileChanged();
        onEdt(() -> { }); // pump the EDT: a queued refresh would run here

        final int[] rows = new int[1];
        onEdt(() -> rows[0] = disposed.model().getRowCount());
        assertEquals(0, rows[0], "a disposed (unsubscribed) panel must not refresh on the push");
    }

    /** Renders the given cell with the column's own renderer (on the EDT) and returns the component. */
    private static java.awt.Component renderOnEdt(JTable table, int row, int col) {
        final java.awt.Component[] holder = new java.awt.Component[1];
        onEdt(() -> holder[0] = table.prepareRenderer(
                (javax.swing.table.TableCellRenderer) table.getColumnModel().getColumn(col).getCellRenderer(),
                row, col));
        return holder[0];
    }

    /** No-op {@link ModuleContext} â€” the panel's read path never calls back into it. */
    static final class NoOpContext implements ModuleContext {
        @Override
        public Path getConfigDirectory() {
            return Paths.get("target", "test-conf");
        }

        @Override
        public void requestRestart() {
            // no-op
        }

        @Override
        public void shutdown() {
            // no-op
        }
    }

    static final class TestProfile extends ModuleLoggingProfile {
        @Override
        public String getModuleId() {
            return "node";
        }

        @Override
        public String getDisplayName() {
            return "Test Node";
        }

        @Override
        public String getDescription() {
            return "Test node module";
        }

        @Override
        public Map<String, String> getDefaults() {
            return Map.of("node.level", "INFO");
        }
    }

    static final class TestProvider extends ModuleLoggingProvider {
        private final ModuleLoggingProfile profile = new TestProfile();

        TestProvider(String moduleId) {
            // the panel derives the module id from the provider's profile
        }

        @Override
        public ModuleLoggingProfile getProfile() {
            return profile;
        }
    }
}
