package application.module.logging.gui;

import application.api.ModuleContext;
import application.module.appearance.AppearanceModule;
import application.module.appearance.gui.laf.FlatLafPrefs;
import application.module.logging.LoggingProfileRepository;
import application.utils.gui.ComboSearchHighlightRenderer;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.FilteredComboBoxModel;
import application.utils.gui.GuiColors;
import application.utils.gui.HelpDialog;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchPanel;
import application.module.node.gui.ConsoleFilterHeader;
import application.module.node.logging.NodeLoggingProvider;
import application.utils.logging.ModuleLoggingProfile;
import application.utils.logging.ModuleLoggingProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.Timer;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Insets;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * Tests for the core {@link ModuleLoggingProfilePanel} (headless-safe: construction and
 * inspection are pumped on the EDT, mirroring {@code LoggingPanelTest}/{@code NodeLoggingPanelTest}).
 * <p>
 * Verifies the icon-only CRUD toolbar (top, no header text), the search row (profile
 * selector right of the search, above the "Logging Levels" frame), the per-key value-typed
 * editor rows, and the host extension points ({@code setLinkControl}, {@code setApplyHook}).
 * </p>
 */
@DisplayName("ModuleLoggingProfilePanel Tests")
class ModuleLoggingProfilePanelTest {

