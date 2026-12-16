package application.module.logging.gui;

import application.module.logging.LoggingAssignmentStore;
import application.module.logging.LoggingProfileRepository;
import application.module.logging.SystemLoggingProvider;
import application.module.node.gui.configuration.NodeLoggingPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Component;
import java.awt.Container;
import java.awt.Color;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

class ProfileSelectorFlagTest {
    @Test
    void loggingSelectorsRespectFlagAndKeepAppliedCue() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            boolean previous = ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR;
            try (MockedConstruction<LoggingProfileRepository> repositories =
                    mockConstruction(LoggingProfileRepository.class, (repo, context) -> {
                        when(repo.listProfiles(anyString())).thenReturn(List.of("selected", "other"));
                        when(repo.loadProps(anyString(), anyString())).thenAnswer(invocation -> new Properties());
                    });
                    MockedConstruction<LoggingAssignmentStore> assignments =
                            mockConstruction(LoggingAssignmentStore.class, (store, context) ->
                                    when(store.getAssignment(anyString())).thenReturn(Map.of()))) {
                ModuleLoggingProfilePanel core = new ModuleLoggingProfilePanel(new SystemLoggingProvider());
                SystemLoggingPanel system = new SystemLoggingPanel();
                NodeLoggingPanel node = new NodeLoggingPanel("isolated-node", () -> { });
                checkPanel(core, ModuleLoggingProfilePanel.class, "buildReadingProfileListTab",
                        "The profile loaded into the editor.");
                checkPanel(system, SystemLoggingPanel.class, "buildSystemHelpContent",
                        "The profile selected in the editor when it is not the applied profile.");
                checkPanel(node, NodeLoggingPanel.class, "buildNodeHelpContent",
                        "The profile selected in the editor when it is not the applied profile.");
            } finally {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = previous;
            }
        });
    }

    private static void checkPanel(ModuleLoggingProfilePanel panel, Class<?> helpClass, String helpMethod,
            String selectedHelp) {
        try {
            JComboBox<String> combo = panel.getProfileCombo();
            Field guard = ModuleLoggingProfilePanel.class.getDeclaredField("isProgrammaticSelection");
            guard.setAccessible(true);
            guard.setBoolean(panel, true);
            try {
                combo.setSelectedItem("selected");
            } finally {
                guard.setBoolean(panel, false);
            }
            String applied = ModuleLoggingProfilePanel.DEFAULT_PROFILE_ENTRY;
            JList<String> list = new JList<>();
            list.setForeground(GuiColors.getSelected());
            ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
            updateCollapsed(panel);
            assertEquals(GuiColors.getSelected(), combo.getForeground());
            assertEquals(GuiColors.getSelected(), color(combo, list, "selected", false));
            assertEquals(UIManager.getColor("List.foreground"), color(combo, list, "other", false));
            assertEquals(GuiColors.getApplied(), color(combo, list, applied, true));
            Color hoveredOther = color(combo, list, "other", true);
            assertTrue(hasText(help(panel, helpClass, helpMethod), selectedHelp));

            ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = false;
            updateCollapsed(panel);
            assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
            assertEquals(UIManager.getColor("List.foreground"), color(combo, list, "selected", false));
            assertEquals(hoveredOther, color(combo, list, "other", true));
            assertEquals(GuiColors.getApplied(), color(combo, list, applied, true));
            assertFalse(hasText(help(panel, helpClass, helpMethod), selectedHelp));

            guard.setBoolean(panel, true);
            try {
                combo.setSelectedItem(applied);
            } finally {
                guard.setBoolean(panel, false);
            }
            updateCollapsed(panel);
            assertEquals(GuiColors.getApplied(), combo.getForeground());
            guard.setBoolean(panel, true);
            try {
                combo.setSelectedItem("selected");
            } finally {
                guard.setBoolean(panel, false);
            }
            ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
            combo.setEnabled(false);
            updateCollapsed(panel);
            assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
            assertEquals(UIManager.getColor("List.foreground"), color(combo, list, "selected", false));
            combo.setEnabled(true);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void updateCollapsed(ModuleLoggingProfilePanel panel) throws ReflectiveOperationException {
        String method = panel instanceof SystemLoggingPanel ? "updateProfileComboStatusColor"
                : "updateProfileComboCollapsedStyle";
        Class<?> owner = panel instanceof SystemLoggingPanel ? SystemLoggingPanel.class
                : ModuleLoggingProfilePanel.class;
        Method update = owner.getDeclaredMethod(method);
        update.setAccessible(true);
        update.invoke(panel);
    }

    private static Color color(JComboBox<String> combo, JList<String> list, String item, boolean hover) {
        return combo.getRenderer().getListCellRendererComponent(list, item, 0, hover, false).getForeground();
    }

    private static JComponent help(Object panel, Class<?> owner, String name) throws ReflectiveOperationException {
        Method method = owner.getDeclaredMethod(name);
        method.setAccessible(true);
        return (JComponent) method.invoke(panel);
    }

    private static boolean hasText(Component component, String text) {
        if (component instanceof JLabel label && label.getText() != null && label.getText().contains(text)) {
            return true;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (hasText(child, text)) {
                    return true;
                }
            }
        }
        return false;
    }
}
