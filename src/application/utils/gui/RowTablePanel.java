package application.utils.gui;

import java.awt.AWTEvent;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.LayoutManager;
import java.awt.Point;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JLayer;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.ChangeListener;
import javax.swing.plaf.LayerUI;

/**
 * A panel whose consecutive components form fixed-size, marked-start or
 * delimiter-terminated rows with table-like separators and hover.
 * The returned layer observes the row's interactive children without replacing them.
 */
public class RowTablePanel extends JPanel {
    private static final String SECTION_HEADER = RowTablePanel.class.getName() + ".sectionHeader";
    private static final String ROW_START = RowTablePanel.class.getName() + ".rowStart";
    /** The vertical extension (px) the first row's hover band gets above its bounds, so the
     *  topmost row's highlight rises above the row (its bottom stays flush with the row's lower
     *  edge and does not hang over the next row) rather than a tight stripe like the other rows. */
    private static final int HOVER_BAND_EDGE_PX = 4;
    private final int componentsPerRow;
    private final int horizontalInset;
    private final Class<? extends Component> rowDelimiter;
    private Point hoverPoint;
    private boolean tablePresentationEnabled = true;
    private JViewport trackedViewport;
    private ChangeListener viewportListener;

    public RowTablePanel(LayoutManager layout, int horizontalInset) {
        super(layout);
        if (horizontalInset < 0) {
            throw new IllegalArgumentException("Invalid row table dimensions");
        }
        this.componentsPerRow = 0;
        this.horizontalInset = horizontalInset;
        this.rowDelimiter = null;
    }

    public RowTablePanel(LayoutManager layout, int componentsPerRow, int horizontalInset) {
        super(layout);
        if (componentsPerRow < 1 || horizontalInset < 0) {
            throw new IllegalArgumentException("Invalid row table dimensions");
        }
        this.componentsPerRow = componentsPerRow;
        this.horizontalInset = horizontalInset;
        this.rowDelimiter = null;
    }

    public RowTablePanel(LayoutManager layout, int horizontalInset, Class<? extends Component> rowDelimiter) {
        super(layout);
        if (horizontalInset < 0 || rowDelimiter == null) {
            throw new IllegalArgumentException("Invalid row table dimensions");
        }
        this.componentsPerRow = 0;
        this.horizontalInset = horizontalInset;
        this.rowDelimiter = rowDelimiter;
    }

    public JLayer<RowTablePanel> createLayer() {
        return new JLayer<>(this, new HoverLayerUI());
    }

    /** Marks a component as a section heading, outside the adjacent table rows. */
    public static void markSectionHeader(JComponent component) {
        component.putClientProperty(SECTION_HEADER, Boolean.TRUE);
    }

    /** Marks the first component of a row in a grid with variable component counts. */
    public static void markRowStart(JComponent component) {
        component.putClientProperty(ROW_START, Boolean.TRUE);
    }

    /** Enables or disables the table decoration without changing the row layout. */
    public void setTablePresentationEnabled(boolean enabled) {
        tablePresentationEnabled = enabled;
        repaint();
    }

    /** Preserves the separator's layout space while the table paints its grid line. */
    public static final class RowSeparator extends JSeparator {
        @Override
        protected void paintComponent(Graphics g) {
        }
    }

    /** Keeps the hovered row under a stationary pointer when the viewport scrolls. */
    public void trackViewport(JViewport viewport) {
        if (trackedViewport == viewport) {
            return;
        }
        if (trackedViewport != null) {
            trackedViewport.removeChangeListener(viewportListener);
        }
        trackedViewport = viewport;
        if (viewport == null) {
            viewportListener = null;
            return;
        }
        Point[] previousPosition = {viewport.getViewPosition()};
        viewportListener = e -> {
            Point position = viewport.getViewPosition();
            if (hoverPoint != null) {
                hoverPoint.translate(position.x - previousPosition[0].x, position.y - previousPosition[0].y);
                repaint();
            }
            previousPosition[0] = position;
        };
        viewport.addChangeListener(viewportListener);
    }

