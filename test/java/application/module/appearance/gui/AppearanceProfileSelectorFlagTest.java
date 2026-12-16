package application.module.appearance.gui;

import application.module.appearance.AppearanceProfileRepository;
import application.module.appearance.gui.laf.FlatLafPrefs;
import application.module.node.props.Props;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.prefs.Preferences;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class AppearanceProfileSelectorFlagTest {
    @Test
    void selectedColorAndHelpFollowFlagWithoutChangingAppliedColor(@TempDir Path temp) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            boolean previous = ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR;
            Preferences prefs = mock(Preferences.class);
            when(prefs.get(anyString(), anyString())).thenAnswer(invocation -> invocation.getArgument(1));
            when(prefs.getInt(anyString(), anyInt())).thenAnswer(invocation -> invocation.getArgument(1));
            when(prefs.getBoolean(anyString(), anyBoolean())).thenAnswer(invocation -> invocation.getArgument(1));
            try (MockedStatic<FlatLafPrefs> flatPrefs = mockStatic(FlatLafPrefs.class);
                    MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
                    MockedConstruction<AppearanceProfileRepository> repositories =
                            mockConstruction(AppearanceProfileRepository.class, (repo, context) ->
                                    when(repo.discoverProfiles()).thenReturn(List.of("other")))) {
                flatPrefs.when(FlatLafPrefs::getState).thenReturn(prefs);
                paths.when(() -> PathUtils.resolvePath(Props.SETTINGS_DIR.getDefaultValue())).thenReturn(temp);
                jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
                AppearancePanel panel = new AppearancePanel(() -> { }, () -> { });
                JComboBox<String> combo = panel.getProfileComboBox();
                Field guard = AppearancePanel.class.getDeclaredField("isProgrammaticChange");
                guard.setAccessible(true);
                guard.setBoolean(panel, true);
                try {
                    combo.setSelectedItem("other");
                } finally {
                    guard.setBoolean(panel, false);
                }
                Method update = AppearancePanel.class.getDeclaredMethod("updateProfileComboCollapsedStyle");
                update.setAccessible(true);
                Method help = AppearancePanel.class.getDeclaredMethod("addProfileHelpReadingCues");
                help.setAccessible(true);
                JList<String> list = new JList<>();
                String helpText = "The profile selected in the editor, but not currently applied.";

                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                update.invoke(panel);
                assertEquals(GuiColors.getSelected(), combo.getForeground());
                assertEquals(GuiColors.getSelected(), color(combo, list, "other", false));
                assertEquals(GuiColors.getApplied(), color(combo, list, AppearancePanel.DEFAULT_PROFILE_NAME, true));
                assertTrue(hasText((JComponent) help.invoke(panel), helpText));

                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = false;
                update.invoke(panel);
                assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
                assertEquals(UIManager.getColor("List.foreground"), color(combo, list, "other", false));
                assertEquals(GuiColors.getApplied(), color(combo, list, AppearancePanel.DEFAULT_PROFILE_NAME, true));
                assertFalse(hasText((JComponent) help.invoke(panel), helpText));

                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                combo.setEnabled(false);
                update.invoke(panel);
                assertEquals(UIManager.getColor("ComboBox.foreground"), combo.getForeground());
                assertEquals(UIManager.getColor("List.foreground"), color(combo, list, "other", false));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            } finally {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = previous;
            }
        });
    }

    private static Color color(JComboBox<String> combo, JList<String> list, String item, boolean hover) {
        return combo.getRenderer().getListCellRendererComponent(list, item, 0, hover, false).getForeground();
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
