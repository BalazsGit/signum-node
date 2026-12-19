package application.utils.gui;

import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.JLayer;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.JViewport;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RowTablePanelTest {
    @Test
    void ancestorViewportTrackingFollowsReparenting() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RowTablePanel table = new RowTablePanel(null, 1, 0);
            table.trackAncestorViewport();
            JLayer<RowTablePanel> layer = table.createLayer();
            JPanel wrapper = new JPanel();
            wrapper.add(layer);
            JViewport first = new JViewport();
            JViewport second = new JViewport();
            int firstListeners = first.getChangeListeners().length;
            int secondListeners = second.getChangeListeners().length;
            first.setView(wrapper);
            assertEquals(firstListeners + 1, first.getChangeListeners().length);
            second.setView(wrapper);
            assertEquals(firstListeners, first.getChangeListeners().length);
            assertEquals(secondListeners + 1, second.getChangeListeners().length);
            second.remove(wrapper);
            assertEquals(secondListeners, second.getChangeListeners().length);
        });
    }

    @Test
    void markedRowsIncludeExtraComponentsAndSkipHiddenRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RowTablePanel table = new RowTablePanel(null, 0);
            table.setOpaque(true);
            table.setBackground(Color.WHITE);
            table.setSize(120, 80);
            JLabel first = component(15, 10, 20, 10);
            JLabel field = component(50, 8, 40, 14);
            JLabel validation = component(50, 24, 40, 5);
            JLabel second = component(15, 45, 20, 10);
            JLabel otherField = component(50, 43, 40, 14);
            RowTablePanel.markRowStart(first);
            RowTablePanel.markRowStart(second);
            table.add(first);
            table.add(field);
            table.add(validation);
            table.add(second);
            table.add(otherField);
            JLayer<RowTablePanel> layer = table.createLayer();
            layer.addNotify();
            try {
                int grid = gridColor();
                assertEquals(Color.WHITE.getRGB(), paint(table).getRGB(1, 5));
                assertEquals(grid, paint(table).getRGB(1, 36));
                field.dispatchEvent(new MouseEvent(field, MouseEvent.MOUSE_ENTERED,
                        1, 0, 1, 1, 0, 0, 0, false, MouseEvent.NOBUTTON));
                assertEquals(GuiColors.getHoverRow().getRGB(), paint(table).getRGB(1, 26));
                assertEquals(Color.WHITE.getRGB(), paint(table).getRGB(1, 48));

                first.setVisible(false);
                field.setVisible(false);
                validation.setVisible(false);
                otherField.dispatchEvent(new MouseEvent(otherField, MouseEvent.MOUSE_ENTERED,
                        2, 0, 1, 1, 0, 0, 0, false, MouseEvent.NOBUTTON));
                BufferedImage filtered = paint(table);
                assertEquals(Color.WHITE.getRGB(), filtered.getRGB(1, 40));
                assertEquals(GuiColors.getHoverRow().getRGB(), filtered.getRGB(1, 48));
            } finally {
                layer.removeNotify();
            }
        });
    }

    @Test
    void fixedRowsSkipFilteredComponents() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            RowTablePanel table = new RowTablePanel(null, 1, 0);
            table.setOpaque(true);
            table.setBackground(Color.WHITE);
            table.setSize(100, 70);
            JPanel first = new JPanel();
            first.setBounds(10, 10, 60, 15);
            JPanel second = new JPanel();
            second.setBounds(10, 40, 60, 15);
            table.add(first);
            table.add(second);
            assertEquals(gridColor(), paint(table).getRGB(1, 32));
            first.setVisible(false);
            BufferedImage filtered = paint(table);
            assertEquals(Color.WHITE.getRGB(), filtered.getRGB(1, 32));
            assertEquals(Color.WHITE.getRGB(), filtered.getRGB(1, 37));
            assertEquals(gridColor(), filtered.getRGB(1, 57));
        });
    }

    @Test
    void firstRowHoverBandMatchesTheOtherRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // The delimiter-mode table with the same row geometry the
            // property panels use: the 4 px top headroom, content rows and a
            // 3 px separator with a 2 px gap above and below.
            RowTablePanel table = new RowTablePanel(null, 0, RowTablePanel.RowSeparator.class);
            table.setOpaque(true);
            table.setBackground(Color.WHITE);
            table.setSize(200, 120);
            JLabel label1 = component(5, 8, 30, 10);
            JLabel field1 = component(50, 6, 40, 14);
            RowTablePanel.RowSeparator separator1 = new RowTablePanel.RowSeparator();
            separator1.setBounds(0, 22, 200, 3);
            JLabel label2 = component(5, 27, 30, 10);
            JLabel field2 = component(50, 27, 40, 14);
            RowTablePanel.RowSeparator separator2 = new RowTablePanel.RowSeparator();
            separator2.setBounds(0, 43, 200, 3);
            table.add(label1);
            table.add(field1);
            table.add(separator1);
            table.add(label2);
            table.add(field2);
            table.add(separator2);
            JLayer<RowTablePanel> layer = table.createLayer();
            layer.addNotify();
            try {
                int[] first = bandRows(table, field1, 6);
                int[] second = bandRows(table, field2, 27);
                assertEquals(second[0] - 27, first[0] - 6,
                        "the first row's hover band must have the same top margin as the second row's: "
                                + (first[0] - 6) + " vs " + (second[0] - 27));
                assertEquals(second[1] - second[0], first[1] - first[0],
                        "the first row's hover band must have the same height as the second row's");
            } finally {
                layer.removeNotify();
            }
        });
    }

    /** Hovers the given row and returns the painted band's [top, bottom] rows. */
    private static int[] bandRows(RowTablePanel table, Component target, int contentTop) {
        target.dispatchEvent(new MouseEvent(target, MouseEvent.MOUSE_ENTERED,
                1, 0, 1, 1, 0, 0, 0, false, MouseEvent.NOBUTTON));
        BufferedImage image = paint(table);
        int hover = GuiColors.getHoverRow().getRGB();
        int top = -1;
        int bottom = -1;
        for (int y = 0; y < table.getHeight(); y++) {
            if (image.getRGB(60, y) == hover) {
                if (top < 0) {
                    top = y;
                }
                bottom = y;
            }
        }
        if (top < 0 || bottom <= top) {
            throw new AssertionError("no hover band painted for the row at " + contentTop);
        }
        return new int[]{top, bottom};
    }

    private static JLabel component(int x, int y, int width, int height) {
        JLabel label = new JLabel();
        label.setBounds(x, y, width, height);
        return label;
    }

    private static int gridColor() {
        Color grid = UIManager.getColor("Table.gridColor");
        return (grid == null ? GuiColors.getSeparator() : grid).getRGB();
    }

    private static BufferedImage paint(RowTablePanel table) {
        BufferedImage image = new BufferedImage(table.getWidth(), table.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            table.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }
}
