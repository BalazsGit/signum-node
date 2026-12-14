package application.module.logging.gui;

import application.module.logging.LoggingProfileRepository;
import application.module.node.logging.NodeLoggingProvider;
import application.utils.config.ModuleIds;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.ListCellRenderer;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.util.List;
import java.util.Properties;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * Layout / sizing regressions of the logging profile quick-config dialog: the
 * header stack order (bold profile name, description line, icon row, "Show
 * values" filter), the appearance-order icon row, the value-state cues on the
 * collapsed display (unsaved asterisk, saved color, BOLD initialized / ITALIC
 * default level), the logging/node/logging profile panel's tooltip contract
 * on the row label, the value and every dropdown entry (the property key,
 * "Init value: X" / "Default value: X" baselines and the value's own state)
 * and the resizable, scroll-wrapped surface (a user resize only surfaces the
 * scrollbar of the shrunken dimension). The tests follow
 * {@code SqliteProfileConfigDialogTest} (the same dialog family).
 */
class LoggingProfileConfigDialogTest {

    private static final String PROFILE_NAME = "logging-dialog-cue-test";
    private static final LoggingProfileRepository REPOSITORY = new LoggingProfileRepository();

    /** The FontAwesome glyphs need the icon font registered before use (the test-suite pattern). */
    @BeforeAll
    static void registerFontAwesome() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @Test
    void quickEditorPreservesLegacyDatabaseLevels(@TempDir Path temp) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        Path logging = temp.resolve("node").resolve("logging");
        Files.createDirectories(logging);
        Path profile = logging.resolve("legacy.properties");
        Files.writeString(profile, "node.level=INFO\ncom.zaxxer.hikari.level=DEBUG\norg.jooq.level=WARN\n");
        runOnEdt(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                         mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath("./conf/node/logging")).thenReturn(logging);
                JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, "legacy");
                try {
                    JPanel rows = rowsOf(dialog);
                    assertFalse(labelTexts(rows).stream().anyMatch(text -> text.startsWith("com.zaxxer.hikari")));
                    assertFalse(labelTexts(rows).stream().anyMatch(text -> text.startsWith("org.jooq")));
                    assertTrue(labelTexts(contentOf(dialog)).stream()
                            .anyMatch(text -> text.contains("Configure them under System logging")));
                    ((JComboBox<?>) findRowByLabelPrefix(rows, "node.level").getComponent(1)).setSelectedItem("DEBUG");
                    JPanel header = (JPanel) contentOf(dialog).getComponent(0);
                    ((JButton) ((JPanel) header.getComponent(3)).getComponent(2)).doClick();
                } finally {
                    dialog.dispose();
                }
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
    void rowsHaveSeparatorsHoverAndNoTopBorder() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel rows = rowsOf(dialog);
                assertTrue(rows instanceof application.utils.gui.RowTablePanel);
                rows.setOpaque(true);
                rows.setBackground(java.awt.Color.WHITE);
                rows.doLayout();
                JPanel first = (JPanel) rows.getComponent(0);
                JPanel second = (JPanel) rows.getComponent(1);
                first.doLayout();
                second.doLayout();
                int boundary = (first.getY() + first.getHeight() + second.getY()) / 2;
                java.awt.Color grid = javax.swing.UIManager.getColor("Table.gridColor");
                assertEquals((grid == null ? GuiColors.getSeparator() : grid).getRGB(),
                        paintRows(rows).getRGB(1, boundary));
                assertEquals(java.awt.Color.WHITE.getRGB(), paintRows(rows).getRGB(1, first.getY()));
                Component combo = first.getComponent(1);
                combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_ENTERED,
                        1, 0, 1, 1, 0, 0, 0, false, java.awt.event.MouseEvent.NOBUTTON));
                assertEquals(GuiColors.getHoverRow().getRGB(),
                        paintRows(rows).getRGB(1, first.getY() + first.getHeight() / 2));
            } finally {
                dialog.dispose();
            }
        });
    }

    @AfterEach
    void deleteTestProfile() {
        try {
            if (REPOSITORY.hasProfile(ModuleIds.NODE, PROFILE_NAME)) {
                REPOSITORY.delete(ModuleIds.NODE, PROFILE_NAME);
            }
        } catch (Exception ignored) {
            // Best-effort cleanup of the test profile.
        }
    }

    @Test
    @DisplayName("The unsaved row label carries the trailing asterisk; the saved one does not")
    void unsavedRowLabelCarriesAsterisk() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel rows = rowsOf(dialog);
                JLabel nodeLevelLabel = (JLabel) findRowByLabelPrefix(rows, "node.level").getComponent(0);
                assertFalse(nodeLevelLabel.getText().endsWith(" *"),
                        "node.level matches the saved baseline → no asterisk, was: " + nodeLevelLabel.getText());
                assertEquals(GuiColors.getSaved(), nodeLevelLabel.getForeground(),
                        "the saved row label shares the value's saved state color");
                // Editing the value flips the row to unsaved → the asterisk appears.
                JComboBox<String> nodeLevelCombo = (JComboBox<String>) findRowByLabelPrefix(rows, "node.level").getComponent(1);
                nodeLevelCombo.getEditor().setItem("WARN");
                JLabel changedLabel = (JLabel) findRowByLabelPrefix(rows, "node.level").getComponent(0);
                assertTrue(changedLabel.getText().endsWith(" *"),
                        "the edited row label carries the asterisk, was: " + changedLabel.getText());
                assertEquals(GuiColors.getUnsaved(), changedLabel.getForeground(),
                        "the unsaved row label shares the value's unsaved state color");
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The saved value is painted in the saved color; BOLD marks the initialized one, ITALIC the default")
    void savedRowValueCarriesSavedColorBoldAndItalicCues() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel rows = rowsOf(dialog);
                // node.level=DEBUG: saved + initialized (captured at first open) → saved color + BOLD (not the default).
                JComboBox<String> nodeLevelCombo = (JComboBox<String>) findRowByLabelPrefix(rows, "node.level").getComponent(1);
                JComponent nodeLevelEditor = editorOf(nodeLevelCombo);
                assertEquals(GuiColors.getSaved(), nodeLevelEditor.getForeground(),
                        "node.level matches the saved baseline → the saved color");
                assertEquals(ConfigurationUtils.valueStateStyle(true, false), nodeLevelEditor.getFont().getStyle(),
                        "node.level is initialized (BOLD) but not the built-in default");
                // node.fileLog.level=INFO: saved + initialized AND the built-in default → saved color + BOLD + ITALIC.
                JComboBox<String> fileLogLevelCombo = (JComboBox<String>) findRowByLabelPrefix(rows, "node.fileLog.level").getComponent(1);
                JComponent fileLogLevelEditor = editorOf(fileLogLevelCombo);
                assertEquals(GuiColors.getSaved(), fileLogLevelEditor.getForeground(),
                        "node.fileLog.level matches the saved baseline → the saved color");
                assertEquals(ConfigurationUtils.valueStateStyle(true, true), fileLogLevelEditor.getFont().getStyle(),
                        "node.fileLog.level is initialized AND the default → bold-italic");
                // Editing node.level to WARN: unsaved → normal color + PLAIN (neither initialized nor default).
                nodeLevelCombo.getEditor().setItem("WARN");
                assertEquals(GuiColors.getUnsaved(), nodeLevelEditor.getForeground(),
                        "the edited value is painted in the unsaved (normal) color");
                assertEquals(ConfigurationUtils.valueStateStyle(false, false), nodeLevelEditor.getFont().getStyle(),
                        "the edited value carries no BOLD / ITALIC cue");
            } finally {
                dialog.dispose();
            }
        });
    }

    // ── TESTS ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("The dialog is resizable and its content sits in an as-needed scroll pane")
    void dialogIsResizableAndScrollWrapped() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                assertTrue(dialog.isResizable(), "the dialog must be user-resizable");
                JScrollPane scroll = scrollPaneOf(dialog);
                assertNotNull(scroll, "the content must be wrapped in a scroll pane");
                assertEquals(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        scroll.getVerticalScrollBarPolicy(), "the vertical scrollbar is as-needed");
                assertEquals(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED,
                        scroll.getHorizontalScrollBarPolicy(), "the horizontal scrollbar is as-needed");
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The header stacks name, subtitle, icon row and the Show values filter in order")
    void headerStacksNameSubtitleIconRowShowValuesInOrder() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel content = contentOf(dialog);
                // The header is the first (NORTH) component of the content.
                JPanel header = (JPanel) content.getComponent(0);
                assertEquals(4, header.getComponentCount(),
                        "the header stacks exactly name / subtitle / icon row / Show values row");
                JLabel name = (JLabel) header.getComponent(0);
                assertEquals(PROFILE_NAME, name.getText(), "the bold profile name comes first");
                assertTrue(header.getComponent(1) instanceof JLabel,
                        "the (plain, non-selectable) description line follows the name");
                JPanel iconRow = (JPanel) header.getComponent(2);
                assertIconButtonOrder(iconRow);
                JPanel showValuesRow = (JPanel) header.getComponent(3);
                assertTrue(hasCheckboxGroup(showValuesRow),
                        "the Show values filter row sits below the icon row");
            } finally {
                dialog.dispose();
            }
        });
    }
    @Test
    @DisplayName("The icon row follows the appearance toolbar order: Reset to Defaults, Reset to Saved, Save, ?")
    void iconRowFollowsAppearanceOrder() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel iconRow = (JPanel) ((JPanel) contentOf(dialog).getComponent(0)).getComponent(2);
                assertIconButtonOrder(iconRow);
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The level rows match the SQLite sibling: label, full-width combo, row-end ?, aligned inputs")
    void levelRowsMatchSqliteSiblingLayout() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                dialog.pack();
                JPanel rows = rowsOf(dialog);
                assertTrue(rows.getComponentCount() >= 2, "the seeded rows are present");
                JComboBox<?> firstCombo = null;
                for (int i = 0; i < rows.getComponentCount(); i++) {
                    JPanel row = (JPanel) rows.getComponent(i);
                    assertEquals(3, row.getComponentCount(),
                            "the row holds the label, the combo and the row-end ? help");
                    assertTrue(row.getComponent(0) instanceof JLabel, "the label opens the row");
                    JComboBox<?> combo = (JComboBox<?>) row.getComponent(1);
                    assertTrue(combo.getWidth() > ((JLabel) row.getComponent(0)).getWidth(),
                            "the combo fills the row's width");
                    assertTrue(row.getComponent(2) instanceof JButton,
                            "the row-end ? help button closes the row");
                    if (firstCombo == null) {
                        firstCombo = combo;
                    } else {
                        assertEquals(firstCombo.getX(), combo.getX(),
                                "every combo starts on the same vertical line (the pinned label column)");
                    }
                }
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("Reset to Defaults rebuilds the rows from the built-in L0 levels (the node module's provider)")
    void resetToDefaultsRebuildsRowsFromBuiltInLevels() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel header = (JPanel) contentOf(dialog).getComponent(0);
                JButton resetDefaults = (JButton) ((JPanel) header.getComponent(2)).getComponent(0);
                resetDefaults.doClick();
                JPanel rows = rowsOf(dialog);
                int l0Size = new NodeLoggingProvider().getProfile().getDefaults().size();
                assertEquals(l0Size, rows.getComponentCount(),
                        "the rows are rebuilt from the built-in L0 levels, not wiped");
                JPanel nodeLevelRow = findRowByLabelPrefix(rows, "node.level");
                assertEquals("INFO", ((JComboBox<?>) nodeLevelRow.getComponent(1)).getEditor().getItem().toString(),
                        "node.level is reset to its built-in default level");
                assertTrue(((JLabel) nodeLevelRow.getComponent(0)).getText().endsWith(" *"),
                        "the reset value differs from the saved one → the unsaved asterisk");
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The profile help is a single tab-less page: only the toolbar actions (value-state cues stay in the Show values popup)")
    void profileHelpIsATablessToolbarActionsPage() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        JComponent content;
        try {
            java.lang.reflect.Constructor<LoggingProfileConfigDialog> ctor =
                    LoggingProfileConfigDialog.class.getDeclaredConstructor(String.class);
            ctor.setAccessible(true);
            LoggingProfileConfigDialog dialog = ctor.newInstance(PROFILE_NAME);
            // buildContent() installs the toolbar buttons' icons — the help
            // reuses those installed glyphs, so it must run before the help is built.
            java.lang.reflect.Method buildContent = LoggingProfileConfigDialog.class.getDeclaredMethod("buildContent");
            buildContent.setAccessible(true);
            buildContent.invoke(dialog);
            java.lang.reflect.Method method =
                    LoggingProfileConfigDialog.class.getDeclaredMethod("buildProfileHelpContent");
            method.setAccessible(true);
            content = (JComponent) method.invoke(dialog);
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("reflection into buildProfileHelpContent failed", ex);
        }

        // Tab-less: no JTabbedPane anywhere in the content tree — the
        // "Reading the value states" legend tab was removed because the
        // dedicated "Show values" popup documents those cues.
        assertNull(findByClass(content, JTabbedPane.class),
                "the profile help is tab-less (the value-state legend tab was removed)");
        String text = String.join("\n", labelTexts(content));
        assertTrue(text.contains("Toolbar actions"),
                "the profile help carries the toolbar actions section, was: " + text);
        assertTrue(text.contains("Reset to Defaults") && text.contains("Reset to Saved")
                        && text.contains("Save"),
                "the three toolbar actions are listed, was: " + text);
        assertFalse(text.contains("Reading the value states"),
                "the profile help does not repeat the value-state legend");
    }

    // ── TOOLTIP TESTS (the logging/node/logging profile panel's pattern) ──

    @Test
    @DisplayName("The row label tooltip lists the property key, the init and default baselines and the row's state")
    void keyTooltipCarriesKeyAndBaselinesAndState() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel rows = rowsOf(dialog);
                // node.level: saved DEBUG (≠ the INFO default) — both baselines listed, the row is saved.
                JLabel nodeLevelLabel = (JLabel) findRowByLabelPrefix(rows, "node.level").getComponent(0);
                String tip = nodeLevelLabel.getToolTipText();
                assertNotNull(tip, "the row label carries a tooltip");
                assertTrue(tip.contains("node.level"), "the label tooltip names the property key, was: " + tip);
                assertTrue(tip.contains("Init value: DEBUG"),
                        "the label tooltip lists the init baseline, was: " + tip);
                assertTrue(tip.contains("Default value: INFO"),
                        "the label tooltip lists the default baseline, was: " + tip);
                assertTrue(tip.contains("Status: Saved"),
                        "the seeded value equals the saved baseline, was: " + tip);
                assertFalse(tip.contains("Status: Unsaved"),
                        "the seeded value is not unsaved, was: " + tip);
                // node.fileLog.level: saved INFO = the default baseline.
                JLabel fileLogLevelLabel = (JLabel) findRowByLabelPrefix(rows, "node.fileLog.level").getComponent(0);
                String fileTip = fileLogLevelLabel.getToolTipText();
                assertTrue(fileTip.contains("Init value: INFO"),
                        "the label tooltip lists the init baseline, was: " + fileTip);
                assertTrue(fileTip.contains("Default value: INFO"),
                        "the label tooltip lists the default baseline, was: " + fileTip);
                assertTrue(fileTip.contains("Status: Saved"),
                        "the seeded value equals the saved baseline, was: " + fileTip);
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The value tooltip (collapsed display + editor text) lists the matched baseline and the value's own state")
    void valueTooltipListsTheMatchedBaselineAndState() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel rows = rowsOf(dialog);
                // node.level: the seeded DEBUG equals the init baseline (≠ the default) — the Init line, no Default line.
                JComboBox<String> nodeLevelCombo = (JComboBox<String>) findRowByLabelPrefix(rows, "node.level").getComponent(1);
                String tip = nodeLevelCombo.getToolTipText();
                assertNotNull(tip, "the collapsed value display carries a tooltip");
                assertTrue(tip.contains("Init value: DEBUG"),
                        "the value tooltip lists the init baseline, was: " + tip);
                assertFalse(tip.contains("Default value:"),
                        "the seeded value is not the default, was: " + tip);
                assertTrue(tip.contains("Status: Saved"),
                        "the seeded value equals the saved baseline, was: " + tip);
                // The editor text carries the same tooltip.
                String editorTip = editorOf(nodeLevelCombo).getToolTipText();
                assertNotNull(editorTip, "the editor text carries a tooltip");
                assertTrue(editorTip.contains("Init value: DEBUG"),
                        "the editor tooltip lists the init baseline, was: " + editorTip);
                assertTrue(editorTip.contains("Status: Saved"),
                        "the editor tooltip carries the state, was: " + editorTip);
                // node.fileLog.level: the seeded INFO equals BOTH baselines — both lines, still saved.
                JComboBox<String> fileLogLevelCombo = (JComboBox<String>) findRowByLabelPrefix(rows, "node.fileLog.level").getComponent(1);
                String fileTip = fileLogLevelCombo.getToolTipText();
                assertTrue(fileTip.contains("Default value: INFO"),
                        "the value tooltip lists the default baseline, was: " + fileTip);
                assertTrue(fileTip.contains("Init value: INFO"),
                        "the value tooltip lists the init baseline, was: " + fileTip);
                assertTrue(fileTip.contains("Status: Saved"),
                        "the seeded value equals the saved baseline, was: " + fileTip);
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The dropdown entries list their own baseline (Default / Init) and their own state")
    void dropdownEntriesCarryBaselineToolTips() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedProfile();
        runOnEdt(() -> {
            JDialog dialog = LoggingProfileConfigDialog.buildDialog(null, PROFILE_NAME);
            try {
                JPanel rows = rowsOf(dialog);
                JComboBox<String> nodeLevelCombo = (JComboBox<String>) findRowByLabelPrefix(rows, "node.level").getComponent(1);
                JComboBox<String> fileLogLevelCombo = (JComboBox<String>) findRowByLabelPrefix(rows, "node.fileLog.level").getComponent(1);

                // node.level (saved DEBUG, default INFO) — the entry equal to the built-in default:
                // the Default line, no Init line, its own state.
                String defTip = entryTooltip(nodeLevelCombo, "INFO");
                assertTrue(defTip.contains("Default value: INFO"),
                        "the default entry must list its default baseline (got: " + defTip + ")");
                assertFalse(defTip.contains("Init value:"),
                        "a non-init entry must not list an init baseline (got: " + defTip + ")");
                assertTrue(defTip.contains("Status: Unsaved"),
                        "the default entry differs from the saved baseline (got: " + defTip + ")");
                // The entry equal to the session-initialized (saved-at-open) value: the Init line, no Default line.
                String initTip = entryTooltip(nodeLevelCombo, "DEBUG");
                assertTrue(initTip.contains("Init value: DEBUG"),
                        "the init entry must list its init baseline (got: " + initTip + ")");
                assertFalse(initTip.contains("Default value:"),
                        "a non-default entry must not list a default baseline (got: " + initTip + ")");
                assertTrue(initTip.contains("Status: Saved"),
                        "the init entry equals the saved baseline (got: " + initTip + ")");
                // A plain entry (neither baseline): the state line only.
                String plainTip = entryTooltip(nodeLevelCombo, "WARN");
                assertTrue(plainTip.contains("Status: Unsaved"),
                        "a plain entry keeps its state line (got: " + plainTip + ")");
                assertFalse(plainTip.contains("Default value:"),
                        "a non-default entry must not list a default baseline (got: " + plainTip + ")");
                assertFalse(plainTip.contains("Init value:"),
                        "a non-init entry must not list an init baseline (got: " + plainTip + ")");
                // node.fileLog.level (saved INFO = the default) — the init entry ALSO carries the Default line.
                String bothTip = entryTooltip(fileLogLevelCombo, "INFO");
                assertTrue(bothTip.contains("Default value: INFO"),
                        "the default entry must list its default baseline (got: " + bothTip + ")");
                assertTrue(bothTip.contains("Init value: INFO"),
                        "the init entry must list its init baseline (got: " + bothTip + ")");
                assertTrue(bothTip.contains("Status: Saved"),
                        "the entry equals the saved baseline (got: " + bothTip + ")");
            } finally {
                dialog.dispose();
            }
        });
    }

    /**
     * The tooltip the combo's renderer attaches to one dropdown entry — rendered
     * on a probe list so the renderer's index guard passes (the same call the
     * popup's own list makes).
     */
    private static String entryTooltip(JComboBox<?> combo, String item) {
        if (SwingUtilities.isEventDispatchThread()) {
            // Already on the EDT (the dialog was built there) — run directly.
            return readEntryTooltip(combo, item);
        }
        final String[] out = new String[1];
        try {
            SwingUtilities.invokeAndWait(() -> out[0] = readEntryTooltip(combo, item));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while reading the entry tooltip", ex);
        } catch (java.lang.reflect.InvocationTargetException ex) {
            // The EDT action's (unchecked) exception arrives wrapped.
            throw ex.getTargetException() instanceof RuntimeException runtime ? runtime
                    : new IllegalStateException("reading the entry tooltip failed", ex);
        }
        return out[0];
    }

    /** The rendered cell's tooltip for one dropdown entry (EDT only — probe list). */
    private static String readEntryTooltip(JComboBox<?> combo, String item) {
        @SuppressWarnings("unchecked")
        ListCellRenderer<Object> renderer = (ListCellRenderer<Object>) combo.getRenderer();
        Object[] items = new Object[combo.getItemCount()];
        for (int i = 0; i < items.length; i++) {
            items[i] = combo.getItemAt(i);
        }
        JList<Object> probe = new JList<>(items);
        int index = -1;
        for (int i = 0; i < items.length; i++) {
            if (item.equals(items[i])) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            throw new IllegalStateException("the entry " + item + " is not in the dropdown model");
        }
        Component cell = renderer.getListCellRendererComponent(probe, item, index, false, false);
        return cell instanceof JComponent jc ? jc.getToolTipText() : null;
    }

    // ── HELPERS ────────────────────────────────────────────────────────

    private static JPanel rowsOf(JDialog dialog) {
        return (JPanel) ((javax.swing.JLayer<?>) contentOf(dialog).getComponent(1)).getView();
    }

    private static java.awt.image.BufferedImage paintRows(JPanel rows) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                rows.getWidth(), rows.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = image.createGraphics();
        try {
            rows.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    /** Seeds the test profile: one saved + initialized non-default row and one saved + default row. */
    private static void seedProfile() {
        Properties seed = new Properties();
        // node.level=DEBUG: differs from the built-in default (INFO) → the BOLD-only cue.
        seed.setProperty("node.level", "DEBUG");
        // node.fileLog.level=INFO: equals the built-in default → the BOLD + ITALIC cue.
        seed.setProperty("node.fileLog.level", "INFO");
        try {
            REPOSITORY.saveProps(ModuleIds.NODE, PROFILE_NAME, seed);
        } catch (Exception ex) {
            throw new IllegalStateException("failed to seed the test profile", ex);
        }
    }

    /** The row whose label starts with the given logger key (throws when absent). */
    private static JPanel findRowByLabelPrefix(JPanel rows, String prefix) {
        for (int i = 0; i < rows.getComponentCount(); i++) {
            JPanel row = (JPanel) rows.getComponent(i);
            if (row.getComponent(0) instanceof JLabel label && label.getText().startsWith(prefix)) {
                return row;
            }
        }
        throw new AssertionError("no row found for the logger key: " + prefix);
    }

    /** The editable combo's text-field editor. */
    private static JComponent editorOf(JComboBox<?> combo) {
        return (JComponent) combo.getEditor().getEditorComponent();
    }

    /** The icon row's four buttons, in the appearance toolbar's action order. */
    private static void assertIconButtonOrder(JPanel iconRow) {
        assertEquals(4, iconRow.getComponentCount(), "the icon row holds the three action buttons + the ? help");
        assertTooltipContains((JButton) iconRow.getComponent(0), "Reset to Defaults");
        assertTooltipContains((JButton) iconRow.getComponent(1), "Reset to Saved");
        assertTooltipContains((JButton) iconRow.getComponent(2), "Save");
        assertTooltipContains((JButton) iconRow.getComponent(3), "Profile help");
    }

    private static void assertTooltipContains(JButton button, String expected) {
        assertNotNull(button.getToolTipText(), "the button carries a tooltip");
        assertTrue(button.getToolTipText().contains(expected),
                "the button tooltip mentions '" + expected + "', was: " + button.getToolTipText());
    }

    private static boolean hasCheckboxGroup(JPanel row) {
        for (Component component : row.getComponents()) {
            if (component instanceof CheckboxGroupPanel) {
                return true;
            }
        }
        return false;
    }

    /** A recursive first-match search by class (null when absent). */
    private static <T extends Component> T findByClass(Component root, Class<T> type) {
        if (type.isInstance(root)) {
            return type.cast(root);
        }
        if (root instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                T found = findByClass(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** The text of every label in the component tree (recursive). */
    private static List<String> labelTexts(Component component) {
        List<String> texts = new java.util.ArrayList<>();
        if (component instanceof JLabel label) {
            texts.add(label.getText());
        }
        if (component instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                texts.addAll(labelTexts(child));
            }
        }
        return texts;
    }

    /** The dialog's scroll pane wrapping the content. */
    private static JScrollPane scrollPaneOf(JDialog dialog) {
        return (JScrollPane) dialog.getContentPane().getComponent(0);
    }

    /** The scroll pane's viewport view — the dialog's content panel. */
    private static JPanel contentOf(JDialog dialog) {
        return (JPanel) scrollPaneOf(dialog).getViewport().getView();
    }

    private static void runOnEdt(Runnable action) throws Exception {
        SwingUtilities.invokeAndWait(action);
    }
}

