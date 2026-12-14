package application.module.node.gui.wizard;

import java.awt.Component;
import java.awt.Point;
import java.awt.event.MouseWheelEvent;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

/** Scrolls an enclosing wizard when this pane reaches its vertical boundary. */
public final class WizardScrollPane extends JScrollPane {
    public WizardScrollPane(Component view, int verticalPolicy, int horizontalPolicy) {
        super(view, verticalPolicy, horizontalPolicy);
    }

    @Override
    protected void processMouseWheelEvent(MouseWheelEvent event) {
        JScrollBar bar = getVerticalScrollBar();
        double rotation = event.getPreciseWheelRotation();
        boolean atBoundary = atBoundary(bar, rotation);
        if (event.getWheelRotation() == 0 && rotation != 0 && !event.isShiftDown()) {
            JScrollPane destination = this;
            while (destination != null && atBoundary(destination.getVerticalScrollBar(), rotation)) {
                destination = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, destination.getParent());
            }
            if (destination != null && destination.isWheelScrollingEnabled()) {
                JScrollBar target = destination.getVerticalScrollBar();
                int direction = rotation < 0 ? -1 : 1;
                int increment = event.getScrollType() == MouseWheelEvent.WHEEL_BLOCK_SCROLL
                        ? target.getBlockIncrement(direction) : target.getUnitIncrement(direction) * event.getScrollAmount();
                int amount = Math.max(1, (int) Math.round(Math.abs(rotation) * increment));
                target.setValue(target.getValue() + direction * amount);
                event.consume();
                return;
            }
        }
        if (rotation != 0 && atBoundary && !event.isShiftDown()) {
            JScrollPane outer = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, getParent());
            if (outer != null) {
                Point point = SwingUtilities.convertPoint(this, event.getPoint(), outer);
                MouseWheelEvent forwarded = new MouseWheelEvent(outer, event.getID(), event.getWhen(),
                        event.getModifiersEx(), point.x, point.y, event.getXOnScreen(), event.getYOnScreen(),
                        event.getClickCount(), event.isPopupTrigger(), event.getScrollType(), event.getScrollAmount(),
                        event.getWheelRotation(), rotation);
                outer.dispatchEvent(forwarded);
                event.consume();
                return;
            }
        }
        super.processMouseWheelEvent(event);
    }

    private static boolean atBoundary(JScrollBar bar, double rotation) {
        return !bar.isVisible() || (rotation < 0 && bar.getValue() <= bar.getMinimum())
                || (rotation > 0 && bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum());
    }
}
