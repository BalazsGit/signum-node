package application.module.node.gui.wizard;

import java.awt.Dimension;
import java.awt.event.MouseWheelEvent;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WizardScrollPaneTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void wheelScrollsInnerAndPassesToOuterAtBothBoundaries(boolean precise) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel innerContent = new JPanel();
            innerContent.setPreferredSize(new Dimension(200, 600));
            WizardScrollPane inner = new WizardScrollPane(innerContent,
                    JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
            inner.setPreferredSize(new Dimension(200, 100));
            inner.setMaximumSize(new Dimension(200, 100));
            JPanel content = new JPanel();
            content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
            content.add(Box.createVerticalStrut(250));
            content.add(inner);
            content.add(Box.createVerticalStrut(400));
            JScrollPane outer = new JScrollPane(content);
            JFrame frame = new JFrame();
            try {
                frame.setContentPane(outer);
                frame.setSize(300, 240);
                frame.setVisible(true);
                frame.validate();
                outer.getVerticalScrollBar().setValue(200);
                inner.getVerticalScrollBar().setValue(100);
                int outerBefore = outer.getVerticalScrollBar().getValue();
                int innerBefore = inner.getVerticalScrollBar().getValue();
                wheel(inner, precise ? 0 : 1, precise ? 0.5 : 1.0);
                assertTrue(inner.getVerticalScrollBar().getValue() > innerBefore);
                assertEquals(outerBefore, outer.getVerticalScrollBar().getValue());
                inner.getVerticalScrollBar().setValue(inner.getVerticalScrollBar().getMaximum());
                wheel(inner, precise ? 0 : 1, precise ? 0.5 : 1.0);
                assertTrue(outer.getVerticalScrollBar().getValue() > outerBefore);
                outerBefore = outer.getVerticalScrollBar().getValue();
                inner.getVerticalScrollBar().setValue(0);
                wheel(inner, precise ? 0 : -1, precise ? -0.5 : -1.0);
                assertTrue(outer.getVerticalScrollBar().getValue() < outerBefore);
            } finally {
                frame.dispose();
            }
        });
    }

    /**
     * The {@code anchorMinimumToContent} flag anchors the pane's minimum to its view's
     * minimum (the wizard's width-anchoring need); without it the pane keeps the small
     * default minimum.
     */
    @Test
    void anchorMinimumToContentAnchorsThePaneMinimumToTheView() {
        JPanel view = new JPanel();
        view.setMinimumSize(new Dimension(400, 300));
        WizardScrollPane anchored = new WizardScrollPane(view,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER, true);
        assertTrue(anchored.getMinimumSize().width >= 400,
                "the anchored minimum width must reach the view's minimum width");
        assertTrue(anchored.getMinimumSize().height >= 300,
                "the anchored minimum height must reach the view's minimum height");

        WizardScrollPane notAnchored = new WizardScrollPane(view,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        assertTrue(notAnchored.getMinimumSize().width < 400,
                "the non-anchored minimum must stay at the small default, not the view's minimum");
    }

    private static void wheel(JScrollPane pane, int rotation, double preciseRotation) {
        pane.dispatchEvent(new MouseWheelEvent(pane, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                0, 10, 10, 10, 10, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3,
                rotation, preciseRotation));
    }
}
