package application.module.node.gui.configuration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Regression test for the {@link NodeConfigurationPanel} "Reset to Saved" and
 * "Reset to Applied" toolbar buttons: each restores the editor from one
 * specific baseline (the saved on-disk content / the running applied
 * configuration) without saving or applying, and its enablement follows
 * whether there is a value to restore from that baseline.
 */
@DisplayName("NodeConfigurationPanel baseline reset buttons tests")
class NodeConfigurationPanelResetButtonsTest {

    private static final String PROFILE = "reset-buttons-test";
    private static final Path PROFILE_FILE = Path.of("conf", "node", "profiles", PROFILE + ".properties");
    private static final Path META_FILE = Path.of("conf", "node", "profiles.json");

    private static final AtomicReference<Window> windowRef = new AtomicReference<>();
    private static byte[] originalMeta;

    @BeforeEach
    void setup() throws Exception {
        Files.createDirectories(PROFILE_FILE.getParent());
        if (!Files.exists(PROFILE_FILE)) {
            // A known value that differs from the application default, so the
            // freshly loaded value can be resolved against both baselines.
            Files.writeString(PROFILE_FILE, "node.valueSuffix=TESTCOIN\n");
        }
        originalMeta = Files.exists(META_FILE) ? Files.readAllBytes(META_FILE) : null;
    }

    @AfterEach
    void cleanup() {
        disposeWindow();
        try {
            Files.deleteIfExists(PROFILE_FILE);
        } catch (Exception ignored) {
            // best effort
        }
        if (originalMeta != null) {
            try {
                Files.write(META_FILE, originalMeta);
            } catch (Exception ignored) {
                // best effort
            }
        }
    }

    @Test
    @DisplayName("both baseline reset buttons exist with their state-colored icons")
    void resetButtonsExistWithIcons() throws Exception {
        NodeConfigurationPanel panel = buildPanel();
        JButton resetSaved = findButtonByTooltip(panel, "Reset to Saved");
        JButton resetApplied = findButtonByTooltip(panel, "Reset to Applied");
        assertNotNull(resetSaved, "the Reset to Saved toolbar button exists");
        assertNotNull(resetApplied, "the Reset to Applied toolbar button exists");
        assertNotNull(resetSaved.getIcon(), "Reset to Saved carries its disk (Saved) icon");
        assertNotNull(resetApplied.getIcon(), "Reset to Applied carries its download (Applied) icon");
    }

    @Test
    @DisplayName("on a fresh load (nothing unsaved, all applied) both reset buttons are disabled")
    void freshLoadBothResetButtonsDisabled() throws Exception {
        NodeConfigurationPanel panel = buildPanel();
        // Recompute the button states against the (clean) freshly-loaded editor.
        SwingUtilities.invokeAndWait(() -> invokeUpdateDirtyStatus(panel));
        JButton resetSaved = findButtonByTooltip(panel, "Reset to Saved");
        JButton resetApplied = findButtonByTooltip(panel, "Reset to Applied");
        assertNotNull(resetSaved, "the Reset to Saved toolbar button exists");
        assertNotNull(resetApplied, "the Reset to Applied toolbar button exists");
        assertFalse(resetSaved.isEnabled(),
                "Reset to Saved is disabled while there are no unsaved changes");
        assertFalse(resetApplied.isEnabled(),
                "Reset to Applied is disabled while every value matches the applied baseline");
    }

    @Test
    @DisplayName("Reset to Saved discards unsaved edits and restores the clean state")
    void resetToSavedRevertsUnsavedEdits() throws Exception {
        NodeConfigurationPanel panel = buildPanel();

        // Fresh load: node.valueSuffix is TESTCOIN (saved == applied).
        JComponent suffixInput = propertyInput(panel, "node.valueSuffix");
        assertNotNull(suffixInput, "the node.valueSuffix editor is available");

        // Edit it to a value matching neither baseline to create an unsaved change.
        SwingUtilities.invokeAndWait(() -> {
            setEditorValue(suffixInput, "EDITED-SUFFIX");
            invokeUpdateDirtyStatus(panel);
        });

        JButton resetSaved = findButtonByTooltip(panel, "Reset to Saved");
        JButton resetApplied = findButtonByTooltip(panel, "Reset to Applied");
        assertTrue(resetSaved.isEnabled(),
                "Reset to Saved is enabled while there are unsaved changes");
        assertTrue(resetApplied.isEnabled(),
                "Reset to Applied is enabled while a value differs from the applied baseline");

        // Click Reset to Saved on the EDT: the editor reverts to the saved value.
        SwingUtilities.invokeAndWait(resetSaved::doClick);

        final String[] value = new String[1];
        final boolean[] afterSaved = new boolean[1];
        final boolean[] afterApplied = new boolean[1];
        SwingUtilities.invokeAndWait(() -> {
            value[0] = getEditorValue(suffixInput);
            afterSaved[0] = findButtonByTooltip(panel, "Reset to Saved").isEnabled();
            afterApplied[0] = findButtonByTooltip(panel, "Reset to Applied").isEnabled();
        });
        assertEquals("TESTCOIN", value[0],
                "Reset to Saved restores the editor to the saved (on-disk) value");
        assertFalse(afterSaved[0],
                "Reset to Saved is disabled again once the editor matches the saved baseline");
        assertFalse(afterApplied[0],
                "Reset to Applied is disabled again once every value matches the applied baseline");
    }

