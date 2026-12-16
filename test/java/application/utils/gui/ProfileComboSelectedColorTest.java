package application.utils.gui;

import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Color;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileComboSelectedColorTest {
    @Test
    void selectedProfileColorFollowsFlagAndRunningState() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            boolean previous = ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR;
            try {
                JComboBox<String> combo = new JComboBox<>(new String[] { "current", "running", "init" });
                ListCellRenderer<Object> renderer = ConfigurationUtils.createProfileComboBoxRenderer(
                        () -> "running", () -> "current", () -> Set.of("current"), () -> "init", combo);
                JList<String> list = new JList<>();
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = false;
                Color plainCurrent = render(renderer, list, "current", false).getForeground();
                Color hoveredInit = render(renderer, list, "init", true).getForeground();
                ConfigurationUtils.updateProfileComboBoxColor(combo, "running", "current");
                assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());

                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                JLabel selected = render(renderer, list, "current", false);
                assertEquals(GuiColors.getSelected(), selected.getForeground());
                assertEquals("current *", selected.getText());
                assertEquals(hoveredInit, render(renderer, list, "init", true).getForeground());
                assertTrue(render(renderer, list, "init", false).getFont().isBold());
                assertEquals(GuiColors.getApplied(), render(renderer, list, "running", true).getForeground());
                ConfigurationUtils.updateProfileComboBoxColor(combo, "running", "current");
                assertEquals(GuiColors.getSelected(), combo.getForeground());

                combo.setSelectedItem("running");
                ConfigurationUtils.updateProfileComboBoxColor(combo, "running", "current");
                assertEquals(GuiColors.getApplied(), combo.getForeground());
                assertEquals(GuiColors.getApplied(), render(renderer, list, "running", false).getForeground());
                assertEquals(plainCurrent, render(renderer, list, "current", false).getForeground());
                combo.setSelectedItem("current");
                combo.setEnabled(false);
                assertEquals(plainCurrent, render(renderer, list, "current", false).getForeground());
                ConfigurationUtils.updateProfileComboBoxColor(combo, "running", "current");
                assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
            } finally {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = previous;
            }
        });
    }

    private static JLabel render(ListCellRenderer<Object> renderer, JList<String> list, String value, boolean hover) {
        return (JLabel) renderer.getListCellRendererComponent(list, value, 0, hover, false);
    }
}
