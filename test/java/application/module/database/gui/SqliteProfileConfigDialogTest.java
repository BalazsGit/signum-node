package application.module.database.gui;

import application.module.database.profile.SQLiteProfile;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.BorderFactory;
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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Layout / sizing regressions of the SQLite profile quick-config dialog: the
 * header stack order (bold profile name, description line, icon row, "Show
 * values" filter), the appearance-order icon row and the resizable,
 * scroll-wrapped surface (a user resize only surfaces the scrollbar of the
 * shrunken dimension) — plus the logging/node/logging profile panel's
 * tooltip contract on the row label, the value and every dropdown entry
 * (the property key, "Init value: X" / "Default value: X" baselines and the
 * value's own state).
 */
class SqliteProfileConfigDialogTest {

    /** The FontAwesome glyphs need the icon font registered before use (the test-suite pattern). */
    @BeforeAll
    static void registerFontAwesome() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @Test
    void showsNoticeThatProfileSettingsAreNotUsed() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "notice-test");
            try {
                JPanel header = (JPanel) contentOf(dialog).getComponent(0);
                assertEquals(SQLiteConfigurationPanel.UNUSED_SETTINGS_NOTICE,
                        ((JLabel) header.getComponent(1)).getText());
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    void settingRowsHaveHoverAndNoTopBorder() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "table-test");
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
                java.awt.image.BufferedImage normal = paintRows(rows);
                java.awt.Color grid = javax.swing.UIManager.getColor("Table.gridColor");
                assertEquals((grid == null ? application.utils.gui.GuiColors.getSeparator() : grid).getRGB(),
                        normal.getRGB(1, boundary));
                assertEquals(java.awt.Color.WHITE.getRGB(), normal.getRGB(1, first.getY()));

                Component combo = first.getComponent(1);
                combo.dispatchEvent(new java.awt.event.MouseEvent(combo, java.awt.event.MouseEvent.MOUSE_ENTERED,
                        1, 0, 1, 1, 0, 0, 0, false, java.awt.event.MouseEvent.NOBUTTON));
                assertEquals(application.utils.gui.GuiColors.getHoverRow().getRGB(),
                        paintRows(rows).getRGB(1, first.getY() + first.getHeight() / 2));
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The unsaved row label carries the trailing asterisk")
    void unsavedRowLabelCarriesAsterisk() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "asterisk-test");
            try {
                // The content's CENTER is the settings-rows stack; the journal
                // row's first component is its label. A fresh profile has no
                // saved baseline, so every row is unsaved → " *" on the label.
                JPanel rows = rowsOf(dialog);
                // The rows stack: journal row(0), cache row(1). A fresh profile
                // has no saved baseline, so every row is unsaved → " *" on the
                // label.
                JLabel journalLabel = (JLabel) ((JPanel) rows.getComponent(0)).getComponent(0);
                assertTrue(journalLabel.getText().endsWith(" *"),
                        "the unsaved row label carries the asterisk, was: " + journalLabel.getText());
                assertEquals(GuiColors.getUnsaved(), journalLabel.getForeground(),
                        "the unsaved journal label shares the row's unsaved state color");
                JLabel cacheLabel = (JLabel) ((JPanel) rows.getComponent(1)).getComponent(0);
                assertTrue(cacheLabel.getText().endsWith(" *"),
                        "the unsaved row label carries the asterisk, was: " + cacheLabel.getText());
                assertEquals(GuiColors.getUnsaved(), cacheLabel.getForeground(),
                        "the unsaved cache label shares the row's unsaved state color");
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The profile name sits at the header's left edge, aligned with the rows")
    void profileNameIsLeftAligned() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "align-test");
            try {
                dialog.pack();
                JPanel content = contentOf(dialog);
                JPanel header = (JPanel) content.getComponent(0);
                JLabel name = (JLabel) header.getComponent(0);
                JPanel iconRow = (JPanel) header.getComponent(2);
                JButton firstButton = (JButton) iconRow.getComponent(0);
                JPanel rows = rowsOf(dialog);
                JLabel journalLabel = (JLabel) ((JPanel) rows.getComponent(0)).getComponent(0);
                // The BoxLayout aggregate-alignment trap: with any sibling at the
                // default 0.5 alignment, an alignment-0 child is pushed to
                // x = totalAscent (> 0). Every row is now pinned to 0, so the
                // name label must sit at the header's left edge.
                assertEquals(0, name.getX(), "the profile name sits at the left edge, was x=" + name.getX());
                assertEquals(0, iconRow.getX(), "the icon row sits at the left edge");
                // The rows' content shares one left edge (the FlowLayout hgap).
                assertEquals(firstButton.getX(), journalLabel.getX(),
                        "the icon row's first button and the setting label share the left edge");
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The setting rows match the SQLite page: colon-less label, full-width combo, row-end ?, aligned inputs")
    void settingRowsMatchSqlitePageLayout() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "rows-test");
            try {
                JPanel rows = rowsOf(dialog);
                // The rows stack: journal row(0), cache row(1).
                assertEquals(2, rows.getComponentCount(),
                        "the two setting rows sit directly stacked");
                JPanel journalRow = (JPanel) rows.getComponent(0);
                assertEquals(3, journalRow.getComponentCount(),
                        "the row holds the label, the combo and the row-end ? help");
                JLabel journalLabel = (JLabel) journalRow.getComponent(0);
                assertEquals("SQLite Journal Mode *", journalLabel.getText(),
                        "the colon-less label carries the unsaved asterisk");
                JComboBox<?> journalCombo = (JComboBox<?>) journalRow.getComponent(1);
                assertTrue(journalCombo.getWidth() > journalLabel.getWidth(),
                        "the combo fills the row's width");
                assertTrue(journalRow.getComponent(2) instanceof javax.swing.JButton,
                        "the row-end ? help button closes the row");
                JPanel cacheRow = (JPanel) rows.getComponent(1);
                JLabel cacheLabel = (JLabel) cacheRow.getComponent(0);
                assertEquals("SQLite Cache Size *", cacheLabel.getText(),
                        "the colon-less label carries the unsaved asterisk");
                // The input fields start on the same vertical line (the pinned
                // label-column width).
                JComboBox<?> cacheCombo = (JComboBox<?>) cacheRow.getComponent(1);
                assertEquals(journalCombo.getX(), cacheCombo.getX(),
                        "both input fields start on the same vertical line");
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The dialog is resizable and its content sits in an as-needed scroll pane")
    void dialogIsResizableAndScrollWrapped() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "layout-test");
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
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "layout-test");
            try {
                JPanel content = contentOf(dialog);
                // The header is the first (NORTH) component of the content.
                JPanel header = (JPanel) content.getComponent(0);
                assertEquals(4, header.getComponentCount(),
                        "the header stacks exactly name / subtitle / icon row / Show values row");
                JLabel name = (JLabel) header.getComponent(0);
                assertEquals("layout-test", name.getText(), "the bold profile name comes first");
                assertTrue(header.getComponent(1) instanceof JLabel,
                        "the description line follows the name");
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
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "layout-test");
            try {
                JPanel iconRow = (JPanel) ((JPanel) contentOf(dialog).getComponent(0)).getComponent(2);
                assertIconButtonOrder(iconRow);
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The setting combos carry the state-aware dropdown renderer (per-entry state color, base font)")
    void combosCarryStateAwareDropdownRenderer() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, "renderer-test");
            try {
                JPanel rows = rowsOf(dialog);
                JComboBox<?> journalCombo = (JComboBox<?>) ((JPanel) rows.getComponent(0)).getComponent(1);
                JComboBox<?> cacheCombo = (JComboBox<?>) ((JPanel) rows.getComponent(1)).getComponent(1);
                assertNotNull(journalCombo.getRenderer(), "the journal combo carries a dropdown renderer");
                assertNotNull(cacheCombo.getRenderer(), "the cache combo carries a dropdown renderer");
                // A fresh profile has no saved baseline: every popup entry is in
                // the unsaved state (the normal text color) and uses the plain
                // base font — the row's derived italic/bold cue stays out of
                // the popup (the SQLite page's stateAwareItemRenderer recipe).
                for (JComboBox<?> combo : new JComboBox<?>[]{journalCombo, cacheCombo}) {
                    String entry = (String) combo.getItemAt(0);
                    @SuppressWarnings("rawtypes")
                    javax.swing.ListCellRenderer renderer = combo.getRenderer();
                    java.awt.Component cell = renderer.getListCellRendererComponent(null, entry, 0, false, false);
                    assertEquals(GuiColors.getUnsaved(), ((JLabel) cell).getForeground(),
                            "the popup entry is colored by its OWN value state");
                    // The derived font-style bits (the appearance combo's rule):
                    // a fresh profile has no saved baseline, so only the entry
                    // equal to the built-in default carries the ITALIC bit.
                    String defaultValue = combo == journalCombo
                            ? SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_JOURNAL_MODE)
                            : SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_CACHE_SIZE);
                    assertEquals(ConfigurationUtils.valueStateStyle(false, entry.equals(defaultValue)),
                            ((JLabel) cell).getFont().getStyle(),
                            "the popup entry's derived font style bits");
                }
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The profile help is a single tab-less page: only the toolbar actions (value-state cues stay in the Show values popup)")
    void profileHelpIsATablessToolbarActionsPage() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        runOnEdt(() -> {
            JComponent content;
            try {
                java.lang.reflect.Constructor<SqliteProfileConfigDialog> ctor =
                        SqliteProfileConfigDialog.class.getDeclaredConstructor(Component.class, String.class);
                ctor.setAccessible(true);
                SqliteProfileConfigDialog dialog = ctor.newInstance(null, "help-test");
                // buildContent() installs the toolbar buttons' icons — the help
                // reuses those installed glyphs, so it must run before the help is built.
                java.lang.reflect.Method buildContent = SqliteProfileConfigDialog.class.getDeclaredMethod("buildContent");
                buildContent.setAccessible(true);
                buildContent.invoke(dialog);
                java.lang.reflect.Method method =
                        SqliteProfileConfigDialog.class.getDeclaredMethod("buildProfileHelpContent");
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
            assertFalse(text.contains("Color descriptions"),
                    "the profile help does not repeat the color descriptions");
        });
    }

    /** The tooltip test profile: BOTH settings saved to values DIFFERENT from the built-in defaults. */
    private static final String TOOLTIP_PROFILE = "tooltip-test";
    /** The saved (init) journal mode — different from the "WAL" default. */
    private static final String JOURNAL_INIT = "MEMORY";
    /** The saved (init) cache size — different from the "-131072" default. */
    private static final String CACHE_INIT = "-16384";
    /** A plain journal-mode entry (neither baseline). */
    private static final String JOURNAL_PLAIN = "PERSIST";

    @AfterEach
    void deleteTooltipProfile() {
        Path root = new SQLiteProfile(TOOLTIP_PROFILE).getProfileRoot();
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            stream.sorted(Comparator.reverseOrder()).forEach(entry -> {
                try {
                    Files.deleteIfExists(entry);
                } catch (IOException ignored) {
                    // best-effort cleanup — a failure must not mask the test result
                }
            });
        } catch (IOException ignored) {
            // best-effort cleanup
        }
    }

    /** Seeds the tooltip-test profile with a saved configuration DIFFERENT from the defaults (the app's own save path). */
    private static void seedTooltipProfile() throws Exception {
        final IOException[] err = new IOException[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                SQLiteProfile profile = new SQLiteProfile(TOOLTIP_PROFILE);
                profile.getConfiguration().put(SQLiteProfile.CFG_JOURNAL_MODE, JOURNAL_INIT);
                profile.getConfiguration().put(SQLiteProfile.CFG_CACHE_SIZE, CACHE_INIT);
                profile.saveToProfileJson();
            } catch (IOException ex) {
                err[0] = ex;
            }
        });
        if (err[0] != null) {
            throw new IllegalStateException("seeding the tooltip-test profile failed", err[0]);
        }
    }

    @Test
    @DisplayName("The row label tooltip lists the property key, the init and default baselines and the row's state")
    void keyTooltipCarriesKeyAndBaselinesAndState() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedTooltipProfile();
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, TOOLTIP_PROFILE);
            try {
                JPanel rows = rowsOf(dialog);
                JLabel journalLabel = (JLabel) ((JPanel) rows.getComponent(0)).getComponent(0);
                String tip = journalLabel.getToolTipText();
                assertNotNull(tip, "the row label carries a tooltip");
                assertTrue(tip.contains(SQLiteProfile.CFG_JOURNAL_MODE),
                        "the label tooltip names the property key, was: " + tip);
                assertTrue(tip.contains("Init value: " + JOURNAL_INIT),
                        "the label tooltip lists the init baseline, was: " + tip);
                assertTrue(tip.contains("Default value: " + SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_JOURNAL_MODE)),
                        "the label tooltip lists the default baseline, was: " + tip);
                assertTrue(tip.contains("Status: Saved"),
                        "the seeded value equals the saved baseline, was: " + tip);
                assertFalse(tip.contains("Status: Unsaved"),
                        "the seeded value is not unsaved, was: " + tip);
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The value tooltip (collapsed display + editor text) lists the matched baseline and the value's own state")
    void valueTooltipListsTheMatchedBaselineAndState() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedTooltipProfile();
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, TOOLTIP_PROFILE);
            try {
                JPanel rows = rowsOf(dialog);
                JComboBox<?> journalCombo = (JComboBox<?>) ((JPanel) rows.getComponent(0)).getComponent(1);
                // The seeded value equals the init baseline (≠ the default): the Init line, no Default line.
                String tip = journalCombo.getToolTipText();
                assertNotNull(tip, "the collapsed value display carries a tooltip");
                assertTrue(tip.contains("Init value: " + JOURNAL_INIT),
                        "the value tooltip lists the init baseline, was: " + tip);
                assertFalse(tip.contains("Default value:"),
                        "the seeded value is not the default, was: " + tip);
                assertTrue(tip.contains("Status: Saved"),
                        "the seeded value equals the saved baseline, was: " + tip);
                // The editable select's EDITOR TEXT carries the same tooltip
                // (the logging panel styles the editor text field directly).
                JComboBox<?> cacheCombo = (JComboBox<?>) ((JPanel) rows.getComponent(1)).getComponent(1);
                String editorTip = ((JComponent) cacheCombo.getEditor().getEditorComponent()).getToolTipText();
                assertNotNull(editorTip, "the editor text carries a tooltip");
                assertTrue(editorTip.contains("Init value: " + CACHE_INIT),
                        "the editor tooltip lists the init baseline, was: " + editorTip);
                assertFalse(editorTip.contains("Default value:"),
                        "the seeded cache value is not the default, was: " + editorTip);
                assertTrue(editorTip.contains("Status: Saved"),
                        "the editor tooltip carries the state, was: " + editorTip);
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @DisplayName("The dropdown entries list their own baseline (Default / Init) and their own state")
    void dropdownEntriesCarryBaselineToolTips() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        seedTooltipProfile();
        runOnEdt(() -> {
            JDialog dialog = SqliteProfileConfigDialog.buildDialog(null, TOOLTIP_PROFILE);
            try {
                JPanel rows = rowsOf(dialog);
                JComboBox<?> journalCombo = (JComboBox<?>) ((JPanel) rows.getComponent(0)).getComponent(1);
                JComboBox<?> cacheCombo = (JComboBox<?>) ((JPanel) rows.getComponent(1)).getComponent(1);
                String journalDefault = SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_JOURNAL_MODE);
                String cacheDefault = SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_CACHE_SIZE);

                // The entry equal to the built-in default: the Default line, no Init line, its own state.
                String defTip = entryTooltip(journalCombo, journalDefault);
                assertTrue(defTip.contains("Default value: " + journalDefault),
                        "the default entry must list its default baseline (got: " + defTip + ")");
                assertFalse(defTip.contains("Init value:"),
                        "a non-init entry must not list an init baseline (got: " + defTip + ")");
                assertTrue(defTip.contains("Status: Unsaved"),
                        "the default entry differs from the saved baseline (got: " + defTip + ")");

                // The entry equal to the session-initialized (saved-at-open) value: the Init line, no Default line.
                String initTip = entryTooltip(journalCombo, JOURNAL_INIT);
                assertTrue(initTip.contains("Init value: " + JOURNAL_INIT),
                        "the init entry must list its init baseline (got: " + initTip + ")");
                assertFalse(initTip.contains("Default value:"),
                        "a non-default entry must not list a default baseline (got: " + initTip + ")");
                assertTrue(initTip.contains("Status: Saved"),
                        "the init entry equals the saved baseline (got: " + initTip + ")");

                // A plain entry (neither baseline): the state line only.
                String plainTip = entryTooltip(journalCombo, JOURNAL_PLAIN);
                assertTrue(plainTip.contains("Status: Unsaved"),
                        "a plain entry keeps its state line (got: " + plainTip + ")");
                assertFalse(plainTip.contains("Default value:"),
                        "a non-default entry must not list a default baseline (got: " + plainTip + ")");
                assertFalse(plainTip.contains("Init value:"),
                        "a non-init entry must not list an init baseline (got: " + plainTip + ")");

                // The EDITABLE cache select's entries carry the same contract.
                String cacheDefTip = entryTooltip(cacheCombo, cacheDefault);
                assertTrue(cacheDefTip.contains("Default value: " + cacheDefault),
                        "the cache default entry must list its default baseline (got: " + cacheDefTip + ")");
                assertFalse(cacheDefTip.contains("Init value:"),
                        "a non-init entry must not list an init baseline (got: " + cacheDefTip + ")");
                String cacheInitTip = entryTooltip(cacheCombo, CACHE_INIT);
                assertTrue(cacheInitTip.contains("Init value: " + CACHE_INIT),
                        "the cache init entry must list its init baseline (got: " + cacheInitTip + ")");
                assertFalse(cacheInitTip.contains("Default value:"),
                        "a non-default entry must not list a default baseline (got: " + cacheInitTip + ")");
                assertTrue(cacheInitTip.contains("Status: Saved"),
                        "the cache init entry equals the saved baseline (got: " + cacheInitTip + ")");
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

    /** The icon row's four buttons, in the appearance toolbar's action order. */
    private static void assertIconButtonOrder(JPanel iconRow) {
        assertEquals(4, iconRow.getComponentCount(), "the icon row holds the three action buttons + the ? help");
        assertTooltipContains((JButton) iconRow.getComponent(0), "Reset to Defaults");
        assertTooltipContains((JButton) iconRow.getComponent(1), "Reset to Saved");
        assertTooltipContains((JButton) iconRow.getComponent(2), "Save");
        assertTooltipContains((JButton) iconRow.getComponent(3), "Profile help");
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
    private static java.util.List<String> labelTexts(Component component) {
        java.util.List<String> texts = new java.util.ArrayList<>();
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

    private static void assertTooltipContains(JButton button, String expected) {
        assertNotNull(button.getToolTipText(), "the button carries a tooltip");
        assertTrue(button.getToolTipText().contains(expected),
                "the button tooltip mentions '" + expected + "', was: " + button.getToolTipText());
    }

    private static boolean hasCheckboxGroup(JPanel row) {
        for (java.awt.Component component : row.getComponents()) {
            if (component instanceof CheckboxGroupPanel) {
                return true;
            }
        }
        return false;
    }

    /** The dialog's scroll pane wrapping the content. */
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