    @Test
    @DisplayName("a dirty profile named node is not mistaken for the read-only template")
    void profileNamedNodeCanResetBaselines() throws Exception {
        NodeConfigurationPanel panel = buildPanel();
        JComponent suffixInput = propertyInput(panel, "node.valueSuffix");
        assertNotNull(suffixInput, "the node.valueSuffix editor is available");

        SwingUtilities.invokeAndWait(() -> {
            writeDeclaredField(panel, "loadedProfileName", "node");
            setEditorValue(suffixInput, "EDITED-SUFFIX");
            invokeUpdateDirtyStatus(panel);
        });

        assertTrue(findButtonByTooltip(panel, "Reset to Saved").isEnabled(),
                "the ordinary file-backed profile named node is not mistaken for the read-only template");
        assertTrue(findButtonByTooltip(panel, "Reset to Applied").isEnabled(),
                "the applied-baseline reset remains available for the profile named node");
    }

    @Test
    @DisplayName("the Apply confirmation starts each sentence on a new line")
    void applyConfirmationMessageUsesSeparateLines() {
        assertEquals("Apply the saved configuration for profile 'node'?\n\n"
                        + "The node will restart to apply the changes.",
                NodeConfigurationPanel.applyConfirmationMessage("node"));
    }

    // ------------------------------------------------------------------
    // Harness (mirrors NodeConfigurationPanelWizardModeTest)
    // ------------------------------------------------------------------

    /** Constructs a normal-mode panel on the EDT and returns it (initUI pumped). */
    private static NodeConfigurationPanel buildPanel() throws Exception {
        final AtomicReference<NodeConfigurationPanel> panelRef = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                // Same icon-font registration the application performs at startup.
                jiconfont.swing.IconFontSwing.register(
                        jiconfont.icons.font_awesome.FontAwesome.getIconFont());
                JFrame owner = new JFrame("reset-buttons-test-owner");
                NodeConfigurationPanel panel = new NodeConfigurationPanel(null, "./conf", null,
                        null, PROFILE);
                owner.add(panel);
                owner.setSize(900, 700);
                owner.setVisible(true);
                windowRef.set(owner);
                panelRef.set(panel);
            } catch (Throwable t) {
                error.set(t);
            }
        });
        assertNotNull(panelRef.get(), "the configuration panel must be constructable: " + error.get());
        // Pump the EDT so the async initUI (queued via invokeLater in the
        // constructor) has run before the test reads the panel's fields.
        SwingUtilities.invokeAndWait(() -> {
            // no-op — yields the EDT to run the pending initUI
        });
        return panelRef.get();
    }

    private static void disposeWindow() {
        Window w = windowRef.getAndSet(null);
        if (w != null) {
            SwingUtilities.invokeLater(w::dispose);
        }
    }


    private static void invokeUpdateDirtyStatus(NodeConfigurationPanel panel) {
        try {
            Method m = Arrays.stream(NodeConfigurationPanel.class.getDeclaredMethods())
                    .filter(candidate -> candidate.getName().equals("updateDirtyStatus")
                            && candidate.getParameterCount() == 0)
                    .findFirst().orElseThrow(() -> new AssertionError("updateDirtyStatus not found"));
            m.setAccessible(true);
            m.invoke(panel);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static JComponent propertyInput(NodeConfigurationPanel panel, String propertyName) throws Exception {
        List<NodeConfigurationPanel.PropertyRow> rows =
                (List<NodeConfigurationPanel.PropertyRow>) readDeclaredField(panel, "allPropertyRows");
        return rows.stream()
                .filter(row -> row.prop != null && propertyName.equals(row.prop.getName()))
                .map(row -> row.input)
                .findFirst()
                .orElse(null);
    }

    private static Object readDeclaredField(Object target, String name) throws Exception {
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        throw new AssertionError("field not found: " + name);
    }

    private static void writeDeclaredField(Object target, String name, Object value) {
        try {
            java.lang.reflect.Field field = NodeConfigurationPanel.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** The first {@link JButton} in the component tree whose tooltip contains the fragment (or null). */
    private static JButton findButtonByTooltip(JComponent root, String fragment) {
        ArrayDeque<Component> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            Component c = queue.poll();
            if (c instanceof JButton btn && btn.getToolTipText() != null
                    && btn.getToolTipText().contains(fragment)) {
                return btn;
            }
            if (c instanceof Container container) {
                for (Component child : container.getComponents()) {
                    queue.add(child);
                }
            }
        }
        return null;
    }

    private static void setEditorValue(JComponent input, String value) {
        if (input == null) {
            return;
        }
        if (input instanceof JComboBox<?> combo) {
            if (combo.isEditable()) {
                JTextComponent editor = findText((Component) combo.getEditor().getEditorComponent());
                if (editor != null) {
                    editor.setText(value);
                    return;
                }
            }
            combo.setSelectedItem(value);
        } else if (input instanceof JTextComponent text) {
            text.setText(value);
        } else if (input instanceof JCheckBox box) {
            box.setSelected(Boolean.parseBoolean(value));
        }
    }

    private static String getEditorValue(JComponent input) {
        if (input instanceof JComboBox<?> combo) {
            if (combo.isEditable()) {
                JTextComponent editor = findText((Component) combo.getEditor().getEditorComponent());
                if (editor != null) {
                    return editor.getText();
                }
            }
            Object item = combo.getSelectedItem();
            return item == null ? "" : item.toString();
        }
        if (input instanceof JTextComponent text) {
            return text.getText();
        }
        if (input instanceof JCheckBox box) {
            return String.valueOf(box.isSelected());
        }
        return "";
    }

    private static JTextComponent findText(Component component) {
        if (component instanceof JTextComponent textComponent) {
            return textComponent;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                JTextComponent found = findText(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}