package application.utils.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import application.module.appearance.AppearanceModule;
import application.module.node.gui.ConsoleFilterHeader;
import com.formdev.flatlaf.FlatDarkLaf;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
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
 * Root cause: {@link AppearanceModule#updateAllUIs()} revalidates all windows
 * ({@code revalidateAndRepaintAllFramesAndDialogs}) and only then fires the
 * appearance listeners. The titled-box re-unify
 * ({@link ConfigurationUtils#unifyTitledBoxHeights} via the reapply listener) runs
 * in that listener phase and therefore mutates the boxes' preferred heights
 * <b>after</b> the only revalidate, so the corrected heights never reach the actual
 * layout — the "Show levels"/"Show values"/"Search" boxes keep their pre-re-unify
 * bounds and render a few pixels short of a freshly built row. {@code reapplyUnifiedRows}
 * now revalidates the owning windows in a follow-up {@code invokeLater}, which this
 * test asserts: after the round trip the rendered height must equal a fresh build.
 * <p>
 * A real, display-backed {@link JFrame} is required (the fix revalidates top-level
 * windows), so the test is skipped when headless.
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

    /** Lets the follow-up {@code invokeLater} revalidate (and its layout) settle. */
    private static void settle(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            onEdt(() -> {
            });
            Thread.sleep(10);
        }
    }

    /** The "Show levels" titled box (the row's first box) rendered height in px. */
    private static int showLevelsBoxHeight(ConsoleFilterHeader header) {
        JScrollPane scroll = (JScrollPane) header.getComponent(0);
        JPanel contentWrapper = (JPanel) scroll.getViewport().getView();
        JPanel row = (JPanel) contentWrapper.getComponent(0);
        return row.getComponent(0).getBounds().height;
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
        final int fresh = showLevelsBoxHeight(headerRef[0]);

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
        final int after = showLevelsBoxHeight(headerRef[0]);

        assertEquals(fresh, after,
                "the 'Show levels' box must render at the SAME height after a default -> custom -> default "
                        + "round trip as on a fresh build (fresh=" + fresh + ", after=" + after
                        + ") — the re-unified height must reach the actual layout");
    }
}