package application.module.node.gui.configuration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * The node/profile/configuration value selects (the EDITABLE state-aware
 * combos and the NORMAL fixed-catalog selects) must carry the same tooltip
 * baselines on hover as the logging/node/logging profile panels' dropdowns:
 * every dropdown entry shows "Default value: X" when the entry equals the
 * built-in default, "Init value: X" when it equals the session-initialized
 * value (each gated by its feature flag), and its own state
 * ("Status: ..."). Before the fix the entry tooltips were the bare
 * "Status: ..." line only — the Default / Init lines were missing on both
 * the popup list's hover path (ComboBoxItemToolTips supplier) and the
 * rendered cell.
 * <p>
 * Test data (chosen so init and default differ and both are visible):
 * DB.SqliteJournalMode — normal select, default "WAL", saved (init) "MEMORY";
 * API.UI_Dir — editable select, default "html/ui", saved (init)
 * "test/custom-ui".
 * </p>
 */
@DisplayName("NodeConfigurationPanel dropdown item tooltip tests")
class NodeConfigurationPanelDropdownItemTooltipTest {

    private static final String PROFILE = "dropdown-tooltip-test";

    // DB.SqliteJournalMode: default "WAL", catalog WAL, DELETE, TRUNCATE, PERSIST, MEMORY, OFF.
    private static final String JOURNAL_DEFAULT = "WAL";
    private static final String JOURNAL_INIT = "MEMORY";
    private static final String JOURNAL_NEITHER = "PERSIST";

    // API.UI_Dir: default "html/ui", free-text editable select.
    private static final String UIDIR_DEFAULT = "html/ui";
    private static final String UIDIR_INIT = "test/custom-ui";

    /**
     * Same icon-font registration the application performs at startup (see
     * AppearanceModule#init).
     */
    private static void registerFontAwesome() {
        jiconfont.swing.IconFontSwing.register(
                jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    @DisplayName("the normal (fixed-catalog) select's entries show the init and default baselines")
    void normalSelectEntriesShowInitAndDefaultBaselines() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        registerFontAwesome();
        Path props = writeProfile();
        Object[] refs = openPanel("dropdown-tooltip-normal");
        NodeConfigurationPanel panel = (NodeConfigurationPanel) refs[0];
        JFrame owner = (JFrame) refs[1];
        try {
            selectTab(panel, "Database");
            JComboBox<?> combo = findNormalJournalSelect(panel);
            assertNotNull(combo, "the Database tab must host the DB.SqliteJournalMode select");

            // The entry equal to the built-in default: the Default line, no Init line.
            String defTip = itemTooltip(combo, JOURNAL_DEFAULT);
            assertTrue(defTip.contains("Default value: " + JOURNAL_DEFAULT),
                    "the default entry must list its default baseline (got: " + defTip + ")");
            assertFalse(defTip.contains("Init value:"),
                    "a non-init entry must not list an init baseline (got: " + defTip + ")");
            assertTrue(defTip.contains("Status:"), "every entry must keep its state line (got: " + defTip + ")");

            // The entry equal to the session-initialized (saved-at-open) value:
            // the Init line, no Default line.
            String initTip = itemTooltip(combo, JOURNAL_INIT);
            assertTrue(initTip.contains("Init value: " + JOURNAL_INIT),
                    "the init entry must list its init baseline (got: " + initTip + ")");
            assertFalse(initTip.contains("Default value:"),
                    "a non-default entry must not list a default baseline (got: " + initTip + ")");
            assertTrue(initTip.contains("Status:"), "every entry must keep its state line (got: " + initTip + ")");

            // A plain entry (neither baseline): the state line only.
            String plainTip = itemTooltip(combo, JOURNAL_NEITHER);
            assertTrue(plainTip.contains("Status:"), "every entry must keep its state line (got: " + plainTip + ")");
            assertFalse(plainTip.contains("Default value:"),
                    "a non-default entry must not list a default baseline (got: " + plainTip + ")");
            assertFalse(plainTip.contains("Init value:"),
                    "a non-init entry must not list an init baseline (got: " + plainTip + ")");
        } finally {
            closePanel(owner, props);
        }
    }

    @Test
    @DisplayName("the editable (state-aware) select's entries show the init and default baselines")
    void editableSelectEntriesShowInitAndDefaultBaselines() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        registerFontAwesome();
        Path props = writeProfile();
        Object[] refs = openPanel("dropdown-tooltip-editable");
        NodeConfigurationPanel panel = (NodeConfigurationPanel) refs[0];
        JFrame owner = (JFrame) refs[1];
        try {
            selectTab(panel, "API Settings");
            JComboBox<?> combo = findEditableUidirSelect(panel);
            assertNotNull(combo, "the API Settings tab must host the API.UI_Dir editable select");

            // The model carries the current (init) value and the built-in
            // default as selectable entries; each lists exactly its own
            // baseline line (the state line always).
            String initTip = itemTooltip(combo, UIDIR_INIT);
            assertTrue(initTip.contains("Init value: " + UIDIR_INIT),
                    "the init entry must list its init baseline (got: " + initTip + ")");
            assertFalse(initTip.contains("Default value:"),
                    "a non-default entry must not list a default baseline (got: " + initTip + ")");
            assertTrue(initTip.contains("Status:"), "every entry must keep its state line (got: " + initTip + ")");

            String defTip = itemTooltip(combo, UIDIR_DEFAULT);
            assertTrue(defTip.contains("Default value: " + UIDIR_DEFAULT),
                    "the default entry must list its default baseline (got: " + defTip + ")");
            assertFalse(defTip.contains("Init value:"),
                    "a non-init entry must not list an init baseline (got: " + defTip + ")");
            assertTrue(defTip.contains("Status:"), "every entry must keep its state line (got: " + defTip + ")");
        } finally {
            closePanel(owner, props);
        }
    }

