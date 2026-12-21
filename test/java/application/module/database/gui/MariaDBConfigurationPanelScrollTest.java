package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.event.MouseWheelEvent;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression test for the "wheel dead zone" in the per-profile
 * {@link MariaDBConfigurationPanel}.
 * <p>
 * The four sections are stacked in a single outer {@code sectionsScroll}, but three of
 * them embed their own inner scroll panes: the Instance my.ini list, the Databases and
 * Users lists, the Users admin toolbar and the Engine path strip. A plain nested
 * {@link JScrollPane} swallows a wheel that it cannot act on, so the outer surface
 * stopped scrolling while the cursor was over any such pane. This test asserts that a
 * fine-grained (trackpad / 2-finger) wheel over EVERY on-screen nested scroll keeps the
 * outer surface scrolling.
 * </p>
 *
 * @see application.utils.gui.NestedScrollWheelSupport
 */
class MariaDBConfigurationPanelScrollTest {

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @Test
    void everyNestedScrollForwardsTheWheelToTheOuter() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MariadbProfile profile = MariadbProfile.forInstallation("scroll-" + java.util.UUID.randomUUID());
            profile.setInstalledVersion("10.11.9");
            profile.setInstanceInitialized(true);
            JPanel panel = new MariaDBConfigurationPanel(profile, new MariaDBServerTasks(profile));
            JFrame frame = new JFrame();
            try {
                frame.setContentPane(panel);
                frame.setSize(1240, 720);
                frame.setVisible(true);
                frame.validate();

                JScrollPane outer = findNamed(panel, "configuration.sectionsScroll");
                assertNotNull(outer, "the outer sections scroll must exist");
                javax.swing.JScrollBar outerBar = outer.getVerticalScrollBar();
                assertTrue(outerBar.getMaximum() > outerBar.getVisibleAmount(),
                        "the outer scroll must have a range to scroll");

                List<JScrollPane> nested = new ArrayList<>();
                collectScrolls(outer, nested);
                assertFalse(nested.isEmpty(), "the panel must embed nested scroll panes");

                int probed = 0;
                for (JScrollPane scroll : nested) {
                    if (!scroll.isShowing() || scroll.getWidth() <= 0 || scroll.getHeight() <= 0) {
                        continue; // hidden card / zero size: not on the scroll path
                    }
                    outerBar.setValue(outerBar.getMinimum());
                    Component leaf = deepestAt(frame, scroll);
                    wheelDownOver(leaf);
                    assertTrue(outerBar.getValue() > outerBar.getMinimum(),
                            "wheeling over the nested scroll [" + scroll.getName() + "/"
                                    + scroll.getClass().getSimpleName() + "] must scroll the outer surface");
                    probed++;
                }
                assertTrue(probed >= 4, "expected to probe at least 4 on-screen nested scrolls, probed " + probed);
            } finally {
                frame.dispose();
            }
        });
    }

    /** The deepest showing component at the centre of {@code scroll} (the wheel target). */
    private static Component deepestAt(JFrame frame, JScrollPane scroll) {
        Point centerInScroll = new Point(scroll.getWidth() / 2, scroll.getHeight() / 2);
        Point centerInFrame = SwingUtilities.convertPoint(scroll, centerInScroll, frame);
        Component leaf = SwingUtilities.getDeepestComponentAt(frame, centerInFrame.x, centerInFrame.y);
        return (leaf != null && leaf.isShowing()) ? leaf : scroll;
    }

    /** Dispatches a fine-grained (trackpad) scroll-down wheel over the centre of {@code target}. */
    private static void wheelDownOver(Component target) {
        int x = Math.max(0, target.getWidth() / 2);
        int y = Math.max(0, target.getHeight() / 2);
        Point screen = target.getLocationOnScreen();
        target.dispatchEvent(new MouseWheelEvent(target, MouseWheelEvent.MOUSE_WHEEL,
                System.currentTimeMillis(), 0, x, y, screen.x + x, screen.y + y,
                0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, 0, 1.0));
    }

    /** Collects every {@link JScrollPane} under {@code root} except {@code root} itself. */
    private static void collectScrolls(Component node, List<JScrollPane> out) {
        if (node instanceof Container c) {
            for (Component child : c.getComponents()) {
                if (child instanceof JScrollPane s && s != node) {
                    out.add(s);
                }
                collectScrolls(child, out);
            }
        }
    }

    private static JScrollPane findNamed(Container root, String name) {
        for (Component c : root.getComponents()) {
            if (name.equals(c.getName())) {
                return (JScrollPane) c;
            }
            if (c instanceof Container container) {
                JScrollPane match = findNamed(container, name);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }
}
