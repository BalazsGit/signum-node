package application.utils.gui;

import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import java.awt.Color;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;

/**
 * Utility class for handling JTable UI operations.
 * <p>
 * This class provides static helper methods to adjust the visual representation
 * of JTables,
 * specifically for resizing columns to fit their content.
 * </p>
 */
public class TableUtils {

    /**
     * Applies the shared presentation for read-only assignment tables: a
     * consistent row height and grid, no persistent cell selection, and a
     * subtle hover band for identifying the row under the pointer.
     * <p>
     * This is the ONE template every read-only assignments surface builds on
     * (the database/SQLite assignments table is the reference look): a surface
     * that needs a profile-assignment-tab-specific override calls this method
     * FIRST and then layers its own adjustments on top, so the baseline look
     * stays uniform across all assignments tabs.
     * </p>
     * <p>
     * NOTE: row selection STAYS allowed (the read-only tables still report the
     * selected row for CRUD actions and selection bands); only cell selection
     * remains off, which is the JTable default — {@code
     * setCellSelectionEnabled(false)} must NOT be called here because it also
     * clears row-selection-allowed and would kill row selection entirely.
     * </p>
     * <p>
     * Renderer contract (the database/SQLite assignments table is the
     * reference look, and it is AUTHORITATIVE): column renderers paint the
     * plain {@code Table.foreground} text — no state coloring — and are
     * non-opaque UNLESS selected (the table's selection pair otherwise). The
     * hovered-row band is added by this template's hover wrap, and the
     * selected-row band by the renderer's own background. The renderer's
     * opacity is what makes the bands render in BOTH the standard LAF paint
     * path (the logging assignments tab) and the custom one (the reference
     * tab) — JDK 25's {@code BasicTableUI.paintCell} paints no cell
     * background of its own, it only hands the prepared renderer component to
     * {@code CellRendererPane} — so a non-opaque selected cell shows no band.
     * This keeps every assignments tab pixel-identical in all four states
     * (plain, hover, selected, hover+selected).
     * </p>
     *
     * @param table the assignment table; null is a no-op
     */
    public static void configureReadOnlyAssignmentTable(JTable table) {
        if (table == null) {
            return;
        }
        table.setRowHeight(ASSIGNMENT_ROW_HEIGHT);
        table.setShowHorizontalLines(true);
        table.setShowVerticalLines(true);
        table.clearSelection();
        installRowHoverHighlight(table, GuiColors.getHoverRow());
    }

    /** The shared row height (px) of every read-only assignments table. */
    public static final int ASSIGNMENT_ROW_HEIGHT = 28;

    /**
     * Resizes all columns in the given table to fit their content.
     * <p>
     * This method iterates through every column in the table and adjusts its width
     * so that it is wide enough to display the header and the widest cell content
     * in that column. A default margin of 2 pixels is applied.
     * </p>
     *
     * @param table The JTable whose columns should be resized.
     */
    public static void packTableColumns(JTable table) {
        for (int i = 0; i < table.getColumnCount(); i++) {
            packColumn(table, i, 2);
        }
    }

    /**
     * Resizes a specific column in the table to fit its content.
     * <p>
     * This method calculates the preferred width of the column header and all cells
     * within the specified column. It sets the preferred width of the column to the
     * maximum calculated width plus the specified margin.
     * </p>
     *
     * @param table     The JTable containing the column.
     * @param vColIndex The index of the column to resize (view index).
     * @param margin    The margin in pixels to add to the calculated width.
     */
    public static void packColumn(JTable table, int vColIndex, int margin) {
        TableColumnModel colModel = table.getColumnModel();
        TableColumn col = colModel.getColumn(vColIndex);
        int width = 0;

        // Get width of column header
        TableCellRenderer renderer = col.getHeaderRenderer();
        if (renderer == null) {
            renderer = table.getTableHeader().getDefaultRenderer();
        }
        Component comp = renderer.getTableCellRendererComponent(
                table, col.getHeaderValue(), false, false, 0, 0);
        width = comp.getPreferredSize().width;
        int headerWidth = width;

        // Get width of column content
        for (int r = 0; r < table.getRowCount(); r++) {
            renderer = table.getCellRenderer(r, vColIndex);
            comp = renderer.getTableCellRendererComponent(
                    table, table.getValueAt(r, vColIndex), false, false, r, vColIndex);
            width = Math.max(width, comp.getPreferredSize().width);
        }

        width += 2 * margin;
        col.setMinWidth(headerWidth + 2 * margin);
        col.setPreferredWidth(width);
    }

    /**
     * Installs a row HOVER highlight on the table: the row under the mouse
     * pointer is painted with {@code hoverColor} - a band deliberately
     * distinct from the click-selection band - so the reader can see which
     * row the pointer is over before committing a click.
     * <p>
     * Neither plain Swing nor FlatLaf ships a built-in row hover for a
     * {@link JTable} (FlatLaf's rollover covers buttons, menus, tabs,
     * toolbars and table headers only), so this wraps every column renderer
     * with a delegating renderer that paints the hovered row, and tracks the
     * pointer row with mouse listeners. Selected rows keep the LAF selection
     * band untouched.
     * </p>
     *
     * @param table      the JTable whose rows highlight on hover; a null table
     *                   is a no-op
     * @param hoverColor the band color for the hovered row
     */
    public static void installRowHoverHighlight(JTable table, Color hoverColor) {
        if (table == null) {
            return;
        }
        final int[] hoverRow = {-1};
        for (int column = 0; column < table.getColumnCount(); column++) {
            table.getColumnModel().getColumn(column).setCellRenderer(
                    new RowHoverCellRenderer(
                            table.getCellRenderer(0, column), hoverRow, hoverColor));
        }
        table.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent event) {
                int row = table.rowAtPoint(event.getPoint());
                if (row != hoverRow[0]) {
                    hoverRow[0] = row;
                    table.repaint();
                }
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseExited(MouseEvent event) {
                if (hoverRow[0] != -1) {
                    hoverRow[0] = -1;
                    table.repaint();
                }
            }
        });
    }

    /**
     * Delegates to the column's base renderer and paints the hovered row with
     * the hover band color; selected rows are passed through untouched so the
     * LAF selection band stays authoritative.
     */
    private static final class RowHoverCellRenderer implements TableCellRenderer {

        private final TableCellRenderer base;
        private final int[] hoverRow;
        private final Color hoverColor;

        private RowHoverCellRenderer(TableCellRenderer base, int[] hoverRow, Color hoverColor) {
            this.base = base;
            this.hoverRow = hoverRow;
            this.hoverColor = hoverColor;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value,
                                                       boolean isSelected, boolean hasFocus,
                                                       int row, int column) {
            Component component = base.getTableCellRendererComponent(
                    table, value, isSelected, hasFocus, row, column);
            if (!isSelected && component instanceof JComponent jc) {
                boolean hover = row == hoverRow[0] && hoverColor != null;
                jc.setOpaque(hover);
                if (hover) {
                    jc.setBackground(hoverColor);
                }
            }
            return component;
        }
    }
}