package application.utils.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import application.module.appearance.AppearanceModule;
import application.module.node.gui.ConsoleFilterHeader;
import com.formdev.flatlaf.FlatDarkLaf;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Regression test for the "titled boxes render a few pixels short after a
 * default -> custom -> default appearance round trip" defect.
 * <p>
 * Root cause: the titled-box re-unify
 * ({@link ConfigurationUtils#unifyTitledBoxHeights} via the reapply listener)
 * changes the inner border in place, which does not invalidate the box's cached
 * layout. The box is now explicitly revalidated after re-unification, and
 * {@link AppearanceModule#updateAllUIs()} runs its global validation after the
 * appearance listeners. This test asserts that both the "Show levels" and
 * "Search" boxes retain their fresh-build heights after the round trip.
 * <p>
 * A real, display-backed {@link JFrame} is required to assert rendered heights,
 * so the test is skipped when headless.
 */
@DisplayName("titled boxes track a fresh build after an appearance round trip")
class ConfigurationUtilsReapplyLayoutTest {

    private String originalLaf;
    private JFrame frame;

    @BeforeEach
    void setUp() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        originalLaf = UIManager.getLookAndFeel().getClass().getName();
        onEdt(() -> {
            try {
                UIManager.setLookAndFeel(new FlatDarkLaf());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    @AfterEach
    void tearDown() throws Exception {
        if (frame != null) {
            onEdt(frame::dispose);
        }
        onEdt(() -> {
            try {
                UIManager.setLookAndFeel(originalLaf);
            } catch (Exception ignored) {
            }
        });
    }

    private static void onEdt(Runnable action) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
            return;
        }
        final Throwable[] error = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                error[0] = e;
            } catch (Exception e) {
                error[0] = new RuntimeException(e);
            }
        });
        if (error[0] != null) {
            throw (error[0] instanceof RuntimeException re ? re : new RuntimeException(error[0]));
        }
    }

    /** Lets deferred Swing validation and layout settle. */
    private static void settle(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            onEdt(() -> {
            });
            Thread.sleep(10);
        }
    }

    /** Finds the rendered height of a titled box in the header. */
    private static int titledBoxHeight(java.awt.Container root, String title) {
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof javax.swing.JComponent component
                    && component.getBorder() instanceof javax.swing.border.TitledBorder border
                    && title.equals(border.getTitle())) {
                return component.getHeight();
            }
            if (child instanceof java.awt.Container container) {
                int height = titledBoxHeight(container, title);
                if (height >= 0) {
                    return height;
                }
            }
        }
        return -1;
    }

    @Test
    @DisplayName("the Show levels box renders at its fresh height after a round trip")
    void showLevelsBoxMatchesFreshAfterRoundTrip() throws Exception {
        onEdt(() -> {
            JPanel content = new JPanel(new java.awt.BorderLayout());
            content.add(new ConsoleFilterHeader(null, false, false), java.awt.BorderLayout.NORTH);
            frame = new JFrame("reapply-layout-test");
            frame.setContentPane(content);
            frame.setSize(900, 400);
            frame.setVisible(true);
        });
        settle(400);
        final ConsoleFilterHeader[] headerRef = new ConsoleFilterHeader[1];
        onEdt(() -> headerRef[0] = (ConsoleFilterHeader) frame.getContentPane().getComponent(0));
        final int freshShow = titledBoxHeight(headerRef[0], "Show levels");
        final int freshSearch = titledBoxHeight(headerRef[0], "Search");
        assertTrue(freshShow > 0, "the Show levels box is laid out");
        assertEquals(freshShow, freshSearch, "Show levels and Search start at the same rendered height");

        // default -> custom (larger font) -> default, through the real appearance flow.
        onEdt(() -> {
            Font base = UIManager.getFont("Label.font");
            AppearanceModule.updateCommonFontKeys(new Font(base.getFamily(), base.getStyle(), base.getSize() + 6));
            AppearanceModule.updateAllUIs();
        });
        settle(400);
        onEdt(() -> {
            try {
                UIManager.setLookAndFeel(new FlatDarkLaf());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
            AppearanceModule.updateCommonFontKeys(null);
            AppearanceModule.updateCommonConsoleFontKeys(null);
            AppearanceModule.updateAllUIs();
        });
        settle(600);
        final int afterShow = titledBoxHeight(headerRef[0], "Show levels");
        final int afterSearch = titledBoxHeight(headerRef[0], "Search");

        assertEquals(freshShow, afterShow,
                "the Show levels box must render at the same height after an appearance round trip "
                        + "as on a fresh build (fresh=" + freshShow + ", after=" + afterShow
                        + ") — the re-unified height must reach the actual layout");
        assertEquals(freshSearch, afterSearch,
                "the Search box must render at the same height after an appearance round trip "
                        + "as on a fresh build (fresh=" + freshSearch + ", after=" + afterSearch + ")");
        assertEquals(afterShow, afterSearch,
                "Show levels and Search remain the same rendered height after the appearance round trip");
    }
}