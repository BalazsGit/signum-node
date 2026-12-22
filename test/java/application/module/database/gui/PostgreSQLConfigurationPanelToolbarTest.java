package application.module.database.gui;

import application.module.database.profile.PostgresProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

/**
 * Tests the {@link PostgreSQLConfigurationPanel} profile toolbar (the node /
 * profile / configuration pattern): the baseline reset actions are present and
 * the host-level New / Delete actions delegate to the owning engine panel.
 */
class PostgreSQLConfigurationPanelToolbarTest {

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    private static <T extends JButton> T findByName(Container container, String name) {
        for (Component child : container.getComponents()) {
            if (child instanceof JButton btn && name.equals(btn.getName())) {
                return (T) btn;
            }
            if (child instanceof Container nested) {
                T match = findByName(nested, name);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    private static PostgreSQLConfigurationPanel buildPanel(String name) {
        AtomicReference<PostgreSQLConfigurationPanel> holder = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    holder.set(PostgreSQLConfigurationPanel.forProfile(name));
                } catch (Throwable t) {
                    error.set(t);
                }
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted during panel construction", e);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("failed to construct the panel", e.getCause());
        }
        if (error.get() != null) {
            throw new IllegalStateException("failed to construct the panel", error.get());
        }
        return holder.get();
    }

    @Test
    void profileToolbarHasResetAndLifecycleActions(@TempDir Path databaseDir) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            new PostgresProfile("pg-toolbar").saveToProfileJson(new HashMap<>());
            PostgreSQLConfigurationPanel panel = buildPanel("pg-toolbar");
            assertNotNull(findByName(panel, "profileToolbar.newProfile"), "New Profile");
            assertNotNull(findByName(panel, "profileToolbar.resetDefaults"), "Reset to Defaults");
            assertNotNull(findByName(panel, "profileToolbar.resetSaved"), "Reset to Saved");
            assertNotNull(findByName(panel, "profileToolbar.delete"), "Delete Profile");
        }
    }

    @Test
    void newAndDeleteDelegateToHost(@TempDir Path databaseDir) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            new PostgresProfile("pg-toolbar-host").saveToProfileJson(new HashMap<>());
            PostgreSQLConfigurationPanel panel = buildPanel("pg-toolbar-host");
            DatabaseProfileHost host = mock(DatabaseProfileHost.class);
            SwingUtilities.invokeAndWait(() -> {
                panel.setProfileHost(host);
                findByName(panel, "profileToolbar.newProfile").doClick();
                findByName(panel, "profileToolbar.delete").doClick();
            });
            verify(host).openNewProfile();
            verify(host).deleteProfile("pg-toolbar-host");
        }
    }
}

