package application.module.appearance.gui;

import application.module.appearance.gui.laf.FlatLafPrefs;
import application.module.logging.gui.ModuleLoggingProfilePanel;
import application.module.logging.gui.SystemLoggingPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.logging.ModuleLoggingProfile;
import application.utils.logging.ModuleLoggingProvider;
import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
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
 * Tests for {@link AppearancePanel} â€” the profile selector row geometry.
 * <p>
 * Verifies that the profile selector combo sits at the toolbar row's RIGHT
 * end (after the last button) with the SAME gap and the SAME combo sizing as
 * the module logging profile panel's profile selector â€” the two profile
 * selectors must look identical in both panels.
 * </p>
 *
 * <h3>EDT handling</h3>
 * Construction and inspection are pumped on the EDT (the same pattern as
 * {@code LoggingPanelTest}/{@code NodeLoggingPanelTest}).
 */
@DisplayName("AppearancePanel profile selector Tests")
class AppearancePanelTest {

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
            // construction â€” the HelpButton in the toolbar needs it).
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
        // the last (Help) button â€” and the gap between the buttons and the
        // combo is the SAME shared value in both panels.
        int appearanceGap = gapBetweenButtonsAndCombo(appearance, appearanceCombo);
        int loggingGap = gapBetweenButtonsAndCombo(logging, loggingCombo);
        assertEquals(ConfigurationUtils.PROFILE_TOOLBAR_GAP, appearanceGap,
                "the appearance gap between the buttons and the profile combo must be the shared row gap");
        assertEquals(loggingGap, appearanceGap,
                "the button-to-combo gap must be identical in the logging and appearance panels");

        // Same combo PREFERRED (intrinsic) size in both panels: the combo's own size is
        // driven by the shared check/circle cell renderer and the shared 18-char prototype,
        // so the two selectors have the same intrinsic size. The appearance combo's
        // COLLAPSED text is intentionally styled (bold for the launch profile, italic for
        // the default), which changes its intrinsic WIDTH, so to compare the two fairly
        // (icon + prototype + border) both are measured with the same base font. The
        // laid-out width/height are deliberately NOT compared — the toolbar row (MigLayout)
        // and its responsive scroll wrapper stretch and position the combo, so its laid-out
        // size depends on each toolbar's own button row and wrapper insets, which differ
        // slightly between the appearance and the logging panel.
        java.awt.Font sharedBaseFont = javax.swing.UIManager.getFont("ComboBox.font");
        loggingCombo.setFont(sharedBaseFont);
        appearanceCombo.setFont(sharedBaseFont);
        assertEquals(loggingCombo.getPreferredSize(), appearanceCombo.getPreferredSize(),
                "the profile combos must have identical preferred (intrinsic) sizes");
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
    @DisplayName("switching to another profile with an unsaved theme change loads the target DIRECTLY (no intermediate reload of the current profile)")
    void profileSwitchWithUnsavedThemeChangeLoadsTargetDirectly() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display (modal dialog)");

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

            // Capture every profile load: performLoadProfileNow() logs
            // "Loading Look and Feel profile: '<name>'" (SLF4J -> Log4j2). The
            // event sequence is the exact, race-free observable of WHICH
            // profiles were (re)loaded during the switch. The capture appender
            // is attached to the ROOT of the Log4j2 context that the SLF4J
            // binding (log4j-slf4j2-impl) resolved to in this JVM — the single
            // provider context every SLF4J logger in this process logs
            // through, independent of which ContextFactory the test JVM
            // currently holds.
            LoggerContext ctx = slf4jBindingContext();
            LoggerConfig rootConfig = ctx.getConfiguration().getRootLogger();
            Level oldLevel = rootConfig.getLevel();
            rootConfig.setLevel(Level.INFO);
            List<String> loadEvents = Collections.synchronizedList(new ArrayList<>());
            AbstractAppender capture = new AbstractAppender("appearance-switch-capture", null,
                    PatternLayout.createDefaultLayout(), false) {
                @Override
                public void append(LogEvent event) {
                    if (event.getMessage() != null) {
                        String msg = event.getMessage().getFormattedMessage();
                        if (msg.startsWith("Loading Look and Feel profile")) {
                            loadEvents.add(msg);
                        }
                    }
                }
            };
            capture.start();
            rootConfig.addAppender(capture, Level.INFO, null);
            ctx.updateLoggers();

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

