package application.module.appearance.gui;

import application.module.appearance.AppearanceModule;
import application.module.appearance.gui.laf.FlatLafPrefs;
import application.module.appearance.gui.laf.FlatLafPanel;
import application.module.logging.gui.ModuleLoggingProfilePanel;
import application.module.logging.gui.SystemLoggingPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.HelpDialog;
import application.utils.logging.ModuleLoggingProfile;
import application.utils.logging.ModuleLoggingProvider;
import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.lang.reflect.Method;
import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.layout.PatternLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link AppearancePanel} — the profile selector row geometry.
 * <p>
 * Verifies that the profile selector combo sits at the toolbar row's RIGHT
 * end (after the last button) with the SAME gap and the SAME combo sizing as
 * the module logging profile panel's profile selector — the two profile
 * selectors must look identical in both panels.
 * </p>
 *
 * <h3>EDT handling</h3>
 * Construction and inspection are pumped on the EDT (the same pattern as
 * {@code LoggingPanelTest}/{@code NodeLoggingPanelTest}).
 */
@DisplayName("AppearancePanel profile selector Tests")
class AppearancePanelTest {

    /**
     * The L&F the JVM had when this test class started. Constructing an
     * {@link AppearancePanel} or switching its profile combo applies the
     * profile's theme globally ({@code UIManager}, through the panel's
     * {@code performLoadProfileNow}); several tests do so and never switch
     * back. The class must not leak that state to the other test classes
     * sharing the JVM — their pixel checks are L&F-sensitive (a search band
     * painted over the field's theme background must match the theme's font
     * metrics).
     * <p>
     * The restore happens ONCE, after the whole class ({@code @AfterAll})
     * rather than after every test: each test establishes its own L&F (a
     * fixture profile through panel construction or {@code withFlatLaf()}),
     * and every extra {@code UIManager.setLookAndFeel} pass is expensive in
     * the full suite (the {@code FlatLafPanel}s constructed by earlier tests
     * keep a global {@code lookAndFeel} change listener that re-runs
     * {@code AppearanceModule.updateAllUIs()} over every open window).
     */
    private static javax.swing.LookAndFeel classStartLaf;

    @BeforeAll
    static void rememberTheClassStartLookAndFeel() {
        classStartLaf = onEdtGet(UIManager::getLookAndFeel);
    }

    /** Restores the pre-test-class L&F once the whole class has run (see {@link #classStartLaf}). */
    @AfterAll
    static void restoreTheClassStartLookAndFeel() {
        restoreLaf(classStartLaf);
    }

    private static void onEdt(Runnable action) {
        try {
            SwingUtilities.invokeAndWait(action);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /**
     * Lays out the (detached) tree recursively: {@code doLayout()} on the
     * component and, recursively, on every child (JDK 25's {@code validate()}
     * does not lay out a detached subtree).
     */
    private static void layoutRecursively(Component c) {
        c.doLayout();
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                layoutRecursively(child);
            }
        }
    }

    /** The x position of {@code c} relative to {@code root} (walking up the parents). */
    private static int horizontalPosition(Container root, Component c) {
        int x = c.getX();
        Component p = c.getParent();
        while (p != null && p != root) {
            x += p.getX();
            p = p.getParent();
        }
        return x;
    }

    private static AppearancePanel newAppearancePanel() {
        final AppearancePanel[] holder = new AppearancePanel[1];
        onEdt(() -> {
            // Defensive icon-font registration (the app registers it at startup
            // in AppearanceModule#init; this covers standalone/test
            // construction — the HelpButton in the toolbar needs it).
            IconFontSwing.register(FontAwesome.getIconFont());
            // The FlatLaf prefs node is initialized at app startup; the
            // theme tab (FlatLafPanel) reads it in its constructor.
            FlatLafPrefs.init();
            holder[0] = new AppearancePanel(() -> { }, () -> { });
        });
        return holder[0];
    }

    /**
     * The system logging panel — the node/profile/system logging selector whose
     * profile combo uses the SAME check/circle cell renderer as the appearance
     * panel's, so the two profile selectors are directly size-comparable.
     */
    private static ModuleLoggingProfilePanel newLoggingPanel() {
        final SystemLoggingPanel[] holder = new SystemLoggingPanel[1];
        onEdt(() -> holder[0] = new SystemLoggingPanel(new TestProvider()));
        return holder[0];
    }

    /**
     * The gap between the last toolbar button and the profile combo, which
     * must be the LAST element of its (toolbar) row.
     */
    private static int gapBetweenButtonsAndCombo(Container panel, JComboBox<String> combo) {
        Container row = (Container) combo.getParent();
        int last = row.getComponentCount() - 1;
        assertSame(combo, row.getComponent(last), "the profile combo must be the LAST element of the toolbar row");
        Component previous = row.getComponent(last - 1);
        assertInstanceOf(JButton.class, previous, "the element before the profile combo must be a toolbar button");
        return horizontalPosition(panel, combo) - (horizontalPosition(panel, previous) + previous.getWidth());
    }

    @Test
    @DisplayName("the profile selector sits at the toolbar row's right end, with the SAME gap and sizing as the system logging panel")
    void profileSelectorMatchesLoggingPanelGeometry() {
        AppearancePanel appearance = newAppearancePanel();
        ModuleLoggingProfilePanel logging = newLoggingPanel();
        onEdt(() -> {
            appearance.setSize(900, 600);
            layoutRecursively(appearance);
            logging.enableSearch(); // idempotent: the constructor already enabled it
            logging.setSize(900, 600);
            layoutRecursively(logging);
        });

        JComboBox<String> appearanceCombo = appearance.getProfileComboBox();
        JComboBox<String> loggingCombo = logging.getProfileCombo();
        Assumptions.assumeTrue(appearanceCombo.getSelectedItem() != null,
                "skipped: no appearance profile selected (no profiles on disk)");
        Assumptions.assumeTrue(loggingCombo.getSelectedItem() != null,
                "skipped: no logging profile selected (no profiles on disk)");

        // Both selectors sit at the RIGHT end of their toolbar row, after
        // the last (Help) button — and the gap between the buttons and the
        // combo is the SAME shared value in both panels.
        int appearanceGap = gapBetweenButtonsAndCombo(appearance, appearanceCombo);
        int loggingGap = gapBetweenButtonsAndCombo(logging, loggingCombo);
        assertEquals(ConfigurationUtils.PROFILE_TOOLBAR_GAP, appearanceGap,
                "the appearance gap between the buttons and the profile combo must be the shared row gap");
        assertEquals(loggingGap, appearanceGap,
                "the button-to-combo gap must be identical in the logging and appearance panels");

        // Same combo PREFERRED (intrinsic) size in both panels: the combo's own size is
        // driven by the shared check/circle cell renderer and the shared 18-char prototype,
        // so the two selectors have the same intrinsic size. The appearance combo's size
        // is PINNED to the WIDEST cue style (bold-italic, both cues at once) so the
        // selector width never changes with the selected profile's cue, so it is
        // compared against the logging combo measured in that SAME widest font
        // (icon + prototype + border).
        // laid-out width/height are deliberately NOT compared — the toolbar row (MigLayout)
        // and its responsive scroll wrapper stretch and position the combo, so its laid-out
        // size depends on each toolbar's own button row and wrapper insets, which differ
        // slightly between the appearance and the logging panel.
        java.awt.Font sharedBaseFont = javax.swing.UIManager.getFont("ComboBox.font");
        loggingCombo.setFont(sharedBaseFont.deriveFont(java.awt.Font.BOLD | java.awt.Font.ITALIC));
        assertEquals(loggingCombo.getPreferredSize(), appearanceCombo.getPreferredSize(),
                "the appearance combo's pinned size must equal the intrinsic size of the shared-prototype combo in the widest (bold-italic) font");
    }

    @Test
    @DisplayName("the profile selector's size never changes with the selected profile's cue (bold/italic/plain)")
    void profileSelectorSizeStableAcrossCueFonts() {
        AppearancePanel appearance = newAppearancePanel();
        JComboBox<String> combo = appearance.getProfileComboBox();
        Assumptions.assumeTrue(combo.getSelectedItem() != null,
                "skipped: no appearance profile selected (no profiles on disk)");
        onEdt(() -> {
            appearance.setSize(900, 600);
            layoutRecursively(appearance);
        });
        // The combo may currently carry any cue font (bold launch / italic default /
        // plain) — cycling through ALL cue styles must leave the pinned preferred
        // size untouched (the reported bug: the bold launch profile widened the
        // selector, every other profile shrank it back).
        java.awt.Dimension pinned = combo.getPreferredSize();
        java.awt.Font base = javax.swing.UIManager.getFont("ComboBox.font");
        int[] styles = {java.awt.Font.PLAIN, java.awt.Font.BOLD, java.awt.Font.ITALIC,
                java.awt.Font.BOLD | java.awt.Font.ITALIC};
        for (int style : styles) {
            onEdt(() -> combo.setFont(base.deriveFont(style)));
            assertEquals(pinned, combo.getPreferredSize(),
                    "the combo's preferred size must stay pinned for font style " + style);
        }
    }

