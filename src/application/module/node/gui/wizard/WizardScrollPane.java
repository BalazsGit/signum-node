package application.module.node.gui.wizard;

import application.utils.gui.NestedScrollWheelSupport;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.MouseWheelEvent;
import javax.swing.JViewport;
import javax.swing.JScrollPane;

/**
 * A scroll pane that hands the mouse wheel to an enclosing scroll pane once it
 * reaches its vertical boundary, so nested lists keep the outer surface scrollable.
 * <p>
 * The wheel-forwarding behaviour is shared with every other nested scroll surface via
 * {@link NestedScrollWheelSupport}.
 * </p>
 *
 * @see NestedScrollWheelSupport
 */
public final class WizardScrollPane extends JScrollPane {
    /**
     * Creates a scroll pane that forwards the wheel to an enclosing scroll pane at
     * its vertical boundary.
     *
     * @param view            the scroll pane's view
     * @param verticalPolicy  the vertical scroll-bar policy
     * @param horizontalPolicy the horizontal scroll-bar policy
     */
    public WizardScrollPane(Component view, int verticalPolicy, int horizontalPolicy) {
        this(view, verticalPolicy, horizontalPolicy, false);
    }

    /**
     * Creates a scroll pane that forwards the wheel to an enclosing scroll pane at its
     * vertical boundary.
     * <p>
     * When {@code anchorMinimumToContent} is set the pane's minimum size is anchored to
     * its content's minimum. A plain {@link JScrollPane} reports a near-zero minimum, so
     * an embedding wizard could squeeze the pane below its content and clip the right
     * edge with no horizontal scrollbar to recover it; the anchor makes the parent
     * surface a horizontal scrollbar instead.
     * </p>
     *
     * @param view                   the scroll pane's view
     * @param verticalPolicy         the vertical scroll-bar policy
     * @param horizontalPolicy       the horizontal scroll-bar policy
     * @param anchorMinimumToContent whether to anchor the minimum size to the content's minimum
     */
    public WizardScrollPane(Component view, int verticalPolicy, int horizontalPolicy, boolean anchorMinimumToContent) {
        super(view, verticalPolicy, horizontalPolicy);
        this.anchorMinimumToContent = anchorMinimumToContent;
    }

    private final boolean anchorMinimumToContent;

    @Override
    public Dimension getMinimumSize() {
        Dimension size = super.getMinimumSize();
        if (anchorMinimumToContent) {
            JViewport viewport = getViewport();
            Component view = (viewport == null) ? null : viewport.getView();
            if (view != null) {
                size.width = Math.max(size.width, view.getMinimumSize().width);
                size.height = Math.max(size.height, view.getMinimumSize().height);
            }
        }
        return size;
    }

    @Override
    protected void processMouseWheelEvent(MouseWheelEvent event) {
        if (!NestedScrollWheelSupport.forwardIfAtBoundary(this, event)) {
            super.processMouseWheelEvent(event);
        }
    }
}