            // Auto-answer the "Unsaved Changes" dialog with "Discard"
            // (the modal dialog pumps the EDT, so this Swing timer fires).
            CountDownLatch discarded = new CountDownLatch(1);
            Timer dialogCloser = new Timer(250, e -> {
                for (Window w : Window.getWindows()) {
                    if (w instanceof JDialog dialog && dialog.isShowing()
                            && "Unsaved Changes".equals(dialog.getTitle())) {
                        JButton discard = findButton(dialog, "Discard");
                        if (discard != null) {
                            discard.doClick();
                            discarded.countDown();
                            ((Timer) e.getSource()).stop();
                            return;
                        }
                    }
                }
            });
            dialogCloser.setRepeats(true);
            dialogCloser.start();

            try {
                // Switch to the target profile â€” blocks until the dialog
                // is answered (Discard).
                onEdt(() -> combo.setSelectedItem(TARGET_PROFILE));
                assertTrue(discarded.await(10, TimeUnit.SECONDS),
                        "the unsaved-changes dialog appeared and was answered with Discard");

                // Wait until the target profile's load has started (its
                // log event fires at the very start of the load).
                long deadline = System.currentTimeMillis() + 15_000;
                while (System.currentTimeMillis() < deadline
                        && loadEvents.stream().noneMatch(m -> m.contains("'" + TARGET_PROFILE + "'"))) {
                    Thread.sleep(100);
                }
                Thread.sleep(300); // let any (incorrect) intermediate load event settle
                List<String> events = List.copyOf(loadEvents);

                assertTrue(events.stream().anyMatch(m -> m.contains("'" + TARGET_PROFILE + "'")),
                        "the selected profile was loaded after discarding: " + events);
                assertFalse(events.stream().anyMatch(m -> m.contains("'" + SOURCE_PROFILE + "'")),
                        "the source profile must NOT be reloaded before the switch "
                                + "(direct switch to the target): " + events);

                onEdt(() -> {
                    assertEquals(FlatLightLaf.class.getName(),
                            UIManager.getLookAndFeel().getClass().getName(),
                            "the target profile's theme is active");
                    assertEquals(TARGET_PROFILE, combo.getSelectedItem(),
                            "the combo shows the target profile");
                });
            } finally {
                dialogCloser.stop();
                rootConfig.removeAppender("appearance-switch-capture");
                rootConfig.setLevel(oldLevel);
                capture.stop();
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
    @DisplayName("the copy dialog offers the virtual (default) entry as a copy source")
    void copySourceListIncludesDefaultEntry() {
        AppearancePanel panel = newAppearancePanel();
        List<String> sources = onEdtGet(panel::copySourceProfiles);
        assertTrue(sources.contains(AppearancePanel.DEFAULT_PROFILE_NAME),
                "the (default) entry is offered as a copy source");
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

            // A press INSIDE the icon zone ASSIGNS the clicked (target) profile…
            clickListRow(list, iconX, y);
            assertEquals(target, persistedStartupProfile(),
                    "the icon click records the startup assignment in the SSOT");
            assertEquals(initialSelection, onEdtGet(combo::getSelectedItem),
                    "the icon click does NOT change the profile selection");

            // …and a second icon click UNASSIGNS it (back to the built-in (default)).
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

            // A second collapsed icon click re-assigns the (still selected) target profile.
            clickCollapsedCombo(combo, iconX, y);
            assertEquals(target, persistedStartupProfile(),
                    "the second collapsed icon click re-assigns the selected profile");
            assertEquals(target, onEdtGet(combo::getSelectedItem),
                    "re-assigning does not change the profile selection either");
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
