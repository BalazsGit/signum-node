package application.module.logging.gui;

import application.module.logging.LoggingProfileRepository;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.logging.ModuleLoggingProfile;
import application.utils.logging.ModuleLoggingProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Tests for the {@link ModuleLoggingProfilePanel} in the TWO-STATE MODULE MODE
 * (the {@code (context, provider, true)} constructor — the construction mode of
 * the {@link LoggingPanel} module tabs, where a logging profile is a definition
 * only: no Apply button, no applied marker read or write, no initialization
 * snapshot, and only the UNSAVED / SAVED row states).
 * <p>
 * Headless-safe: construction and inspection are pumped on the EDT, mirroring
 * {@link ModuleLoggingProfilePanelTest}. Test profiles are created in the
 * runtime conf root under a dedicated test module id and cleaned up in
 * {@code finally} blocks (self-cleaning, like the core panel tests).
 * </p>
 */
@DisplayName("ModuleLoggingProfilePanel two-state module mode Tests")
class ModuleLoggingProfilePanelTwoStateModeTest {

    private static final String MODULE = "test-mod-2state";

    private static void onEdt(Runnable action) {
        try {
            SwingUtilities.invokeAndWait(action);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static ModuleLoggingProfilePanel newTwoStatePanel() {
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> holder[0] = new ModuleLoggingProfilePanel(null, new TestProvider(), true));
        return holder[0];
    }

    private static ModuleLoggingProfilePanel newFullModePanel() {
        final ModuleLoggingProfilePanel[] holder = new ModuleLoggingProfilePanel[1];
        onEdt(() -> holder[0] = new ModuleLoggingProfilePanel(null, new TestProvider(), false));
        return holder[0];
    }

    /** The first JButton whose tooltip contains the given text (may be null). */
    private static JButton findButtonByTooltip(Container root, String part) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JButton button
                    && button.getToolTipText() != null
                    && button.getToolTipText().contains(part)) {
                return button;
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

    /** All JCheckBoxes in the component tree (depth-first). */
    private static List<JCheckBox> allCheckBoxes(Container root) {
        List<JCheckBox> out = new ArrayList<>();
        collectCheckBoxes(root, out);
        return out;
    }

    private static void collectCheckBoxes(Container c, List<JCheckBox> out) {
        for (Component child : c.getComponents()) {
            if (child instanceof JCheckBox box) {
                out.add(box);
            }
            if (child instanceof Container) {
                collectCheckBoxes((Container) child, out);
            }
        }
    }

    /**
     * The row label of the given row: the label whose base text (the unsaved
     * star and the "(=...)" initial-value annotation stripped) equals the given label.
     */
    private static JLabel findRowLabel(Container root, String baseText) {
        for (Component child : root.getComponents()) {
            if (child instanceof JLabel label && baseText.equals(baseLabelText(label.getText()))) {
                return label;
            }
            if (child instanceof Container) {
                JLabel found = findRowLabel((Container) child, baseText);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** The label text with the trailing unsaved star and "(=...)" annotation stripped. */
    private static String baseLabelText(String text) {
        if (text == null) {
            return "";
        }
        String base = text.endsWith(" *") ? text.substring(0, text.length() - 2) : text;
        int paren = base.indexOf(" (=");
        if (paren >= 0) {
            base = base.substring(0, paren);
        }
        return base;
    }

    /** The editor component right of the given row label (unwraps the row's value cell). */
    private static JComponent editorAfterLabel(Container root, String label) {
        for (int i = 0; i < root.getComponentCount(); i++) {
            Component child = root.getComponent(i);
            if (child instanceof JLabel && label.equals(baseLabelText(((JLabel) child).getText()))
                    && i + 1 < root.getComponentCount()) {
                JComponent next = (JComponent) root.getComponent(i + 1);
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

    @Test
    @DisplayName("the toolbar has no Apply or Reset to Applied button")
    void toolbarHasNoApplyButton() {
        ModuleLoggingProfilePanel panel = newTwoStatePanel();
        assertNull(findButtonByTooltip(panel, "Apply<br>"),
                "the two-state module mode has no Apply button");
        assertNull(findButtonByTooltip(panel, "Reset to Applied<br>"),
                "definition-only profiles have no applied baseline to reset to");
        assertNotNull(findButtonByTooltip(panel, "Reset to Saved<br>"), "the saved reset stays");
        assertNotNull(findButtonByTooltip(panel, "Save<br>"), "the Save button stays");
        assertNotNull(findButtonByTooltip(panel, "Rename Profile<br>"), "the Rename button stays");
        assertNotNull(findButtonByTooltip(panel, "Refresh<br>"), "the Refresh button stays");
        assertNotNull(findButtonByTooltip(panel, "Delete<br>"), "the Delete button stays");
        assertNotNull(findButtonByTooltip(panel, "Help<br>"), "the Help button stays");

        // Sanity: the full-mode panel (the default constructor) still carries Apply.
        ModuleLoggingProfilePanel fullMode = newFullModePanel();
        assertNotNull(findButtonByTooltip(fullMode, "Apply<br>"),
                "the full-mode panel keeps the Apply button");
        assertNotNull(findButtonByTooltip(fullMode, "Reset to Applied<br>"),
                "the full-mode panel keeps the applied reset");
    }

    @Test
    @DisplayName("rows carry only the Saved / Unsaved states: edit → Unsaved, revert → Saved")
    void rowsCarryOnlySavedAndUnsavedStates() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "two-state-row-" + System.nanoTime();
        Properties seed = new Properties();
        seed.setProperty("test.handler", "custom.handler");
        repo.create(MODULE, name, seed);
        try {
            ModuleLoggingProfilePanel panel = newTwoStatePanel();
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> combo.setSelectedItem(name));

            // A freshly loaded profile matches its saved content: the row label
            // is painted in the saved color and carries no star.
            JLabel levelLabel = findRowLabel(panel, "test.level");
            assertNotNull(levelLabel, "the level row label is present");
            assertEquals(GuiColors.getSaved(), levelLabel.getForeground(),
                    "a loaded (saved) row is painted in the saved color");
            assertFalse(levelLabel.getText().endsWith("*"), "a saved row carries no star");

            // A live edit makes the row unsaved: the unsaved color + the trailing star.
            JComboBox<?> level = (JComboBox<?>) editorAfterLabel(panel, "test.level");
            assertNotNull(level, "the level row editor is present");
            onEdt(() -> level.setSelectedItem("DEBUG"));
            assertEquals(GuiColors.getUnsaved(), levelLabel.getForeground(),
                    "an edited row is painted in the unsaved color");
            assertTrue(levelLabel.getText().endsWith("*"),
                    "an edited row carries the trailing star; got: " + levelLabel.getText());

            // Reverting to the saved value brings the row back to Saved.
            onEdt(() -> level.setSelectedItem("INFO"));
            assertEquals(GuiColors.getSaved(), levelLabel.getForeground(),
                    "reverting to the saved value restores the saved color");
            assertFalse(levelLabel.getText().endsWith("*"), "the star disappears on revert");
        } finally {
            cleanupProfiles(name);
        }
    }

    @Test
    @DisplayName("'Show values' shows only the Unsaved and Saved checkboxes")
    void showValuesFilterShowsOnlyTwoCheckboxes() {
        ModuleLoggingProfilePanel panel = newTwoStatePanel();
        Map<String, JCheckBox> byText = new java.util.LinkedHashMap<>();
        for (JCheckBox box : allCheckBoxes(panel)) {
            byText.put(box.getText(), box);
        }
        String debug = byText.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue().isVisible())
                .reduce((a, b) -> a + ", " + b).orElse("none");
        assertTrue(byText.containsKey("Unsaved") && byText.get("Unsaved").isVisible(),
                "the Unsaved checkbox is shown; actual: " + debug);
        assertTrue(byText.containsKey("Saved") && byText.get("Saved").isVisible(),
                "the Saved checkbox is shown; actual: " + debug);
        assertTrue(!byText.containsKey("Unsaved Applied") || !byText.get("Unsaved Applied").isVisible(),
                "the Unsaved Applied checkbox is not shown; actual: " + debug);
        assertTrue(!byText.containsKey("Unsaved Init") || !byText.get("Unsaved Init").isVisible(),
                "the Unsaved Init checkbox is not shown; actual: " + debug);
        assertTrue(!byText.containsKey("Saved Init") || !byText.get("Saved Init").isVisible(),
                "the Saved Init checkbox is not shown; actual: " + debug);
        assertTrue(!byText.containsKey("Saved Applied") || !byText.get("Saved Applied").isVisible(),
                "the Saved Applied checkbox is not shown; actual: " + debug);
        assertFalse(byText.get("Unsaved").getToolTipText().contains("applied"));
        assertFalse(byText.get("Saved").getToolTipText().contains("applied"));
    }

    @Test
    void helpPopupsDoNotDescribeAnAppliedState() {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        ModuleLoggingProfilePanel panel = newTwoStatePanel();
        onEdt(() -> {
            JFrame owner = new JFrame("two-state-help-test");
            owner.add(panel);
            owner.setSize(900, 700);
            owner.setVisible(true);
            try {
                for (String[] popup : new String[][] {
                        {"Help<br>", "Logging Profile Help"},
                        {"Show values information", "Show values"}}) {
                    List<JLabel> labels = new ArrayList<>();
                    Timer closer = new Timer(100, event -> {
                        for (Window window : Window.getWindows()) {
                            if (window instanceof JDialog dialog && dialog.isShowing()
                                    && popup[1].equals(dialog.getTitle())) {
                                collectLabels(dialog, labels);
                                dialog.dispose();
                                ((Timer) event.getSource()).stop();
                                break;
                            }
                        }
                    });
                    closer.start();
                    try {
                        findButtonByTooltip(panel, popup[0]).doClick();
                    } finally {
                        closer.stop();
                    }
                    assertFalse(labels.isEmpty(), "the " + popup[1] + " popup appeared");
                    String text = labels.stream().map(JLabel::getText)
                            .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.joining(" "));
                    assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("applied"), text);
                    assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("running configuration"), text);
                    assertTrue(labels.stream().noneMatch(label -> GuiColors.getApplied().equals(label.getForeground())),
                            "the popup must not show the applied color");
                    if ("Show values".equals(popup[1])) {
                        assertTrue(text.contains("Unsaved") && text.contains("Saved"), text);
                        assertTrue(text.contains("Matches the selected profile's saved content."), text);
                    } else {
                        assertTrue(text.contains("Reset to Saved") && text.contains("The profile loaded into the editor."),
                                text);
                    }
                }
            } finally {
                owner.dispose();
            }
        });
    }

    private static void collectLabels(Container root, List<JLabel> labels) {
        for (Component component : root.getComponents()) {
            if (component instanceof JLabel label) {
                labels.add(label);
            }
            if (component instanceof Container container) {
                collectLabels(container, labels);
            }
        }
    }

    @Test
    @DisplayName("the profile menu has no applied check, even while the module marker points to a profile")
    void profileMenuHasNoAppliedCheckEvenWithMarker() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "two-state-applied-" + System.nanoTime();
        repo.create(MODULE, name, new Properties());
        repo.setApplied(MODULE, name); // a stale marker from before the simplification
        try {
            ModuleLoggingProfilePanel panel = newTwoStatePanel();
            assertNull(panel.appliedProfileName(),
                    "the two-state module mode keeps no applied profile name (the marker is not read)");

            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> combo.setSelectedItem(name));
            @SuppressWarnings("unchecked")
            ListCellRenderer<String> renderer = (ListCellRenderer<String>) combo.getRenderer();
            JList<String> list = new JList<>();
            JLabel cell = (JLabel) renderer.getListCellRendererComponent(list, name, -1, false, false);
            assertNull(cell.getIcon(), "no applied check icon in the two-state module mode");
            // The loaded (selected) profile keeps the selected status color —
            // also while highlighted (the database/Sqlite convention).
            assertEquals(GuiColors.getSelected(), cell.getForeground(),
                    "the selected profile is painted in the selected color");
            JList<String> options = new JList<>();
            JLabel highlighted = (JLabel) renderer.getListCellRendererComponent(options, name, -1, true, false);
            assertEquals(GuiColors.getSelected(), highlighted.getForeground(),
                    "the selected profile keeps the selected color while highlighted");
        } finally {
            repo.setApplied(MODULE, null);
            cleanupProfiles(name);
        }
    }

    @Test
    @DisplayName("the default selection is the first listed profile — no applied pre-selection")
    void defaultSelectionIsFirstListedProfileEvenWithMarker() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String first = "two-state-aaa-" + System.nanoTime();
        String second = "two-state-zzz-" + System.nanoTime();
        repo.create(MODULE, first, new Properties());
        repo.create(MODULE, second, new Properties());
        repo.setApplied(MODULE, second); // the marker points at the LAST profile
        try {
            ModuleLoggingProfilePanel panel = newTwoStatePanel();
            JComboBox<String> combo = panel.getProfileCombo();
            assertEquals(first, (String) combo.getSelectedItem(),
                    "the first listed profile is selected by default (never the applied marker)");
        } finally {
            repo.setApplied(MODULE, null);
            cleanupProfiles(first, second);
        }
    }

    @Test
    @DisplayName("the value combo's dropdown offers only the current and the saved baseline")
    void valueComboDropdownOffersOnlySavedBaseline() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "two-state-combo-" + System.nanoTime();
        Properties seed = new Properties();
        seed.setProperty("test.handler", "saved.handler");
        repo.create(MODULE, name, seed);
        try {
            ModuleLoggingProfilePanel panel = newTwoStatePanel();
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> combo.setSelectedItem(name)); // the load re-evaluates and rebuilds the models

            // The editable text row's dropdown must offer the current (== saved)
            // value only — no init, no applied baseline in the two-state module
            // mode (full mode would add the built-in default as the applied
            // fallback here).
            JComboBox<?> handler = (JComboBox<?>) editorAfterLabel(panel, "test.handler");
            assertNotNull(handler, "the handler row editor is present");
            List<String> items = new ArrayList<>();
            for (int i = 0; i < handler.getItemCount(); i++) {
                items.add((String) handler.getItemAt(i));
            }
            assertTrue(items.contains("saved.handler"), "the saved baseline is offered; got: " + items);
            assertFalse(items.contains("java.util.logging.ConsoleHandler"),
                    "the built-in default (the full-mode applied fallback) is NOT offered; got: " + items);
        } finally {
            cleanupProfiles(name);
        }
    }

    @Test
    @DisplayName("Save persists the editor state to the selected profile (CRUD is untouched)")
    void savePersistsEditorState() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "two-state-save-" + System.nanoTime();
        Properties seed = new Properties();
        seed.setProperty("test.handler", "before.handler");
        repo.create(MODULE, name, seed);
        try {
            ModuleLoggingProfilePanel panel = newTwoStatePanel();
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> combo.setSelectedItem(name));

            JComboBox<?> handler = (JComboBox<?>) editorAfterLabel(panel, "test.handler");
            assertNotNull(handler, "the handler row editor is present");
            onEdt(() -> {
                JComponent editorComponent = (JComponent) handler.getEditor().getEditorComponent();
                ConfigurationUtils.findEditorTextField(editorComponent).setText("after.handler");
            });
            onEdt(() -> { });
            JButton save = findButtonByTooltip(panel, "Save<br>");
            assertNotNull(save, "the Save button is present");
            assertTrue(save.isEnabled(), "the Save button is enabled while there are unsaved changes");
            onEdt(save::doClick);

            Properties saved = repo.loadProps(MODULE, name);
            assertEquals("after.handler", saved.getProperty("test.handler"),
                    "the edited value is persisted by Save");
        } finally {
            cleanupProfiles(name);
        }
    }

    @Test
    @DisplayName("the row tooltip carries the Init value, the value is bold on init and italic on default (two-state module mode)")
    void rowTooltipAndBoldItalicCarryInitAndDefault() throws Exception {
        LoggingProfileRepository repo = new LoggingProfileRepository();
        String name = "two-state-init-" + System.nanoTime();
        Properties seed = new Properties();
        seed.setProperty("test.level", "DEBUG");
        repo.create(MODULE, name, seed);
        try {
            ModuleLoggingProfilePanel panel = newTwoStatePanel();
            JComboBox<String> combo = panel.getProfileCombo();
            onEdt(() -> combo.setSelectedItem(name));

            // The label tooltip surfaces the init (saved) value as a standing reference.
            JLabel levelLabel = findRowLabel(panel, "test.level");
            assertNotNull(levelLabel, "the level row label is present");
            String labelTooltip = levelLabel.getToolTipText();
            assertNotNull(labelTooltip, "the level row label carries a tooltip");
            assertTrue(labelTooltip.contains("Init value: DEBUG"),
                    "the label tooltip surfaces the init value; got: " + labelTooltip);

            // The value cell is bold while it shows the init (saved) value
            // (DEBUG is not the built-in default, so no italic here).
            JComboBox<?> level = (JComboBox<?>) editorAfterLabel(panel, "test.level");
            assertNotNull(level, "the level row editor is present");
            assertEquals(Font.BOLD, level.getFont().getStyle(),
                    "the value is bold while it shows the init value");

            // Editing to the built-in default: the bold (init) cue clears and the
            // italic (default) cue appears — the same two cues as the system tab.
            onEdt(() -> level.setSelectedItem("INFO"));
            assertEquals(Font.ITALIC, level.getFont().getStyle(),
                    "editing to the default value swaps bold for the italic (default) cue");
        } finally {
            cleanupProfiles(name);
        }
    }

    static final class TestProvider extends ModuleLoggingProvider {
        @Override
        public ModuleLoggingProfile getProfile() {
            return new ModuleLoggingProfile() {
                @Override
                public String getModuleId() {
                    return MODULE;
                }

                @Override
                public String getDisplayName() {
                    return "Two-State Test Module";
                }

                @Override
                public String getDescription() {
                    return "test provider (two-state module mode)";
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

    private static void cleanupProfiles(String... names) {
        for (String profile : names) {
            try {
                new LoggingProfileRepository().delete(MODULE, profile);
            } catch (Exception ignored) {
                // best-effort cleanup
            }
        }
    }
}