    @Test
    @DisplayName("the toolbar's help button shares the logging toolbar's help button look (icon rendering and border)")
    void toolbarHelpButtonMatchesLoggingHelpButton() {
        AppearancePanel appearance = newAppearancePanel();
        ModuleLoggingProfilePanel logging = newLoggingPanel();
        onEdt(() -> {
            appearance.setSize(900, 600);
            layoutRecursively(appearance);
            logging.setSize(900, 600);
            layoutRecursively(logging);
        });

        JButton appearanceHelp = findToolbarHelpButton(appearance,
                "Explains appearance profiles");
        JButton loggingHelp = findToolbarHelpButton(logging,
                "Explains logging profiles");
        assertNotNull(appearanceHelp.getIcon(), "the appearance toolbar carries its help icon");
        assertNotNull(loggingHelp.getIcon(), "the logging toolbar carries its help icon");

        // Same border insets: the ? glyph sits at the SAME internal distance
        // from the button edge in both toolbars — with the shared row gap
        // (PROFILE_TOOLBAR_GAP) that makes the visible question-mark-to-
        // selector distance identical in both panels.
        java.awt.Insets appearanceInsets = borderInsets(appearanceHelp);
        java.awt.Insets loggingInsets = borderInsets(loggingHelp);
        assertEquals(loggingInsets, appearanceInsets,
                "the help buttons must have identical border insets so the ? glyph "
                        + "sits at the same distance from the profile selector");

        // Same MARGIN: the logging help button is a plain JButton (the L&F
        // default Button.margin) while the appearance one is a HelpButton that
        // zeroes its own margin — styleProfileIconButton pins the standard
        // margin on both, so the ? glyph-to-selector distance is identical
        // (a zero-margin button would be 28px narrower and shift the combo).
        assertEquals(loggingHelp.getMargin(), appearanceHelp.getMargin(),
                "the help buttons must have identical margins so both toolbars "
                        + "give the profile selector the same position");
        // The pinned value is the L&F standard Button.margin (with the same
        // fallback styleProfileIconButton uses when the property is absent).
        java.awt.Insets standardMargin = UIManager.getInsets("Button.margin");
        if (standardMargin == null) {
            standardMargin = new java.awt.Insets(2, 14, 2, 14);
        }
        assertEquals(standardMargin, appearanceHelp.getMargin(),
                "the help button must carry the L&F standard button margin");

        // The icons must render pixel-for-pixel the same (same glyph color,
        // size and anti-aliasing) — the unified look the two toolbars share.
        java.awt.image.BufferedImage a = renderIcon(appearanceHelp.getIcon());
        java.awt.image.BufferedImage b = renderIcon(loggingHelp.getIcon());
        assertEquals(b.getWidth(), a.getWidth(), "same help icon width");
        assertEquals(b.getHeight(), a.getHeight(), "same help icon height");
        int maxDelta = 0;
        boolean anyOpaque = false;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int pa = a.getRGB(x, y);
                int pb = b.getRGB(x, y);
                int alphaA = (pa >> 24) & 0xFF;
                if (alphaA > 0) {
                    anyOpaque = true;
                    maxDelta = Math.max(maxDelta, colorDelta(pa, pb));
                }
            }
        }
        assertTrue(anyOpaque, "the help icons are actually painted");
        assertTrue(maxDelta <= 8,
                "the help icons must render in the same color (max channel delta " + maxDelta + ")");
    }

    @Test
    @DisplayName("the help button keeps its profile-toolbar margin and grow-on-hover icon across an L&F pass")
    void helpButtonKeepsProfileToolbarLookAfterLookAndFeelPass() {
        AppearancePanel appearance = newAppearancePanel();
        JButton help = findToolbarHelpButton(appearance, "Explains appearance profiles");
        assertNotNull(help, "the appearance toolbar carries its help button");

        final java.awt.Insets standardMargin = UIManager.getInsets("Button.margin") != null
                ? UIManager.getInsets("Button.margin")
                : new java.awt.Insets(2, 14, 2, 14);

        onEdt(() -> {
            assertEquals(standardMargin, help.getMargin(),
                    "before the L&F pass the help button carries the standard button margin");
            assertInstanceOf(application.utils.gui.HoverScaleIcon.class, help.getIcon(),
                    "before the L&F pass the help icon is the symmetric grow-on-hover icon");

            // An L&F pass that reaches the button directly: a plain HelpButton reverts
            // to its flat zero-margin look here, sliding the ? under the profile selector
            // and replacing the grow-on-hover icon with a plain one.
            help.updateUI();

            assertEquals(standardMargin, help.getMargin(),
                    "after the L&F pass the help button must KEEP the standard button margin "
                            + "(HelpButton must not revert it to zero)");
            assertInstanceOf(application.utils.gui.HoverScaleIcon.class, help.getIcon(),
                    "after the L&F pass the help icon must STILL be the symmetric "
                            + "grow-on-hover icon (HelpButton must not replace it with a plain one)");
        });
    }

    @Test
    @DisplayName("the profile combo paints the applied profile green (the combo's selection) — bold-italic when it is also the launch (default) profile")
    void profileComboPaintsAppliedProfileGreen() throws Exception {
        // Pin the startup profile to the built-in (default) baseline so the selected
        // (applied) row is deterministic: it is the launch (init) profile AND the
        // default, so it must be painted green (applied) and bold-italic (init+default).
        byte[] originalSettings = backupSettings();
        try {
            writeSettingsFixture(AppearancePanel.DEFAULT_PROFILE_NAME);
            AppearancePanel appearance = newAppearancePanel();
            JComboBox<String> combo = appearance.getProfileComboBox();
            String appliedName = onEdtGet(() -> (String) combo.getSelectedItem());
            Assumptions.assumeTrue(AppearancePanel.DEFAULT_PROFILE_NAME.equals(appliedName),
                    "skipped: the applied (selected) profile is not the (default) baseline");

            ListCellRenderer<? super String> renderer = onEdtGet(combo::getRenderer);
            @SuppressWarnings("unchecked")
            JLabel cell = onEdtGet(() -> (JLabel) renderer.getListCellRendererComponent(
                    new JList<>(new String[] { appliedName }), appliedName, 0, false, false));
            assertEquals(GuiColors.getApplied(), cell.getForeground(),
                    "the applied profile (the combo's selection) must be painted in the applied (green) color");
            int style = cell.getFont().getStyle();
            assertTrue((style & java.awt.Font.BOLD) != 0,
                    "the launch (init) profile must be painted bold");
            assertTrue((style & java.awt.Font.ITALIC) != 0,
                    "the (default) baseline must be painted italic");

            // The applied (green) status color stays visible even while the item is
            // highlighted by the mouse in the open dropdown (the profile combo
            // convention): only the background follows the selection state.
            JList<String> options = new JList<>(new String[] { appliedName });
            JLabel highlighted = onEdtGet(() -> (JLabel) renderer.getListCellRendererComponent(
                    options, appliedName, 0, true, false));
            assertEquals(GuiColors.getApplied(), highlighted.getForeground(),
                    "the applied profile keeps its green color while highlighted");
            assertEquals(options.getSelectionBackground(), highlighted.getBackground(),
                    "the highlighted applied profile keeps the normal selection background");
        } finally {
            restoreSettings(originalSettings);
        }
    }

    @Test
    @DisplayName("the profile combo paints the launch (init) profile bold and the (default) baseline italic when the launch profile is a real profile")
    void profileComboPaintsLaunchProfileBoldAndDefaultItalic() throws Exception {
        String launch = "init-bold-cue-test";
        String other = "other-plain-cue-test";
        byte[] originalSettings = backupSettings();
        try {
            writeProfileFixture(launch);
            writeProfileFixture(other);
            // Pin the startup profile to the real (non-default) profile: the combo
            // starts on it (applied + init), and the (default) row stays the italic
            // baseline (neither applied nor init).
            writeSettingsFixture(launch);
            AppearancePanel appearance = newAppearancePanel();
            JComboBox<String> combo = appearance.getProfileComboBox();
            String selectedName = onEdtGet(() -> (String) combo.getSelectedItem());
            Assumptions.assumeTrue(launch.equals(selectedName),
                    "skipped: the applied (selected) profile is not the launch fixture");

            ListCellRenderer<? super String> renderer = onEdtGet(combo::getRenderer);

            // The launch (init) profile: applied (green) + bold, and NOT italic.
            @SuppressWarnings("unchecked")
            JLabel launchCell = onEdtGet(() -> (JLabel) renderer.getListCellRendererComponent(
                    new JList<>(new String[] { launch }), launch, 0, false, false));
            assertEquals(GuiColors.getApplied(), launchCell.getForeground(),
                    "the launch profile (the combo's selection) must be painted green (applied)");
            int launchStyle = launchCell.getFont().getStyle();
            assertTrue((launchStyle & java.awt.Font.BOLD) != 0,
                    "the launch (init) profile must be painted bold");
            assertFalse((launchStyle & java.awt.Font.ITALIC) != 0,
                    "the launch profile is not the (default) baseline and must not be italic");

            // The (default) baseline: italic, and NOT bold (not the launch profile).
            @SuppressWarnings("unchecked")
            JLabel defaultCell = onEdtGet(() -> (JLabel) renderer.getListCellRendererComponent(
                    new JList<>(new String[] { AppearancePanel.DEFAULT_PROFILE_NAME }),
                    AppearancePanel.DEFAULT_PROFILE_NAME, 0, false, false));
            assertTrue((defaultCell.getFont().getStyle() & java.awt.Font.ITALIC) != 0,
                    "the (default) baseline must be painted italic");
            assertFalse((defaultCell.getFont().getStyle() & java.awt.Font.BOLD) != 0,
                    "the (default) baseline is not the launch profile and must not be bold");
            assertNotEquals(GuiColors.getApplied(), defaultCell.getForeground(),
                    "the (default) baseline is not the applied profile and must not be green");

            // Regression guard: a profile that is neither the launch profile nor the
            // (default) baseline must be PLAIN — no bold (only the launch profile is bold)
            // and no italic (only the (default) baseline is italic).
            @SuppressWarnings("unchecked")
            JLabel otherCell = onEdtGet(() -> (JLabel) renderer.getListCellRendererComponent(
                    new JList<>(new String[] { other }), other, 0, false, false));
            int otherStyle = otherCell.getFont().getStyle();
            assertFalse((otherStyle & java.awt.Font.BOLD) != 0,
                    "a non-launch profile must NOT be painted bold (only the launch profile is bold)");
            assertFalse((otherStyle & java.awt.Font.ITALIC) != 0,
                    "a non-default profile must NOT be painted italic (only the (default) baseline is italic)");
            assertNotEquals(GuiColors.getApplied(), otherCell.getForeground(),
                    "a non-applied profile must not be painted green");
        } finally {
            restoreSettings(originalSettings);
            deleteProfileFixture(launch);
            deleteProfileFixture(other);
        }
    }

    @Test
    @DisplayName("the CLOSED combo's selected value is styled green and bold-italic when it is the (default) launch profile")
    void closedComboShowsAppliedLaunchDefaultStyle() throws Exception {
        // The collapsed (closed) combo's value is painted by FlatLaf from the combo's OWN
        // font/foreground (FlatComboBoxUI.paintCurrentValue), NOT the renderer's, so the
        // applied (green) color and the launch/default bold-italic style must be set on the
        // combo itself. Pin the startup profile to the (default) baseline: it is the applied
        // (selected) profile, the launch (init) profile AND the default — so the closed combo
        // must show green bold-italic text.
        byte[] originalSettings = backupSettings();
        try {
            writeSettingsFixture(AppearancePanel.DEFAULT_PROFILE_NAME);
            AppearancePanel appearance = newAppearancePanel();
            JComboBox<String> combo = appearance.getProfileComboBox();
            String selectedName = onEdtGet(() -> (String) combo.getSelectedItem());
            Assumptions.assumeTrue(AppearancePanel.DEFAULT_PROFILE_NAME.equals(selectedName),
                    "skipped: the applied (selected) profile is not the (default) baseline");
            assertEquals(GuiColors.getApplied(), onEdtGet(combo::getForeground),
                    "the closed combo's applied (selected) profile must be painted green");
            int style = onEdtGet(() -> combo.getFont().getStyle());
            assertTrue((style & java.awt.Font.BOLD) != 0,
                    "the closed combo's launch (init) profile must be painted bold");
            assertTrue((style & java.awt.Font.ITALIC) != 0,
                    "the closed combo's (default) profile must be painted italic");
        } finally {
            restoreSettings(originalSettings);
        }
    }

    @Test
    @DisplayName("the dropdown's popup list foreground is NOT tinted with the applied green (so non-applied rows stay the L&F default)")
    void dropdownListForegroundIsNotTintedWithAppliedColor() throws Exception {
        byte[] originalSettings = backupSettings();
        try {
            writeSettingsFixture(AppearancePanel.DEFAULT_PROFILE_NAME);
            AppearancePanel appearance = newAppearancePanel();
            final JList<?>[] listHolder = new JList<?>[1];
            onEdt(() -> listHolder[0] = appearance.getBoundAssignmentIconClickList());
            JList<?> list = listHolder[0];
            assertNotNull(list, "the popup list must be reachable");
            // The popup list's foreground must NOT be the applied (green) color: FlatLaf
            // syncs it with the combo's own foreground (the closed combo's applied color),
            // so if the list were green every non-applied dropdown row would paint green.
            assertNotEquals(GuiColors.getApplied(), onEdtGet(list::getForeground),
                    "the popup list's foreground must stay the L&F default, not the applied green");
        } finally {
            restoreSettings(originalSettings);
        }
    }

    /** Recursively finds the profile-toolbar help button (tooltip contains the marker). */
    private static JButton findToolbarHelpButton(Container root, String tooltipMarker) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton b
                    && b.getToolTipText() != null
                    && b.getToolTipText().contains(tooltipMarker)) {
                return b;
            }
            if (c instanceof Container container) {
                JButton found = findToolbarHelpButton(container, tooltipMarker);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static java.awt.Insets borderInsets(JButton button) {
        if (button.getBorder() == null) {
            return new java.awt.Insets(0, 0, 0, 0);
        }
        return button.getBorder().getBorderInsets(button);
    }

    /** Renders an icon on a transparent background for pixel comparison. */
    private static java.awt.image.BufferedImage renderIcon(javax.swing.Icon icon) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                icon.getIconWidth(), icon.getIconHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = image.createGraphics();
        try {
            icon.paintIcon(new JLabel(), g, 0, 0);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static int colorDelta(int argbA, int argbB) {
        int da = Math.abs(((argbA >> 16) & 0xFF) - ((argbB >> 16) & 0xFF));
        int db = Math.abs(((argbA >> 8) & 0xFF) - ((argbB >> 8) & 0xFF));
        int dc = Math.abs((argbA & 0xFF) - (argbB & 0xFF));
        return Math.max(da, Math.max(db, dc));
    }

    private static final String TARGET_PROFILE = "switch-test-target";

    private static final Path GUI_SETTINGS_PATH = Path.of("settings", "gui-settings.json");

    /** Recursively finds a button with the exact text in the given subtree. */
    private static JButton findButton(Container root, String text) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton b && text.equals(b.getText())) {
                return b;
            }
            if (c instanceof Container container) {
                JButton found = findButton(container, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static <T> T onEdtGet(java.util.function.Supplier<T> supplier) {
        final Object[] holder = new Object[1];
        onEdt(() -> holder[0] = supplier.get());
        return (T) holder[0];
    }

    @Test
    @DisplayName("switching profiles keeps the outgoing profile's unsaved changes in the per-profile workspace (no dialog) and restores them on the switch back")
    void profileSwitchKeepsUnsavedChangesInWorkspace() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");

        // Back up the real settings file and install a fixture: a source
        // profile (FlatDark theme) + one target profile with a FlatLight theme.
        byte[] originalSettings = Files.exists(GUI_SETTINGS_PATH) ? Files.readAllBytes(GUI_SETTINGS_PATH) : null;
        Path appearanceProfileDir = Path.of("conf", "appearance", "profiles");
        String SOURCE_PROFILE = "switch-test-source";
        Path sourceProfileFile = appearanceProfileDir.resolve(SOURCE_PROFILE + ".properties");
        Path targetProfileFile = appearanceProfileDir.resolve(TARGET_PROFILE + ".properties");
        boolean createdDir = false;
        try {
            // Write the fixture profiles as .properties files (new 2-layer architecture)
            if (Files.notExists(appearanceProfileDir)) {
                Files.createDirectories(appearanceProfileDir);
                createdDir = true;
            }
            String sourceProps = """
                    theme.class=com.formdev.flatlaf.FlatDarkLaf
                    font.global.family=Segoe UI
                    font.global.style=0
                    font.global.size=12
                    font.console.family=Consolas
                    font.console.style=0
                    font.console.size=12
                    """;
            Files.writeString(sourceProfileFile, sourceProps, StandardCharsets.UTF_8);
            String profileProps = """
                    theme.class=com.formdev.flatlaf.FlatLightLaf
                    font.global.family=Segoe UI
                    font.global.style=0
                    font.global.size=12
                    font.console.family=Consolas
                    font.console.style=0
                    font.console.size=12
                    """;
            Files.writeString(targetProfileFile, profileProps, StandardCharsets.UTF_8);

            // gui-settings.json now only holds app-level state (lastSelectedLafProfile)
            String fixture = """
                    {
                      "lastSelectedLafProfile": "%s"
                    }
                    """.formatted(SOURCE_PROFILE);
            Files.writeString(GUI_SETTINGS_PATH, fixture, StandardCharsets.UTF_8);

            final AppearancePanel[] holder = new AppearancePanel[1];
            final JFrame[] frameHolder = new JFrame[1];
            onEdt(() -> {
                IconFontSwing.register(FontAwesome.getIconFont());
                FlatLafPrefs.init();
                frameHolder[0] = new JFrame("appearance-switch-test");
                holder[0] = new AppearancePanel(() -> { }, () -> { });
                frameHolder[0].add(holder[0]);
                frameHolder[0].setSize(900, 600);
                frameHolder[0].setVisible(true);
            });
            JComboBox<String> combo = holder[0].getProfileComboBox();
            assertEquals(SOURCE_PROFILE, onEdtGet(combo::getSelectedItem),
                    "the panel starts on the last selected profile (source)");
            assertEquals(3, onEdtGet(() -> combo.getItemCount()),
                    "(default) + both fixture profiles are in the combo");

            onEdt(() -> {
                // An UNSAVED theme change (the source profile is FlatDark).
                try {
                    UIManager.setLookAndFeel(FlatLightLaf.class.getName());
                } catch (Exception e) {
                    throw new AssertionError("Failed to switch to the FlatLight theme", e);
                }
            });

            try {
                // Switch to the target profile: NO "unsaved changes" dialog — the
                // source profile's dirty state is persisted into the per-profile
                // workspace (the module logging profile panel's switchProfile).
                onEdt(() -> combo.setSelectedItem(TARGET_PROFILE));

                // The target profile is loaded (from disk — it is clean).
                onEdt(() -> {
                    assertEquals(FlatLightLaf.class.getName(),
                            UIManager.getLookAndFeel().getClass().getName(),
                            "the target profile's theme is active");
                    assertEquals(TARGET_PROFILE, combo.getSelectedItem(),
                            "the combo shows the target profile");
                });

                // The source profile is now dirty (in the workspace): its combo
                // entry carries the unsaved star.
                ListCellRenderer<? super String> renderer = onEdtGet(combo::getRenderer);
                @SuppressWarnings("unchecked")
                JLabel sourceCell = onEdtGet(() -> (JLabel) renderer.getListCellRendererComponent(
                        new JList<>(new String[] { SOURCE_PROFILE, TARGET_PROFILE }), SOURCE_PROFILE, 0, false, false));
                assertEquals(SOURCE_PROFILE + " *", sourceCell.getText(),
                        "the source profile's unsaved state is kept in the workspace (the star)");

                // Switch back: the source profile's unsaved (FlatLight) theme is
                // restored from the workspace (NOT its FlatDark disk state).
                onEdt(() -> combo.setSelectedItem(SOURCE_PROFILE));
                onEdt(() -> {
                    assertEquals(FlatLightLaf.class.getName(),
                            UIManager.getLookAndFeel().getClass().getName(),
                            "the source profile's unsaved theme is restored from the workspace");
                    assertEquals(SOURCE_PROFILE, combo.getSelectedItem(),
                            "the combo shows the source profile");
                });
            } finally {
                onEdt(() -> frameHolder[0].dispose());
            }
        } finally {
            if (originalSettings != null) {
                Files.write(GUI_SETTINGS_PATH, originalSettings);
            } else {
                Files.deleteIfExists(GUI_SETTINGS_PATH);
            }
            Files.deleteIfExists(sourceProfileFile);
            Files.deleteIfExists(targetProfileFile);
            if (createdDir && Files.isDirectory(appearanceProfileDir)
                    && Files.list(appearanceProfileDir).findAny().isEmpty()) {
                Files.deleteIfExists(appearanceProfileDir);
            }
        }
    }

    @Test
    @DisplayName("the virtual (default) profile keeps dirty edits in memory and shows its star")
    void defaultProfileUnsavedChangesSurviveProfileSwitches() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        String target = "zz-appearance-default-workspace-" + System.nanoTime();
        byte[] originalSettings = backupSettings();
        javax.swing.LookAndFeel previousLaf = withFlatLaf();
        JFrame[] frameHolder = new JFrame[1];
        try {
            writeProfileFixture(target);
            writeSettingsFixture(AppearancePanel.DEFAULT_PROFILE_NAME);

            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            onEdt(() -> {
                frameHolder[0] = new JFrame("appearance-default-workspace-test");
                frameHolder[0].add(panel);
                frameHolder[0].setSize(900, 600);
                frameHolder[0].setVisible(true);
            });
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, onEdtGet(combo::getSelectedItem));
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME,
                    renderedProfileText(panel, AppearancePanel.DEFAULT_PROFILE_NAME),
                    "the untouched default baseline has no dirty marker");
            assertEquals(java.awt.Font.BOLD | java.awt.Font.ITALIC,
                    onEdtGet(() -> combo.getFont().getStyle()),
                    "the launch and default cues are both visible before edits");

            Font initialFont = onEdtGet(() -> UIManager.getFont("Label.font"));
            changeGlobalFont(panel, "Dialog".equals(initialFont.getFamily()) ? "Serif" : "Dialog");
            assertNotEquals(initialFont, onEdtGet(() -> UIManager.getFont("Label.font")),
                    "the font action changes the live global font");
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME + " *",
                    renderedProfileText(panel, AppearancePanel.DEFAULT_PROFILE_NAME),
                    "a font-only change stars the virtual default profile");
            JTabbedPane tabs = findTabbedPane(panel);
            assertNotNull(tabs);
            assertEquals("Themes & Fonts *", onEdtGet(() -> tabs.getTitleAt(0)),
                    "a font-only change stars its appearance tab");
            assertEquals(java.awt.Font.BOLD | java.awt.Font.ITALIC,
                    onEdtGet(() -> combo.getFont().getStyle()),
                    "the collapsed selection keeps both text-style cues after a font change");
            assertEquals(java.awt.Font.BOLD | java.awt.Font.ITALIC,
                    renderedProfileFontStyle(panel, AppearancePanel.DEFAULT_PROFILE_NAME),
                    "the dropdown selection keeps both text-style cues after a font change");

            onEdt(() -> {
                try {
                    UIManager.setLookAndFeel(FlatLightLaf.class.getName());
                } catch (Exception e) {
                    throw new AssertionError("Failed to switch to the FlatLight theme", e);
                }
            });
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME + " *",
                    renderedProfileText(panel, AppearancePanel.DEFAULT_PROFILE_NAME),
                    "the active virtual default is starred when its live values differ from L0");
            assertEquals("Themes & Fonts *", onEdtGet(() -> tabs.getTitleAt(0)),
                    "the edited appearance section also carries its dirty marker");

            onEdt(() -> combo.setSelectedItem(target));
            onEdt(() -> assertEquals(FlatDarkLaf.class.getName(),
                    UIManager.getLookAndFeel().getClass().getName()));
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME + " *",
                    renderedProfileText(panel, AppearancePanel.DEFAULT_PROFILE_NAME),
                    "switching away keeps the default's unsaved values and star in memory");
            assertEquals("Themes & Fonts", onEdtGet(() -> tabs.getTitleAt(0)),
                    "the active target's clean tab title replaces the previous profile's dirty marker");

            onEdt(() -> combo.setSelectedItem(AppearancePanel.DEFAULT_PROFILE_NAME));
            onEdt(() -> {
                assertEquals(FlatLightLaf.class.getName(), UIManager.getLookAndFeel().getClass().getName(),
                        "switching back restores the default's unsaved theme");
                assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, combo.getSelectedItem());
            });
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME + " *",
                    renderedProfileText(panel, AppearancePanel.DEFAULT_PROFILE_NAME),
                    "the restored default remains visibly dirty");
            assertEquals("Themes & Fonts *", onEdtGet(() -> tabs.getTitleAt(0)),
                    "the restored default's edited section is marked dirty too");

            JButton resetToDefault = findButtonByTooltip(panel, "Reset to Default");
            assertNotNull(resetToDefault);
            onEdt(resetToDefault::doClick);
            onEdt(() -> assertEquals(FlatDarkLaf.class.getName(), UIManager.getLookAndFeel().getClass().getName()));
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME,
                    renderedProfileText(panel, AppearancePanel.DEFAULT_PROFILE_NAME),
                    "resetting the active default clears its dirty marker");
            assertEquals(java.awt.Font.BOLD | java.awt.Font.ITALIC,
                    onEdtGet(() -> combo.getFont().getStyle()),
                    "resetting does not change the fixed launch/default text cues");
            assertEquals("Themes & Fonts", onEdtGet(() -> tabs.getTitleAt(0)),
                    "resetting the default clears its section dirty marker");

            onEdt(() -> combo.setSelectedItem(target));
            onEdt(() -> combo.setSelectedItem(AppearancePanel.DEFAULT_PROFILE_NAME));
            onEdt(() -> assertEquals(FlatDarkLaf.class.getName(), UIManager.getLookAndFeel().getClass().getName(),
                    "the reset default, not stale workspace data, is restored"));
        } finally {
            if (frameHolder[0] != null) {
                onEdt(() -> frameHolder[0].dispose());
            }
            onEdt(() -> {
                AppearanceModule.updateCommonFontKeys(null);
                AppearanceModule.updateCommonConsoleFontKeys(null);
            });
            restoreLaf(previousLaf);
            restoreSettings(originalSettings);
            deleteProfileFixture(target);
        }
    }

    private static String renderedProfileText(AppearancePanel panel, String profileName) {
        JComboBox<String> combo = panel.getProfileComboBox();
        ListCellRenderer<? super String> renderer = onEdtGet(combo::getRenderer);
        return onEdtGet(() -> ((JLabel) renderer.getListCellRendererComponent(
                new JList<>(new String[] { profileName }), profileName, 0, false, false)).getText());
    }

    private static int renderedProfileFontStyle(AppearancePanel panel, String profileName) {
        JComboBox<String> combo = panel.getProfileComboBox();
        ListCellRenderer<? super String> renderer = onEdtGet(combo::getRenderer);
        return onEdtGet(() -> ((JLabel) renderer.getListCellRendererComponent(
                new JList<>(new String[] { profileName }), profileName, 0, false, false)).getFont().getStyle());
    }

    private static void changeGlobalFont(AppearancePanel panel, String family) throws Exception {
        FlatLafPanel themePanel = findFlatLafPanel(panel);
        assertNotNull(themePanel, "the appearance editor contains the theme/font panel");
        Method applyFont = FlatLafPanel.class.getDeclaredMethod("applyFont", String.class, Component.class,
                boolean.class);
        applyFont.setAccessible(true);
        onEdt(() -> {
            try {
                applyFont.invoke(themePanel, family, null, false);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Failed to apply the test font", e);
            }
        });
    }

    private static FlatLafPanel findFlatLafPanel(Container root) {
        for (Component component : root.getComponents()) {
            if (component instanceof FlatLafPanel panel) {
                return panel;
            }
            if (component instanceof Container container) {
                FlatLafPanel found = findFlatLafPanel(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JTabbedPane findTabbedPane(Container root) {
        for (Component component : root.getComponents()) {
            if (component instanceof JTabbedPane tabs) {
                return tabs;
            }
            if (component instanceof Container container) {
                JTabbedPane found = findTabbedPane(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("the copy dialog offers the virtual (default) entry as a copy source")
    void copySourceListIncludesDefaultEntry() {
        AppearancePanel panel = newAppearancePanel();
        List<String> sources = onEdtGet(panel::copySourceProfiles);
        assertTrue(sources.contains(AppearancePanel.DEFAULT_PROFILE_NAME),
                "the (default) entry is offered as a copy source");
    }

    @Test
    @DisplayName("the 'Reset to Saved' button is present with its icon, enabled on a file-backed profile and on (default)")
    void resetSavedButtonPresentStyledAndEnabledCorrectly() throws Exception {
        String target = "zz-appearance-reset-saved-" + System.nanoTime();
        byte[] originalSettings = backupSettings();
        try {
            writeProfileFixture(target);
            writeSettingsFixture(target); // the combo starts on the (file-backed) target profile
            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            assertEquals(target, onEdtGet(combo::getSelectedItem),
                    "the combo starts on the file-backed target profile");

            JButton resetSaved = findButtonByTooltip(panel, "Reset to Saved");
            assertNotNull(resetSaved, "the toolbar carries the 'Reset to Saved' button");
            assertNotNull(resetSaved.getIcon(), "the 'Reset to Saved' button carries its icon");
            assertTrue(onEdtGet(resetSaved::isEnabled),
                    "'Reset to Saved' is enabled on a file-backed profile");

            // Switch to the (default) baseline: the button stays ENABLED — on it
            // Reset to Saved plays the role of Reset to Default (no on-disk file).
            onEdt(() -> combo.setSelectedItem(AppearancePanel.DEFAULT_PROFILE_NAME));
            assertTrue(onEdtGet(resetSaved::isEnabled),
                    "'Reset to Saved' is enabled on the (default) baseline");
        } finally {
            restoreSettings(originalSettings);
            deleteProfileFixture(target);
        }
    }

    @Test
    @DisplayName("'Reset to Saved' discards the profile's in-memory unsaved state and reloads it from disk")
    void resetSavedDiscardsInMemoryStateAndReloadsFromDisk() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        String target = "zz-appearance-reset-discard-" + System.nanoTime();
        byte[] originalSettings = backupSettings();
        javax.swing.LookAndFeel previousLaf = withFlatLaf();
        onEdt(() -> {
            AppearanceModule.updateCommonFontKeys(null);
            AppearanceModule.updateCommonConsoleFontKeys(null);
        });
        try {
            // The target profile's DISK state is FlatDark.
            writeProfileFixture(target);
            writeSettingsFixture(target);
            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            assertEquals(target, onEdtGet(combo::getSelectedItem),
                    "the combo starts on the file-backed target profile");

            // An UNSAVED theme change (the disk state is FlatDark).
            onEdt(() -> {
                try {
                    UIManager.setLookAndFeel(FlatLightLaf.class.getName());
                } catch (Exception e) {
                    throw new AssertionError("Failed to switch to the FlatLight theme", e);
                }
            });
            // The target profile is dirty (the unsaved FlatLight change).
            ListCellRenderer<? super String> renderer = onEdtGet(combo::getRenderer);
            @SuppressWarnings("unchecked")
            JLabel dirtyCell = onEdtGet(() -> (JLabel) renderer.getListCellRendererComponent(
                    new JList<>(new String[] { target }), target, 0, false, false));
            assertEquals(target + " *", dirtyCell.getText(),
                    "the profile is dirty (the unsaved change) before Reset to Saved");

            // Reset to Saved: the in-memory state is discarded and the disk state (FlatDark) is reloaded.
            JButton resetSaved = findButtonByTooltip(panel, "Reset to Saved");
            onEdt(resetSaved::doClick);
            onEdt(() -> {
                assertEquals(FlatDarkLaf.class.getName(),
                        UIManager.getLookAndFeel().getClass().getName(),
                        "Reset to Saved reloads the disk state (FlatDark)");
            });
            ListCellRenderer<? super String> cleanRenderer = onEdtGet(combo::getRenderer);
            @SuppressWarnings("unchecked")
            JLabel cleanCell = onEdtGet(() -> (JLabel) cleanRenderer.getListCellRendererComponent(
                    new JList<>(new String[] { target }), target, 0, false, false));
            assertEquals(target, cleanCell.getText(),
                    "the profile is clean (no star) after Reset to Saved");
        } finally {
            restoreLaf(previousLaf);
            restoreSettings(originalSettings);
            deleteProfileFixture(target);
        }
    }

    @Test
    @DisplayName("'Reset to Saved' on the (default) baseline plays the role of 'Reset to Default'")
    void resetSavedOnDefaultBaselinePlaysTheRoleOfResetToDefault() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        byte[] originalSettings = backupSettings();
        javax.swing.LookAndFeel previousLaf = withFlatLaf();
        onEdt(() -> {
            AppearanceModule.updateCommonFontKeys(null);
            AppearanceModule.updateCommonConsoleFontKeys(null);
        });
        try {
            writeSettingsFixture(AppearancePanel.DEFAULT_PROFILE_NAME);
            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, onEdtGet(combo::getSelectedItem),
                    "the combo starts on the (default) baseline");

            JButton resetSaved = findButtonByTooltip(panel, "Reset to Saved");
            assertNotNull(resetSaved, "the toolbar carries the 'Reset to Saved' button");
            assertTrue(onEdtGet(resetSaved::isEnabled),
                    "'Reset to Saved' is enabled on the (default) baseline");

            // An unsaved theme change on the (default) baseline.
            onEdt(() -> {
                try {
                    UIManager.setLookAndFeel(FlatLightLaf.class.getName());
                } catch (Exception e) {
                    throw new AssertionError("Failed to switch to the FlatLight theme", e);
                }
            });

            // Reset to Saved on (default): the same role as Reset to Default — the
            // editor falls back to the built-in L0 baseline (FlatDark theme).
            onEdt(resetSaved::doClick);
            onEdt(() -> assertEquals(FlatDarkLaf.class.getName(),
                    UIManager.getLookAndFeel().getClass().getName(),
                    "Reset to Saved on (default) restores the built-in default theme"));
        } finally {
            restoreLaf(previousLaf);
            restoreSettings(originalSettings);
        }
    }

    /** Recursively finds a toolbar button whose tooltip contains the given marker. */
    private static JButton findButtonByTooltip(Container root, String tooltipMarker) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton b
                    && b.getToolTipText() != null
                    && b.getToolTipText().contains(tooltipMarker)) {
                return b;
            }
            if (c instanceof Container container) {
                JButton found = findButtonByTooltip(container, tooltipMarker);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * The Log4j2 context the SLF4J binding (log4j-slf4j2-impl) resolved to in
     * this JVM. 2.26.1 keeps it behind the protected
     * {@code Log4jLoggerFactory.getContext()}, so it is read through reflection
     * from the provider's logger factory (the same context every SLF4J logger
     * in this process logs through, regardless of any ContextFactory swap a
     * test may have performed).
     */
    private static LoggerContext slf4jBindingContext() {
        try {
            Object factory = org.slf4j.LoggerFactory.getILoggerFactory();
            java.lang.reflect.Method m = factory.getClass().getDeclaredMethod("getContext");
            m.setAccessible(true);
            return (LoggerContext) m.invoke(factory);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(
                    "the SLF4J provider must be log4j-slf4j2-impl (protected getContext) to capture events", e);
        }
    }

    private static final Path APPEARANCE_PROFILE_DIR = Path.of("conf", "appearance", "profiles");

    /**
     * Reads the persisted {@code appearance.startupProfile} pointer from the app
     * settings file (null when the file or the key is absent) — the disk SSOT the
     * startup-assignment toggle writes.
     */
    private static String persistedStartupProfile() {
        try {
            if (!Files.exists(GUI_SETTINGS_PATH)) {
                return null;
            }
            try (BufferedReader reader = Files.newBufferedReader(GUI_SETTINGS_PATH, StandardCharsets.UTF_8)) {
                JsonObject settings = JsonParser.parseReader(reader).getAsJsonObject();
                if (settings.has("appearance") && settings.get("appearance").isJsonObject()) {
                    JsonObject appearance = settings.getAsJsonObject("appearance");
                    if (appearance.has("startupProfile") && appearance.get("startupProfile").isJsonPrimitive()) {
                        return appearance.get("startupProfile").getAsString();
                    }
                }
            }
        } catch (Exception ignored) {
            // best-effort read of the test fixture
        }
        return null;
    }

    /** The index of the given item in the combo's model (JComboBox has no indexOf). */
    private static int indexOfItem(JComboBox<String> combo, String item) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (item.equals(combo.getItemAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** A press + release + click on the popup's list (the L&F's and the panel's handlers all see it). */
    private static void clickListRow(JList<?> list, int x, int y) {
        long when = System.currentTimeMillis();
        onEdt(() -> {
            list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_PRESSED, when, 0, x, y, 1, false));
            list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_RELEASED, when, 0, x, y, 1, false));
            list.dispatchEvent(new java.awt.event.MouseEvent(list, java.awt.event.MouseEvent.MOUSE_CLICKED, when, 0, x, y, 1, false));
        });
    }

    /** A press + release + click at (x, y) on the collapsed profile combo. */
    private static void clickCollapsedCombo(JComboBox<String> combo, int x, int y) {
        long when = System.currentTimeMillis();
        onEdt(() -> {
            combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_PRESSED, when, 0, x, y, 1, false));
            combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_RELEASED, when, 0, x, y, 1, false));
            combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_CLICKED, when, 0, x, y, 1, false));
        });
    }

    /**
     * Installs FlatLaf for the duration of a test (the profile combo's check-icon
     * popup is a FlatLaf {@code ComboPopup}, reached through the UI delegate's
     * accessible child) and returns the previous L&F to restore.
     */
    private static javax.swing.LookAndFeel withFlatLaf() {
        javax.swing.LookAndFeel previous = onEdtGet(UIManager::getLookAndFeel);
        onEdt(() -> {
            try {
                UIManager.setLookAndFeel(new FlatDarkLaf());
            } catch (Exception e) {
                throw new AssertionError("Failed to install FlatLaf for the test", e);
            }
        });
        return previous;
    }

    /** Restores a previous L&F (best-effort). */
    private static void restoreLaf(javax.swing.LookAndFeel previous) {
        onEdt(() -> {
            try {
                UIManager.setLookAndFeel(previous);
            } catch (Exception ignored) {
                // best-effort restore
            }
        });
    }

    /** Backs up the real app settings file (null when it does not exist). */
    private static byte[] backupSettings() throws java.io.IOException {
        return Files.exists(GUI_SETTINGS_PATH) ? Files.readAllBytes(GUI_SETTINGS_PATH) : null;
    }

    /** Restores the app settings file to its backed-up state (deletes it when it did not exist). */
    private static void restoreSettings(byte[] original) {
        try {
            if (original != null) {
                Files.write(GUI_SETTINGS_PATH, original);
            } else {
                Files.deleteIfExists(GUI_SETTINGS_PATH);
            }
        } catch (Exception ignored) {
            // best-effort restore
        }
    }

    /** Writes a settings fixture pinning {@code appearance.startupProfile} to the given name. */
    private static void writeSettingsFixture(String startupProfile) throws java.io.IOException {
        if (Files.notExists(GUI_SETTINGS_PATH.getParent())) {
            Files.createDirectories(GUI_SETTINGS_PATH.getParent());
        }
        Files.writeString(GUI_SETTINGS_PATH,
                "{\n  \"appearance\": { \"startupProfile\": \"%s\" }\n}".formatted(startupProfile),
                StandardCharsets.UTF_8);
    }

    /** Writes a minimal fixture appearance profile file (creating the dir when needed). */
    private static void writeProfileFixture(String name) throws java.io.IOException {
        if (Files.notExists(APPEARANCE_PROFILE_DIR)) {
            Files.createDirectories(APPEARANCE_PROFILE_DIR);
        }
        Files.writeString(APPEARANCE_PROFILE_DIR.resolve(name + ".properties"),
                "theme.class=com.formdev.flatlaf.FlatDarkLaf\n", StandardCharsets.UTF_8);
    }

    /** Deletes a fixture appearance profile file (best-effort). */
    private static void deleteProfileFixture(String name) {
        try {
            Files.deleteIfExists(APPEARANCE_PROFILE_DIR.resolve(name + ".properties"));
        } catch (Exception ignored) {
            // best-effort cleanup
        }
    }

    @Test
    @DisplayName("the profile menu's icon zone toggles the startup assignment WITHOUT changing the selection (R3, R4, D1a)")
    void iconClickTogglesStartupAssignmentWithoutChangingSelection() throws Exception {
        String target = "zz-appearance-icon-target-" + System.nanoTime();
        String other = "zz-appearance-icon-other-" + System.nanoTime();
        byte[] originalSettings = backupSettings();
        javax.swing.LookAndFeel previousLaf = withFlatLaf();
        try {
            writeProfileFixture(target);
            writeProfileFixture(other);
            writeSettingsFixture(AppearancePanel.DEFAULT_PROFILE_NAME);

            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            String initialSelection = onEdtGet(() -> (String) combo.getSelectedItem());
            assertNotNull(initialSelection, "the combo has a selected profile after construction");
            assertNotEquals(-1, indexOfItem(combo, target), "the fixture target profile is listed");
            assertNotEquals(-1, indexOfItem(combo, other), "the fixture other profile is listed");
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, persistedStartupProfile(),
                    "the initial assignment is the built-in (default)");

            // The click handling is bound in the constructor (no L&F change in the test).
            final JList<?>[] listHolder = new JList<?>[1];
            onEdt(() -> {
                JList<?> list = panel.getBoundAssignmentIconClickList();
                assertNotNull(list, "the popup list must be reachable for the app's L&F");
                // a laid-out size (tall enough for every row) so the list's
                // locationToIndex works headless
                list.setSize(200, 10000);
                listHolder[0] = list;
            });
            JList<?> list = listHolder[0];

            int targetRow = indexOfItem(combo, target);
            int iconX = list.getInsets().left + 5; // inside the icon zone (<= 20 px)
            java.awt.Rectangle targetBounds = onEdtGet(() -> list.getCellBounds(targetRow, targetRow));
            assertNotNull(targetBounds, "the popup list must lay out the rows after setSize");
            int y = targetBounds.y + targetBounds.height / 2;

            // A press INSIDE the icon zone ASSIGNS the clicked (target) profile—…
            clickListRow(list, iconX, y);
            assertEquals(target, persistedStartupProfile(),
                    "the icon click records the startup assignment in the SSOT");
            assertEquals(initialSelection, onEdtGet(combo::getSelectedItem),
                    "the icon click does NOT change the profile selection");

            // —…and a second icon click UNASSIGNS it (back to the built-in (default)).
            clickListRow(list, iconX, y);
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, persistedStartupProfile(),
                    "the second icon click clears the assignment (back to (default))");
            assertEquals(initialSelection, onEdtGet(combo::getSelectedItem),
                    "removing the assignment does not change the profile selection either");

            // A click on the row's NAME (outside the icon zone) does not touch the assignment.
            clickListRow(list, list.getInsets().left + 100, y);
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, persistedStartupProfile(),
                    "a click on the profile name (outside the icon zone) does not touch the assignment");
            assertEquals(initialSelection, onEdtGet(combo::getSelectedItem),
                    "a name click (outside the icon zone) does not switch the profile selection");
        } finally {
            restoreLaf(previousLaf);
            restoreSettings(originalSettings);
            deleteProfileFixture(target);
            deleteProfileFixture(other);
        }
    }

    @Test
    @DisplayName("the collapsed profile combo's icon zone toggles the selected profile's startup assignment without opening the dropdown")
    void collapsedComboIconZoneTogglesSelectedAssignment() throws Exception {
        String target = "zz-appearance-collapsed-target-" + System.nanoTime();
        byte[] originalSettings = backupSettings();
        javax.swing.LookAndFeel previousLaf = withFlatLaf();
        try {
            writeProfileFixture(target);
            writeSettingsFixture(target); // start with the target assigned (the combo starts on it)

            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            assertEquals(target, onEdtGet(combo::getSelectedItem),
                    "the combo starts on the assigned (target) profile");
            assertEquals(target, persistedStartupProfile(), "the initial assignment is the target profile");

            // The collapsed-combo toggle is bound by the constructor; re-bind
            // explicitly so the test also proves the re-bind is clean (nothing
            // accumulates and the selected profile is what gets toggled).
            onEdt(() -> panel.bindCollapsedComboIconToggle(combo));

            int iconX = combo.getInsets().left + 5; // inside the icon zone (<= 20 px)
            int y = 5;

            // A press+click INSIDE the collapsed combo's icon zone toggles the
            // selected profile's assignment (the target is assigned, so it unassigns).
            clickCollapsedCombo(combo, iconX, y);
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, persistedStartupProfile(),
                    "the collapsed icon click clears the assignment (back to (default))");
            assertEquals(target, onEdtGet(combo::getSelectedItem),
                    "the collapsed icon click does NOT change the profile selection");
            assertFalse(onEdtGet(combo::isPopupVisible),
                    "a click on the collapsed combo's icon zone must NOT open the dropdown");

            // A second collapsed icon click re-assigns the (still selected) target profile.
            clickCollapsedCombo(combo, iconX, y);
            assertEquals(target, persistedStartupProfile(),
                    "the second collapsed icon click re-assigns the selected profile");
            assertEquals(target, onEdtGet(combo::getSelectedItem),
                    "re-assigning does not change the profile selection either");
            assertFalse(onEdtGet(combo::isPopupVisible),
                    "a second click on the collapsed combo's icon zone must NOT open the dropdown");
        } finally {
            restoreLaf(previousLaf);
            restoreSettings(originalSettings);
            deleteProfileFixture(target);
        }
    }

    @Test
    @DisplayName("the collapsed combo's icon zone stays inert after a profile switch re-installs the combo's UI")
    void collapsedIconZoneStaysInertAfterProfileSwitchUiReinstall() throws Exception {
        String target = "zz-appearance-uireinstall-target-" + System.nanoTime();
        byte[] originalSettings = backupSettings();
        javax.swing.LookAndFeel previousLaf = withFlatLaf();
        try {
            writeProfileFixture(target);
            writeSettingsFixture(target); // the combo starts on the (assigned) target profile

            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            assertEquals(target, onEdtGet(combo::getSelectedItem),
                    "the combo starts on the assigned (target) profile");
            onEdt(() -> panel.bindCollapsedComboIconToggle(combo));

            // Baseline: with the constructor's icon-zone wrapper in place, the combo's
            // sole mouse listener is that wrapper (the combo's own UI mouse listener is
            // wrapped, not registered directly on the combo).
            int preRefreshListenerCount = onEdtGet(combo::getMouseListeners).length;

            // Simulate a profile switch's UI refresh: a DIFFERENT theme gives the combo a
            // fresh UI instance, and updateComponentTreeUI re-installs it - exactly what
            // performLoadProfileNow -> AppearanceModule.updateAllUIs does. The fresh UI
            // adds its OWN mouse listener(s) directly on the combo. Without the fix, that
            // raw listener opens the dropdown on ANY press - including the left check-icon
            // zone - bypassing the stale constructor wrapper (which cannot stop a listener
            // it never wrapped). The combo's updateUI override re-wraps the fresh listener
            // so the collapsed icon zone stays inert.
            onEdt(() -> {
                try {
                    UIManager.setLookAndFeel(new FlatLightLaf());
                } catch (Exception e) {
                    throw new AssertionError("Failed to switch to the FlatLight theme", e);
                }
                SwingUtilities.updateComponentTreeUI(panel);
            });

            // The refresh must not leak the fresh UI's raw mouse listener(s) onto the
            // combo: they are re-wrapped by the icon-zone handler, so the combo's mouse
            // listener set returns to the pre-refresh baseline (just the wrapper). A raw
            // UI listener left behind is exactly what re-opens the dropdown over the icon
            // zone. (The dropdown itself cannot be observed headlessly - a synthetic
            // press does not make the popup "visible" - so this listener count is the
            // regression guard.)
            int afterRefreshListenerCount = onEdtGet(combo::getMouseListeners).length;
            assertEquals(preRefreshListenerCount, afterRefreshListenerCount,
                    "a profile switch's UI refresh must re-wrap the combo's fresh UI mouse "
                            + "listener (no raw UI listener left to re-open the dropdown over the "
                            + "check-icon zone); combo mouse listeners: "
                            + afterRefreshListenerCount + " vs baseline " + preRefreshListenerCount);

            // The icon zone is still live: a press over it toggles the assignment without
            // changing the selection.
            int iconX = combo.getInsets().left + 5; // inside the icon zone (<= 20 px)
            clickCollapsedCombo(combo, iconX, 5);
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, persistedStartupProfile(),
                    "the icon click still toggles the startup assignment (target unassigns)");
            assertEquals(target, onEdtGet(combo::getSelectedItem),
                    "the icon click does NOT change the profile selection");
        } finally {
            restoreLaf(previousLaf);
            restoreSettings(originalSettings);
            deleteProfileFixture(target);
        }
    }

    @Test
    @DisplayName("clicking the (default) profile's icon zone DELETES the current assignment (back to (default)) without changing the selection")
    void defaultIconClickDeletesCurrentAssignment() throws Exception {
        String target = "zz-appearance-default-icon-target-" + System.nanoTime();
        byte[] originalSettings = backupSettings();
        javax.swing.LookAndFeel previousLaf = withFlatLaf();
        try {
            writeProfileFixture(target);
            writeSettingsFixture(target); // start with the target assigned (the combo starts on it)

            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            String initialSelection = onEdtGet(() -> (String) combo.getSelectedItem());
            assertNotNull(initialSelection, "the combo has a selected profile after construction");
            assertEquals(target, persistedStartupProfile(), "the initial assignment is the target profile");

            final JList<?>[] listHolder = new JList<?>[1];
            onEdt(() -> {
                JList<?> list = panel.getBoundAssignmentIconClickList();
                assertNotNull(list, "the popup list must be reachable for the app's L&F");
                // a laid-out size (tall enough for every row) so the list's
                // locationToIndex works headless
                list.setSize(200, 10000);
                listHolder[0] = list;
            });
            JList<?> list = listHolder[0];

            int defaultRow = indexOfItem(combo, AppearancePanel.DEFAULT_PROFILE_NAME);
            assertNotEquals(-1, defaultRow, "the (default) profile is listed");
            int iconX = list.getInsets().left + 5; // inside the icon zone (<= 20 px)
            java.awt.Rectangle defaultBounds = onEdtGet(() -> list.getCellBounds(defaultRow, defaultRow));
            assertNotNull(defaultBounds, "the popup list must lay out the rows after setSize");
            int y = defaultBounds.y + defaultBounds.height / 2;

            // A press INSIDE the (default) row's icon zone DELETES the current
            // (target) assignment — the app then starts with the built-in (default).
            clickListRow(list, iconX, y);
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, persistedStartupProfile(),
                    "the (default) icon click deletes the current assignment (back to (default))");
            assertEquals(initialSelection, onEdtGet(combo::getSelectedItem),
                    "the (default) icon click does NOT change the profile selection");
        } finally {
            restoreLaf(previousLaf);
            restoreSettings(originalSettings);
            deleteProfileFixture(target);
        }
    }

    @Test
    @DisplayName("the help dialog explains the profile-row cues in the Color / Sign / Text-type legend groups and the storage location")
    void profileHelpExplainsTheRowCuesAndStorage() {
        AppearancePanel panel = newAppearancePanel();
        JPanel content = onEdtGet(panel::buildProfileHelpContent);
        List<String> texts = onEdtGet(() -> labelTexts(content));
        String all = String.join("\n", texts).toLowerCase();
        assertTrue(all.contains("color descriptions"), "the Color descriptions group is present: " + all);
        assertTrue(all.contains("sign descriptions"), "the Sign descriptions group is present: " + all);
        assertTrue(all.contains("text types"), "the Text types group is present: " + all);
        assertTrue(all.contains("applied"), "the applied (color) cue is explained: " + all);
        assertTrue(all.contains("selected") && all.contains("not currently applied"),
                "the selected-but-not-applied color cue is explained: " + all);
        assertFalse(all.contains("auto-applied"), "the applied cue is not described as auto-applied: " + all);
        assertTrue(all.contains("assigned"), "the assignment (sign) cue is explained: " + all);
        assertTrue(all.contains("bold"), "the initially-loaded (bold) cue is explained: " + all);
        assertTrue(all.contains("italic"), "the (default) (italic) cue is explained: " + all);
        assertTrue(all.contains("<i>(default)</i>"),
                "the (default) profile NAME is painted italic in the popup: " + all);
        assertTrue(all.contains("unsaved changes"), "the trailing-asterisk cue is explained: " + all);
        assertTrue(all.contains(".properties") && all.contains("conf/appearance/profiles"),
                "the storage location is documented: " + all);

        // The style samples must be REAL <html> labels: a plain label paints its tags
        // literally ("<b>Bold</b>" shows the angle brackets) — no text may START with a
        // raw (un-rendered) <b>/<i> tag.
        for (String t : texts) {
            assertFalse(t != null && (t.startsWith("<b>") || t.startsWith("<i>")),
                    "a label starts with a raw, un-rendered tag: " + t);
        }

        // The two big sections now sit in side-by-side tabs (to keep the dialog short);
        // the storage note stays below the tabs. Verify the tabbed structure.
        javax.swing.JTabbedPane tabs = null;
        for (Component c : content.getComponents()) {
            if (c instanceof javax.swing.JTabbedPane t) {
                tabs = t;
                break;
            }
        }
        assertNotNull(tabs, "the two big sections sit in a tabbed pane (shorter dialog)");
        assertEquals(2, tabs.getTabCount(), "exactly two sections: toolbar actions + reading legend");
        assertEquals("Toolbar actions", tabs.getTitleAt(0), "first tab title");
        assertEquals("Reading the profile list", tabs.getTitleAt(1), "second tab title");

        // The "Color descriptions" group heading (inside the Reading tab) uses the L&F's
        // NORMAL text color, not the gray help accent.
        JLabel colorHeading = findLabel(tabs.getComponentAt(1), "Color descriptions");
        assertNotNull(colorHeading, "the 'Color descriptions' group heading is present in the Reading tab");
        assertEquals(UIManager.getColor("Label.foreground"), colorHeading.getForeground(),
                "section headings use the L&F's normal label foreground color, not the gray help accent");

        // The storage note sits BELOW the tabs (a top-level component after the tabbed pane).
        Component[] comps = content.getComponents();
        int tabsIndex = -1;
        for (int i = 0; i < comps.length; i++) {
            if (comps[i] == tabs) {
                tabsIndex = i;
                break;
            }
        }
        assertTrue(tabsIndex >= 0 && tabsIndex < comps.length - 1,
                "the storage note follows the tabbed pane");
    }

    @Test
    @DisplayName("the cue legend's glyph columns are uniform: every '—' description starts at the same x")
    void cueLegendGlyphColumnsAreUniform() {
        AppearancePanel panel = newAppearancePanel();
        JPanel content = onEdtGet(panel::buildProfileHelpContent);
        List<Integer> widths = onEdtGet(() -> cueGlyphColumnWidths(content));
        assertFalse(widths.isEmpty(), "the legend carries cue rows");
        int first = widths.get(0);
        for (int w : widths) {
            assertEquals(first, w, "every cue row's glyph column shares one width: " + widths);
        }
    }

    /**
     * @return the glyph-column width of every cue row in the given content (a cue
     *         row is a BorderLayout row whose glyph cell is a JPanel and whose
     *         description is a JLabel — the action rows carry a Box there).
     */
    private static List<Integer> cueGlyphColumnWidths(Component root) {
        List<Integer> widths = new ArrayList<>();
        collectCueGlyphColumnWidths(root, widths);
        return widths;
    }

    private static void collectCueGlyphColumnWidths(Component c, List<Integer> widths) {
        if (c instanceof JPanel row && row.getLayout() instanceof java.awt.BorderLayout
                && row.getComponentCount() == 2
                && row.getComponent(0) instanceof JPanel
                && row.getComponent(1) instanceof JLabel) {
            widths.add(((JPanel) row.getComponent(0)).getPreferredSize().width);
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectCueGlyphColumnWidths(child, widths);
            }
        }
    }

    /** @return the index of the first top-level label whose text contains {@code text} (or -1). */
    private static int labelIndex(Component[] comps, String text) {
        for (int i = 0; i < comps.length; i++) {
            if (comps[i] instanceof JLabel l && l.getText() != null && l.getText().contains(text)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * @return true if the component is a 12px vertical strut (the blank-line separator).
     *         {@code Box.createVerticalStrut} produces a {@code Box.Filler} (NOT a
     *         {@code Box}), so match on the strut's 0x12 preferred size instead.
     */
    private static boolean isBlankLine(Component c) {
        return c.getPreferredSize().equals(new Dimension(0, 12));
    }

    @Test
    @DisplayName("the help content fits the dialog's initial size (no vertical scrollbar; it stays a fallback only)")
    void profileHelpContentFitsWithoutScrollBar() {
        AppearancePanel panel = newAppearancePanel();
        boolean vbarVisible = onEdtGet(() -> {
            JPanel content = panel.buildProfileHelpContent();
            JScrollPane scroll = new JScrollPane(content,
                    JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
            Dimension pref = content.getPreferredSize();
            scroll.setPreferredSize(new Dimension(pref.width, pref.height + 6));
            scroll.setSize(scroll.getPreferredSize());
            scroll.doLayout();
            return scroll.getVerticalScrollBar().isVisible();
        });
        assertFalse(vbarVisible,
                "the content fits the dialog's initial size, so no vertical scrollbar is needed "
                        + "(it stays a fallback only when the dialog is shrunk)");
    }

    @Test
    @DisplayName("shrinking the profile help dialog shows the vertical scrollbar (the content does not squish)")
    void profileHelpDialogScrollsWhenShrunk() {
        AppearancePanel panel = newAppearancePanel();
        JDialog dialog = onEdtGet(panel::buildProfileHelpDialog);
        try {
            // The scroll pane holds the (fixed-width) help content in the dialog's CENTER.
            JScrollPane scroll = onEdtGet(() -> (JScrollPane) dialog.getContentPane().getComponent(0));
            assertFalse(scroll.getVerticalScrollBar().isVisible(),
                    "no vertical scrollbar at the dialog's initial (packed) size");

            // The user's repro: the dialog is shrunk well below the content's height —
            // the BorderLayout hands the scroll pane the remaining (smaller) height.
            onEdt(() -> {
                scroll.setSize(scroll.getWidth(), 200);
                scroll.doLayout();
                // Re-lay out the view INSIDE the viewport (scroll.doLayout only sizes the
                // viewport, not the view), so the view settles at its minimum height.
                scroll.getViewport().doLayout();
            });
            assertTrue(scroll.getVerticalScrollBar().isVisible(),
                    "a shrunk dialog must show the vertical scrollbar (the content is pinned at its "
                            + "preferred size, so the viewport scrolls instead of squishing the rows)");
            assertFalse(scroll.getHorizontalScrollBar().isVisible(),
                    "the vertical scrollbar must not reduce the viewport width enough to force a horizontal scrollbar");
            // The root-cause guard: the view is NOT squished below its preferred (natural)
            // height — it sits at (or above) that height and the viewport scrolls.
            int viewHeight = onEdtGet(() -> scroll.getViewport().getView().getHeight());
            int preferredHeight = onEdtGet(() -> scroll.getViewport().getView().getPreferredSize().height);
            assertTrue(viewHeight >= preferredHeight,
                    "the help content must keep (at least) its preferred height in a shrunk dialog "
                            + "(view=" + viewHeight + ", preferred=" + preferredHeight + ")");
        } finally {
            onEdt(dialog::dispose);
        }
    }

    @Test
    @DisplayName("the profile help dialog has no content frame, symmetric margins, a screen max, and one scrollbar when narrowed")
    void profileHelpDialogFrameMarginsAndHorizontalScroll() {
        AppearancePanel panel = newAppearancePanel();
        JDialog dialog = onEdtGet(panel::buildProfileHelpDialog);
        try {
            JScrollPane scroll = onEdtGet(() -> (JScrollPane) dialog.getContentPane().getComponent(0));
            // No visible frame around the content: the scroll pane carries no border
            // (the L&F's default scroll-pane border would draw a rectangle).
            assertInstanceOf(javax.swing.border.EmptyBorder.class, scroll.getBorder(),
                    "the scroll pane must be borderless (the dialog IS the frame)");
            // Identical left/right margins.
            java.awt.Insets insets = onEdtGet(() -> dialog.getContentPane().getInsets());
            assertEquals(insets.left, insets.right,
                    "the dialog's left and right margins are identical (left=" + insets.left
                            + ", right=" + insets.right + ")");
            // No scrollbar of either kind at the initial (text-defined) size.
            assertFalse(onEdtGet(() -> scroll.getHorizontalScrollBar().isVisible()),
                    "no horizontal scrollbar at the dialog's initial (packed) size");
            assertFalse(onEdtGet(() -> scroll.getVerticalScrollBar().isVisible()),
                    "no vertical scrollbar at the dialog's initial (packed) size");
            // The preferred size is the packed (text) size; the maximum is the screen.
            int initialWidth = onEdtGet(dialog::getWidth);
            assertEquals(java.awt.Toolkit.getDefaultToolkit().getScreenSize().width,
                    onEdtGet(dialog::getMaximumSize).width,
                    "the dialog's maximum width is the screen width (a real cap, not unbounded)");
            assertTrue(dialog.getMaximumSize().width >= initialWidth,
                    "the max size must be at least the packed size");
            assertTrue(dialog.getMinimumSize().width < initialWidth,
                    "the dialog must be narrowable below its packed width (min="
                            + dialog.getMinimumSize().width + ", packed=" + initialWidth + ")");
            int narrow = Math.max(300, initialWidth - 200);
            onEdt(() -> {
                dialog.setSize(narrow, dialog.getHeight());
                dialog.doLayout();
            });
            onEdt(() -> {
            }); // pump the EDT so the viewport resize completes
            // The dialog is never shown in this test, so revalidate() does not post a
            // layout pass — drive the scroll pane and viewport explicitly (a shown dialog
            // gets these passes for free).
            onEdt(() -> {
                scroll.doLayout();
                scroll.getViewport().doLayout();
            });
            onEdt(() -> {
            }); // settle the viewport's updated extent
            onEdt(() -> {
                scroll.doLayout();
                scroll.getViewport().doLayout();
            });
            // Narrowing below the initial content width keeps the rows at their original
            // width and uses the horizontal scrollbar as the width fallback.
            int contentWidth = onEdtGet(scroll.getViewport().getView()::getWidth);
            int minimumContentWidth = onEdtGet(
                    () -> scroll.getViewport().getView().getMinimumSize().width);
            assertEquals(minimumContentWidth, contentWidth,
                    "the content stays at its natural width when the dialog is narrower "
                            + "(content=" + contentWidth + ", dialog=" + narrow + ")");
            assertTrue(onEdtGet(() -> scroll.getHorizontalScrollBar().isVisible()),
                    "a horizontal scrollbar appears when the dialog is narrower than the content");
            assertFalse(onEdtGet(() -> scroll.getVerticalScrollBar().isVisible()),
                    "narrowing must not also bring out a vertical scrollbar");
        } finally {
            onEdt(dialog::dispose);
        }
    }

    @Test
    @DisplayName("resizing the profile help dialog never changes the text wrap width")
    void profileHelpDialogResizingKeepsTextWrapWidth() {
        AppearancePanel panel = newAppearancePanel();
        JDialog dialog = onEdtGet(panel::buildProfileHelpDialog);
        try {
            JScrollPane scroll = onEdtGet(() -> (JScrollPane) dialog.getContentPane().getComponent(0));
            List<String> initialLabels = onEdtGet(() -> labelTexts(scroll.getViewport().getView()));
            int initialWidth = onEdtGet(dialog::getWidth);
            onEdt(() -> {
                dialog.setSize(initialWidth + 200, dialog.getHeight());
                dialog.doLayout();
            });
            onEdt(() -> {
            }); // allow the viewport resize to settle
            onEdt(() -> {
                scroll.doLayout();
                scroll.getViewport().doLayout();
            });
            assertEquals(initialLabels, onEdtGet(() -> labelTexts(scroll.getViewport().getView())),
                    "widening the dialog must not change any help label's wrap width");
            assertFalse(onEdtGet(() -> scroll.getHorizontalScrollBar().isVisible()),
                    "no horizontal scrollbar when the dialog is wider than the content");

            onEdt(() -> {
                dialog.setSize(initialWidth, dialog.getHeight());
                dialog.doLayout();
                scroll.doLayout();
                scroll.getViewport().doLayout();
            });
            onEdt(() -> {
            });
            assertFalse(onEdtGet(() -> scroll.getHorizontalScrollBar().isVisible()),
                    "returning to the initial width must not retain an expanded content width");

            onEdt(() -> {
                dialog.setSize(Math.max(300, initialWidth - 200), dialog.getHeight());
                dialog.doLayout();
                scroll.doLayout();
                scroll.getViewport().doLayout();
            });
            onEdt(() -> {
            });
            assertTrue(onEdtGet(() -> scroll.getHorizontalScrollBar().isVisible()),
                    "the horizontal scrollbar appears only when the viewport is narrower than the fixed content");
        } finally {
            onEdt(dialog::dispose);
        }
    }

    @Test
    @DisplayName("increasing the help dialog height does not stretch gaps between content rows")
    void profileHelpDialogKeepsFixedVerticalSpacingWhenExpanded() {
        AppearancePanel panel = newAppearancePanel();
        JDialog dialog = onEdtGet(panel::buildProfileHelpDialog);
        try {
            JScrollPane scroll = onEdtGet(() -> (JScrollPane) dialog.getContentPane().getComponent(0));
            Container content = onEdtGet(() -> (Container) scroll.getViewport().getView());
            onEdt(() -> {
                scroll.doLayout();
                scroll.getViewport().doLayout();
            });
            List<Rectangle> initialBounds = onEdtGet(() -> directChildBounds(content));
            int expandedHeight = Math.min(dialog.getMaximumSize().height, dialog.getHeight() + 160);
            assertTrue(expandedHeight > dialog.getHeight(), "the test can increase the dialog height");

            onEdt(() -> {
                dialog.setSize(dialog.getWidth(), expandedHeight);
                dialog.doLayout();
                scroll.doLayout();
                scroll.getViewport().doLayout();
            });
            List<Rectangle> expandedBounds = onEdtGet(() -> directChildBounds(content));

            assertEquals(initialBounds, expandedBounds,
                    "content rows and their fixed gaps keep the same bounds when the dialog grows");
        } finally {
            onEdt(dialog::dispose);
        }
    }

    private static List<Rectangle> directChildBounds(Container parent) {
        List<Rectangle> bounds = new ArrayList<>();
        for (Component child : parent.getComponents()) {
            bounds.add(child.getBounds());
        }
        return bounds;
    }

    /** Recursively collects the text of every {@link JLabel} in the tree. */
    private static List<String> labelTexts(Component c) {
        List<String> out = new ArrayList<>();
        if (c instanceof JLabel label) {
            out.add(label.getText());
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                out.addAll(labelTexts(child));
            }
        }
        return out;
    }

    /** Recursively finds a {@link JLabel} whose text contains {@code text} (or {@code null}). */
    private static JLabel findLabel(Component c, String text) {
        if (c instanceof JLabel label && label.getText() != null && label.getText().contains(text)) {
            return label;
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                JLabel found = findLabel(child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Counts the opaque (alpha &gt; 128) pixels of an icon as rendered: the
     * assignment CHECK_CIRCLE is a filled disc (many opaque pixels) while the
     * unassigned CIRCLE_O is a hollow ring (few), so the count distinguishes the
     * two without depending on the palette color or icon-instance identity.
     */
    private static int opaqueIconPixels(javax.swing.Icon icon, Component component) {
        if (icon == null) {
            return 0;
        }
        int w = icon.getIconWidth();
        int h = icon.getIconHeight();
        if (w <= 0 || h <= 0) {
            return 0;
        }
        java.awt.image.BufferedImage image =
                new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = image.createGraphics();
        icon.paintIcon(component, g, 0, 0);
        g.dispose();
        int count = 0;
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                if ((image.getRGB(x, y) >>> 24) > 128) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    @DisplayName("toggling a profile's check refreshes every row: only the assigned profile keeps its check")
    void togglingAProfileRefreshesEveryRowsCheck() throws Exception {
        String first = "zz-appearance-refresh-a-" + System.nanoTime();
        String second = "zz-appearance-refresh-b-" + System.nanoTime();
        byte[] originalSettings = backupSettings();
        javax.swing.LookAndFeel previousLaf = withFlatLaf();
        try {
            writeProfileFixture(first);
            writeProfileFixture(second);
            AppearancePanel panel = newAppearancePanel();
            JComboBox<String> combo = panel.getProfileComboBox();
            JList<?> list = panel.getBoundAssignmentIconClickList();
            assertNotNull(list, "the popup list must be reachable for the app's L&F");
            onEdt(() -> list.setSize(200, 10000));
            onEdt(() -> panel.bindCollapsedComboIconToggle(combo));
            // Make `first` the combo's selected item (the "top selected" row).
            onEdt(() -> combo.setSelectedItem(first));

            int listIconX = list.getInsets().left + 5; // inside the popup icon zone (<= 20 px)
            int secondRow = indexOfItem(combo, second);
            assertNotEquals(-1, secondRow, "the second profile is listed");
            java.awt.Rectangle secondBounds = onEdtGet(() -> list.getCellBounds(secondRow, secondRow));
            assertNotNull(secondBounds, "the popup list must lay out the rows after setSize");
            int secondY = secondBounds.y + secondBounds.height / 2;

            // 1) Assign the LAST item via the popup's check icon.
            clickListRow(list, listIconX, secondY);
            assertEquals(second, persistedStartupProfile(), "the popup icon click assigns the last item");

            // 2) Toggle the SELECTED item (first) via the collapsed combo's icon — the
            //    exact step that used to leave the open popup list with a stale check.
            int comboIconX = combo.getInsets().left + 5;
            clickCollapsedCombo(combo, comboIconX, 5);
            assertEquals(first, persistedStartupProfile(),
                    "the collapsed icon click re-assigns the selected profile");
            assertEquals(first, onEdtGet(combo::getSelectedItem),
                    "the collapsed icon click does not change the selection");

            // Every row re-reads the single assignment: only `first` keeps the filled
            // check; every other row (including the previously-assigned `second` and
            // the (default) baseline) shows the hollow circle.
            final Map<String, Integer> opaque = new java.util.LinkedHashMap<>();
            @SuppressWarnings({"unchecked", "rawtypes"})
            ListCellRenderer renderer = combo.getRenderer();
            onEdt(() -> {
                int size = list.getModel().getSize();
                for (int i = 0; i < size; i++) {
                    String name = (String) list.getModel().getElementAt(i);
                    JLabel cell = (JLabel) renderer.getListCellRendererComponent(list, name, i, false, false);
                    opaque.put(name, opaqueIconPixels(cell.getIcon(), cell));
                }
            });
            int firstCount = opaque.getOrDefault(first, -1);
            Assumptions.assumeTrue(firstCount > 0,
                    "the FontAwesome check icon does not render in this environment");
            opaque.forEach((name, count) -> {
                if (!name.equals(first)) {
                    assertTrue(firstCount > count,
                            "only the assigned profile (" + first + ") keeps its check; "
                                    + name + " rendered " + count + " opaque px vs " + firstCount);
                }
            });
        } finally {
            restoreLaf(previousLaf);
            restoreSettings(originalSettings);
            deleteProfileFixture(first);
            deleteProfileFixture(second);
        }
    }

    static final class TestProvider extends ModuleLoggingProvider {
        @Override
        public ModuleLoggingProfile getProfile() {
            return new ModuleLoggingProfile() {
                @Override
                public String getModuleId() {
                    return "test-mod";
                }

                @Override
                public String getDisplayName() {
                    return "Test Module";
                }

                @Override
                public String getDescription() {
                    return "test provider";
                }

                @Override
                public Map<String, String> getDefaults() {
                    return Map.of("test.level", "INFO");
                }
            };
        }
    }
}