    /** Follows the enclosing viewport when this panel is reparented. */
    public void trackAncestorViewport() {
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) != 0) {
                trackViewport((JViewport) SwingUtilities.getAncestorOfClass(JViewport.class, this));
            }
        });
        trackViewport((JViewport) SwingUtilities.getAncestorOfClass(JViewport.class, this));
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (!tablePresentationEnabled) {
            return;
        }
        List<RowBounds> rows = rowBounds();
        if (rows.isEmpty() || getWidth() <= 0) {
            return;
        }
        int hoveredRow = rowAt(hoverPoint, rows);
        if (hoveredRow >= 0) {
            paintHoverBand(g, rows.get(hoveredRow), hoveredRow == 0);
        }
        // The separator (grid line) spans the full panel width, matching the hover band,
        // so the row's lower edge is a full-width rule rather than an inset stripe.
        Color color = UIManager.getColor("Table.gridColor");
        g.setColor(color != null ? color : GuiColors.getSeparator());
        for (RowBounds row : rows) {
            g.drawLine(0, row.bottom(), getWidth() - 1, row.bottom());
        }
    }

    /**
     * Paints the hovered row's highlight as a full-width band that reaches both panel edges
     * (ignoring {@code horizontalInset}, so it is wider than a content-only stripe). For the
     * first row the band additionally extends {@link #HOVER_BAND_EDGE_PX} above its bounds, so
     * the topmost row's highlight rises above the row — while its bottom stays flush with the
     * row's lower edge and does not hang over the next row, unlike the other rows which only
     * cover their bounds.
     *
     * @param g        the graphics context to paint into
     * @param bounds   the hovered row's bounds (its top and bottom edges)
     * @param firstRow whether this is the first row (enables the extra top extension)
     */
    private void paintHoverBand(Graphics g, RowBounds bounds, boolean firstRow) {
        int top = firstRow ? Math.max(0, bounds.top() - HOVER_BAND_EDGE_PX) : bounds.top();
        int bottom = bounds.bottom();
        if (bottom <= top) {
            return;
        }
        g.setColor(GuiColors.getHoverRow());
        g.fillRect(0, top, getWidth(), bottom - top);
    }

    private int rowTop(int row) {
        int top = Integer.MAX_VALUE;
        for (int i = 0; i < componentsPerRow; i++) {
            Component component = getComponent(row * componentsPerRow + i);
            if (component.isVisible()) {
                top = Math.min(top, component.getY());
            }
        }
        return top;
    }

    private int rowBottom(int row) {
        int bottom = 0;
        for (int i = 0; i < componentsPerRow; i++) {
            Component component = getComponent(row * componentsPerRow + i);
            if (component.isVisible()) {
                bottom = Math.max(bottom, component.getY() + component.getHeight());
            }
        }
        return bottom;
    }

    private record RowBounds(int top, int bottom) { }

    private List<RowBounds> rowBounds() {
        List<RowBounds> rows = new ArrayList<>();
        if (rowDelimiter == null && componentsPerRow > 0) {
            List<RowBounds> content = new ArrayList<>();
            int count = getComponentCount() / componentsPerRow;
            for (int i = 0; i < count; i++) {
                int top = rowTop(i);
                if (top != Integer.MAX_VALUE) {
                    content.add(new RowBounds(top, rowBottom(i)));
                }
            }
            addSpacedRows(rows, content);
        } else if (rowDelimiter == null) {
            List<RowBounds> content = new ArrayList<>();
            int top = Integer.MAX_VALUE;
            int bottom = 0;
            boolean active = false;
            for (Component component : getComponents()) {
                if (component instanceof JComponent child
                        && Boolean.TRUE.equals(child.getClientProperty(ROW_START))) {
                    if (active && top != Integer.MAX_VALUE) {
                        content.add(new RowBounds(top, bottom));
                    }
                    active = component.isVisible();
                    top = Integer.MAX_VALUE;
                    bottom = 0;
                }
                if (active && component.isVisible()) {
                    top = Math.min(top, component.getY());
                    bottom = Math.max(bottom, component.getY() + component.getHeight());
                }
            }
            if (active && top != Integer.MAX_VALUE) {
                content.add(new RowBounds(top, bottom));
            }
            addSpacedRows(rows, content);
        } else {
            int top = -1;
            int contentTop = Integer.MAX_VALUE;
            for (Component component : getComponents()) {
                if (component instanceof JComponent child
                        && Boolean.TRUE.equals(child.getClientProperty(SECTION_HEADER))) {
                    top = -1;
                    contentTop = Integer.MAX_VALUE;
                } else if (rowDelimiter.isInstance(component)) {
                    if (contentTop != Integer.MAX_VALUE && component.isVisible()) {
                        if (top < 0) {
                            // The first row's band gets the SAME top margin as the
                            // rows below it: the inter-row band ends at the
                            // separator's midpoint, one row-gap (2 px) plus the
                            // separator's upper half ABOVE the next row's content.
                            int margin = component.getHeight() - component.getHeight() / 2 + 2;
                            top = Math.max(0, contentTop - margin);
                        }
                        int bottom = component.getY() + component.getHeight() / 2;
                        rows.add(new RowBounds(top, bottom));
                        top = bottom;
                    }
                    contentTop = Integer.MAX_VALUE;
                } else if (component.isVisible()) {
                    contentTop = Math.min(contentTop, component.getY());
                }
            }
        }
        return rows;
    }

    private void addSpacedRows(List<RowBounds> rows, List<RowBounds> content) {
        for (int i = 0; i < content.size(); i++) {
            int top = i == 0 ? Math.max(0, content.get(i).top() - 3)
                    : (content.get(i - 1).bottom() + content.get(i).top()) / 2;
            int bottom = i == content.size() - 1 ? Math.min(getHeight() - 1, content.get(i).bottom() + 2)
                    : (content.get(i).bottom() + content.get(i + 1).top()) / 2;
            rows.add(new RowBounds(top, bottom));
        }
    }

    private int rowAt(Point point, List<RowBounds> rows) {
        if (point != null && point.x >= horizontalInset && point.x < getWidth() - horizontalInset
                && contains(point)) {
            for (int i = 0; i < rows.size(); i++) {
                RowBounds bounds = rows.get(i);
                if (point.y >= bounds.top() && point.y < bounds.bottom()) {
                    return i;
                }
            }
        }
        return -1;
    }

    private final class HoverLayerUI extends LayerUI<RowTablePanel> {
        @Override
        public void installUI(JComponent component) {
            super.installUI(component);
            ((JLayer<?>) component).setLayerEventMask(AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
        }

        @Override
        public void uninstallUI(JComponent component) {
            ((JLayer<?>) component).setLayerEventMask(0);
            super.uninstallUI(component);
        }

        @Override
        protected void processMouseEvent(MouseEvent event, JLayer<? extends RowTablePanel> layer) {
            if (event.getID() == MouseEvent.MOUSE_EXITED) {
                hoverPoint = null;
                repaint();
            } else if (event.getID() == MouseEvent.MOUSE_ENTERED) {
                updateHover(event);
            }
        }

        @Override
        protected void processMouseMotionEvent(MouseEvent event, JLayer<? extends RowTablePanel> layer) {
            updateHover(event);
        }

        private void updateHover(MouseEvent event) {
            List<RowBounds> rows = rowBounds();
            int previous = rowAt(hoverPoint, rows);
            hoverPoint = SwingUtilities.convertPoint(event.getComponent(), event.getPoint(), RowTablePanel.this);
            if (previous != rowAt(hoverPoint, rows)) {
                repaint();
            }
        }
    }
}