    @Test
    void nodeEditorPreservesLegacyDatabaseLevels(@TempDir Path temp) throws Exception {
        Path logging = temp.resolve("node").resolve("logging");
        Files.createDirectories(logging);
        Path profile = logging.resolve("legacy.properties");
        Files.writeString(profile, "node.level=INFO\ncom.zaxxer.hikari.level=DEBUG\norg.jooq.level=WARN\n");
        onEdt(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                         mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath("./conf/node/logging")).thenReturn(logging);
                ModuleLoggingProfilePanel panel = new ModuleLoggingProfilePanel(new NodeLoggingProvider());
                assertTrue(panel.selectProfile("legacy"));
                assertNull(editorAfterLabel(panel, "com.zaxxer.hikari.level"));
                assertNull(editorAfterLabel(panel, "org.jooq.level"));
                assertTrue(findAll(panel, JLabel.class).stream().anyMatch(label -> label.isVisible()
                        && label.getText().contains("Configure them under System logging")));
                JComboBox<?> nodeLevel = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "node.level"));
                nodeLevel.setSelectedItem("DEBUG");
                findButtonByTooltip(panel, "Save<br>").doClick();
            }
        });
        Properties saved = new Properties();
        try (var reader = Files.newBufferedReader(profile)) {
            saved.load(reader);
        }
        assertEquals("DEBUG", saved.getProperty("node.level"));
        assertEquals("DEBUG", saved.getProperty("com.zaxxer.hikari.level"));
        assertEquals("WARN", saved.getProperty("org.jooq.level"));
    }

    @Test
    void overwritingNodeProfilePreservesHiddenDatabaseLevels(@TempDir Path temp) throws Exception {
        Path logging = temp.resolve("node").resolve("logging");
        Files.createDirectories(logging);
        Path emptyTarget = logging.resolve("empty-target.properties");
        Path copyTarget = logging.resolve("copy-target.properties");
        Files.writeString(emptyTarget, "com.zaxxer.hikari.level=DEBUG\n");
        Files.writeString(copyTarget, "org.jooq.level=WARN\n");
        onEdt(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                         mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath("./conf/node/logging")).thenReturn(logging);
                ModuleLoggingProfilePanel panel = new ModuleLoggingProfilePanel(new NodeLoggingProvider());
                panel.createProfileFromDefaults("empty-target");
                panel.createProfileFromCurrentState("copy-target");
            }
        });
        Properties empty = new Properties();
        Properties copy = new Properties();
        try (var reader = Files.newBufferedReader(emptyTarget)) {
            empty.load(reader);
        }
        try (var reader = Files.newBufferedReader(copyTarget)) {
            copy.load(reader);
        }
        assertEquals("DEBUG", empty.getProperty("com.zaxxer.hikari.level"));
        assertEquals("WARN", copy.getProperty("org.jooq.level"));
    }

    @Test
    void sharedDatabaseLevelsAreEditedOnlyInSystem(@TempDir Path temp) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display for the warning");
        Path nodeLogging = temp.resolve("node").resolve("logging");
        Path systemLogging = temp.resolve("system").resolve("logging");
        onEdt(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                         mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath("./conf/node/logging"))
                        .thenReturn(nodeLogging);
                paths.when(() -> application.utils.io.PathUtils.resolvePath("./conf/system/logging"))
                        .thenReturn(systemLogging);
                ModuleLoggingProfilePanel node = new ModuleLoggingProfilePanel(new NodeLoggingProvider());
                assertNull(editorAfterLabel(node, "com.zaxxer.hikari.level"));
                assertNull(editorAfterLabel(node, "org.jooq.level"));
                ((JTextField) findKeyCombo(node).getEditor().getEditorComponent())
                        .setText("org.jooq.Constants.level");
                java.util.concurrent.atomic.AtomicBoolean warned = new java.util.concurrent.atomic.AtomicBoolean();
                Timer closer = new Timer(100, event -> {
                    for (Window window : Window.getWindows()) {
                        if (window instanceof JDialog dialog && dialog.isShowing()
                                && "System logging".equals(dialog.getTitle())) {
                            warned.set(true);
                            dialog.dispose();
                        }
                    }
                });
                closer.start();
                try {
                    findButtonByTooltip(node, "Add key").doClick();
                } finally {
                    closer.stop();
                }
                assertTrue(warned.get());
                assertNull(node.editorValueOf("org.jooq.Constants.level"));
                ModuleLoggingProfilePanel system = new ModuleLoggingProfilePanel(
                        new application.module.logging.SystemLoggingProvider());
                assertNotNull(editorAfterLabel(system, "com.zaxxer.hikari.level"));
                assertNotNull(editorAfterLabel(system, "org.jooq.level"));
                ((JTextField) findKeyCombo(system).getEditor().getEditorComponent())
                        .setText("org.jooq.Constants.level");
                findKeyValueInput(system).setText("DEBUG");
                findButtonByTooltip(system, "Add key").doClick();
                assertNotNull(system.editorValueOf("org.jooq.Constants.level"));
            }
        });
    }

    private static void onEdt(Runnable action) {
        try {
            SwingUtilities.invokeAndWait(action);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static ModuleLoggingProfilePanel newPanel() {
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> holder[0] = new ModuleLoggingProfilePanel(new TestProvider()));
        return holder[0];
    }

    private static List<String> allLabels(Container root) {
        List<String> out = new ArrayList<>();
        collectLabels(root, out);
        return out;
    }

    private static void collectLabels(Container c, List<String> out) {
        for (Component child : c.getComponents()) {
            if (child instanceof JLabel) {
                out.add(((JLabel) child).getText());
            }
            if (child instanceof Container) {
                collectLabels((Container) child, out);
            }
        }
    }

    private static JComponent editorAfterLabel(Container root, String label) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JLabel && baseLabelText(label).equals(baseLabelText(((JLabel) child).getText()))
                    && i + 1 < root.getComponentCount()) {
                JComponent next = (JComponent) root.getComponent(i + 1);
                // The editor now sits inside the row's value cell (editor +
                // per-row "Remove key" trash icon) â€” unwrap the cell.
                if (next instanceof Container cell) {
                    for (Component inner : cell.getComponents()) {
                        if (inner instanceof JComboBox || inner instanceof JTextField) {
                            return (JComponent) inner;
                        }
                    }
                }
                return next;
            }
            if (child instanceof Container) {
                JComponent found = editorAfterLabel((Container) child, label);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JButton findButton(Container root, String text) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JButton && text.equals(((JButton) child).getText())) {
                return (JButton) child;
            }
            if (child instanceof Container) {
                JButton found = findButton((Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean hasComponent(Container root, Class<?> type) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (type.isInstance(child)) {
                return true;
            }
            if (child instanceof Container && hasComponent((Container) child, type)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Lays out the (detached) tree recursively: {@code doLayout()} on the
     * component and, recursively, on every child (JDK 25's {@code validate()}
     * does not lay out a detached subtree â€” the BrowserTabViewTest pattern).
     */
    private static void layoutRecursively(Component c) {
        c.doLayout();
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                layoutRecursively(child);
            }
        }
    }

    /** The first JButton whose tooltip contains the given text (may be null). */
    private static JButton findButtonByTooltip(Container root, String part) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JButton button) {
                if (button.getToolTipText() != null && button.getToolTipText().contains(part)) {
                    return button;
                }
            }
            if (child instanceof Container) {
                JButton found = findButtonByTooltip((Container) child, part);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * A row's base label text: with the trailing unsaved star and the
     * "(=...)" initial-value annotation stripped, so a row can be looked up
     * by its plain label regardless of its unsaved / initial-value state.
     */
    private static String baseLabelText(String text) {
        if (text == null) {
            return "";
        }
        int p = text.indexOf(" (=");
        if (p >= 0) {
            text = text.substring(0, p);
        }
        if (text.endsWith(" *")) {
            text = text.substring(0, text.length() - 2);
        }
        return text;
    }

    /** The first JLabel whose base text matches the given text (may be null). */
    private static JLabel findLabel(Container root, String text) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JLabel label && baseLabelText(text).equals(baseLabelText(label.getText()))) {
                return label;
            }
            if (child instanceof Container) {
                JLabel found = findLabel((Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** The texts of every JButton in the tree (depth-first). */
    private static List<String> allButtonTexts(Container root) {
        List<String> out = new ArrayList<>();
        collectButtonTexts(root, out);
        return out;
    }

    private static void collectButtonTexts(Container c, List<String> out) {
        for (int i = 0; i < c.getComponentCount(); i++) {
            Component child = c.getComponent(i);
            if (child instanceof JButton button) {
                out.add(button.getText());
            } else if (child instanceof Container container) {
                collectButtonTexts(container, out);
            }
        }
    }

    private static List<String> allTabTitles(Container root) {
        List<String> out = new ArrayList<>();
        collectTabTitles(root, out);
        return out;
    }

    private static void collectTabTitles(Container c, List<String> out) {
        for (int i = 0; i < c.getComponentCount(); i++) {
            Component child = c.getComponent(i);
            if (child instanceof JTabbedPane tabs) {
                for (int t = 0; t < tabs.getTabCount(); t++) {
                    out.add(tabs.getTitleAt(t));
                }
            } else if (child instanceof Container container) {
                collectTabTitles(container, out);
            }
        }
    }

    /** The first container carrying a TitledBorder with exactly the given title (may be null). */
    private static Container findTitledContainer(Container root, String title) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (!(child instanceof Container container)) {
                continue;
            }
            if (container instanceof JComponent jComponent
                    && jComponent.getBorder() instanceof TitledBorder titled
                    && title.equals(titled.getTitle())) {
                return container;
            }
            Container found = findTitledContainer(container, title);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** The first component of the given type anywhere under {@code root} (may be null). */
    private static <T extends Component> T findFirst(Container root, Class<T> type) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof Container) {
                T found = findFirst((Container) child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Every component of the given type anywhere under {@code root}. */
    private static <T extends Component> List<T> findAll(Container root, Class<T> type) {
        List<T> out = new ArrayList<>();
        collectAll(root, type, out);
        return out;
    }

    private static <T extends Component> void collectAll(Container root, Class<T> type, List<T> out) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                out.add(type.cast(child));
            }
            if (child instanceof Container) {
                collectAll((Container) child, type, out);
            }
        }
    }

    /** The y position of {@code c} relative to {@code root} (walking up the parents). */
    private static int verticalPosition(Container root, Component c) {
        int y = c.getY();
        Component p = c.getParent();
        while (p != null && p != root) {
            y += p.getY();
            p = p.getParent();
        }
        return y;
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

    @Test
    @DisplayName("constructs without a host context; the provider header text is NOT painted")
    void constructsAndShowsNoHeaderText() {
        List<String> labels = allLabels(newPanel());
        assertFalse(labels.contains("Test Module"),
                "the provider display name must not be painted as a header; labels=" + labels);
        assertFalse(labels.contains("test provider"),
                "the provider description must not be painted as a header; labels=" + labels);
        assertTrue(labels.stream().anyMatch(l -> baseLabelText(l).equals("test.level")),
                "the editor rows are present; labels=" + labels);
    }

    @Test
    @DisplayName("renders an editor row for each default key")
    void rendersDefaultRows() {
        List<String> labels = allLabels(newPanel());
        assertTrue(labels.stream().anyMatch(l -> baseLabelText(l).equals("test.level")), "level row present; labels=" + labels);
        assertTrue(labels.stream().anyMatch(l -> baseLabelText(l).equals("test.handler")), "handler row present; labels=" + labels);
    }

    @Test
    @DisplayName("every row label shows its initially loaded value in parentheses (loaded, changed, and reverted)")
    void rowLabelAlwaysShowsInitialValue() {
        ModuleLoggingProfilePanel panel = newPanel();
        // 'test.level' starts at the built-in default 'INFO' (its initial value).
        JComboBox<?> level = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.level"),
                "the level row editor");
        List<String> before = allLabels(panel);
        assertTrue(before.stream().anyMatch(l -> l != null && l.startsWith("test.level") && l.contains("(=INFO)")),
                "a freshly loaded row already shows its initial value in parentheses; labels=" + before);

        onEdt(() -> level.setSelectedItem("DEBUG"));
        List<String> changed = allLabels(panel);
        assertTrue(changed.stream().anyMatch(l -> l != null && l.startsWith("test.level")
                        && l.contains("(=INFO)") && l.endsWith(" *")),
                "a changed row keeps its initial value and carries the unsaved star; labels=" + changed);

        onEdt(() -> level.setSelectedItem("INFO"));
        List<String> restored = allLabels(panel);
        assertTrue(restored.stream().anyMatch(l -> l != null && l.startsWith("test.level") && l.contains("(=INFO)")),
                "reverting to the initial value keeps the initial-value annotation; labels=" + restored);
    }


    @Test
    @DisplayName("level rows are CLASSIC (non-editable) combos over the fixed level list; other rows EDITABLE combos (their baselines)")
    void valueTypedEditors() {
        ModuleLoggingProfilePanel panel = newPanel();
        JComboBox<?> levelEditor = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.level"),
                "a log-level key must use a combo editor");
        assertFalse(levelEditor.isEditable(),
                "the log-level editor is a classic (non-editable) dropdown over the predefined level list");
        assertEquals(6, levelEditor.getItemCount(), "the level dropdown offers the fixed LOG_LEVELS list");
        assertEquals("INFO", String.valueOf(levelEditor.getSelectedItem()),
                "the template row's default level (INFO) is selected");
        JComboBox<?> handlerEditor = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.handler"),
                "a non-level key must use an editable combo too (no plain text field)");
        assertTrue(handlerEditor.isEditable(),
                "the non-level editor is an editable combo (no predefined value list, only the state baselines)");
    }

    @Test
    @DisplayName("the action toolbar offers Apply and Refresh (icon-only, tooltip-driven)")
    void toolbarButtons() {
        ModuleLoggingProfilePanel panel = newPanel();
        JButton apply = findButtonByTooltip(panel, "Apply");
        assertNotNull(apply, "the Apply button (by tooltip) is present");
        assertEquals("", apply.getText(),
                "the function buttons are icon-only (no text label; the tooltip carries the description)");
        assertNotNull(findButtonByTooltip(panel, "Refresh"), "the Refresh button (by tooltip) is present");
    }

    @Test
    @DisplayName("the profile actions are ordered New, Copy, ..., Rename, Save, Save As")
    void profileActionsHaveRequestedOrderAndTooltips() {
        ModuleLoggingProfilePanel panel = newPanel();
        JButton newProfile = findButtonByTooltip(panel, "New Profile<br>");
        JButton copy = findButtonByTooltip(panel, "Copy Configuration<br>");
        JButton rename = findButtonByTooltip(panel, "Rename Profile<br>");
        JButton save = findButtonByTooltip(panel, "Save<br>");
        JButton saveAs = findButtonByTooltip(panel, "Save As<br>");

        assertNotNull(newProfile);
        assertNotNull(copy);
        assertNotNull(rename);
        assertNotNull(save);
        assertNotNull(saveAs);
        assertSame(newProfile.getParent(), copy.getParent());
        assertSame(newProfile.getParent(), rename.getParent());
        assertSame(newProfile.getParent(), save.getParent());
        assertSame(newProfile.getParent(), saveAs.getParent());
        assertTrue(componentIndex(newProfile) < componentIndex(copy));
        assertTrue(componentIndex(copy) < componentIndex(rename));
        // Save As sits immediately after Save (both are save-family actions).
        assertTrue(componentIndex(rename) < componentIndex(save));
        assertTrue(componentIndex(save) < componentIndex(saveAs));
    }

    private static int componentIndex(Component component) {
        Container parent = component.getParent();
        for (int i = 0; i < parent.getComponentCount(); i++) {
            if (parent.getComponent(i) == component) {
                return i;
            }
        }
        throw new AssertionError("component is not present in its parent");
    }

    @Test
    @DisplayName("the top area is laid out: the toolbar row carries the profile selector at its right end, the search row below it")
    void topAreaIsLaidOut() {
        ModuleLoggingProfilePanel panel = newPanel();
        onEdt(() -> {
            panel.enableSearch();
            panel.setSize(900, 600);
            layoutRecursively(panel);
        });
        // The provider title/description text used to sit on top â€” it must be
        // GONE, replaced by the icon-only action toolbar.
        assertNull(findLabel(panel, "Test Module"),
                "the provider title must not be painted (the icon toolbar takes its place)");
        assertNull(findLabel(panel, "test provider"),
                "the provider description must not be painted (the icon toolbar takes its place)");
        // The whole function-button toolbar must actually occupy space.
        JButton apply = findButtonByTooltip(panel, "Apply");
        assertNotNull(apply, "the Apply button is present");
        assertTrue(apply.getWidth() > 0 && apply.getHeight() > 0,
                "the Apply button must be laid out, got " + apply.getWidth() + "x" + apply.getHeight());
        // The profile selector sits on the TOOLBAR row (not the search row):
        // at its RIGHT end, after the last (Help) button, at its fixed width
        // (it must not stretch across the row).
        JComboBox<String> profile = panel.getProfileCombo();
        assertTrue(profile.getWidth() > 0 && profile.getHeight() > 0,
                "the profile combo must be laid out, got " + profile.getWidth() + "x" + profile.getHeight());
        Component search = findFirst(panel, SearchMatchPanel.class);
        assertNotNull(search, "the search box is present after enableSearch");
        JButton help = findButtonByTooltip(panel, "Help");
        assertNotNull(help, "the Help button is present (the toolbar's last button)");
        int profileX = horizontalPosition(panel, profile);
        int helpX = horizontalPosition(panel, help);
        assertTrue(helpX + help.getWidth() <= profileX,
                "the profile selector must sit to the RIGHT of the toolbar buttons (help x=" + helpX
                        + " width=" + help.getWidth() + ", profile x=" + profileX + ")");
        assertTrue(Math.abs(verticalPosition(panel, profile) - verticalPosition(panel, help)) <= 24,
                "the profile selector must sit on the SAME row as the toolbar buttons (profile y="
                        + verticalPosition(panel, profile) + ", buttons y=" + verticalPosition(panel, help) + ")");
        // The gap between the last button and the combo is the shared toolbar
        // row gap (the appearance panel's profile row uses the same value).
        assertEquals(ConfigurationUtils.PROFILE_TOOLBAR_GAP, profileX - (helpX + help.getWidth()),
                "the gap between the toolbar buttons and the profile combo must be the shared row gap");

        // The search row carries the node configuration panel's search-row
        // left margin: the row's FIRST box (the "Show values" filter) starts
        // 10px right of the "Logging Levels" frame (the frame runs flush,
        // like the configuration tab's tab area).
        Container frame = findTitledContainer(panel, "Logging Levels");
        assertNotNull(frame, "the 'Logging Levels' titled frame is present");
        SearchMatchLabel firstRowLabel = findFirst(panel, SearchMatchLabel.class);
        assertNotNull(firstRowLabel, "the logger rows contain a searchable label");
        assertEquals(10, horizontalPosition(panel, firstRowLabel) - horizontalPosition(panel, frame),
                "logger row content must use the same 10px inset as Configuration rows");
        // The former "Profile" titled box (with its "Active:" label) is GONE:
        // the profile selector is a plain combo on the toolbar row above.
        assertNull(findTitledContainer(panel, "Profile"),
                "the former 'Profile' titled box must be gone (the selector is a plain combo on the toolbar row)");
        assertNull(findLabel(panel, "Active:"),
                "the former 'Active:' label must be gone (the selector is a plain combo on the toolbar row)");
        Container firstBox = findTitledContainer(panel, "Show values");
        assertNotNull(firstBox, "the 'Show values' titled box is present (the search row's first box)");
        assertEquals(horizontalPosition(panel, firstBox) - horizontalPosition(panel, frame), 10,
                "the search row's first box must start 10px right of the 'Logger levels' frame (the configuration panel's search-row left margin)");
        // The search-row order: the "Show values" box FIRST and the live
        // search box SECOND (the profile selector left this row — it now
        // sits on the toolbar row above, at the RIGHT end after the buttons).
        assertTrue(horizontalPosition(panel, firstBox) + firstBox.getWidth() <= horizontalPosition(panel, search),
                "the 'Show values' box must sit to the LEFT of the search box (row order: Show values, Search)");
        // Uniform heights: every titled box of the row is stretched to the same height.
        assertEquals(search.getHeight(), firstBox.getHeight(),
                "the search box and the 'Show values' box must have the SAME height");
    }

    @Test
    @DisplayName("the console Show levels filter and logging Show values box share the same left edge and height")
    void consoleAndLoggingFilterBoxesShareGeometry() {
        ModuleLoggingProfilePanel loggingPanel = newPanel();
        ConsoleFilterHeader consoleHeader = new ConsoleFilterHeader(null, false, false);
        onEdt(() -> {
            loggingPanel.setSize(900, 600);
            consoleHeader.setSize(900, 100);
            layoutRecursively(loggingPanel);
            layoutRecursively(consoleHeader);
        });

        Container loggingFilter = findTitledContainer(loggingPanel, "Show values");
        Container consoleFilter = findTitledContainer(consoleHeader, "Show levels");
        assertNotNull(loggingFilter);
        assertNotNull(consoleFilter);
        assertEquals(horizontalPosition(loggingPanel, loggingFilter),
                horizontalPosition(consoleHeader, consoleFilter),
                "the console and logging filter boxes must share the same left margin");
        assertEquals(loggingFilter.getHeight(), consoleFilter.getHeight(),
                "the console and logging filter boxes must have the same height");
    }

    @Test
    @DisplayName("the live row search is ON by default (no enableSearch call needed)")
    void searchIsOnByDefault() {
        ModuleLoggingProfilePanel panel = newPanel();
        assertNotNull(findFirst(panel, SearchMatchPanel.class),
                "the 'Search' box must be present straight after construction (the row search is a core feature)");
        panel.enableSearch(); // idempotent
        assertEquals(1, findAll(panel, SearchMatchPanel.class).size(),
                "enableSearch must not add a second search box (the search is on by default)");
    }

    @Test
    @DisplayName("the 'Show values' row-state filter includes both init states and is on by default")
    void showValuesFilterIsOnByDefault() {
        ModuleLoggingProfilePanel panel = newPanel();
        Container box = findTitledContainer(panel, "Show values");
        assertNotNull(box, "the 'Show values' titled box is present");
        List<JCheckBox> checks = findAll(box, JCheckBox.class);
        assertEquals(6, checks.size(), "the logging panel has four shared states plus both init states");
        assertEquals("Unsaved", checks.get(0).getText());
        assertEquals("Unsaved Applied", checks.get(1).getText());
        assertEquals("Unsaved Init", checks.get(2).getText());
        assertEquals("Saved", checks.get(3).getText());
        assertEquals("Saved Init", checks.get(4).getText());
        assertEquals("Saved Applied", checks.get(5).getText());
        for (JCheckBox check : checks) {
            assertTrue(check.isSelected(), "every state filter is selected by default: " + check.getText());
        }
        assertEquals(GuiColors.getUnsaved(), checks.get(0).getForeground(), "the unsaved box is the unsaved color");
        assertEquals(GuiColors.getUnsavedApplied(), checks.get(1).getForeground(),
                "the unsaved applied box is the unsaved applied color");
        assertEquals(GuiColors.getUnsaved(), checks.get(2).getForeground(),
                "the unsaved init box shares the unsaved color (the init state has no palette color of its own)");
        // The init boxes carry the bold cue (deriveFont replaces the style bits,
        // so the result is exactly BOLD); the plain boxes keep the L&F checkbox
        // font untouched — asserted RELATIVE to the base style (contract A8:
        // some L&F/JDK base fonts are themselves bold).
        Font checkBoxBase = UIManager.getFont("CheckBox.font");
        int checkBoxBaseStyle = checkBoxBase != null ? checkBoxBase.getStyle() : Font.PLAIN;
        assertTrue(checks.get(2).getFont().isBold(),
                "the unsaved init box carries the bold cue — the init state's cue replaces its former palette color");
        assertEquals(GuiColors.getSaved(), checks.get(3).getForeground(), "the saved box is the saved color");
        assertEquals(GuiColors.getSaved(), checks.get(4).getForeground(),
                "the saved init box shares the saved color (the init state has no palette color of its own)");
        assertTrue(checks.get(4).getFont().isBold(),
                "the saved init box carries the bold cue — the init state's cue replaces its former palette color");
        assertEquals(GuiColors.getApplied(), checks.get(5).getForeground(),
                "the saved applied box is the applied color");
        for (JCheckBox plain : new JCheckBox[]{checks.get(0), checks.get(1), checks.get(3), checks.get(5)}) {
            assertEquals(checkBoxBaseStyle, plain.getFont().getStyle(),
                    "the non-init boxes keep the L&F checkbox font (no cue added): " + plain.getText());
        }
        // The dedicated Show values help button carries state details.
        List<JButton> buttons = findAll(box, JButton.class);
        assertEquals(1, buttons.size(), "the 'Show values' box carries the color-legend help button");
        assertEquals("Show values information", buttons.get(0).getToolTipText(),
                "the help button opens the Show values information");
    }

    @Test
    @DisplayName("init-matching states color dropdown values and transition from Saved Init to Unsaved Init")
    void savedInitColorsDropdownBaselineAndTransitionsAfterSave() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "saved-init-dropdown-" + System.nanoTime();
        Properties initial = new Properties();
        initial.setProperty("test.handler", "initial.handler");
        initial.setProperty("test.level", "INFO");
        repo.create("test-mod", name, initial);
        repo.setApplied("test-mod", null);
        try {
            ModuleLoggingProfilePanel panel = newPanel();
            onEdt(() -> panel.getProfileCombo().setSelectedItem(name));
            SearchMatchLabel initLabel = labelWithText(panel, "test.handler");
            assertEquals(GuiColors.getSaved(), initLabel.getForeground(),
                    "untouched saved values that match init but not the applied comparison are Saved Init (the saved color)");
            assertEquals(Font.BOLD, initLabel.getFont().getStyle(),
                    "the Saved Init row label is bold — the init state's cue instead of a dedicated color");

            JTextField editor = rowEditorText(panel, "test.handler");
            assertEquals("<html>Init value: initial.handler<br>Status: Saved Init</html>", editor.getToolTipText(),
                    "the current editor value exposes its state on hover");
            onEdt(() -> editor.setText("edited.handler"));
            onEdt(() -> { });
            SearchMatchLabel editedLabel = labelWithText(panel, "test.handler");
            assertEquals(GuiColors.getUnsaved(), editedLabel.getForeground(),
                    "editing the value makes the row unsaved");
            assertEquals(Font.PLAIN, editedLabel.getFont().getStyle(),
                    "leaving the init state clears the bold cue (plain unsaved)");
            assertEquals("<html>Status: Unsaved</html>", editor.getToolTipText(),
                    "typing refreshes the current-value status tooltip");

            @SuppressWarnings("unchecked")
            ListCellRenderer<Object> renderer =
                    (ListCellRenderer<Object>) ((JComboBox<?>) editorAfterLabel(panel, "test.handler"))
                            .getRenderer();
            Component initOption = renderer.getListCellRendererComponent(
                    new JList<>(), "initial.handler", 0, false, false);
            assertEquals(GuiColors.getSaved(), initOption.getForeground(),
                    "the init value in the dropdown uses the saved color (the init state has no color of its own)");
            assertEquals(Font.BOLD, ((JLabel) initOption).getFont().getStyle(),
                    "the Saved Init dropdown option is bold (the init state's cue)");
            assertEquals("<html>Init value: initial.handler<br>Status: Saved Init</html>", ((JComponent) initOption).getToolTipText(),
                    "the dropdown option exposes its own state on hover");
            assertEquals(new JList<>().getBackground(), initOption.getBackground(),
                    "the Saved Init dropdown option keeps the normal dropdown background");
            JList<String> options = new JList<>();
            Component selectedInitOption = renderer.getListCellRendererComponent(
                    options, "initial.handler", 0, true, false);
            assertEquals(GuiColors.getSaved(), selectedInitOption.getForeground(),
                    "hovering a Saved Init dropdown option preserves the saved state font color");
            assertEquals(options.getSelectionBackground(), selectedInitOption.getBackground(),
                    "hovering keeps the normal selection background");

            onEdt(findButtonByTooltip(panel, "Save<br>")::doClick);
            SearchMatchLabel savedLabel = labelWithText(panel, "test.handler");
            assertEquals(GuiColors.getSaved(), savedLabel.getForeground(),
                    "after saving a changed value, it is Saved rather than Saved Init");
            assertEquals(Font.PLAIN, savedLabel.getFont().getStyle(),
                    "a plain Saved row carries no bold cue (only the init states are bold)");
            assertEquals("<html>Status: Saved</html>", editor.getToolTipText(),
                    "saving updates the editor's status tooltip");

            onEdt(() -> editor.setText("initial.handler"));
            onEdt(() -> { });
            SearchMatchLabel restoredLabel = labelWithText(panel, "test.handler");
            assertEquals(GuiColors.getUnsaved(), restoredLabel.getForeground(),
                    "restoring the init value while saved and applied differ yields Unsaved Init (the unsaved color)");
            assertEquals(Font.BOLD, restoredLabel.getFont().getStyle(),
                    "the Unsaved Init row label is bold (the init state's cue)");
            assertEquals(GuiColors.getUnsaved(), editor.getForeground(),
                    "the editor text uses the unsaved color in the Unsaved Init state");
            assertEquals(Font.BOLD, editor.getFont().getStyle(),
                    "the collapsed editor display is bold in the Unsaved Init state");
            assertEquals("<html>Init value: initial.handler<br>Status: Unsaved Init</html>", editor.getToolTipText(),
                    "restoring the init value updates the editor's status tooltip");
            assertEquals(GuiColors.getUnsaved(),
                    renderer.getListCellRendererComponent(new JList<>(), "initial.handler", 0, false, false)
                            .getForeground(),
                    "the init option uses the unsaved color when it differs from saved/applied");
            assertEquals("<html>Init value: initial.handler<br>Status: Unsaved Init</html>",
                    ((JComponent) renderer.getListCellRendererComponent(
                            new JList<>(), "initial.handler", 0, false, false)).getToolTipText(),
                    "the dropdown option tooltip follows its newly resolved state");
        } finally {
            repo.setApplied("test-mod", null);
            cleanupProfiles(name);
        }
    }

    @Test
    @DisplayName("no-profile host: applied two-state (green applied / yellow not applied) and applied-axis filter")
    void noProfileModeShowsAppliedTwoState() {
        // A dedicated module id so this test's (empty) profile state never
        // pollutes the shared "test-mod" module the other panel tests rely on.
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> holder[0] = new ModuleLoggingProfilePanel(new NoProfileTestProvider()));
        ModuleLoggingProfilePanel panel = holder[0];
        onEdt(() -> {
            // Opt into the no-profile two-state model (as the System / Node
            // host panels do) — the generic full-mode panel keeps the four-state
            // model.
            panel.setNoProfileTwoStateEnabled(true);
            assertTrue(panel.isNoProfileTwoStateMode(),
                    "a host panel with no file-backed profiles is in the no-profile two-state mode");
            assertEquals(0, panel.profileCount(), "no file-backed profiles for the module");
        });
        // The untouched editor shows the L0 defaults, which match the running
        // (L0) baseline -> every row is Applied (green).
        SearchMatchLabel handler = labelWithText(panel, "test.handler");
        assertNotNull(handler, "the test.handler row is rendered");
        assertEquals(GuiColors.getApplied(), handler.getForeground(),
                "an untouched row matches the running baseline -> Applied (green)");
        // Editing the value diverges from the running baseline -> Not applied (yellow).
        JTextField editor = rowEditorText(panel, "test.handler");
        onEdt(() -> editor.setText("not-applied-handler"));
        onEdt(() -> { });
        assertEquals(GuiColors.getUnsaved(), labelWithText(panel, "test.handler").getForeground(),
                "editing the value diverges from the running baseline -> Not applied (yellow)");
        assertEquals("<html>Status: Not applied</html>", editor.getToolTipText(),
                "the no-profile state reads on the applied axis");
        // The "Show values" filter is relabeled to the applied axis.
        List<JCheckBox> boxes = findAll(panel, JCheckBox.class);
        List<String> boxTexts = boxes.stream().map(JCheckBox::getText).toList();
        assertTrue(boxTexts.contains("Applied"), "the Applied checkbox label is set; boxes=" + boxTexts);
        assertTrue(boxTexts.contains("Not applied"), "the Not applied checkbox label is set; boxes=" + boxTexts);
        assertFalse(boxTexts.contains("Saved Applied"),
                "no Saved Applied label in the no-profile mode; boxes=" + boxTexts);
    }

    @Test
    @DisplayName("F7: the two baseline reset buttons load the right baseline and toggle their enable")
    void refreshBaselineButtonsLoadCorrectBaseline() throws Exception {
        ModuleLoggingProfilePanel panel = newPanel();
        String name = "refresh-baseline-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromCurrentState(name));
        try {
            // With a profile selected, "Reset to Saved" is enabled (there is disk
            // content to load).
            assertTrue(findButtonByTooltip(panel, "Reset to Saved<br>").isEnabled(),
                    "Reset to Saved is enabled when a profile is selected");

            // Editing a row drifts the editor from the running applied baseline ->
            // "Reset to Applied" becomes enabled.
            JTextField editor = rowEditorText(panel, "test.handler");
            onEdt(() -> editor.setText("refresh-baseline-drift"));
            onEdt(() -> { });
            assertTrue(findButtonByTooltip(panel, "Reset to Applied<br>").isEnabled(),
                    "Reset to Applied is enabled while a row is not applied");

            // Reset to Applied restores the editor to the running baseline: the
            // drift is gone, so the button disables again and the row reads applied
            // on the applied axis.
            onEdt(findButtonByTooltip(panel, "Reset to Applied<br>")::doClick);
            assertFalse(findButtonByTooltip(panel, "Reset to Applied<br>").isEnabled(),
                    "Reset to Applied is disabled again once every row is applied");

            // Reset to Saved reloads the editor from the saved (on-disk) baseline:
            // the edited value is reverted to the profile's content.
            onEdt(() -> editor.setText("refresh-baseline-drift"));
            onEdt(() -> { });
            onEdt(findButtonByTooltip(panel, "Reset to Saved<br>")::doClick);
            assertEquals("java.util.logging.ConsoleHandler", String.valueOf(editor.getText()),
                    "Reset to Saved reverts the editor to the saved (on-disk) value");
        } finally {
            try {
                new LoggingProfileRepository().delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("createProfileFromCurrentState overwrites an existing profile instead of failing")
    void createProfileFromCurrentStateOverwritesExisting() throws Exception {
        ModuleLoggingProfilePanel panel = newPanel();
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "overwrite-current-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromCurrentState(name));
        try {
            assertTrue(repo.hasProfile("test-mod", name), "the profile exists after creation");
            // Change the editor, then create-profile-from-current-state AGAIN with the
            // same (existing) name: it must OVERWRITE with the current editor state
            // (the Save As confirmation already gated this) instead of throwing a
            // "Failed to create profile" error and leaving the stale content behind.
            JTextField handler = rowEditorText(panel, "test.handler");
            onEdt(() -> handler.setText("overwritten-handler"));
            onEdt(() -> panel.createProfileFromCurrentState(name));
            assertEquals("overwritten-handler",
                    repo.loadProps("test-mod", name).getProperty("test.handler"),
                    "the existing profile is overwritten with the editor's current value");
        } finally {
            try {
                repo.delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("createProfileFromDefaults overwrites an existing profile instead of failing")
    void createProfileFromDefaultsOverwritesExisting() throws Exception {
        ModuleLoggingProfilePanel panel = newPanel();
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "overwrite-defaults-" + System.nanoTime();
        // Seed the existing profile with a non-default value so the overwrite is visible.
        Properties stale = new Properties();
        stale.setProperty("test.handler", "stale-handler");
        repo.create("test-mod", name, stale);
        try {
            // Drift the editor, then New Empty Profile with the same (existing) name:
            // the profile must be reset to the module defaults (overwritten), not the
            // stale value, and not fail with a "Failed to create profile" error.
            onEdt(() -> rowEditorText(panel, "test.handler").setText("drifted-handler"));
            onEdt(() -> panel.createProfileFromDefaults(name));
            assertEquals("java.util.logging.ConsoleHandler",
                    repo.loadProps("test-mod", name).getProperty("test.handler"),
                    "the existing profile is overwritten with the module default value");
        } finally {
            try {
                repo.delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("an editable combo's status tooltip survives an L&F (updateUI) pass")
    void editableComboStatusTooltipSurvivesLafPass() {
        ModuleLoggingProfilePanel panel = newPanel();
        JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.handler"),
                "the non-level row is an editable combo");
        assertTrue(combo.isEditable(), "the non-level rows are editable combos");
        JTextField original = editorTextFieldOf((JComponent) combo.getEditor().getEditorComponent());
        assertNotNull(original, "the editable combo carries an editor text field");
        assertNotNull(original.getToolTipText(), "the editor field starts with the status tooltip");
        assertEquals(combo.getToolTipText(), original.getToolTipText(),
                "the field and the combo carry the same status tooltip");

        // Simulate an L&F / theme update pass: the walk hits the panel first
        // and then its descendants — an editable combo's updateUI() REPLACES
        // its editor text field (FlatLaf), so the tooltip styled onto the old
        // field would be lost (no status tooltip on hover in the profile
        // logging tab).
        onEdt(() -> {
            panel.updateUI();
            updateUiRecursively(panel);
        });
        // Pump the deferred re-style the panel scheduled after the pass.
        onEdt(() -> { });

        JTextField fresh = editorTextFieldOf((JComponent) combo.getEditor().getEditorComponent());
        assertNotNull(fresh, "the editable combo still carries an editor text field");
        assertEquals(combo.getToolTipText(), fresh.getToolTipText(),
                "after the L&F pass the (possibly replaced) editor field carries the same status tooltip");
        assertNotNull(fresh.getToolTipText(), "the status tooltip survives the L&F pass");
        assertTrue(fresh.getToolTipText().contains("Status: "),
                "the surviving tooltip is the status one: " + fresh.getToolTipText());
        if (original != fresh) {
            assertEquals(original.getForeground(), fresh.getForeground(),
                    "the state font color survives on the replaced editor field");
        }
    }

    @Test
    @DisplayName("clicking an editable combo's editor closes its open popup after an L&F pass")
    void editableComboPopupClosesWhenEditorIsClicked() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display (real popup interaction)");
        final String[] originalLaf = new String[1];
        onEdt(() -> {
            originalLaf[0] = UIManager.getLookAndFeel().getClass().getName();
            try {
                UIManager.setLookAndFeel(new com.formdev.flatlaf.FlatDarkLaf());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        ModuleLoggingProfilePanel panel = newPanel();
        final JFrame[] frame = new JFrame[1];
        try {
            onEdt(() -> {
                frame[0] = new JFrame("editable-combo-popup");
                frame[0].setLayout(new BorderLayout());
                frame[0].add(panel, BorderLayout.CENTER);
                frame[0].setSize(1000, 600);
                frame[0].setLocation(0, 0);
                frame[0].setVisible(true);
                frame[0].toFront();
                frame[0].requestFocus();
            });

            JComboBox<?> combo = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.handler"));
            onEdt(() -> {
                panel.updateUI();
                updateUiRecursively(panel);
            });
            onEdt(() -> { });
            JTextField editor = editorTextFieldOf((JComponent) combo.getEditor().getEditorComponent());
            assertNotNull(editor);
            onEdt(() -> {
                frame[0].validate();
                editor.scrollRectToVisible(editor.getBounds());
            });
            assertTrue(editor.isShowing(), "the editable text component is visible before clicking");
            assertTrue(editor.getWidth() > 10, "the editable text component has a clickable width");
            onEdt(combo::showPopup);
            AtomicReference<Boolean> popupVisible = new AtomicReference<>();
            onEdt(() -> popupVisible.set(combo.isPopupVisible()));
            assertTrue(popupVisible.get(), "the combo popup is open before the editor click");

            onEdt(() -> editor.dispatchEvent(new java.awt.event.MouseEvent(editor,
                    java.awt.event.MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                    InputEvent.BUTTON1_DOWN_MASK, editor.getWidth() / 2, editor.getHeight() / 2,
                    1, false, java.awt.event.MouseEvent.BUTTON1)));
            onEdt(() -> popupVisible.set(combo.isPopupVisible()));
            assertFalse(popupVisible.get(), "clicking the editable text area must dismiss the open dropdown");
        } finally {
            if (frame[0] != null) {
                onEdt(() -> frame[0].dispose());
            }
            onEdt(() -> {
                try {
                    UIManager.setLookAndFeel(originalLaf[0]);
                } catch (Exception e) {
                    // Best effort: the next test sets up its own L&F state.
                }
            });
        }
    }

    /** Recursively applies the updateUI() pass an L&F change walks the tree with. */
    private static void updateUiRecursively(JComponent component) {
        component.updateUI();
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (child instanceof JComponent jc) {
                    updateUiRecursively(jc);
                }
            }
        }
    }

    @Test
    @DisplayName("the search sits above logger levels and the add-key section follows the configured rows")
    void searchAboveLoggerLevelsFrame() {
        ModuleLoggingProfilePanel panel = newPanel();
        onEdt(() -> {
            findAddKeyInput(panel).setText("test.extra.level");
            findKeyValueInput(panel).setText("WARN");
            findButtonByTooltip(panel, "Add key").doClick();
            panel.enableSearch();
            panel.setSize(900, 220);
            layoutRecursively(panel);
        });
        Container titled = findTitledContainer(panel, "Logging Levels");
        assertNotNull(titled, "the 'Logging Levels' titled frame is present");
        // The add-key section (the flat "+" — no text button, no "+" character)
        // stays inside the frame but follows the configured level rows.
        JButton addKey = findButtonByTooltip(panel, "Add key");
        assertNotNull(addKey, "the add-key '+' button is present");
        assertTrue(titled.isAncestorOf(addKey),
                "the add-key row must sit INSIDE the 'Logger levels' frame");
        JScrollPane gridScroll = findFirst(titled, JScrollPane.class);
        assertNotNull(gridScroll, "the logger rows and add section must be vertically scrollable");
        // An explicit EMPTY border, not null: FlatLaf ignores null borders and
        // restores its default scroll border (a visible second frame inside
        // the titled panel) on every L&F / theme update.
        EmptyBorder gridBorder = assertInstanceOf(EmptyBorder.class, gridScroll.getBorder(),
                "the scroll pane must use an explicit empty border (a null border is reset by FlatLaf to a visible inner frame)");
        assertEquals(new Insets(0, 0, 0, 0), gridBorder.getBorderInsets(gridScroll),
                "the empty scroll border must not add a second frame inside the outer 'Logger levels' border");
        // A round-trip theme switch (walk away and back): a null border would
        // be replaced by the L&F's default scroll border on the FIRST pass and
        // then PERSIST after switching back (null is only set once at build
        // time, so the borderless state is never restored). The explicit empty
        // border must survive every pass, in both directions.
        onEdt(() -> updateUiRecursively(panel));
        onEdt(() -> updateUiRecursively(panel));
        onEdt(() -> { }); // pump the panel's deferred row re-style
        EmptyBorder gridBorderAfter = assertInstanceOf(EmptyBorder.class, gridScroll.getBorder(),
                "after a theme round-trip the empty scroll border must persist (no inner frame)");
        assertEquals(new Insets(0, 0, 0, 0), gridBorderAfter.getBorderInsets(gridScroll),
                "no inner frame may reappear after switching the theme back");
        assertEquals(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED, gridScroll.getHorizontalScrollBarPolicy(),
                "the logger editor scrolls horizontally when the window is narrowed");
        assertTrue(gridScroll.getVerticalScrollBar().getMaximum()
                        > gridScroll.getVerticalScrollBar().getVisibleAmount(),
                "the short editor viewport must expose a vertical scrollbar for the add section");
        // The add section is below the configured rows.
        JButton firstTrash = findButtonByTooltip(panel, "Remove key '");
        assertNotNull(firstTrash, "the level rows carry their 'Remove key' trash icon");
        assertTrue(verticalPosition(titled, addKey) > verticalPosition(titled, firstTrash),
                "the add-key section must follow the configured rows (add-key y=" + verticalPosition(titled, addKey)
                        + ", first level row y=" + verticalPosition(titled, firstTrash) + ")");
        JTextField keyInput = findAddKeyInput(panel);
        JTextField valueInput = findKeyValueInput(panel);
        JCheckBox levelBox = findAddKeyLevelBox(panel);
        SearchMatchLabel firstVisibleRowLabel = findFirst(panel, SearchMatchLabel.class);
        assertNotNull(firstVisibleRowLabel, "the first logger row label is present");
        assertEquals(horizontalPosition(titled, firstVisibleRowLabel), horizontalPosition(titled, keyInput),
                "the add-key input must start at the same left edge as the logger row labels");
        assertTrue(horizontalPosition(titled, levelBox) > horizontalPosition(titled, keyInput),
                "the log-level checkbox must be in the right column with the value input");
        assertTrue(verticalPosition(titled, levelBox) > verticalPosition(titled, valueInput),
                "the log-level checkbox must sit below the initial-value field");
        assertEquals(horizontalPosition(titled, valueInput) + valueInput.getWidth(),
                horizontalPosition(titled, levelBox) + levelBox.getWidth(),
                "the log-level checkbox must be right-aligned with the initial-value field");
        assertTrue(horizontalPosition(titled, valueInput) > horizontalPosition(titled, keyInput),
                "the initial-value field must sit in the right column beside the key column");
        assertEquals(verticalPosition(titled, keyInput), verticalPosition(titled, valueInput),
                "the key and initial-value input fields must align on the same baseline");
        // The add-key input starts EMPTY by default.
        assertTrue(findAddKeyInput(panel).getText().isEmpty(),
                "the add-key input must be empty by default");
        // The search box is NOT inside the frame â€” it sits on the search row ABOVE it.
        Component search = findFirst(panel, SearchMatchPanel.class);
        assertNotNull(search, "the search box is present after enableSearch");
        assertNull(findFirst(titled, SearchMatchPanel.class),
                "the search box must NOT sit inside the 'Logging Levels' frame");
        assertTrue(verticalPosition(panel, search) < verticalPosition(panel, titled),
                "the search row must sit ABOVE the 'Logging Levels' frame (search y="
                        + verticalPosition(panel, search) + ", frame y=" + verticalPosition(panel, titled) + ")");
    }

    @Test
    @DisplayName("every row carries a 'Remove key' trash icon; user-added rows are removable, built-in rows are not")
    void removeKeyIcon() {
        ModuleLoggingProfilePanel panel = newPanel();

        // Add a user key through the "+ add key" row.
        final String userKey = "com.example.MyApp.level";
        onEdt(() -> {
            JTextField keyInput = findAddKeyInput(panel);
            assertNotNull(keyInput, "the add-key input is present");
            keyInput.setText(userKey);
            findButtonByTooltip(panel, "Add key").doClick();
        });

        // The user-added row: enabled trash icon, and clicking it removes the row.
        JButton userRemove = findButtonByTooltip(panel, "Remove key '" + userKey + "'");
        assertNotNull(userRemove, "the user-added row carries its 'Remove key' trash icon");
        assertTrue(userRemove.isEnabled(), "a user-added row is removable");
        onEdt(userRemove::doClick);
        assertNull(panel.editorValueOf(userKey), "the removed row is gone from the editor");
        assertFalse(allLabels(panel).contains(userKey), "the removed row is not rendered");

        // The provider's default rows are built-in: disabled trash icon.
        JButton builtInRemove = findButtonByTooltip(panel, "Built-in row");
        assertNotNull(builtInRemove, "the built-in rows carry the (disabled) trash icon");
        assertFalse(builtInRemove.isEnabled(), "a provider default row cannot be removed");
    }

    @Test
    @DisplayName("the Key and Initial value inputs share the SAME height: the value cell tracks the VISIBLE editor, the hidden level combo cannot inflate it")
    void addKeyRowInputsShareUnifiedHeight() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display (real layout)");
        final String[] originalLaf = new String[1];
        onEdt(() -> {
            originalLaf[0] = UIManager.getLookAndFeel().getClass().getName();
            try {
                UIManager.setLookAndFeel(new com.formdev.flatlaf.FlatDarkLaf());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        ModuleLoggingProfilePanel panel = newPanel();
        final Object[] refs = new Object[2]; // [0]=JFrame, [1]=laid-out flag
        onEdt(() -> {
            JFrame frame = new JFrame("add-key-unified-height-owner");
            frame.setLayout(new BorderLayout());
            frame.add(panel, BorderLayout.CENTER);
            frame.setSize(1312, 720);
            frame.setLocation(0, 0);
            frame.setVisible(true);
            refs[0] = frame;
        });
        try {
            for (int i = 0; i < 50 && refs[1] == null; i++) {
                Thread.sleep(100);
                onEdt(() -> {
                    if (findAddKeyInput(panel) != null && findAddKeyInput(panel).isShowing()) {
                        refs[1] = Boolean.TRUE;
                    }
                });
            }
            assertNotNull(refs[1], "the add-key row was laid out");

            final Object[] bounds = new Object[6];
            onEdt(() -> {
                JTextField keyInput = findAddKeyInput(panel);
                JTextField valueInput = findKeyValueInput(panel);
                JComboBox<?> levelCombo = findAddKeyLevelCombo(panel);
                java.awt.Container cell = (java.awt.Container) valueInput.getParent();

                // Text mode (the default): the two inputs are the SAME height
                // and their tops line up — one unified add-key row.
                bounds[0] = keyInput.getHeight();
                bounds[1] = valueInput.getHeight();
                bounds[2] = verticalPosition(panel, keyInput);
                bounds[3] = verticalPosition(panel, valueInput);
                bounds[4] = cell.getHeight();

                // The mechanism: a TALLER (hidden) level combo must not
                // resize the cell — the old CardLayout sized the cell to the
                // MAX of both editors and centered the visible one, so the
                // Initial value box rendered shorter than the Key box.
                // (revalidate() invalidates the layout caches up the chain;
                // the synchronous validate() on the NEXT EDT pump then lays
                // the invalidated tree out before the bounds are read.)
                levelCombo.setPreferredSize(new java.awt.Dimension(
                        levelCombo.getPreferredSize().width, keyInput.getHeight() + 12));
                levelCombo.revalidate();
            });
            onEdt(() -> {
                ((JFrame) refs[0]).validate();
                bounds[5] = new Object[]{
                        findAddKeyInput(panel).getHeight(),
                        findKeyValueInput(panel).getHeight(),
                        ((java.awt.Container) findKeyValueInput(panel).getParent()).getHeight() };
                findAddKeyLevelCombo(panel).setPreferredSize(null);
            });

            int keyH = (Integer) bounds[0];
            int valueH = (Integer) bounds[1];
            int keyTop = (Integer) bounds[2];
            int valueTop = (Integer) bounds[3];
            int cellH = (Integer) bounds[4];
            Object[] after = (Object[]) bounds[5];

            assertEquals(keyH, valueH, "the Initial value input must be the same height as the Key input");
            assertEquals(keyTop, valueTop, "the two inputs must start at the same y (no centering offset)");
            assertEquals(valueH, cellH, "the value cell must fill exactly the visible editor's height");
            assertEquals(keyH, (Integer) after[0], "the Key input is unaffected");
            assertEquals(keyH, (Integer) after[1],
                    "a taller (hidden) level combo must not shrink or shift the Initial value input");
            assertEquals(keyH, (Integer) after[2],
                    "a taller (hidden) level combo must not inflate the value cell");
        } finally {
            onEdt(() -> ((JFrame) refs[0]).dispose());
            onEdt(() -> {
                try {
                    UIManager.setLookAndFeel(originalLaf[0]);
                } catch (Exception e) {
                    // best effort: the next test sets up its own L&F state
                }
            });
        }
    }

    @Test
    @DisplayName("the add-key columns stay fixed when toggling the log-level checkbox")
    void addKeyColumnsStayFixedWhenTogglingValueType() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display (real layout)");
        final String[] originalLaf = new String[1];
        onEdt(() -> {
            originalLaf[0] = UIManager.getLookAndFeel().getClass().getName();
            try {
                UIManager.setLookAndFeel(new com.formdev.flatlaf.FlatDarkLaf());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        ModuleLoggingProfilePanel panel = newPanel();
        final JFrame[] frame = new JFrame[1];
        onEdt(() -> {
            frame[0] = new JFrame("add-key-columns");
            frame[0].setLayout(new BorderLayout());
            frame[0].add(panel, BorderLayout.CENTER);
            frame[0].setSize(1000, 600);
            frame[0].setVisible(true);
        });
        try {
            final Rectangle[] before = new Rectangle[4];
            onEdt(() -> {
                SearchMatchLabel firstVisibleRowLabel = findFirst(panel, SearchMatchLabel.class);
                assertNotNull(firstVisibleRowLabel, "the first logger row label is present");
                assertEquals(boundsIn(panel, firstVisibleRowLabel).x,
                        boundsIn(panel, findAddKeyInput(panel)).x,
                        "the add-key input must align with the logger row label in a display-backed layout");
                Container keyInputColumn = findAddKeyInput(panel).getParent();
                Container valueColumn = findKeyValueInput(panel).getParent().getParent();
                before[0] = boundsIn(panel, keyInputColumn);
                before[1] = boundsIn(panel, valueColumn);
                before[2] = boundsIn(panel, findAddKeyInput(panel));
                before[3] = boundsIn(panel, findKeyValueInput(panel));
                JCheckBox levelBox = findAddKeyLevelBox(panel);
                assertEquals(before[3].x + before[3].width,
                        boundsIn(panel, levelBox).x + levelBox.getWidth(),
                        "the checkbox must align with the value input's right edge");
                levelBox.doClick();
                frame[0].validate();
            });
            onEdt(() -> { });

            onEdt(() -> {
                assertTrue(findAddKeyLevelCombo(panel).isVisible(),
                        "checking log level displays the level editor");
                Rectangle keyColumnAfter = boundsIn(panel, findAddKeyInput(panel).getParent());
                Rectangle valueColumnAfter = boundsIn(panel, findKeyValueInput(panel).getParent().getParent());
                Rectangle keyInputAfter = boundsIn(panel, findAddKeyInput(panel));
                Rectangle valueInputAfter = boundsIn(panel, findAddKeyLevelCombo(panel));
                Rectangle levelBoxAfter = boundsIn(panel, findAddKeyLevelBox(panel));

                assertEquals(before[0].x, keyColumnAfter.x, "the left column does not shift horizontally");
                assertEquals(before[0].width, keyColumnAfter.width, "the left column width stays fixed");
                assertEquals(before[1].x, valueColumnAfter.x, "the right column does not shift horizontally");
                assertEquals(before[1].width, valueColumnAfter.width, "the right column width stays fixed");
                assertEquals(before[2].x, keyInputAfter.x, "the key input does not shift horizontally");
                assertEquals(before[2].width, keyInputAfter.width, "the key input width stays fixed");
                assertEquals(before[3].x, valueInputAfter.x, "the value editor does not shift horizontally");
                assertEquals(before[3].width, valueInputAfter.width, "the value editor width stays fixed");
                assertEquals(valueInputAfter.x + valueInputAfter.width,
                        levelBoxAfter.x + levelBoxAfter.width,
                        "the checkbox stays right-aligned under the visible value editor");

                findAddKeyLevelBox(panel).doClick();
                frame[0].validate();
            });
            onEdt(() -> { });
            onEdt(() -> {
                assertFalse(findAddKeyLevelCombo(panel).isVisible(),
                        "unchecking log level restores the text editor");
                Rectangle keyColumnAfter = boundsIn(panel, findAddKeyInput(panel).getParent());
                Rectangle valueColumnAfter = boundsIn(panel, findKeyValueInput(panel).getParent().getParent());
                assertEquals(before[0].x, keyColumnAfter.x, "the left column stays fixed after toggling back");
                assertEquals(before[0].width, keyColumnAfter.width, "the left column width stays fixed after toggling back");
                assertEquals(before[1].x, valueColumnAfter.x, "the right column stays fixed after toggling back");
                assertEquals(before[1].width, valueColumnAfter.width, "the right column width stays fixed after toggling back");
            });
        } finally {
            onEdt(() -> frame[0].dispose());
            onEdt(() -> {
                try {
                    UIManager.setLookAndFeel(originalLaf[0]);
                } catch (Exception e) {
                    // Best effort: the next test sets up its own L&F state.
                }
            });
        }
    }

    // TEMP-MEASURE2: app conditions (stock FlatDarkLaf, default font) with the
    // vertical scroll bar forced visible (small viewport) + baseline (large).
    @Test
    void tempMeasureAddRowAppConditions() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display (real layout)");
        final String[] originalLaf = new String[1];
        onEdt(() -> {
            originalLaf[0] = UIManager.getLookAndFeel().getClass().getName();
            try {
                UIManager.setLookAndFeel(new com.formdev.flatlaf.FlatDarkLaf());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        java.awt.Frame[] frames = new java.awt.Frame[1];
        for (int height : new int[]{720, 520, 430, 380}) {
            ModuleLoggingProfilePanel panel = newPanel();
            onEdt(() -> {
                JFrame frame = new JFrame("measure2-owner");
                javax.swing.JPanel wrap = new javax.swing.JPanel(new java.awt.BorderLayout());
                wrap.setPreferredSize(new java.awt.Dimension(1312, height));
                wrap.add(panel, java.awt.BorderLayout.CENTER);
                frame.add(wrap);
                frame.pack();
                frame.setLocation(0, 0);
                frame.setVisible(true);
                frames[0] = frame;
            });
            try {
                for (int i = 0; i < 30; i++) {
                    Thread.sleep(100);
                    if (onEdtBoolean(() -> findAddKeyInput(panel) != null && findAddKeyInput(panel).isShowing())) {
                        break;
                    }
                }
                onEdt(() -> {
                    panel.validate();
                    JTextField keyInput = findAddKeyInput(panel);
                    JTextField valueInput = findKeyValueInput(panel);
                    String line = "h" + height + ": "
                            + "keyIn(" + pt(panel, keyInput) + " w=" + keyInput.getWidth() + " h=" + keyInput.getHeight() + ")"
                            + " valIn(" + pt(panel, valueInput) + " w=" + valueInput.getWidth() + " h=" + valueInput.getHeight() + ")";
                    java.awt.Container[] trashes = findTrashParents(panel);
                    if (trashes.length > 0) {
                        for (java.awt.Component child : trashes[0].getComponents()) {
                            if (child instanceof JComboBox<?>) {
                                line += " combo(" + pt(panel, (java.awt.Component) child)
                                        + " w=" + ((java.awt.Component) child).getWidth()
                                        + " h=" + ((java.awt.Component) child).getHeight() + ")";
                                break;
                            }
                        }
                    }
                    line += " valInRight=" + (pt(panel, valueInput).x + valueInput.getWidth());
                    if (trashes.length > 0) {
                        for (java.awt.Component child : trashes[0].getComponents()) {
                            if (child instanceof JComboBox<?>) {
                                line += " comboRight=" + (pt(panel, (java.awt.Component) child).x
                                        + ((java.awt.Component) child).getWidth());
                                break;
                            }
                        }
                    }
                    // scroll bar state (the scroll pane lives INSIDE the panel)
                    java.util.List<javax.swing.JScrollPane> sps = new java.util.ArrayList<>();
                    collectScrolls(panel, sps);
                    line += " scrollCount=" + sps.size() + " " + sps.stream()
                            .map(s -> "vbar=" + s.getVerticalScrollBar().isVisible() + "/" + s.getVerticalScrollBar().getWidth())
                            .reduce((a, b) -> a + " " + b)
                            .orElse("none");
                    System.out.println("M2 " + line);
                });
            } finally {
                onEdt(() -> ((JFrame) frames[0]).dispose());
            }
        }
        onEdt(() -> {
            try {
                UIManager.setLookAndFeel(originalLaf[0]);
            } catch (Exception ignored) {
                // best effort
            }
        });
    }

    @Test
    @DisplayName("add-key inputs stay aligned after switching to Cobalt 2")
    void addKeyInputsStayAlignedAfterAppearanceSwitch() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display (real layout)");
        final String[] originalLaf = new String[1];
        onEdt(() -> {
            originalLaf[0] = UIManager.getLookAndFeel().getClass().getName();
            try {
                UIManager.setLookAndFeel(new com.formdev.flatlaf.FlatDarkLaf());
            } catch (Exception e) {
                throw new AssertionError("Failed to set the baseline theme", e);
            }
        });
        System.out.println("=== baseline theme applied ===");
        System.out.println("Panel.margin = " + UIManager.get("Panel.margin"));
        ModuleLoggingProfilePanel panel = newPanel();
        final Object[] refs = new Object[2];
        onEdt(() -> {
            JFrame frame = new JFrame("cobalt-diag-owner");
            frame.setLayout(new BorderLayout());
            frame.add(panel, BorderLayout.CENTER);
            frame.setSize(1312, 720);
            frame.setLocation(0, 0);
            frame.setVisible(true);
            refs[0] = frame;
        });
        try {
            for (int i = 0; i < 50 && refs[1] == null; i++) {
                Thread.sleep(100);
                onEdt(() -> {
                    if (findAddKeyInput(panel) != null && findAddKeyInput(panel).isShowing()) {
                        refs[1] = Boolean.TRUE;
                    }
                });
            }
            assertNotNull(refs[1], "the add-key row was laid out");
            onEdt(() -> {
                try {
                    UIManager.setLookAndFeel(new com.formdev.flatlaf.intellijthemes.FlatCobalt2IJTheme());
                } catch (Exception e) {
                    throw new AssertionError("Failed to switch to Cobalt 2 theme", e);
                }
                FlatLafPrefs.init();
                AppearanceModule.updateAllUIs();
            });
            onEdt(() -> { }); // finish the panel's deferred editor restyling
            System.out.println("=== Cobalt 2 theme applied at runtime ===");
            onEdt(() -> {
                ((JFrame) refs[0]).validate();
                panel.validate();
                Container statusBox = findTitledContainer(panel, "Show values");
                Container searchBox = findTitledContainer(panel, "Search");
                assertNotNull(statusBox, "the Show values box is present");
                assertNotNull(searchBox, "the Search box is present");
                assertEquals(statusBox.getPreferredSize().height, searchBox.getPreferredSize().height,
                        "the preferred heights are unified before checking the rendered bounds");
                assertEquals(statusBox.getHeight(), searchBox.getHeight(),
                        "Show values and Search must stay the same height after an appearance switch");
                JTextField keyInput = findAddKeyInput(panel);
                JTextField valueInput = findKeyValueInput(panel);
                SearchMatchLabel firstVisibleRowLabel = findFirst(panel, SearchMatchLabel.class);
                assertNotNull(firstVisibleRowLabel, "the first logger row label is present");
                assertEquals(pt(panel, firstVisibleRowLabel).x, pt(panel, keyInput).x,
                        "the add-key field and logger row text share the same left edge after an appearance switch");
                java.awt.Container keyValueCell = (java.awt.Container) valueInput.getParent();
                java.awt.Container[] trashes = findTrashParents(panel);
                JComboBox<?> firstCombo = null;
                if (trashes.length > 0) {
                    for (java.awt.Component child : trashes[0].getComponents()) {
                        if (child instanceof JComboBox<?>) { firstCombo = (JComboBox<?>) child; break; }
                    }
                }
                System.out.println("--- BOUNDS ---");
                StringBuilder sb = new StringBuilder();
                sb.append("Panel.margin=").append(UIManager.get("Panel.margin")).append("\n");
                if (firstCombo != null) {
                    java.awt.Point cp = pt(panel, firstCombo);
                    String line = "Combo: x=" + cp.x + " y=" + cp.y + " w=" + firstCombo.getWidth() + " h=" + firstCombo.getHeight() + " right=" + (cp.x + firstCombo.getWidth()) + " insets=" + firstCombo.getInsets();
                    System.out.println(line); sb.append(line).append("\n");
                }
                java.awt.Point kp = pt(panel, keyInput);
                String kl = "KeyIn: x=" + kp.x + " y=" + kp.y + " w=" + keyInput.getWidth() + " h=" + keyInput.getHeight() + " right=" + (kp.x + keyInput.getWidth()) + " insets=" + keyInput.getInsets();
                System.out.println(kl); sb.append(kl).append("\n");
                java.awt.Point vp = pt(panel, valueInput);
                String vl = "ValIn: x=" + vp.x + " y=" + vp.y + " w=" + valueInput.getWidth() + " h=" + valueInput.getHeight() + " right=" + (vp.x + valueInput.getWidth()) + " insets=" + valueInput.getInsets();
                System.out.println(vl); sb.append(vl).append("\n");
                assertEquals(kp.y, vp.y,
                        "the key and initial-value fields must share the same top edge under Cobalt 2");
                assertEquals(keyInput.getHeight(), valueInput.getHeight(),
                        "the key and initial-value fields must have the same height under Cobalt 2");
                java.awt.Point cellP = pt(panel, keyValueCell);
                String cl = "Cell: x=" + cellP.x + " y=" + cellP.y + " w=" + keyValueCell.getWidth() + " h=" + keyValueCell.getHeight() + " right=" + (cellP.x + keyValueCell.getWidth()) + " ins=" + keyValueCell.getInsets();
                System.out.println(cl); sb.append(cl).append("\n");
                sb.append("--- PARENTS (valIn) ---\n");
                Component cur = valueInput;
                while (cur != null && cur != panel) {
                    java.awt.Point p = pt(panel, cur);
                    String ins = (cur instanceof Container) ? ((Container) cur).getInsets().toString() : "n/a";
                    String pl = "  " + cur.getClass().getSimpleName() + " x=" + p.x + " y=" + p.y + " w=" + cur.getWidth() + " h=" + cur.getHeight() + " ins=" + ins;
                    System.out.println(pl); sb.append(pl).append("\n");
                    cur = cur.getParent();
                }
                sb.append("--- PARENTS (keyIn) ---\n");
                cur = keyInput;
                while (cur != null && cur != panel) {
                    java.awt.Point p = pt(panel, cur);
                    String ins2 = (cur instanceof Container) ? ((Container) cur).getInsets().toString() : "n/a";
                    String pl2 = "  " + cur.getClass().getSimpleName() + " x=" + p.x + " y=" + p.y + " w=" + cur.getWidth() + " h=" + cur.getHeight() + " ins=" + ins2;
                    System.out.println(pl2); sb.append(pl2).append("\n");
                    cur = cur.getParent();
                }
                sb.append("--- PARENTS (combo) ---\n");
                if (firstCombo != null) {
                    cur = firstCombo;
                    while (cur != null && cur != panel) {
                        java.awt.Point p = pt(panel, cur);
                        String ins3 = (cur instanceof Container) ? ((Container) cur).getInsets().toString() : "n/a";
                        String pl3 = "  " + cur.getClass().getSimpleName() + " x=" + p.x + " y=" + p.y + " w=" + cur.getWidth() + " h=" + cur.getHeight() + " ins=" + ins3;
                        System.out.println(pl3); sb.append(pl3).append("\n");
                        cur = cur.getParent();
                    }
                    java.awt.Point cp2 = pt(panel, firstCombo);
                    sb.append("--- DELTAS ---\n");
                    sb.append("ValIn.left-Combo.left=").append(vp.x - cp2.x).append("\n");
                    sb.append("ValIn.right-Combo.right=").append((vp.x + valueInput.getWidth()) - (cp2.x + firstCombo.getWidth())).append("\n");
                    sb.append("ValIn.top-Combo.top=").append(vp.y - cp2.y).append("\n");
                    sb.append("KeyIn.top-ValIn.top=").append(kp.y - vp.y).append("\n");
                    sb.append("h: Key=").append(keyInput.getHeight()).append(" Val=").append(valueInput.getHeight()).append(" Combo=").append(firstCombo.getHeight()).append("\n");
                }
                sb.append("--- SIZES (pref/min/max) ---\n");
                sb.append("keyInput pref=").append(keyInput.getPreferredSize()).append(" min=").append(keyInput.getMinimumSize()).append("\n");
                sb.append("valInput pref=").append(valueInput.getPreferredSize()).append(" min=").append(valueInput.getMinimumSize()).append("\n");
                sb.append("keyValueCell pref=").append(keyValueCell.getPreferredSize()).append(" min=").append(keyValueCell.getMinimumSize()).append(" max=").append(keyValueCell.getMaximumSize()).append("\n");
                java.awt.Container keyColumn = (java.awt.Container) keyInput.getParent();
                sb.append("keyColumn pref=").append(keyColumn.getPreferredSize()).append(" min=").append(keyColumn.getMinimumSize()).append(" actual=").append(keyColumn.getWidth()).append("x").append(keyColumn.getHeight()).append("\n");
                java.awt.Container valueColumn = (java.awt.Container) keyValueCell.getParent();
                sb.append("valueColumn pref=").append(valueColumn.getPreferredSize()).append(" min=").append(valueColumn.getMinimumSize()).append(" actual=").append(valueColumn.getWidth()).append("x").append(valueColumn.getHeight()).append("\n");
                if (firstCombo != null) {
                    sb.append("combo pref=").append(firstCombo.getPreferredSize()).append(" min=").append(firstCombo.getMinimumSize()).append("\n");
                    java.awt.Container valueCell = (java.awt.Container) firstCombo.getParent();
                    sb.append("valueCell pref=").append(valueCell.getPreferredSize()).append(" min=").append(valueCell.getMinimumSize()).append(" actual=").append(valueCell.getWidth()).append("x").append(valueCell.getHeight()).append("\n");
                }
                sb.append("levelCombo(keyLevelInput) pref=").append(findAddKeyLevelCombo(panel).getPreferredSize()).append(" min=").append(findAddKeyLevelCombo(panel).getMinimumSize()).append("\n");
                // Action-column button geometry (trash in a level row, plus in the add row)
                JButton firstTrash = null;
                if (trashes.length > 0) {
                    for (java.awt.Component c : trashes[0].getComponents()) if (c instanceof JButton) { firstTrash = (JButton) c; break; }
                }
                if (firstTrash != null) {
                    java.awt.Point tp = pt(panel, firstTrash);
                    sb.append("trash: x=").append(tp.x).append(" y=").append(tp.y).append(" w=").append(firstTrash.getWidth()).append(" h=").append(firstTrash.getHeight()).append(" right=").append(tp.x + firstTrash.getWidth()).append("\n");
                }
                JButton plus = findButtonByTooltip(panel, "Add key");
                if (plus != null) {
                    java.awt.Point pp = pt(panel, plus);
                    sb.append("plus: x=").append(pp.x).append(" y=").append(pp.y).append(" w=").append(plus.getWidth()).append(" h=").append(plus.getHeight()).append(" right=").append(pp.x + plus.getWidth()).append("\n");
                }
                sb.append("keyValueCell rel-to-valueColumn = (").append(pt(valueColumn, keyValueCell).x).append(",").append(pt(valueColumn, keyValueCell).y).append(")\n");
                if (firstCombo != null) sb.append("combo rel-to-valueCell = (").append(pt((java.awt.Container) firstCombo.getParent(), firstCombo).x).append(",").append(pt((java.awt.Container) firstCombo.getParent(), firstCombo).y).append(")\n");
                sb.append("keyInput rel-to-keyColumn = (").append(pt(keyColumn, keyInput).x).append(",").append(pt(keyColumn, keyInput).y).append(")\n");
                sb.append("=== END ===\n");
                System.out.println(sb);
                try { java.nio.file.Files.writeString(java.nio.file.Path.of("cobalt_diag_output.txt"), sb.toString()); } catch (Exception ignored) {}
            });
        } finally {
            onEdt(() -> ((JFrame) refs[0]).dispose());
            onEdt(() -> {
                try { UIManager.setLookAndFeel(originalLaf[0]); } catch (Exception ignored) {}
            });
        }
    }

    private static java.awt.Point pt(java.awt.Container root, java.awt.Component c) {
        return javax.swing.SwingUtilities.convertPoint(c, new java.awt.Point(0, 0), root);
    }

    private static Rectangle boundsIn(Container root, Component component) {
        java.awt.Point location = pt(root, component);
        return new Rectangle(location.x, location.y, component.getWidth(), component.getHeight());
    }

    private static void collectScrolls(java.awt.Container c, java.util.List<javax.swing.JScrollPane> out) {
        for (java.awt.Component child : c.getComponents()) {
            if (child instanceof javax.swing.JScrollPane sp) {
                out.add(sp);
            }
            if (child instanceof java.awt.Container cc) {
                collectScrolls(cc, out);
            }
        }
    }

    private static java.awt.Container[] findTrashParents(java.awt.Container c) {
        java.util.List<java.awt.Container> out = new java.util.ArrayList<>();
        walkForTrash(c, out);
        return out.toArray(new java.awt.Container[0]);
    }

    private static void walkForTrash(java.awt.Container c, java.util.List<java.awt.Container> out) {
        for (java.awt.Component child : c.getComponents()) {
            String tip = (child instanceof javax.swing.JComponent jc) ? jc.getToolTipText() : null;
            if (tip != null && tip.startsWith("Remove key")) {
                out.add((java.awt.Container) child.getParent());
            }
            if (child instanceof java.awt.Container cc) {
                walkForTrash(cc, out);
            }
        }
    }

    @Test
    @DisplayName("the add-key row: key + initial-value inputs and a 'log level' checkbox; the one '+' adds either kind")
    void addKeyRowAddsTextAndLevelValues() {
        ModuleLoggingProfilePanel panel = newPanel();

        // The row's parts: the key input, the initial-value input, the "log
        // level" value-type checkbox, and the single "+" button.
        JTextField keyInput = findAddKeyInput(panel);
        assertNotNull(keyInput, "the add-key key input is present");
        assertNotNull(findKeyValueInput(panel), "the add-key row carries the initial-value input");
        JCheckBox levelBox = findAddKeyLevelBox(panel);
        assertNotNull(levelBox, "the add-key row carries the value-type checkbox");
        assertEquals("log level", levelBox.getText(), "the value-type checkbox is labeled 'log level'");
        assertFalse(levelBox.isSelected(), "plain text is the default value kind");

        // Text mode (the default): key + typed value, ONE "+" press.
        final String textKey = "com.example.TextInfo";
        onEdt(() -> {
            keyInput.setText(textKey);
            findKeyValueInput(panel).setText("some free text");
            findButtonByTooltip(panel, "Add key").doClick();
        });
        JComboBox<?> textCombo = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, textKey),
                "the text-mode key added its row (editable text combo)");
        assertTrue(textCombo.isEditable(), "a text-mode key's editor is the editable (text) combo");
        assertEquals("some free text", panel.editorValueOf(textKey),
                "the typed initial value is the row's value");
        assertTrue(keyInput.getText().isEmpty(), "the key input resets after adding");

        // Log-level mode: check the box, ONE "+" press — a log-level row.
        final String levelKey = "com.example.MyApp.extra";
        onEdt(() -> {
            levelBox.setSelected(true);
            keyInput.setText(levelKey);
            findAddKeyLevelCombo(panel).setSelectedItem("DEBUG");
            findButtonByTooltip(panel, "Add key").doClick();
        });
        JComboBox<?> levelCombo = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, levelKey),
                "the level-mode key added its row (the non-editable level combo)");
        assertFalse(levelCombo.isEditable(),
                "a log-level-mode key's editor is the NON-editable level combo (the level rows' dropdown)");
        assertEquals("DEBUG", levelCombo.getSelectedItem(), "the selected initial level is the row's value");
        assertEquals("DEBUG", panel.editorValueOf(levelKey));
    }

    /** The add-key row's value-type checkbox. */
    private static JCheckBox findAddKeyLevelBox(Container root) {
        return findCheckBox(root, "log level");
    }

    /** The add-key row's initial-value input (the text field inside the row's value cell). */
    private static JTextField findKeyValueInput(Container root) {
        return findTextFieldByTooltip(root, "The key's initial value (plain text)");
    }

    /** The add-key row's initial-value combo (the level dropdown inside the row's value cell). */
    @SuppressWarnings("unchecked")
    private static JComboBox<String> findAddKeyLevelCombo(Container root) {
        return findComboByTooltip(root, "The key's initial log level");
    }

    /** The "add key" row's key input. */
    private static JTextField findAddKeyInput(Container root) {
        return findTextFieldByTooltip(root,
                "Type a key (e.g. com.example.MyApp.level), then press '+' (or Enter) to add it");
    }

    private static JTextField findTextFieldByTooltip(Container root, String tooltip) {
        for (Component child : root.getComponents()) {
            if (child instanceof JTextField field && tooltip.equals(field.getToolTipText())) {
                return field;
            }
            if (child instanceof Container container) {
                JTextField found = findTextFieldByTooltip(container, tooltip);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static JComboBox<String> findComboByTooltip(Container root, String tooltip) {
        for (Component child : root.getComponents()) {
            if (child instanceof JComboBox<?> combo && tooltip.equals(combo.getToolTipText())) {
                return (JComboBox<String>) combo;
            }
            if (child instanceof Container container) {
                JComboBox<String> found = findComboByTooltip(container, tooltip);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JCheckBox findCheckBox(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof JCheckBox check && text.equals(check.getText())) {
                return check;
            }
            if (child instanceof Container container) {
                JCheckBox found = findCheckBox(container, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("a search hit inside an editable text value is banded in the field (the node configuration behavior)")
    void searchMatchInTextFieldValueIsBanded() throws Exception {
        ModuleLoggingProfilePanel panel = newPanel();
        onEdt(panel::enableSearch);
        List<SearchMatchPanel> searches = findAll(panel, SearchMatchPanel.class);
        assertFalse(searches.isEmpty(), "the search box is present after enableSearch");
        // "Console" occurs ONLY in the test.handler value (not in any label or key).
        onEdt(() -> searches.get(0).setSearchText("Console"));

        final JTextField[] fieldHolder = new JTextField[1];
        onEdt(() -> {
            panel.setSize(panel.getPreferredSize());
            layoutRecursively(panel);
            fieldHolder[0] = findTextFieldWithText(panel, "java.util.logging.ConsoleHandler");
        });
        JTextField field = fieldHolder[0];
        assertNotNull(field, "the value text field is present in the tree");
        assertTrue(field.getWidth() > 0 && field.getHeight() > 0,
                "the value field is laid out: " + field.getSize());

        // The document highlight is registered on the value field itself.
        javax.swing.text.Highlighter.Highlight[] highlights = field.getHighlighter().getHighlights();
        assertEquals(1, highlights.length,
                "the matched occurrence in the value field carries a highlight (got "
                        + highlights.length + ")");

        // The band is actually PAINTED behind the matched text (pixel check,
        // the node configuration panel's regression-test policy).
        java.awt.image.BufferedImage img = renderComponent(field);
        java.awt.Color bandActive = blendedOver(field.getBackground(), GuiColors.getSearchActiveMatch());
        java.awt.Color bandSoft = blendedOver(field.getBackground(), GuiColors.getSearchMatch());
        int idx = field.getText().indexOf("Console");
        assertTrue(idx >= 0);
        java.awt.geom.Rectangle2D start = field.modelToView2D(idx);
        java.awt.geom.Rectangle2D end = field.modelToView2D(idx + "Console".length());
        int width = Math.max(1, (int) end.getX() - (int) start.getX());
        assertTrue(regionContainsColor(img, (int) start.getX(), (int) start.getY(),
                width, (int) start.getHeight(), bandActive)
                || regionContainsColor(img, (int) start.getX(), (int) start.getY(),
                        width, (int) start.getHeight(), bandSoft),
                "the matched text in the value field must carry the search band");
    }

    @Test
    @DisplayName("a search hit inside a non-editable combo's selected value is banded by a renderer swap, cleared on clear")
    void searchMatchInComboSelectedValueIsBanded() {
        ModuleLoggingProfilePanel panel = newPanel();
        onEdt(panel::enableSearch);
        List<SearchMatchPanel> searches = findAll(panel, SearchMatchPanel.class);
        assertFalse(searches.isEmpty(), "the search box is present after enableSearch");

        JComponent levelEditor = editorAfterLabel(panel, "test.level");
        JComboBox<?> levelCombo = assertInstanceOf(JComboBox.class, levelEditor, "the level row is a combo");
        assertFalse(levelCombo.isEditable(), "the level rows are classic (non-editable) combos");
        assertEquals("INFO", String.valueOf(levelCombo.getSelectedItem()));

        // A non-editable combo has no text component a document highlight
        // could live in — the band is painted by a swapped-in
        // ComboSearchHighlightRenderer.
        final ListCellRenderer<?>[] originalRef = new ListCellRenderer<?>[1];
        onEdt(() -> originalRef[0] = levelCombo.getRenderer());
        assertNotNull(originalRef[0], "the level combo has an original renderer");

        onEdt(() -> searches.get(0).setSearchText("info"));
        final boolean[] bandedRef = new boolean[1];
        onEdt(() -> {
            ComboSearchHighlightRenderer bandRenderer =
                    assertInstanceOf(ComboSearchHighlightRenderer.class, levelCombo.getRenderer(),
                            "the search swaps the non-editable combo's renderer for the band-painting one");
            // Resolve the band in the selected value's cell.
            java.awt.Component cell = bandRenderer.getListCellRendererComponent(
                    new JList<>(new String[]{"INFO"}), "INFO", 0, false, false);
            bandedRef[0] = cell instanceof SearchMatchLabel label && label.hasHighlight();
        });
        assertTrue(bandedRef[0], "the matched occurrence in the selected value carries the search band");

        // Clearing the search restores the original renderer (the band is gone).
        onEdt(() -> searches.get(0).setSearchText(""));
        assertSame(originalRef[0], levelCombo.getRenderer(),
                "the band renderer is swapped back to the original when the search clears");
    }

    @Test
    @DisplayName("a search hit that occurs twice in one row counts as two matches (the console occurrence model)")
    void searchCountsEveryOccurrenceInARow() {
        ModuleLoggingProfilePanel panel = newPanel();
        onEdt(panel::enableSearch);
        List<SearchMatchPanel> searches = findAll(panel, SearchMatchPanel.class);
        assertFalse(searches.isEmpty(), "the search box is present after enableSearch");

        // Add a row whose NAME carries the query twice ("node.node"); no default
        // row or value contains "node", so the only matches are the two name hits
        // in this single row.
        final String key = "test.node.node";
        onEdt(() -> {
            findAddKeyInput(panel).setText(key);
            findKeyValueInput(panel).setText("free text");
            findButtonByTooltip(panel, "Add key").doClick();
        });

        onEdt(() -> searches.get(0).setSearchText("node"));
        final String[] indicator = new String[1];
        onEdt(() -> indicator[0] = searches.get(0).getMatchIndicatorText());
        assertEquals("1/2", indicator[0],
                "a row carrying the query twice counts as TWO matches (the console occurrence model), not one");

        // The next chevron steps to the second occurrence of the same row.
        final String[] afterNext = new String[1];
        onEdt(() -> {
            searches.get(0).getNextMatchButton().doClick();
            afterNext[0] = searches.get(0).getMatchIndicatorText();
        });
        assertEquals("2/2", afterNext[0], "the next chevron advances to the second occurrence");
    }

    /**
     * The text component carrying the value of the given row: a plain text
     * field, or the EDITOR TEXT of the row's editable combo (the non-level
     * rows' editors are editable combos; the level rows are classic,
     * non-editable combos whose value lives in the selection).
     */
    private static JTextField rowEditorText(ModuleLoggingProfilePanel panel, String label) {
        JComponent editor = editorAfterLabel(panel, label);
        assertNotNull(editor, "the row '" + label + "' has an editor");
        if (editor instanceof JTextField textField) {
            return textField;
        }
        if (editor instanceof JComboBox<?> combo) {
            return editorTextFieldOf((JComponent) combo.getEditor().getEditorComponent());
        }
        throw new AssertionError("row '" + label + "' has no text editor: " + editor);
    }

    /** The first JTextField inside the given component tree (a combo's editor text, may be null). */
    private static JTextField editorTextFieldOf(JComponent component) {
        if (component instanceof JTextField textField) {
            return textField;
        }
        if (component instanceof Container) {
            for (Component child : component.getComponents()) {
                if (child instanceof JComponent) {
                    JTextField found = editorTextFieldOf((JComponent) child);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    /** The first JTextField whose text equals the given text (may be null). */
    private static JTextField findTextFieldWithText(Container root, String text) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JTextField field && text.equals(field.getText())) {
                return field;
            }
            if (child instanceof Container) {
                JTextField found = findTextFieldWithText((Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Paints the (visible, sized) component into an opaque white image. */
    private static java.awt.image.BufferedImage renderComponent(JComponent component) {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(component.getWidth(),
                component.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        component.paint(g);
        g.dispose();
        return img;
    }

    /** The band color after blending over the field's (opaque) background. */
    private static java.awt.Color blendedOver(java.awt.Color background, java.awt.Color band) {
        float a = band.getAlpha() / 255f;
        int r = Math.round(a * band.getRed() + (1f - a) * background.getRed());
        int gr = Math.round(a * band.getGreen() + (1f - a) * background.getGreen());
        int b = Math.round(a * band.getBlue() + (1f - a) * background.getBlue());
        return new java.awt.Color(r, gr, b);
    }

    /** Whether any pixel of the given region equals the given color. */
    private static boolean regionContainsColor(java.awt.image.BufferedImage img, int x, int y,
            int width, int height, java.awt.Color color) {
        int x0 = Math.max(0, x);
        int y0 = Math.max(0, y);
        int x1 = Math.min(img.getWidth(), x + Math.max(0, width));
        int y1 = Math.min(img.getHeight(), y + Math.max(0, height));
        for (int yy = y0; yy < y1; yy++) {
            for (int xx = x0; xx < x1; xx++) {
                if (new java.awt.Color(img.getRGB(xx, yy)).equals(color)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    @DisplayName("row labels do not paint the bracketed <key> text (the key stays in the tooltip)")
    void rowLabelsDoNotPaintBracketedKeys() {
        ModuleLoggingProfilePanel panel = newPanel();
        List<SearchMatchLabel> labels = findAll(panel, SearchMatchLabel.class);
        assertFalse(labels.isEmpty(), "the row labels are SearchMatchLabels");
        for (SearchMatchLabel label : labels) {
            assertNull(label.getKeyText(),
                    "no row may paint the bracketed <key> text (label=\"" + label.getText() + "\")");
        }
        SearchMatchLabel first = labels.get(0);
        assertNotNull(first.getToolTipText(), "the raw key stays available via the tooltip");
    }

    @Test
    @DisplayName("setLinkControl adds a host control to the component tree")
    void setLinkControl() {
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> {
            ModuleLoggingProfilePanel p = new ModuleLoggingProfilePanel(new TestProvider());
            p.setLinkControl(new JCheckBox("Link to node profile"));
            holder[0] = p;
        });
        assertTrue(hasComponent(holder[0], JCheckBox.class), "link control present after setLinkControl");
    }

    @Test
    @DisplayName("the profile combo lists the virtual Default entry, NOT the reserved sample config")
    void defaultEntryListedInsteadOfSampleConfig() {
        ModuleLoggingProfilePanel panel = newPanel();
        JComboBox<String> combo = panel.getProfileCombo();
        assertEquals(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY, combo.getItemAt(0),
                "Default is the first (built-in) profile entry");
        for (int i = 0; i < combo.getItemCount(); i++) {
            org.junit.jupiter.api.Assertions.assertNotEquals("default",
                    combo.getItemAt(i), "the user-editable L1 layer file must not be listed");
            org.junit.jupiter.api.Assertions.assertNotEquals("logging-default",
                    combo.getItemAt(i), "the reference template must not be listed");
        }
    }

    @Test
    @DisplayName("toolbar buttons carry FontAwesome icons (node-configuration look)")
    void toolbarButtonsHaveIcons() {
        ModuleLoggingProfilePanel panel = newPanel();
        assertNotNull(findButtonByTooltip(panel, "New Profile<br>").getIcon(), "New icon present");
        assertNotNull(findButtonByTooltip(panel, "Save<br>").getIcon(), "Save icon present");
        assertNotNull(findButtonByTooltip(panel, "Apply<br>").getIcon(), "Apply icon present");
        assertNotNull(findButtonByTooltip(panel, "Rename Profile<br>").getIcon(), "Rename icon present");
        assertNotNull(findButtonByTooltip(panel, "Delete<br>").getIcon(), "Delete icon present");
        assertNotNull(findButtonByTooltip(panel, "Refresh<br><br>").getIcon(), "Refresh icon present");
        // Reset to Default is back as a toolbar button (the former standalone reset
        // action, next to the two baseline reset buttons).
        assertNotNull(findButtonByTooltip(panel, "Reset to Default<br>").getIcon(),
                "Reset to Default icon present");
        // The two baseline reset buttons (plan F7): the disk glyph (Saved color) and the
        // download glyph (Applied color) — both carry icons, and the color matches the
        // baseline the button loads.
        assertNotNull(findButtonByTooltip(panel, "Reset to Saved<br>").getIcon(),
                "Reset to Saved icon present");
        assertNotNull(findButtonByTooltip(panel, "Reset to Applied<br>").getIcon(),
                "Reset to Applied icon present");
        // The standalone Reload button is GONE — its function is merged into
        // the Refresh one.
        assertNull(findButtonByTooltip(panel, "Reload"),
                "the standalone Reload button is gone (its function is merged into Refresh)");
        // The help (question mark) is an icon in the SAME style/size as the others.
        JButton help = findButtonByTooltip(panel, "Help<br>");
        assertNotNull(help, "the Help button is present");
        assertNotNull(help.getIcon(), "the Help glyph is an icon (no text)");
        assertEquals(findButtonByTooltip(panel, "Apply<br>").getIcon().getIconWidth(),
                help.getIcon().getIconWidth(),
                "the Help glyph uses the same icon size as the other toolbar glyphs");
    }

    @Test
    @DisplayName("the logging toolbar help button shares hover behavior and adapts to font size changes")
    void toolbarHelpButtonAdaptsToFontSize() {
        ModuleLoggingProfilePanel panel = newPanel();
        JButton help = findButtonByTooltip(panel, "Help<br>");
        assertNotNull(help);
        assertEquals(Cursor.DEFAULT_CURSOR, help.getCursor().getType(),
                "the help button must use the standard arrow cursor (not a hand) like every other profile toolbar action");

        Font originalFont = UIManager.getFont("Button.font");
        assertNotNull(originalFont);
        int[] iconWidths = new int[2];
        onEdt(() -> {
            try {
                iconWidths[0] = help.getIcon().getIconWidth();
                UIManager.put("Button.font", originalFont.deriveFont(originalFont.getSize2D() + 6f));
                panel.updateUI();
                iconWidths[1] = help.getIcon().getIconWidth();
            } finally {
                UIManager.put("Button.font", originalFont);
                panel.updateUI();
            }
        });
        assertTrue(iconWidths[1] > iconWidths[0],
                "the toolbar glyph size must grow when the UI font size grows");
    }

    @Test
    @DisplayName("combo renderer: the applied profile gets the applied color + check icon, others do not")
    void comboRendererMarksAppliedProfile() {
        ModuleLoggingProfilePanel panel = newPanel();
        JComboBox<String> combo = panel.getProfileCombo();
        @SuppressWarnings("unchecked")
        ListCellRenderer<String> renderer = (ListCellRenderer<String>) combo.getRenderer();
        JList<String> list = new JList<>();

        String notApplied = "definitely-not-applied-" + System.nanoTime();
        JLabel other = (JLabel) renderer.getListCellRendererComponent(list, notApplied, -1, false, false);
        assertNull(other.getIcon(), "a non-applied profile has no check icon");

        // Mirror the panel's own lookup: the applied marker of the test module.
        String marker;
        try {
            marker = new LoggingProfileRepository().getApplied("test-mod");
        } catch (Exception e) {
            marker = null;
        }
        boolean defaultApplied = application.utils.config.ReservedNames.isDefaultMarker(marker);
        String appliedEntry = defaultApplied ? ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY : marker;
        JLabel applied = (JLabel) renderer.getListCellRendererComponent(list, appliedEntry, -1, false, false);
        assertNotNull(applied.getIcon(), "the applied profile shows the check icon");
        assertEquals(GuiColors.getApplied(), applied.getForeground(), "the applied profile is painted green");
    }

    @Test
    @DisplayName("combo renderer: the selected profile uses the selected color — also while highlighted; applied stays green")
    void comboRendererPaintsSelectedProfileSavedEvenWhileHighlighted() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "selected-saved-color-" + System.nanoTime();
        Properties initial = new Properties();
        initial.setProperty("test.handler", "saved.handler");
        repo.create("test-mod", name, initial);
        repo.setApplied("test-mod", null);
        try {
            ModuleLoggingProfilePanel panel = newPanel();
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> combo.setSelectedItem(name));
            assertEquals(GuiColors.getSelected(), combo.getForeground(),
                    "the collapsed selection uses the same selected color as its popup row");

            @SuppressWarnings("unchecked")
            ListCellRenderer<String> renderer = (ListCellRenderer<String>) combo.getRenderer();
            JList<String> list = new JList<>();
            JLabel unselected = (JLabel) renderer.getListCellRendererComponent(list, name, -1, false, false);
            assertEquals(GuiColors.getSelected(), unselected.getForeground(),
                    "the selected (loaded) profile uses the selected color");

            JList<String> options = new JList<>();
            JLabel highlighted = (JLabel) renderer.getListCellRendererComponent(options, name, -1, true, false);
            assertEquals(GuiColors.getSelected(), highlighted.getForeground(),
                    "the selected profile keeps the selected color while highlighted");
            assertEquals(options.getSelectionBackground(), highlighted.getBackground(),
                    "the highlighted selected profile keeps the normal selection background");

            // The applied profile (the virtual "Default" entry — the module
            // marker is cleared above) keeps its green status color while
            // highlighted too (the database/Sqlite convention).
            JLabel appliedHighlighted = (JLabel) renderer.getListCellRendererComponent(
                    options, ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY, -1, true, false);
            assertEquals(GuiColors.getApplied(), appliedHighlighted.getForeground(),
                    "the applied profile keeps its applied (green) color while highlighted");
        } finally {
            repo.setApplied("test-mod", null);
            cleanupProfiles(name);
        }
    }

    @Test
    @DisplayName("setApplyHook is chainable (returns the same panel instance)")
    void applyHookChainable() {
        final ModuleLoggingProfilePanel[] before = new ModuleLoggingProfilePanel[1];
        final ModuleLoggingProfilePanel[] after = new ModuleLoggingProfilePanel[1];
        onEdt(() -> {
            ModuleLoggingProfilePanel p = new ModuleLoggingProfilePanel(new TestProvider());
            before[0] = p;
            after[0] = p.setApplyHook(name -> { });
        });
        assertSame(before[0], after[0], "setApplyHook returns the same instance");
    }

    @Test
    @DisplayName("typing and deleting keep the keyboard focus in the row editor")
    void typingKeepsFocusInRowEditor() {
        // Repro of the reported bug: in the handlers field only the first
        // character landed (later: after one backspace the field dead-locked).
        // Cause: the per-keystroke update re-rendered the row grid
        // (removeAll + re-add) and detaching the focused field dropped the AWT
        // keyboard focus â€” the follow-up focus request races the AWT focus
        // machinery and silently loses. The per-keystroke path must update the
        // rows in place and never detach the focused editor.
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        final Object[] refs = new Object[2]; // [0]=JFrame, [1]=JTextField
        final AtomicReference<Throwable> error = new AtomicReference<>();
        onEdt(() -> {
            try {
                ModuleLoggingProfilePanel panel = new ModuleLoggingProfilePanel(new TestProvider());
                JComponent handler = editorAfterLabel(panel, "test.handler");
                assertInstanceOf(JComboBox.class, handler, "the handler row is an editable combo (the node configuration pattern)");
                JFrame frame = new JFrame("logging-focus-test-owner");
                frame.setLayout(new BorderLayout());
                frame.add(panel);
                frame.setSize(700, 600);
                frame.setVisible(true);
                refs[0] = frame;
                refs[1] = editorTextFieldOf((JComponent) ((JComboBox<?>) handler).getEditor().getEditorComponent());
            } catch (Throwable t) {
                error.set(t);
            }
        });
        assertNull(error.get(), "the panel must be constructable in a frame: " + error.get());
        JFrame frame = (JFrame) refs[0];
        assertTrue(awaitActive(frame), "the test window could not be activated");
        JTextField field = (JTextField) refs[1];
        try {
            onEdt(() -> field.requestFocusInWindow());
            assertTrue(awaitFocusOwner(field), "the field gains focus on click");

            // Type "abc" without re-clicking â€” exactly the user's repro.
            for (char c : "abc".toCharArray()) {
                onEdt(() -> {
                    field.dispatchEvent(new KeyEvent(field, KeyEvent.KEY_PRESSED,
                            System.nanoTime(), 0, KeyEvent.VK_UNDEFINED, KeyEvent.CHAR_UNDEFINED));
                    field.dispatchEvent(new KeyEvent(field, KeyEvent.KEY_TYPED,
                            System.nanoTime(), 0, 0, c));
                });
            }
            assertTrue(field.getText().endsWith("abc"),
                    "all three characters must land in the field, got: " + field.getText());

            // Backspace once, then type again â€” the follow-up regression:
            // after one deletion the field dead-locked (no further typing or
            // deleting was possible at all).
            onEdt(() -> field.dispatchEvent(new KeyEvent(field, KeyEvent.KEY_PRESSED,
                    System.nanoTime(), 0, KeyEvent.VK_BACK_SPACE, KeyEvent.CHAR_UNDEFINED)));
            assertTrue(field.getText().endsWith("ab"),
                    "the backspace must delete the last character, got: " + field.getText());
            onEdt(() -> {
                field.dispatchEvent(new KeyEvent(field, KeyEvent.KEY_PRESSED,
                        System.nanoTime(), 0, KeyEvent.VK_UNDEFINED, KeyEvent.CHAR_UNDEFINED));
                field.dispatchEvent(new KeyEvent(field, KeyEvent.KEY_TYPED,
                        System.nanoTime(), 0, 0, 'x'));
            });
            assertTrue(field.getText().endsWith("abx"),
                    "typing must still work after a deletion, got: " + field.getText());
            assertTrue(awaitFocusOwner(field),
                    "the row editor must keep the keyboard focus across typing "
                            + "and deletion â€” otherwise every further keystroke "
                            + "is lost (the reported '1 character' bug)");
        } finally {
            onEdt(() -> ((JFrame) refs[0]).dispose());
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static Component focusOwner() {
        return KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
    }

    /** Waits up to 3 s for the window to become active (requestFocusInWindow needs it). */
    private static boolean awaitActive(JFrame frame) {
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            if (onEdtBoolean(frame::isActive)) {
                return true;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return onEdtBoolean(frame::isActive);
    }

    private static boolean onEdtBoolean(java.util.function.BooleanSupplier action) {
        final boolean[] result = new boolean[1];
        onEdt(() -> result[0] = action.getAsBoolean());
        return result[0];
    }

    /** Waits (polling the EDT) until the given component is the focus owner. */
    private static boolean awaitFocusOwner(Component expected) {
        long deadline = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < deadline) {
            if (onEdtBoolean(() -> expected == focusOwner())) {
                return true;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    @Test
    @DisplayName("Save/Rename/Delete are disabled while the virtual 'Default' profile is selected")
    void profileActionsDisabledForDefaultProfile() {
        ModuleLoggingProfilePanel panel = newPanel();

        // The first combo entry (selected on construction) is the virtual "Default".
        JComboBox<String> combo = panel.getProfileCombo();
        assertEquals(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY, combo.getSelectedItem());

        assertFalse(findButtonByTooltip(panel, "Save<br>").isEnabled(),
                "Save is impossible for the built-in 'Default' profile â€” the button must not stay active");
        assertFalse(findButtonByTooltip(panel, "Rename Profile<br>").isEnabled(),
                "Rename is impossible for the built-in 'Default' profile â€” the button must not stay active");
        assertFalse(findButtonByTooltip(panel, "Delete<br>").isEnabled(),
                "Delete is impossible for the built-in 'Default' profile â€” the button must not stay active");

        // The actions that ARE meaningful with 'Default' selected stay enabled.
        assertTrue(findButtonByTooltip(panel, "New Profile<br>").isEnabled());
        assertTrue(findButtonByTooltip(panel, "Apply<br>").isEnabled());
        assertTrue(findButtonByTooltip(panel, "Refresh<br><br>").isEnabled());

        // The Help button shows the core's generic help out of the box (no host supplier).
        assertTrue(findButtonByTooltip(panel, "Help<br>").isEnabled(),
                "Help is enabled by default — hosts without a supplier (e.g. the Logging "
                        + "module's 'Logging Profiles' tab) still get help");
    }

    @Test
    @DisplayName("the module's applied profile is pre-selected in the profile menu on construction")
    void appliedProfilePreselectedOnConstruction() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "zz-preselect-" + System.nanoTime();
        try {
            repo.setApplied("test-mod", null); // deterministic start: nothing applied
            repo.create("test-mod", name, new Properties());
            repo.setApplied("test-mod", name);

            ModuleLoggingProfilePanel panel = newPanel();
            assertEquals(name, panel.getProfileCombo().getSelectedItem(),
                    "the module's applied profile is the default selection in the profile menu");
        } finally {
            try {
                repo.setApplied("test-mod", null);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            try {
                repo.delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("the default apply message explains module-default scope as a short bulleted list")
    void defaultApplyMessageStatesModuleScope() {
        ModuleLoggingProfilePanel panel = newPanel();

        String msg = panel.defaultApplyMessage("myprofile", false);
        assertTrue(msg.contains("Sets this profile's initial values as the module's applied reference"),
                "the message states that the profile's initial values become the applied reference");
        assertTrue(msg.contains("cross-profile comparison baseline"),
                "the message states that the applied reference is the cross-profile comparison baseline");
        assertTrue(msg.contains("Newly created node profiles will be linked to the applied logging profile"),
                "the message states that newly created node profiles are linked to the applied profile");
        assertTrue(msg.contains("take effect only for newly created nodes, or after a node/application restart"),
                "the message explains when saved changes take effect");
        assertTrue(msg.contains("with the saved changes loaded as initial values"),
                "the message states that saved changes are loaded as initial values");
        assertTrue(msg.contains("Would you like to proceed?"),
                "the message asks whether to apply the profile");
        assertFalse(msg.contains("does not change the logging of any running node"),
                "the verbose 'does not do' wording about running nodes is gone");
        assertFalse(msg.contains("existing node profiles are unchanged"),
                "the verbose 'does not do' wording about existing node profiles is gone");
        assertFalse(msg.contains("Restarting the application is optional"),
                "the redundant restart note is gone (the restart checkbox covers it)");
        assertFalse(msg.contains("<html"),
                "the message is plain text (it is rendered in a wrapped text area)");
        assertTrue(msg.contains("\n  • "),
                "the message presents its points as a bulleted list");

        String defMsg = panel.defaultApplyMessage(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY, true);
        assertTrue(defMsg.startsWith("Applying the logging profile '"
                        + ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY + "':"),
                "the dialog header names the built-in profile with the dropdown entry, not the on-disk name");
        assertFalse(defMsg.contains("logging-default"),
                "the reserved on-disk profile name never leaks into the user-facing message");
        assertTrue(defMsg.contains("Resets the module's applied reference to the built-in '"
                + ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY + "' profile"),
                "the 'Default' message states that the built-in logging profile is restored (the dropdown name)");
        assertTrue(defMsg.contains("its initial values become the cross-profile comparison baseline"),
                "the 'Default' message states that the built-in values become the comparison baseline");
        assertTrue(defMsg.contains("Newly created node profiles will have no logging assignment"),
                "the 'Default' message states that new node profiles get no assignment");
        assertTrue(defMsg.contains("Would you like to proceed?"),
                "the 'Default' message asks whether to apply the profile");
        assertFalse(defMsg.contains("does not change the logging of any running node"),
                "the 'Default' message no longer states that running nodes are unchanged");
        assertFalse(defMsg.contains("existing node profiles are unchanged"),
                "the 'Default' message no longer states that existing node profiles are unchanged");
    }

    @Test
    @DisplayName("the module Apply tooltip opens with the module-scoped 'mark as applied' paragraph")
    void applyTooltipStatesModuleScope() {
        ModuleLoggingProfilePanel panel = newPanel();
        JButton apply = findButtonByTooltip(panel, "Apply<br>");
        assertNotNull(apply, "the Apply button is present");
        String tooltip = apply.getToolTipText();
        assertTrue(tooltip.contains("Apply<br><br>Marks the selected profile as applied."),
                "the tooltip opens with the module-scoped mark-as-applied paragraph");
        assertTrue(tooltip.contains("cross-profile comparison baseline"),
                "the tooltip still describes the applied reference (the comparison baseline)");
        assertFalse(tooltip.contains("Links the selected profile to the node"),
                "the node-scoped wording is not part of the module tooltip");
    }

    @Test
    @DisplayName("module Apply exposes an unchecked optional restart control")
    void applyConfirmationHasOptionalRestartControl() {
        ModuleLoggingProfilePanel panel = newPanel();
        JCheckBox restartOption = new JCheckBox("Restart application after applying", false);
        final JComponent[] content = new JComponent[1];
        onEdt(() -> content[0] = panel.createApplyConfirmationContent("Apply this profile?", restartOption));

        assertNotNull(content[0], "the confirmation content is created");
        assertFalse(restartOption.isSelected(), "restart is not selected by default");
        assertTrue(SwingUtilities.isDescendingFrom(restartOption, content[0]),
                "the restart option is included in the confirmation content");
    }

    @Test
    @DisplayName("Apply requests restart only when the optional restart control is selected")
    void applyRestartIsOptional() {
        AtomicInteger restartRequests = new AtomicInteger();
        ModuleContext context = new ModuleContext() {
            @Override
            public Path getConfigDirectory() {
                return Path.of(".");
            }

            @Override
            public void requestRestart() {
                restartRequests.incrementAndGet();
            }

            @Override
            public void shutdown() {
            }
        };
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> holder[0] = new ModuleLoggingProfilePanel(context, new TestProvider()));

        onEdt(() -> holder[0].requestRestartAfterApply(true, false));
        assertEquals(0, restartRequests.get(), "an unchecked optional restart does not restart the application");

        onEdt(() -> holder[0].requestRestartAfterApply(true, true));
        assertEquals(1, restartRequests.get(), "a selected optional restart requests an application restart");
    }

    @Test
    @DisplayName("setHelpSupplier overrides the default help; null hides the Help button")
    void setHelpSupplierTogglesHelpButton() {
        ModuleLoggingProfilePanel panel = newPanel();
        JButton help = findButtonByTooltip(panel, "Help<br>");
        assertTrue(help.isEnabled() && help.isVisible(),
                "the Help button is enabled out of the box (core default help)");

        onEdt(() -> panel.setHelpSupplier(null));
        assertFalse(help.isEnabled(), "an explicit null supplier hides the Help button");
        assertFalse(help.isVisible(), "an explicit null supplier hides the Help button");

        onEdt(() -> {
            javax.swing.JPanel p = application.utils.gui.HelpDialog.content();
            p.add(application.utils.gui.HelpDialog.paragraph("Custom host help"));
            panel.setHelpSupplier(() -> p);
        });
        assertTrue(help.isEnabled() && help.isVisible(),
                "a host supplier re-enables (and overrides) the Help button");
    }

    @Test
    @DisplayName("clicking Help shows the compact structured default help dialog (no host supplier registered)")
    void helpShowsDefaultHelpDialog() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display (modal dialog)");
        AtomicReference<String> captured = new AtomicReference<>();
        AtomicInteger capturedWidth = new AtomicInteger(-1);
        AtomicReference<JDialog> dialogRef = new AtomicReference<>();
        Rectangle[] dialogBounds = new Rectangle[1];
        Rectangle[] ownerBounds = new Rectangle[1];
        boolean[] scrollbarsVisible = new boolean[2];
        CountDownLatch shown = new CountDownLatch(1);
        onEdt(() -> {
            JFrame owner = new JFrame("help-test-owner");
            ModuleLoggingProfilePanel panel = new ModuleLoggingProfilePanel(new TestProvider());
            owner.add(panel);
            owner.setSize(900, 700);
            owner.setLocationRelativeTo(null);
            owner.setVisible(true);
            // Auto-close the modal help dialog as soon as it appears.
            Timer closer = new Timer(300, e -> {
                for (Window w : Window.getWindows()) {
                    if (w instanceof JDialog dialog && dialog.isShowing()
                            && "Logging Profile Help".equals(dialog.getTitle())) {
                        dialogRef.set(dialog);
                        // Capture: dialog title + every label text of the structured content
                        // + the Close button text.
                        String text = dialog.getTitle();
                        text = text + " | " + String.join(" ", allButtonTexts(dialog));
                        text = text + " | " + String.join(" ", allLabels(dialog));
                        text = text + " | " + String.join(" ", allTabTitles(dialog));
                        captured.set(text);
                        capturedWidth.set(dialog.getWidth());
                        JScrollPane scroll = findFirst(dialog, JScrollPane.class);
                        scrollbarsVisible[0] = scroll.getHorizontalScrollBar().isVisible();
                        scrollbarsVisible[1] = scroll.getVerticalScrollBar().isVisible();
                        dialogBounds[0] = new Rectangle(dialog.getLocationOnScreen(), dialog.getSize());
                        ownerBounds[0] = new Rectangle(owner.getLocationOnScreen(), owner.getSize());
                        dialog.dispose();
                        shown.countDown();
                        ((Timer) e.getSource()).stop();
                        return;
                    }
                }
            });
            closer.setRepeats(true);
            closer.start();
            findButtonByTooltip(panel, "Help<br>").doClick(); // blocks until the dialog closes
        });
        assertTrue(shown.await(10, TimeUnit.SECONDS), "the Help dialog appeared");
        String text = captured.get();
        assertNotNull(text, "the Help dialog was captured");
        assertTrue(text.contains("Logging Profile Help"), "the dialog title (got: " + text + ")");
        assertFalse(text.contains("Row colors"), "Show values state details stay in their dedicated popup");
        assertFalse(text.contains("Unsaved Applied"), "the general help does not repeat Show values state details");
        assertFalse(text.contains("Show values"), "the general help does not explain the Show values filter");
        assertTrue(text.contains("Toolbar actions"), "the default help lists the toolbar actions");
        assertTrue(text.contains("Apply"), "the default help explains Apply");
        assertTrue(text.contains("Delete"), "the default help explains Delete");
        assertTrue(text.contains("Close"), "the dialog has a Close button");
        assertTrue(capturedWidth.get() <= java.awt.Toolkit.getDefaultToolkit().getScreenSize().width,
                "the dialog fits within the screen (width=" + capturedWidth.get() + ")");
        assertFalse(scrollbarsVisible[0], "the initial dialog width fits without a horizontal scrollbar");
        assertFalse(scrollbarsVisible[1], "the initial dialog height fits without a vertical scrollbar");
        assertNotNull(dialogBounds[0], "dialog bounds were captured");
        assertNotNull(ownerBounds[0], "owner bounds were captured");
        assertEquals(ownerBounds[0].getCenterX(), dialogBounds[0].getCenterX(), 2.0,
                "the popup is centered horizontally over its owning window");
        assertEquals(ownerBounds[0].getCenterY(), dialogBounds[0].getCenterY(), 2.0,
                "the popup is centered vertically over its owning window");
        JDialog dialog = dialogRef.get();
        assertNotNull(dialog, "the help dialog reference was captured");
        onEdt(() -> {
            for (Window w : Window.getWindows()) {
                if (w instanceof JFrame f && "help-test-owner".equals(f.getTitle())) {
                    f.dispose();
                }
            }
        });
    }

    @Test
    @DisplayName("the Show values popup contains the visible state legend and fits without default scrollbars")
    void showValuesPopupContainsStateLegend() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display (modal dialog)");
        AtomicReference<String> captured = new AtomicReference<>();
        boolean[] scrollbarsVisible = new boolean[2];
        CountDownLatch shown = new CountDownLatch(1);
        onEdt(() -> {
            JFrame owner = new JFrame("show-values-test-owner");
            ModuleLoggingProfilePanel panel = new ModuleLoggingProfilePanel(new TestProvider());
            owner.add(panel);
            owner.setSize(900, 700);
            owner.setLocationRelativeTo(null);
            owner.setVisible(true);
            Timer closer = new Timer(300, e -> {
                for (Window w : Window.getWindows()) {
                    if (w instanceof JDialog dialog && dialog.isShowing()
                            && "Show values".equals(dialog.getTitle())) {
                        String text = String.join(" ", allLabels(dialog));
                        captured.set(text);
                        JScrollPane scroll = findFirst(dialog, JScrollPane.class);
                        scrollbarsVisible[0] = scroll.getHorizontalScrollBar().isVisible();
                        scrollbarsVisible[1] = scroll.getVerticalScrollBar().isVisible();
                        dialog.dispose();
                        shown.countDown();
                        ((Timer) e.getSource()).stop();
                        return;
                    }
                }
            });
            closer.setRepeats(true);
            closer.start();
            findButtonByTooltip(panel, "Show values information").doClick();
        });
        assertTrue(shown.await(10, TimeUnit.SECONDS), "the Show values popup appeared");
        String text = captured.get();
        assertNotNull(text, "the Show values popup was captured");
        for (String state : List.of("Unsaved", "Unsaved Applied", "Unsaved Init",
                "Saved", "Saved Init", "Saved Applied")) {
            assertTrue(text.contains(state), "the popup explains visible state '" + state + "': " + text);
        }
        assertTrue(text.contains("Choose which row states to show"),
                "the popup explains the Show values checkboxes");
        assertFalse(text.contains("Toolbar actions"), "toolbar details stay in the general help");
        assertFalse(scrollbarsVisible[0], "the default Show values popup has no horizontal scrollbar");
        assertFalse(scrollbarsVisible[1], "the default Show values popup has no vertical scrollbar");
        onEdt(() -> {
            for (Window w : Window.getWindows()) {
                if (w instanceof JFrame f && "show-values-test-owner".equals(f.getTitle())) {
                    f.dispose();
                }
            }
        });
    }

    @Test
    @DisplayName("Save/Rename/Delete enable for a real profile and disable again when 'Default' is reselected")
    void profileActionsToggleWithSelection() {
        ModuleLoggingProfilePanel panel = newPanel();
        JComboBox<String> combo = panel.getProfileCombo();

        String name = "toggle-btns-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromCurrentState(name));
        try {
            assertEquals(name, combo.getSelectedItem(), "the new profile is selected after creation");
            // The Save/Apply split: right after creation the editor mirrors the
            // saved profile exactly, so there is nothing to save yet — Save
            // stays disabled until a row actually changes.
            assertFalse(findButtonByTooltip(panel, "Save<br>").isEnabled(),
                    "Save is not valid while there are no unsaved changes");
            // An unsaved change lights Save up (it is valid for an on-disk profile now).
            JComboBox<?> level = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.level"));
            onEdt(() -> level.setSelectedItem("DEBUG"));
            assertTrue(findButtonByTooltip(panel, "Save<br>").isEnabled(),
                    "Save is valid while the profile has unsaved changes");
            assertTrue(findButtonByTooltip(panel, "Rename Profile<br>").isEnabled(),
                    "Rename is valid for an on-disk profile");
            assertTrue(findButtonByTooltip(panel, "Delete<br>").isEnabled(), "Delete is valid for an on-disk profile");

            onEdt(() -> combo.setSelectedItem(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY));
            assertFalse(findButtonByTooltip(panel, "Save<br>").isEnabled(),
                    "back to 'Default' â€” Save is disabled again");
            assertFalse(findButtonByTooltip(panel, "Rename Profile<br>").isEnabled(),
                    "back to 'Default' â€” Rename is disabled again");
            assertFalse(findButtonByTooltip(panel, "Delete<br>").isEnabled(),
                    "back to 'Default' â€” Delete is disabled again");
        } finally {
            // Self-cleaning: never leave a test profile in the runtime conf root.
            try {
                new LoggingProfileRepository().delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("selectProfile picks a listed profile and reloads the editor; unknown names are a no-op")
    void selectProfileSelectsAndLoads() {
        ModuleLoggingProfilePanel panel = newPanel();
        JComboBox<String> combo = panel.getProfileCombo();

        String name = "select-profile-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromCurrentState(name));
        try {
            // Back to the virtual 'Default' entry, then programmatically re-select the profile.
            onEdt(() -> combo.setSelectedItem(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY));

            // An unsaved change is discarded by the reload.
            JComboBox<?> level = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.level"));
            onEdt(() -> level.setSelectedItem("DEBUG"));

            final boolean[] ok = {false};
            onEdt(() -> ok[0] = panel.selectProfile(name));
            assertTrue(ok[0], "selectProfile reports success for a listed profile");
            assertEquals(name, combo.getSelectedItem(), "selectProfile selects the listed profile");
            assertEquals("INFO", String.valueOf(level.getSelectedItem()),
                    "selectProfile reloads the editor from the saved profile (the unsaved change is discarded)");

            final boolean[] no = {true};
            onEdt(() -> no[0] = panel.selectProfile("no-such-profile"));
            assertFalse(no[0], "an unknown entry is a no-op");
            assertEquals(name, combo.getSelectedItem(), "an unknown entry leaves the selection untouched");
        } finally {
            // Self-cleaning: never leave a test profile in the runtime conf root.
            try {
                new LoggingProfileRepository().delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }


    // â”€â”€ Test fixture â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    @Test
    @DisplayName("a clean profile switch shows no unsaved rows (no stale values, no false dirty rows)")
    void cleanProfileSwitchShowsNoUnsavedRows() {
        ModuleLoggingProfilePanel panel = newPanel();
        String a = "clean-switch-a-" + System.nanoTime();
        String b = "clean-switch-b-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromDefaults(a));
        try {
            onEdt(() -> panel.createProfileFromDefaults(b));
            // Switch B → A (the user combo action path).
            onEdt(() -> panel.getProfileCombo().setSelectedItem(a));
            SearchMatchLabel label = labelWithText(panel, "test.handler");
            assertNotNull(label, "the test.handler row label is present: " + allLabels(panel));
            assertEquals(GuiColors.getApplied(), label.getForeground(),
                    "a clean switch leaves the row applied (green)");
            assertFalse(allLabels(panel).stream().anyMatch(l -> l.endsWith(" *")),
                    "no row may carry the unsaved star after a clean switch; " + allLabels(panel));
        } finally {
            cleanupProfiles(a, b);
        }
    }

    @Test
    @DisplayName("unsaved edits survive a profile switch (per-profile workspace) and the combo marks the profile dirty")
    void dirtyEditSurvivesProfileSwitch() {
        ModuleLoggingProfilePanel panel = newPanel();
        String a = "dirty-switch-a-" + System.nanoTime();
        String b = "dirty-switch-b-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromDefaults(a));
        try {
            JTextField handler = rowEditorText(panel, "test.handler");
            onEdt(() -> handler.setText("unsaved.handler.value"));
            // Switch away: the editor state of 'a' must be kept in memory.
            onEdt(() -> panel.createProfileFromDefaults(b));
            // 'a' is dirty: its combo entry carries the trailing star.
            onEdt(() -> panel.getProfileCombo().setSelectedItem(a));
            // The unsaved edit is restored on the switch back (the row is starred).
            SearchMatchLabel starred = labelWithText(panel, "test.handler *");
            assertNotNull(starred, "the restored row is unsaved (starred): " + allLabels(panel));
            assertEquals(GuiColors.getUnsaved(), starred.getForeground(),
                    "the restored row is colored unsaved");
            assertEquals("unsaved.handler.value",
                    rowEditorText(panel, "test.handler *").getText(),
                    "the unsaved edit is restored on the switch back");
            // The combo renderer marks the dirty profile with the trailing star.
            ListCellRenderer<? super String> renderer = panel.getProfileCombo().getRenderer();
            JLabel cell = (JLabel) renderer.getListCellRendererComponent(
                    new JList<>(new String[]{a, b}), a, 0, false, false);
            assertEquals(a + " *", cell.getText(),
                    "the dirty profile carries the trailing star in the combo");
        } finally {
            cleanupProfiles(a, b);
        }
    }

    @Test
    @DisplayName("loading a profile sets EVERY row (missing keys get the default, not the previous profile's value)")
    void missingKeysLoadDefaultsNotStaleValues() {
        ModuleLoggingProfilePanel panel = newPanel();
        String a = "stale-keys-a-" + System.nanoTime();
        String b = "stale-keys-b-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromDefaults(a));
        try {
            // Give 'a' a distinctive value on one row and save it.
            onEdt(() -> rowEditorText(panel, "test.handler").setText("custom.handler.a"));
            onEdt(findButtonByTooltip(panel, "Save<br>")::doClick);
            // Profile 'b' on disk defines ONLY test.level (no test.handler at all).
            Properties partial = new Properties();
            partial.setProperty("test.level", "DEBUG");
            try {
                new LoggingProfileRepository().saveProps("test-mod", b, partial);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            // Re-scan the profiles (the Refresh button).
            onEdt(findButtonByTooltip(panel, "Refresh<br><br>")::doClick);
            onEdt(() -> panel.getProfileCombo().setSelectedItem(b));
            assertEquals("java.util.logging.ConsoleHandler",
                    rowEditorText(panel, "test.handler").getText(),
                    "a key missing from the profile loads the application default, not the previous profile's value");
            assertEquals("DEBUG",
                    ((JComboBox<?>) editorAfterLabel(panel, "test.level")).getSelectedItem(),
                    "a key present in the profile loads its value");
            // Switch back: 'a's saved value comes back.
            onEdt(() -> panel.getProfileCombo().setSelectedItem(a));
            assertEquals("custom.handler.a",
                    rowEditorText(panel, "test.handler").getText(),
                    "switching back restores 'a's saved value");
        } finally {
            cleanupProfiles(a, b);
        }
    }

    @Test
    @DisplayName("saved-but-not-applied rows stay saved (yellow) across a profile switch round-trip")
    void savedProfileStaysSavedUntilApplied() {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        try {
            repo.setApplied("test-mod", null); // deterministic start: nothing applied
            Path legacySnapshotDir = repo.getLoggingDir("test-mod").resolve("applied");
            Files.createDirectories(legacySnapshotDir);
            Files.writeString(legacySnapshotDir.resolve("legacy.json"), "{}");
            ModuleLoggingProfilePanel panel = newPanel();
            String a = "saved-not-applied-a-" + System.nanoTime();
            String b = "saved-not-applied-b-" + System.nanoTime();
            onEdt(() -> panel.createProfileFromDefaults(a));
            try {
                // Save a custom value in 'a' (nothing is applied: baseline = defaults).
                onEdt(() -> rowEditorText(panel, "test.handler").setText("custom.handler.a"));
                onEdt(findButtonByTooltip(panel, "Save<br>")::doClick);
                assertEquals(GuiColors.getSaved(), labelWithText(panel, "test.handler").getForeground(),
                        "a saved value that is not applied is colored saved (yellow)");

                // Switch away and back: the row must STAY saved (yellow), not flip to applied.
                onEdt(() -> panel.createProfileFromDefaults(b));
                onEdt(() -> panel.getProfileCombo().setSelectedItem(a));
                assertEquals(GuiColors.getSaved(),
                        labelWithText(panel, "test.handler").getForeground(),
                        "the row stays saved (yellow) after the switch round-trip — it is not applied");
            } finally {
                cleanupProfiles(a, b);
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            try {
                repo.setApplied("test-mod", null);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("the module applied baseline is held in memory, independently from later saves")
    void appliedBaselineDrivesRowStatesWithoutSnapshots() {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String a = "applied-baseline-a-" + System.nanoTime();
        try {
            repo.setApplied("test-mod", null); // deterministic start: nothing applied
            ModuleLoggingProfilePanel panel = newPanel();
            Properties applied = new Properties();
            applied.setProperty("test.handler", "java.util.logging.ConsoleHandler");
            applied.setProperty("test.level", "INFO");
            repo.create("test-mod", a, applied);
            repo.setApplied("test-mod", a);
            repo.rememberAppliedBaseline("test-mod", a, applied);

            Properties saved = new Properties();
            saved.setProperty("test.handler", "custom.handler.a");
            saved.setProperty("test.level", "INFO");
            repo.saveProps("test-mod", a, saved);

            // A fresh panel in the same process reads the in-memory applied
            // values, not the profile file that was saved afterwards.
            ModuleLoggingProfilePanel fresh = newPanel();
            onEdt(() -> fresh.getProfileCombo().setSelectedItem(a));
            SearchMatchLabel initRowLabel = labelWithText(fresh, "test.handler");
            assertEquals(GuiColors.getSaved(), initRowLabel.getForeground(),
                    "a saved value matching the fresh panel's init snapshot but differing from applied is Saved Init (the saved color)");
            assertEquals(Font.BOLD, initRowLabel.getFont().getStyle(),
                    "the Saved Init row is bold (the init state's cue)");
            assertEquals(GuiColors.getApplied(),
                    labelWithText(fresh, "test.level").getForeground(),
                    "a value matching applied values is colored applied (green)");
            assertFalse(Files.exists(repo.getLoggingDir("test-mod").resolve("applied")),
                    "opening the panel removes legacy JSON snapshots and creates no replacement directory");
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            try {
                repo.setApplied("test-mod", null);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            cleanupProfiles(a);
        }
    }

    @Test
    @DisplayName("an applied profile uses its saved values as the initial applied baseline")
    void appliedProfileUsesSavedValuesAsInitialBaseline() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "applied-without-snapshot-" + System.nanoTime();
        Properties values = new Properties();
        values.setProperty("test.handler", "custom.handler");
        values.setProperty("test.level", "WARN");
        try {
            repo.create("test-mod", name, values);
            repo.setApplied("test-mod", name);
            ModuleLoggingProfilePanel panel = newPanel();

            assertEquals(name, panel.getProfileCombo().getSelectedItem(),
                    "the applied profile is selected on construction");
            assertEquals(GuiColors.getApplied(), labelWithText(panel, "test.handler").getForeground(),
                    "the loaded saved handler value is shown as saved and applied");
            assertEquals(GuiColors.getApplied(), labelWithText(panel, "test.level").getForeground(),
                    "the loaded saved level value is shown as saved and applied");
            assertFalse(allLabels(panel).stream().anyMatch(label -> label.endsWith(" *")),
                    "loading an applied profile must not create unsaved rows");
        } finally {
            repo.setApplied("test-mod", null);
            cleanupProfiles(name);
        }
    }

    @Test
    @DisplayName("a global font change must not affect the computed row-state coloring (and updateUI re-applies it)")
    void fontChangePreservesRowStateColors() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String a = "font-color-a-" + System.nanoTime();
        try {
            repo.setApplied("test-mod", null); // deterministic start: nothing applied
            ModuleLoggingProfilePanel panel = newPanel();
            onEdt(() -> panel.createProfileFromDefaults(a));
            // Make the handler row dirty: the label + editor get the unsaved color.
            onEdt(() -> rowEditorText(panel, "test.handler").setText("custom.handler.a"));
            onEdt(() -> { });
            SearchMatchLabel dirtyLabel = labelWithText(panel, "test.handler *");
            assertNotNull(dirtyLabel, "the dirty row label carries the unsaved star");
            assertEquals(GuiColors.getUnsaved(), dirtyLabel.getForeground(),
                    "the dirty row label is the unsaved color before the font change");

            // === The global font size change, exactly as the appearance panel
            // performs it: new Label.font + a full UI tree update. ===
            Font before = UIManager.getFont("Label.font");
            assertNotNull(before, "Label.font must be defined");
            onEdt(() -> {
                AppearanceModule.updateCommonFontKeys(
                        new Font(before.getFamily(), before.getStyle(), before.getSize() + 3));
                SwingUtilities.updateComponentTreeUI(panel);
            });
            try {
                // The dirty row's state color must survive the font change —
                // updateUI() re-computed the states and re-applied the
                // CURRENT palette colors.
                SearchMatchLabel afterLabel = labelWithText(panel, "test.handler *");
                assertNotNull(afterLabel, "the dirty row label still carries the unsaved star after the font change");
                assertEquals(GuiColors.getUnsaved(), afterLabel.getForeground(),
                        "the row keeps its computed state color after a font size change");

                // Proof of the RE-COLORING path: simulate the lost color
                // (sentinel) and let the panel refresh its UI once more —
                // updateUI must restore the state color.
                onEdt(() -> afterLabel.setForeground(Color.MAGENTA));
                assertEquals(Color.MAGENTA, afterLabel.getForeground());
                onEdt(panel::updateUI);
                SearchMatchLabel refreshed = labelWithText(panel, "test.handler *");
                assertNotNull(refreshed, "the dirty row label is still there after the UI refresh");
                assertEquals(GuiColors.getUnsaved(), refreshed.getForeground(),
                        "a UI refresh must re-apply the row's state color");
            } finally {
                onEdt(() -> {
                    AppearanceModule.updateCommonFontKeys(before);
                    SwingUtilities.updateComponentTreeUI(panel);
                });
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            try {
                repo.setApplied("test-mod", null);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            cleanupProfiles(a);
        }
    }

    @Test
    @DisplayName("Apply is enabled for an on-disk profile that is not the applied one (unassigned profiles)")
    void applyEnabledForUnassignedProfile() {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        try {
            repo.setApplied("test-mod", null); // nothing applied
            ModuleLoggingProfilePanel panel = newPanel();
            String a = "apply-unassigned-" + System.nanoTime();
            onEdt(() -> panel.createProfileFromDefaults(a));
            try {
                assertTrue(findButtonByTooltip(panel, "Apply<br>").isEnabled(),
                        "Apply is enabled for an on-disk profile while nothing is applied (it can be assigned)");
            } finally {
                cleanupProfiles(a);
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            try {
                repo.setApplied("test-mod", null);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("Apply is enabled (Save and Apply) when the applied profile has unsaved editor changes")
    void applyEnabledWithUnsavedChangesOnAppliedProfile() {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String a = "apply-unsaved-" + System.nanoTime();
        try {
            repo.setApplied("test-mod", null); // deterministic start
            ModuleLoggingProfilePanel panel = newPanel();
            onEdt(() -> panel.createProfileFromDefaults(a));
            repo.setApplied("test-mod", a);
            repo.rememberAppliedBaseline("test-mod", a, repo.loadProps("test-mod", a));

            ModuleLoggingProfilePanel fresh = newPanel();
            onEdt(() -> fresh.getProfileCombo().setSelectedItem(a));
            assertFalse(findButtonByTooltip(fresh, "Apply<br>").isEnabled(),
                    "precondition: Apply is disabled while the applied profile is selected and clean");
            // An unsaved editor change must activate Apply — it then acts as
            // Save and Apply (persist the edit to the profile, then apply it).
            onEdt(() -> rowEditorText(fresh, "test.handler").setText("custom.handler.unsaved"));
            onEdt(() -> { });
            assertTrue(findButtonByTooltip(fresh, "Apply<br>").isEnabled(),
                    "Apply is enabled while the applied profile has unsaved editor changes (Save and Apply)");
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            try {
                repo.setApplied("test-mod", null);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            cleanupProfiles(a);
        }
    }

    @Test
    @DisplayName("Apply is disabled when the selected profile IS the applied one and nothing waits")
    void applyDisabledWhenAppliedAndClean() {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String a = "apply-applied-" + System.nanoTime();
        try {
            repo.setApplied("test-mod", null); // deterministic start
            ModuleLoggingProfilePanel panel = newPanel();
            onEdt(() -> panel.createProfileFromDefaults(a));
            repo.setApplied("test-mod", a);
            repo.rememberAppliedBaseline("test-mod", a, repo.loadProps("test-mod", a));

            ModuleLoggingProfilePanel fresh = newPanel();
            onEdt(() -> fresh.getProfileCombo().setSelectedItem(a));
            assertFalse(findButtonByTooltip(fresh, "Apply<br>").isEnabled(),
                    "Apply is disabled when the selected profile is the applied one and no change waits");
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            try {
                repo.setApplied("test-mod", null);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
            cleanupProfiles(a);
        }
    }

    @Test
    @DisplayName("the New Profile button creates a profile initialized with the application defaults (the editor state is NOT carried over)")
    void newProfileInitializedWithApplicationDefaults() {
        ModuleLoggingProfilePanel panel = newPanel();

        // The hover text carries the promise: the new profile's values WILL BE
        // the application default values. Carrying over the editor's current
        // state is what Save As is for — New Profile never does it.
        JButton newBtn = findButtonByTooltip(panel, "New Profile<br>");
        assertTrue(newBtn.getToolTipText().contains("initialized with"),
                "the tooltip must say the profile is initialized with the defaults: "
                        + newBtn.getToolTipText());
        assertTrue(newBtn.getToolTipText().contains("application default values"),
                "the tooltip must say the profile is initialized with the application defaults: "
                        + newBtn.getToolTipText());

        // Change a value in the editor — the new profile must NOT carry THAT.
        JTextField handler = rowEditorText(panel, "test.handler");
        onEdt(() -> handler.setText("custom.handler"));

        String name = "created-from-defaults-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromDefaults(name));
        try {
            assertEquals(name, panel.getProfileCombo().getSelectedItem(), "the new profile is selected after creation");
            // The panel's repository is bound to the runtime conf root; verify
            // through a fresh instance of the same root.
            Properties loaded = new LoggingProfileRepository().loadProps("test-mod", name);
            assertEquals("java.util.logging.ConsoleHandler", loaded.getProperty("test.handler"),
                    "the new profile carries the application default, NOT the editor's changed value");
            assertEquals("INFO", loaded.getProperty("test.level"),
                    "an untouched row keeps its application default value");
            assertFalse(allLabels(panel).stream().anyMatch(l -> l.endsWith(" *")),
                    "no row may carry the unsaved star right after creation; " + allLabels(panel));
        } finally {
            // Self-cleaning: never leave a test profile in the runtime conf root.
            try {
                new LoggingProfileRepository().delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("rows with pending changes carry the trailing unsaved star (node configuration convention); Save clears it")
    void unsavedRowIsStarredAndClearsOnSave() {
        ModuleLoggingProfilePanel panel = newPanel();
        String name = "unsaved-star-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromCurrentState(name));
        try {
            // The new profile holds exactly the editor state: nothing is unsaved.
            assertFalse(allLabels(panel).stream().anyMatch(l -> l.endsWith(" *")),
                    "no row may carry the unsaved star right after seeding; " + allLabels(panel));

            // Change a value: the row is starred in place.
            JComboBox<?> level = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.level"));
            onEdt(() -> level.setSelectedItem("DEBUG"));
            List<String> labels = allLabels(panel);
            assertTrue(labels.stream().anyMatch(l -> l != null && l.startsWith("test.level") && l.endsWith("*")),
                    "the changed row carries the trailing star; labels=" + labels);
            assertNotNull(labelWithText(panel, "test.level *"), "the starred row label is present");

            // Save: the editor now mirrors the saved content — the star clears.
            onEdt(() -> findButtonByTooltip(panel, "Save<br>").doClick());
            assertFalse(allLabels(panel).stream().anyMatch(l -> l.endsWith(" *")),
                    "Save must clear the unsaved star; " + allLabels(panel));
        } finally {
            // Self-cleaning: never leave a test profile in the runtime conf root.
            try {
                new LoggingProfileRepository().delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    @Test
    @DisplayName("the profile combo's dirty star tracks the live editor state (appears on edit, clears on revert to the saved value)")
    void profileComboDirtyStarTracksLiveEdits() {
        ModuleLoggingProfilePanel panel = newPanel();
        String name = "profile-dirty-star-" + System.nanoTime();
        onEdt(() -> panel.createProfileFromCurrentState(name));
        try {
            JComboBox<?> level = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.level"));
            final String[] saved = new String[1];
            onEdt(() -> saved[0] = (String) level.getSelectedItem());
            // Pick a guaranteed-different level so the edit is always a real change.
            final String changed = "OFF".equals(saved[0]) ? "INFO" : "OFF";

            // A freshly created profile is clean — no dirty star in the profile menu.
            assertEquals(name, profileCellText(panel, name),
                    "a freshly created profile carries no dirty star; got: " + profileCellText(panel, name));

            // A live edit must immediately star the profile in the combo.
            onEdt(() -> level.setSelectedItem(changed));
            assertEquals(name + " *", profileCellText(panel, name),
                    "a live edit must immediately star the profile in the combo; got: " + profileCellText(panel, name));

            // Reverting to the saved value must immediately clear the star.
            onEdt(() -> level.setSelectedItem(saved[0]));
            assertEquals(name, profileCellText(panel, name),
                    "reverting to the saved value must immediately clear the profile star; got: " + profileCellText(panel, name));
        } finally {
            // Self-cleaning: never leave a test profile in the runtime conf root.
            try {
                new LoggingProfileRepository().delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    /** The text the profile combo's renderer paints for the given profile entry (star included when dirty). */
    private static String profileCellText(ModuleLoggingProfilePanel panel, String profile) {
        final String[] text = new String[1];
        onEdt(() -> {
            @SuppressWarnings("unchecked")
            ListCellRenderer<String> renderer = (ListCellRenderer<String>) panel.getProfileCombo().getRenderer();
            JList<String> list = new JList<>();
            JLabel cell = (JLabel) renderer.getListCellRendererComponent(list, profile, -1, false, false);
            text[0] = cell.getText();
        });
        return text[0];
    }

    @Test
    @DisplayName("editing the virtual 'Default' profile immediately updates its profile and row stars")
    void unsavedRowIsStarredUnderDefaultProfile() {
        ModuleLoggingProfilePanel panel = newPanel();
        JComboBox<String> profileCombo = panel.getProfileCombo();
        assertEquals(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY, profileCombo.getSelectedItem());
        assertEquals(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY,
                profileCellText(panel, ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY),
                "the clean virtual default starts without a star");

        JComboBox<?> level = assertInstanceOf(JComboBox.class, editorAfterLabel(panel, "test.level"));
        final String[] saved = new String[1];
        onEdt(() -> saved[0] = (String) level.getSelectedItem());
        String changed = "OFF".equals(saved[0]) ? "INFO" : "OFF";
        onEdt(() -> level.setSelectedItem(changed));

        List<String> labels = allLabels(panel);
        assertTrue(labels.stream().anyMatch(l -> l != null && l.startsWith("test.level") && l.endsWith("*")),
                "the changed row carries the trailing star; labels=" + labels);
        assertEquals(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY + " *",
                profileCellText(panel, ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY),
                "the collapsed selection's renderer immediately marks the dirty virtual default");

        onEdt(() -> level.setSelectedItem(saved[0]));
        assertEquals(ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY,
                profileCellText(panel, ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY),
                "reverting to the saved value immediately removes the virtual-default star");
    }

    /**
     * The "same line" contract under appearance font changes: EVERY input of the
     * editor area (the add-key key / value fields, the add-key level combo and
     * every row's value editor) reports exactly
     * {@link ConfigurationUtils#standardControlHeight()} as its preferred and
     * minimum height — both under the default font and after a global font
     * change plus an L&F walk (the non-default appearance profile scenario where
     * the add-key inputs drifted out of line with their combo siblings).
     */
    @Test
    @DisplayName("editor inputs keep the standard height under an appearance font change")
    void editorInputsTrackStandardHeightUnderFontChange() {
        ModuleLoggingProfilePanel panel = newPanel();
        onEdt(() -> {
            assertInputsAtStandardHeight(panel, "default font");
            // The appearance module's font path: update the UIManager font keys,
            // then walk the panel's UI (what an appearance change does to it).
            AppearanceModule.updateCommonFontKeys(new Font("Dialog", Font.PLAIN, 15));
            SwingUtilities.updateComponentTreeUI(panel);
            panel.revalidate();
            assertInputsAtStandardHeight(panel, "after font change");
            // restore the defaults for the other tests
            AppearanceModule.updateCommonFontKeys(null);
            SwingUtilities.updateComponentTreeUI(panel);
            panel.revalidate();
        });
    }

    /** Every standard-height input of the panel reports the CURRENT standard height. */
    private static void assertInputsAtStandardHeight(ModuleLoggingProfilePanel panel, String context) {
        List<JComponent> inputs = new ArrayList<>();
        collectStandardHeightInputs(panel, inputs);
        assertFalse(inputs.isEmpty(), "the add-key inputs and row editors are expected (" + context + ")");
        int standard = ConfigurationUtils.standardControlHeight();
        for (JComponent input : inputs) {
            assertEquals(standard, input.getPreferredSize().height,
                    "preferred height of " + input + " (" + context + ")");
            assertEquals(standard, input.getMinimumSize().height,
                    "minimum height of " + input + " (" + context + ")");
        }
    }

    /** Collects every {@link ConfigurationUtils.StandardHeightTextField} / {@code StandardHeightComboBox}. */
    private static void collectStandardHeightInputs(Container parent, List<JComponent> out) {
        for (Component child : parent.getComponents()) {
            if (child instanceof ConfigurationUtils.StandardHeightTextField
                    || child instanceof ConfigurationUtils.StandardHeightComboBox<?>) {
                out.add((JComponent) child);
            }
            if (child instanceof Container container) {
                collectStandardHeightInputs(container, out);
            }
        }
    }

    /** The first {@link SearchMatchLabel} whose base text matches the given text (may be null). */
    private static SearchMatchLabel labelWithText(Container root, String text) {
        return findAll(root, SearchMatchLabel.class).stream()
                .filter(l -> baseLabelText(text).equals(baseLabelText(l.getText())))
                .findFirst()
                .orElse(null);
    }

    private static void cleanupProfiles(String... names) {
        for (String name : names) {
            try {
                new LoggingProfileRepository().delete("test-mod", name);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }

    /** A provider on a CURATED module id (system): the panel offers the key dropdown + info icons. */
    static final class CuratedTestProvider extends ModuleLoggingProvider {
        @Override
        public ModuleLoggingProfile getProfile() {
            return new ModuleLoggingProfile() {
                @Override
                public String getModuleId() {
                    return "system";
                }

                @Override
                public String getDisplayName() {
                    return "System Test Module";
                }

                @Override
                public String getDescription() {
                    return "curated test provider";
                }

                @Override
                public Map<String, String> getDefaults() {
                    return Map.of("level", "WARN");
                }
            };
        }
    }

    private static ModuleLoggingProfilePanel newCuratedPanel() {
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> holder[0] = new ModuleLoggingProfilePanel(new CuratedTestProvider()));
        return holder[0];
    }

    @SuppressWarnings("unchecked")
    private static JComboBox<String> findKeyCombo(Container root) {
        return findComboByTooltip(root,
                "Pick a key from the list (or type your own), then press '+' to add it. "
                        + "Picking a suggested key auto-fills its default value.");
    }

    private static int countInfoButtons(Container root) {
        final int[] count = {0};
        countInfoButtons(root, count);
        return count[0];
    }

    private static void countInfoButtons(Container c, int[] count) {
        for (Component child : c.getComponents()) {
            if (child instanceof JButton button
                    && "What this key controls (click for details)".equals(button.getToolTipText())) {
                count[0]++;
            }
            if (child instanceof Container container) {
                countInfoButtons(container, count);
            }
        }
    }

    /** Invokes the key dropdown's action listeners (what a real selection / Enter triggers). */
    private static void fireKeyComboAction(JComboBox<String> combo) {
        for (ActionListener listener : combo.getActionListeners()) {
            listener.actionPerformed(new ActionEvent(combo, ActionEvent.ACTION_PERFORMED, ""));
        }
    }

    @Test
    @DisplayName("a curated module offers the key dropdown (not the plain field) and a row-end info icon")
    void curatedModuleShowsKeyDropdownAndInfoIcons() {
        assumeFalse(GraphicsEnvironment.isHeadless());
        ModuleLoggingProfilePanel panel = newCuratedPanel();
        onEdt(() -> {
            assertNotNull(findKeyCombo(panel), "the key input is the suggested-key dropdown");
            assertNull(findAddKeyInput(panel), "the plain text key field is absent for a curated module");
            assertTrue(countInfoButtons(panel) > 0, "every row carries a row-end info icon");
            // The dropdown lists the module's curated keys that are not already rows.
            assertFalse(findKeyCombo(panel).getItemCount() == 0, "the dropdown has candidate keys");
        });
    }

    @Test
    @DisplayName("a module with no curated keys keeps the plain text key field and no info icons")
    void nonCuratedModuleKeepsTextFieldAndNoInfoIcons() {
        assumeFalse(GraphicsEnvironment.isHeadless());
        ModuleLoggingProfilePanel panel = newPanel();
        onEdt(() -> {
            assertNotNull(findAddKeyInput(panel), "the plain text key field is present");
            assertNull(findKeyCombo(panel), "no dropdown for a module without curated keys");
            assertEquals(0, countInfoButtons(panel), "no info icons for a module without curated keys");
        });
    }

    @Test
    @DisplayName("selecting a log-level key auto-fills the 'log level' checkbox and the level value")
    void selectingLevelKeyAutoFillsLevelValue() {
        assumeFalse(GraphicsEnvironment.isHeadless());
        ModuleLoggingProfilePanel panel = newCuratedPanel();
        onEdt(() -> {
            JComboBox<String> keyCombo = findKeyCombo(panel);
            assertNotNull(keyCombo);
            keyCombo.setSelectedItem("org.eclipse.jetty.level"); // default OFF (a log level)
            fireKeyComboAction(keyCombo);
            JCheckBox levelBox = findAddKeyLevelBox(panel);
            JComboBox<String> levelInput = findAddKeyLevelCombo(panel);
            JTextField textInput = findKeyValueInput(panel);
            assertTrue(levelBox.isSelected(), "the 'log level' checkbox is selected for a level default");
            assertTrue(levelInput.isVisible(), "selecting a level key shows the level selector");
            assertFalse(textInput.isVisible(), "selecting a level key hides the plain text field");
            assertEquals("OFF", levelInput.getSelectedItem(),
                    "the level combo is pre-filled with the key's default");
        });
    }

    @Test
    @DisplayName("selecting a non-level key auto-fills the plain value field and leaves the checkbox clear")
    void selectingTextKeyAutoFillsTextValue() {
        assumeFalse(GraphicsEnvironment.isHeadless());
        ModuleLoggingProfilePanel panel = newCuratedPanel();
        onEdt(() -> {
            JComboBox<String> keyCombo = findKeyCombo(panel);
            assertNotNull(keyCombo);
            keyCombo.setSelectedItem("console.maxLines"); // default 1500 (not a log level)
            fireKeyComboAction(keyCombo);
            JCheckBox levelBox = findAddKeyLevelBox(panel);
            assertFalse(levelBox.isSelected(), "the 'log level' checkbox stays clear for a text default");
            assertTrue(findKeyValueInput(panel).isVisible(), "selecting a text key shows the plain text field");
            assertFalse(findAddKeyLevelCombo(panel).isVisible(), "selecting a text key hides the level selector");
            assertEquals("1500", findKeyValueInput(panel).getText(),
                    "the plain value field is pre-filled with the key's default");
        });
    }

    @Test
    @DisplayName("typing filters suggested keys and an exact match selects the correct value editor")
    void typingFiltersKeysAndAutoSelectsValueType() {
        assumeFalse(GraphicsEnvironment.isHeadless());
        ModuleLoggingProfilePanel panel = newCuratedPanel();
        JComboBox<String> keyCombo = findKeyCombo(panel);
        JTextField editor = (JTextField) keyCombo.getEditor().getEditorComponent();
        Object model = keyCombo.getModel();
        int allSuggestionCount = keyCombo.getItemCount();
        assertTrue(allSuggestionCount > 1, "the curated list has multiple suggestions");
        assertEquals(Math.min(10, allSuggestionCount), keyCombo.getMaximumRowCount(),
                "the popup displays up to ten rows and scrolls for larger result sets");

        onEdt(() -> editor.setText("mariadb"));
        onEdt(() -> {
            assertSame(model, keyCombo.getModel(), "filtering updates the existing model without replacing the open popup");
            assertEquals("mariadb", ((FilteredComboBoxModel<?>) model).getFilter(),
                    "the editor document updates the model filter");
            assertEquals(1, keyCombo.getItemCount());
            assertEquals("org.mariadb.jdbc.level", keyCombo.getItemAt(0));
            assertEquals(1, keyCombo.getMaximumRowCount(),
                    "the popup height contracts to the number of matching suggestions");
        });

        onEdt(() -> editor.setText("org.post"));
        onEdt(() -> {
            assertSame(model, keyCombo.getModel(), "the model stays stable across successive keystrokes");
            assertEquals(1, keyCombo.getItemCount(), "only matching suggestions remain in the dropdown");
            assertEquals("org.postgresql.level", keyCombo.getItemAt(0));
        });

        onEdt(() -> editor.setText("org.eclipse.jetty.level"));
        onEdt(() -> {
            assertTrue(findAddKeyLevelBox(panel).isSelected(),
                    "typing an exact log-level key switches the initial value to the level editor");
            assertTrue(findAddKeyLevelCombo(panel).isVisible(),
                    "typing an exact log-level key shows the level selector");
            assertFalse(findKeyValueInput(panel).isVisible(),
                    "typing an exact log-level key hides the plain text field");
            assertEquals("OFF", findAddKeyLevelCombo(panel).getSelectedItem(),
                    "the matching suggestion supplies its default log level");
            assertEquals("org.eclipse.jetty.level", editor.getText(),
                    "filtering preserves the user's key text");
        });

        onEdt(() -> editor.setText("no-such-logging-key"));
        onEdt(() -> assertEquals(0, keyCombo.getItemCount(), "non-matching text has no suggestions"));

        onEdt(() -> editor.setText(""));
        onEdt(() -> {
            assertEquals(allSuggestionCount, keyCombo.getItemCount(),
                    "deleting back to an empty query restores the full suggestion list");
            assertEquals(Math.min(10, allSuggestionCount), keyCombo.getMaximumRowCount(),
                    "the popup height grows again and retains its scroll limit");
            assertEquals("", editor.getText(), "the cleared query stays empty");
        });
    }

    @Test
    @DisplayName("the node key filter finds OCL logger suggestions while typing")
    void nodeKeyFilterFindsOclLogger() {
        assumeFalse(GraphicsEnvironment.isHeadless());
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> holder[0] = new ModuleLoggingProfilePanel(new NodeLoggingProvider()));
        JComboBox<String> keyCombo = findKeyCombo(holder[0]);
        JTextField editor = (JTextField) keyCombo.getEditor().getEditorComponent();
        Object model = keyCombo.getModel();

        onEdt(() -> editor.setText("ocl"));
        onEdt(() -> {
            assertSame(model, keyCombo.getModel(), "typing does not replace the live popup model");
            assertEquals(1, keyCombo.getItemCount());
            assertEquals("application.module.node.OCLPoC.level", keyCombo.getItemAt(0));
        });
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
                    return Map.of(
                            "test.level", "INFO",
                            "test.handler", "java.util.logging.ConsoleHandler");
                }
            };
        }
    }

    /**
     * A provider on a DEDICATED module id (never "test-mod"): the no-profile
     * host test uses it so its (empty) profile state never pollutes the shared
     * "test-mod" module the other panel tests rely on.
     */
    static final class NoProfileTestProvider extends ModuleLoggingProvider {
        @Override
        public ModuleLoggingProfile getProfile() {
            return new ModuleLoggingProfile() {
                @Override
                public String getModuleId() {
                    return "test-mod-noprofile";
                }

                @Override
                public String getDisplayName() {
                    return "No Profile Test Module";
                }

                @Override
                public String getDescription() {
                    return "no-profile test provider";
                }

                @Override
                public Map<String, String> getDefaults() {
                    return Map.of(
                            "test.level", "INFO",
                            "test.handler", "java.util.logging.ConsoleHandler");
                }
            };
        }
    }
}
