package application.utils.gui;

import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.JLayer;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.JViewport;
import java.awt.Color;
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