    /**
     * The tooltip the select's renderer attaches to one dropdown entry
     * (rendered on a probe list so the renderer's index guard passes — the
     * same call the popup's own list makes).
     */
    private static String itemTooltip(JComboBox<?> combo, String item) throws Exception {
        final String[] out = new String[1];
        SwingUtilities.invokeAndWait(() -> {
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
            out[0] = cell instanceof JComponent jc ? jc.getToolTipText() : null;
        });
        return out[0];
    }

    /** The Database tab's normal select over the journal-mode catalog. */
    private static JComboBox<?> findNormalJournalSelect(NodeConfigurationPanel panel) throws Exception {
        final Container page = tabPage(panel, "Database");
        final JComboBox<?>[] out = new JComboBox<?>[1];
        SwingUtilities.invokeAndWait(() -> {
            findCombo(page, combo -> !combo.isEditable()
                    && combo.getItemCount() == 6
                    && containsValue(combo, JOURNAL_DEFAULT)
                    && containsValue(combo, JOURNAL_INIT)
                    && containsValue(combo, JOURNAL_NEITHER), out);
        });
        return out[0];
    }

    /** The API Settings tab's editable select whose model holds the custom saved UI dir. */
    private static JComboBox<?> findEditableUidirSelect(NodeConfigurationPanel panel) throws Exception {
        final Container page = tabPage(panel, "API Settings");
        final JComboBox<?>[] out = new JComboBox<?>[1];
        SwingUtilities.invokeAndWait(() -> {
            findCombo(page, combo -> combo.isEditable() && containsValue(combo, UIDIR_INIT), out);
        });
        return out[0];
    }

    private static boolean containsValue(JComboBox<?> combo, String value) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (value.equals(combo.getItemAt(i))) {
                return true;
            }
        }
        return false;
    }

    private interface ComboMatcher {
        boolean matches(JComboBox<?> combo);
    }

    private static void findCombo(Component c, ComboMatcher matcher, JComboBox<?>[] out) {
        if (out[0] != null) {
            return;
        }
        if (c instanceof JComboBox<?> combo) {
            if (matcher.matches(combo)) {
                out[0] = combo;
                return;
            }
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                findCombo(child, matcher, out);
                if (out[0] != null) {
                    return;
                }
            }
        }
    }

    /**
     * The panel's category tab page hosting the given tab (matched by
     * prefix: the title gains a " *" dirty suffix while unsaved).
     */
    private static Container tabPage(NodeConfigurationPanel panel, String title) throws Exception {
        final Container[] out = new Container[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                Field f = NodeConfigurationPanel.class.getDeclaredField("categoryTabbedPane");
                f.setAccessible(true);
                javax.swing.JTabbedPane tabs = (javax.swing.JTabbedPane) f.get(panel);
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    if (tabs.getTitleAt(i).startsWith(title)) {
                        out[0] = (Container) tabs.getComponentAt(i);
                        return;
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        return out[0];
    }

    private static void selectTab(NodeConfigurationPanel panel, String title) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                Field f = NodeConfigurationPanel.class.getDeclaredField("categoryTabbedPane");
                f.setAccessible(true);
                javax.swing.JTabbedPane tabs = (javax.swing.JTabbedPane) f.get(panel);
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    if (tabs.getTitleAt(i).startsWith(title)) {
                        tabs.setSelectedIndex(i);
                        return;
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    /**
     * The test profile: DB.SqliteJournalMode = MEMORY (≠ the "WAL" default,
     * in the fixed catalog) and API.UI_Dir = test/custom-ui (≠ the "html/ui"
     * default) — both saved-at-open values become the session init baseline.
     */
    private static Path writeProfile() throws Exception {
        Path props = Path.of("conf", "node", "profiles", PROFILE + ".properties");
        Files.createDirectories(props.getParent());
        Files.deleteIfExists(props);
        Files.writeString(props,
                "DB.SqliteJournalMode=" + JOURNAL_INIT + System.lineSeparator()
                        + "API.UI_Dir=" + UIDIR_INIT + System.lineSeparator());
        return props;
    }

    private static Object[] openPanel(String title) throws Exception {
        AtomicReference<Object[]> refs = new AtomicReference<>();
        final Exception[] err = new Exception[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                JFrame owner = new JFrame(title);
                NodeConfigurationPanel panel = new NodeConfigurationPanel(null, "./conf", null, null, PROFILE);
                owner.add(panel);
                owner.setSize(900, 700);
                owner.setVisible(true);
                refs.set(new Object[] { panel, owner });
            } catch (Throwable t) {
                err[0] = new RuntimeException(t);
            }
        });
        if (err[0] != null)
            throw err[0];
        settle();
        return refs.get();
    }

    private static void closePanel(JFrame owner, Path props) {
        try {
            SwingUtilities.invokeAndWait(owner::dispose);
        } catch (Exception ignored) {
            // a failed dispose must not mask the test result
        }
        try {
            Files.deleteIfExists(props);
        } catch (Exception ignored) {
            // a failed cleanup must not mask the test result
        }
    }

    /** Sleep + EDT sync so pending load/layout passes settle. */
    private static void settle() throws Exception {
        for (int i = 0; i < 2; i++) {
            Thread.sleep(300);
            SwingUtilities.invokeAndWait(() -> {
                // no-op: EDT sync barrier
            });
        }
    }
}
