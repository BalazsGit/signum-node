package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JComboBox;
import javax.swing.JCheckBox;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MariaDBProfilePanelSectionsTest {

    @Test
    void oneConfigurationTabSharesProfileAndReportsInstanceEdits(@TempDir Path root) throws Exception {
        AtomicInteger notifications = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                IconFontSwing.register(FontAwesome.getIconFont());
                MariadbProfile profile = spy(MariadbProfile.forInstallation("sections-test"));
                doReturn(MariadbProfile.InstanceStatus.STOPPED).when(profile).inspectInstance();
                MariaDBProfilePanel panel = new MariaDBProfilePanel(profile);
                try {
                    assertEquals(2, panel.getTabs().getTabCount());
                    assertEquals("Console", panel.getTabs().getTitleAt(0));
                    assertEquals("Configuration", panel.getTabs().getTitleAt(1));
                    assertSame(panel.getConfigurationContent(), panel.getTabs().getComponentAt(1));
                    assertSame(profile, panel.getProfile());
                    assertSame(profile, panel.getTasks().getProfile());
                    assertNotNull(panel.getCurrentProfileSettings());
                    assertNotNull(panel.getAllPropertyRows());
                    assertNotNull(panel.getHelpTexts());
                    assertNotNull(panel.getDefaultValues());
                    assertNotNull(panel.getValueSuppliers());
                    assertFalse(panel.hasUnsavedChanges());
                    panel.setOnDirtyStatusChanged(notifications::incrementAndGet);
                    JComboBox<?> port = (JComboBox<?>) panel.getPropertyComponents().get(MariadbProfile.CFG_PORT);
                    assertNotNull(port);
                    port.setSelectedItem("4406");
                    assertTrue(panel.hasUnsavedChanges());
                    assertNotNull(panel.getUnsavedChangesReport());
                    panel.refreshUIColors();
                    panel.updateUIFromData();
                    assertTrue(panel.hasUnsavedChanges(), "host refresh must preserve the instance draft");
                } catch (Exception e) {
                    throw new AssertionError(e);
                } finally {
                    panel.dispose();
                    panel.dispose();
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
        SwingUtilities.invokeAndWait(() -> { });
        // The panel was disposed before queued callbacks could be delivered.
        assertEquals(0, notifications.get());
    }

    @Test
    void configurationToolbarStaysVisibleWhileSectionsScroll(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                IconFontSwing.register(FontAwesome.getIconFont());
                MariadbProfile profile = spy(MariadbProfile.forInstallation("scroll-test"));
                doReturn(MariadbProfile.InstanceStatus.STOPPED).when(profile).inspectInstance();
                MariaDBProfilePanel panel = new MariaDBProfilePanel(profile);
                JFrame frame = new JFrame();
                try {
                    frame.setContentPane(panel);
                    frame.setSize(650, 400);
                    panel.getTabs().setSelectedIndex(1);
                    frame.setVisible(true);
                    frame.validate();
                    MariaDBConfigurationPanel config = panel.getConfigurationContent();
                    JScrollPane scroll = find(config, "configuration.sectionsScroll", JScrollPane.class);
                    JCheckBox filter = find(config, "configuration.showUnsaved", JCheckBox.class);
                    assertNotNull(scroll);
                    assertNotNull(filter);
                    assertTrue(config.getSearchPanel().isShowing());
                    assertTrue(filter.isShowing());
                    Point searchPosition = config.getSearchPanel().getLocationOnScreen();
                    Point filterPosition = filter.getLocationOnScreen();
                    int maximum = scroll.getVerticalScrollBar().getMaximum()
                            - scroll.getVerticalScrollBar().getVisibleAmount();
                    assertTrue(maximum > 0, "the sections must actually be scrollable");
                    scroll.getVerticalScrollBar().setValue(maximum);
                    assertTrue(scroll.getVerticalScrollBar().getValue() > 0);
                    assertEquals(searchPosition, config.getSearchPanel().getLocationOnScreen());
                    assertEquals(filterPosition, filter.getLocationOnScreen());
                    assertTrue(config.getSearchPanel().isShowing());
                    assertTrue(filter.isShowing());
                } finally {
                    frame.dispose();
                    panel.dispose();
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static <T extends Component> T find(Container root, String name, Class<T> type) {
        for (Component component : root.getComponents()) {
            if (type.isInstance(component) && name.equals(component.getName())) return type.cast(component);
            if (component instanceof Container child) {
                T found = find(child, name, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
