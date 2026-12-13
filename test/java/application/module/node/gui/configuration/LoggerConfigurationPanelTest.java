package application.module.node.gui.configuration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import application.utils.gui.GuiColors;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.util.Properties;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Focused state-coloring test for the legacy {@link LoggerConfigurationPanel}:
 * the row's key label shares the value's state color (the logging-profile
 * panels' label/value pattern).
 */
@DisplayName("LoggerConfigurationPanel label state-color tests")
class LoggerConfigurationPanelTest {

    private static final String ROW_KEY = "node.level";

    @Test
    @DisplayName("editing a level row paints its key label unsaved; restoring it clears the star")
    void editedRowLabelSharesTheUnsavedStateColor() throws Exception {
        final JLabel[] labelRef = new JLabel[1];
        final JComboBox<String>[] comboRef = new JComboBox[1];
        final Properties[] savedRef = new Properties[1];
        final Properties[] appliedRef = new Properties[1];
        SwingUtilities.invokeAndWait(() -> {
            LoggerConfigurationPanel panel = new LoggerConfigurationPanel(
                    null, "./conf", null, null, name -> { }, () -> null, () -> null);
            JLabel label = findLabel(panel, "Node (BRS) Level");
            assertNotNull(label, "the node (BRS) level row label is present");
            labelRef[0] = label;
            // addProperty places the input component right after the label.
            Component[] siblings = ((Container) label.getParent()).getComponents();
            for (int i = 0; i < siblings.length - 1; i++) {
                if (siblings[i] == label) {
                    comboRef[0] = (JComboBox<String>) siblings[i + 1];
                    break;
                }
            }
            assertNotNull(comboRef[0], "the row label is followed by its combo input");
            savedRef[0] = (Properties) declaredField(panel, "props");
            appliedRef[0] = (Properties) declaredField(panel, "appliedProps");
        });
        JLabel label = labelRef[0];
        JComboBox<String> combo = comboRef[0];
        Properties saved = savedRef[0];
        Properties applied = appliedRef[0];

        // 1) Before any edit, the label shares the value's state color.
        Color initial = combo.getForeground();
        assertEquals(initial, label.getForeground(),
                "the label shares the row's state color before any edit");

        // 2) Pick a level that is neither the saved nor the applied value →
        //    unsaved: the value and the label read unsaved and the star appears.
        String original = String.valueOf(combo.getSelectedItem());
        String pick = null;
        for (int i = 0; i < combo.getItemCount(); i++) {
            String item = String.valueOf(combo.getItemAt(i));
            if (!item.equals(original)
                    && !item.equals(saved.getProperty(ROW_KEY, ""))
                    && !item.equals(applied.getProperty(ROW_KEY, ""))) {
                pick = item;
                break;
            }
        }
        assertNotNull(pick, "the level combo offers a third (unsaved) item");
        final String pickValue = pick;
        SwingUtilities.invokeAndWait(() -> combo.setSelectedItem(pickValue));
        assertEquals(GuiColors.getUnsaved(), combo.getForeground(),
                "the edited value reads unsaved");
        assertEquals(GuiColors.getUnsaved(), label.getForeground(),
                "the edited row label reads unsaved");
        assertTrue(label.getText().endsWith(" *"),
                "the unsaved row label carries the asterisk, was: " + label.getText());

        // 3) Restore the original value → the unsaved star is gone.
        SwingUtilities.invokeAndWait(() -> combo.setSelectedItem(original));
        assertFalse(label.getText().endsWith(" *"),
                "the restored row label carries no asterisk, was: " + label.getText());
    }

    private static Object declaredField(Object target, String name) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static JLabel findLabel(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof JLabel label
                    && label.getText() != null && label.getText().startsWith(text)) {
                return label;
            }
            if (child instanceof Container container) {
                JLabel found = findLabel(container, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}