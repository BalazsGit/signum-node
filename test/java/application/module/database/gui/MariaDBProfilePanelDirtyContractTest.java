package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MariaDBProfilePanelDirtyContractTest {

    @Test
    void databaseDraftIsReportedByTheHost(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                IconFontSwing.register(FontAwesome.getIconFont());
                MariadbProfile profile = spy(MariadbProfile.forInstallation("dirty-test"));
                doReturn(MariadbProfile.InstanceStatus.STOPPED).when(profile).inspectInstance();
                profile.setInstalledVersion("11.4");
                profile.setInstanceInitialized(true);
                MariaDBProfilePanel host = new MariaDBProfilePanel(profile);
                try {
                    assertFalse(host.hasUnsavedChanges());
                    assertNull(host.getUnsavedChangesReport());
                    JTextField name = find(host, "databases.newName", JTextField.class);
                    JButton add = find(host, "databases.add", JButton.class);
                    assertNotNull(name);
                    assertNotNull(add);
                    name.setText("host_dirty_db");
                    add.doClick();
                    assertTrue(host.hasUnsavedChanges());
                    assertNotNull(host.getUnsavedChangesReport());
                } catch (Exception e) {
                    throw new AssertionError(e);
                } finally {
                    host.dispose();
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static <T extends Component> T find(Container container, String name, Class<T> type) {
        for (Component child : container.getComponents()) {
            if (type.isInstance(child) && name.equals(child.getName())) return type.cast(child);
            if (child instanceof Container nested) {
                T match = find(nested, name, type);
                if (match != null) return match;
            }
        }
        return null;
    }
}
