package application.utils.gui;

import java.awt.Point;
import java.awt.event.MouseWheelEvent;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

/**
 * Central wheel-forwarding support for scroll panes that are nested inside another
 * scroll pane.
 * <p>
 * When a {@link JScrollPane} is placed inside another scroll pane (for example a
 * fixed-height list embedded in a taller, scrollable section), the wheel event is
 * dispatched to the inner pane. If the inner pane cannot scroll in that direction
 * (it is at its vertical boundary), a plain {@link JScrollPane} simply swallows the
 * event, leaving the enclosing pane unscrollable — a "dead zone". This class gives
 * any nested pane the ability to hand the wheel back to the nearest enclosing scroll
 * pane so the outer surface keeps scrolling.
 * </p>
 * <p>
 * Both a fine-grained (trackpad / 2-finger) wheel and a discrete (mouse) wheel are
 * handled. A fine-grained wheel is forwarded to the FIRST enclosing pane that can
 * still scroll (walking up the ancestor chain while each pane is at its boundary);
 * a discrete wheel is forwarded to the nearest enclosing scroll pane.
 * </p>
 *
 * @see JScrollPane
 */
public final class NestedScrollWheelSupport {

    private NestedScrollWheelSupport() {
    }

    /**
     * Forwards a wheel event to an enclosing scroll pane when {@code pane} is at its
     * vertical boundary.
     * <p>
     * The event is consumed when it is handled (either by scrolling an enclosing pane
     * directly for a fine-grained wheel, or by re-dispatching it to the nearest
     * enclosing scroll pane for a discrete wheel). When the event is not handled —
     * no enclosing pane can scroll — it is left for the default scroll behaviour.
     * </p>
     *
     * @param pane  the nested scroll pane the wheel is currently over (must not be null)
     * @param event the wheel event to consider forwarding
     * @return {@code true} if the event was handled and consumed; {@code false} otherwise
     */
    public static boolean forwardIfAtBoundary(JScrollPane pane, MouseWheelEvent event) {
        JScrollBar bar = pane.getVerticalScrollBar();
        double rotation = event.getPreciseWheelRotation();
        boolean atBoundary = atBoundary(bar, rotation);
        if (event.getWheelRotation() == 0 && rotation != 0 && !event.isShiftDown()) {
            // Fine-grained (trackpad) wheel: walk up while each pane is at its
            // boundary, then scroll the first enclosing pane that can still move.
            JScrollPane destination = pane;
            while (destination != null && atBoundary(destination.getVerticalScrollBar(), rotation)) {
                destination = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, destination.getParent());
            }
            if (destination != null && destination.isWheelScrollingEnabled()) {
                JScrollBar target = destination.getVerticalScrollBar();
                int direction = rotation < 0 ? -1 : 1;
                int increment = event.getScrollType() == MouseWheelEvent.WHEEL_BLOCK_SCROLL
                        ? target.getBlockIncrement(direction)
                        : target.getUnitIncrement(direction) * event.getScrollAmount();
                int amount = Math.max(1, (int) Math.round(Math.abs(rotation) * increment));
                target.setValue(target.getValue() + direction * amount);
                event.consume();
                return true;
            }
        }
        if (rotation != 0 && atBoundary && !event.isShiftDown()) {
            // Discrete (mouse) wheel at the boundary: hand it to the nearest enclosing
            // scroll pane, re-targeting the event so its default handling scrolls it.
            JScrollPane outer = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, pane.getParent());
            if (outer != null) {
                Point point = SwingUtilities.convertPoint(pane, event.getPoint(), outer);
                MouseWheelEvent forwarded = new MouseWheelEvent(outer, event.getID(), event.getWhen(),
                        event.getModifiersEx(), point.x, point.y, event.getXOnScreen(), event.getYOnScreen(),
                        event.getClickCount(), event.isPopupTrigger(), event.getScrollType(), event.getScrollAmount(),
                        event.getWheelRotation(), rotation);
                outer.dispatchEvent(forwarded);
                event.consume();
                return true;
            }
        }
        return false;
    }

    /**
     * True when the vertical bar of {@code bar} is at the edge the wheel wants to go —
     * not scrollable at all (hidden bar) or already at its minimum (scrolling up) or
     * maximum (scrolling down).
     */
    private static boolean atBoundary(JScrollBar bar, double rotation) {
        return !bar.isVisible()
                || (rotation < 0 && bar.getValue() <= bar.getMinimum())
                || (rotation > 0 && bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum());
    }
}
