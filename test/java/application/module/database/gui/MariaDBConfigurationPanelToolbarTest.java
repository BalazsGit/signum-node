package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Tests the {@link MariaDBConfigurationPanel} profile toolbar (the node /
 * profile / configuration pattern): the six icon actions are present, and the
 * host-level New / Delete actions delegate to the owning engine panel.
 */
class MariaDBConfigurationPanelToolbarTest {

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    private static MariaDBConfigurationPanel buildPanel(MariadbProfile profile) {
        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        AtomicReference<MariaDBConfigurationPanel> holder = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    holder.set(new MariaDBConfigurationPanel(profile, tasks));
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

    private static <T extends javax.swing.JComponent> T findByName(java.awt.Container container, String name,
            Class<T> type) {
        for (java.awt.Component child : container.getComponents()) {
            if (type.isInstance(child) && name.equals(child.getName())) {
                return type.cast(child);
            }
            if (child instanceof java.awt.Container nested) {
                T match = findByName(nested, name, type);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    @Test
    void toolbarHasAllSixProfileActions() {
        MariadbProfile profile = MariadbProfile.forInstallation("toolbar-" + java.util.UUID.randomUUID());
        MariaDBConfigurationPanel panel = buildPanel(profile);
        try {
            assertNotNull(findByName(panel, "profileToolbar.newProfile", JButton.class), "New Profile");
            assertNotNull(findByName(panel, "profileToolbar.resetDefaults", JButton.class), "Reset to Defaults");
            assertNotNull(findByName(panel, "profileToolbar.resetSaved", JButton.class), "Reset to Saved");
            assertNotNull(findByName(panel, "profileToolbar.reload", JButton.class), "Reload");
            assertNotNull(findByName(panel, "profileToolbar.delete", JButton.class), "Delete Profile");
            assertNotNull(findByName(panel, "profileToolbar.help", JButton.class), "Help");
        } finally {
            panel.dispose();
        }
    }

    @Test
    void newProfileButtonDelegatesToHost() throws Exception {
        MariadbProfile profile = MariadbProfile.forInstallation("toolbar-new-" + java.util.UUID.randomUUID());
        MariaDBConfigurationPanel panel = buildPanel(profile);
        DatabaseProfileHost host = mock(DatabaseProfileHost.class);
        try {
            JButton newBtn = findByName(panel, "profileToolbar.newProfile", JButton.class);
            assertNotNull(newBtn);
            SwingUtilities.invokeAndWait(() -> {
                panel.setProfileHost(host);
                newBtn.doClick();
            });
            Mockito.verify(host).openNewProfile();
        } finally {
            panel.dispose();
        }
    }

    @Test
    void deleteProfileButtonDelegatesToHostWithCurrentProfile() throws Exception {
        MariadbProfile profile = MariadbProfile.forInstallation("toolbar-delete-" + java.util.UUID.randomUUID());
        MariaDBConfigurationPanel panel = buildPanel(profile);
        DatabaseProfileHost host = mock(DatabaseProfileHost.class);
        try {
            JButton deleteBtn = findByName(panel, "profileToolbar.delete", JButton.class);
            assertNotNull(deleteBtn);
            String profileName = profile.getProfileName();
            SwingUtilities.invokeAndWait(() -> {
                panel.setProfileHost(host);
                deleteBtn.doClick();
            });
            Mockito.verify(host).deleteProfile(profileName);
        } finally {
            panel.dispose();
        }
    }
}
