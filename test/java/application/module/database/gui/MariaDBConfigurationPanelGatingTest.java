package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariadbProvisioningService;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.WizardContext;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JPanel;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.border.TitledBorder;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Set;
import java.util.function.BiConsumer;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

/**
 * Tests the P3 {@link MariaDBConfigurationPanel} dependency gating: the four sections are
 * gated by the previous step's state (installed → instance;
 * initialized → users/databases). Each panel is built on the EDT with a real
 * (in-memory) profile; FontAwesome is registered first because the embedded SSOT
 * installer / initializer panels build icon-font glyphs in their constructors.
 */
class MariaDBConfigurationPanelGatingTest {

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    private static JPanel section(MariaDBConfigurationPanel panel, String title) {
        return findTitled(panel, title);
    }

    /** The titled section with the given title anywhere in the panel tree. */
    private static JPanel findTitled(Container root, String title) {
        for (Component c : root.getComponents()) {
            if (c instanceof JPanel p && p.getBorder() instanceof TitledBorder t && title.equals(t.getTitle())) {
                return p;
            }
            if (c instanceof Container nested) {
                JPanel match = findTitled(nested, title);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    private static MariadbProfile profile(boolean installed, boolean initialized) {
        MariadbProfile profile = MariadbProfile.forInstallation("gating-" + java.util.UUID.randomUUID());
        if (installed) {
            profile.setInstalledVersion("10.11.9");
        }
        if (initialized) {
            profile.setInstanceInitialized(true);
        }
        return profile;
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

    @Test
    void uninstalledProfileDisablesEverythingAfterEngine() {
        MariaDBConfigurationPanel panel = buildPanel(profile(false, false));
        assertNotNull(section(panel, "Engine & Installation"), "the Engine section is always present");
        assertTrue(section(panel, "Engine & Installation").isEnabled(), "the Engine section is always enabled");
        assertFalse(section(panel, "Instance").isEnabled(), "Instance is gated on installed");
        assertFalse(section(panel, "Users & Grants").isEnabled(), "Users is gated on initialized");
        assertFalse(section(panel, "Databases").isEnabled(), "Databases is gated on initialized");
        JButton initialize = find(section(panel, "Instance"), "instance.initializeAction", JButton.class);
        assertFalse(initialize.isEnabled(), "disabled sections must disable their controls");
        JButton add = find(section(panel, "Databases"), "databases.add", JButton.class);
        assertFalse(add.isEnabled(), "database actions cannot be invoked before initialization");
    }

    @Test
    void installedButNotInitializedEnablesInstance() {
        MariaDBConfigurationPanel panel = buildPanel(profile(true, false));
        assertTrue(section(panel, "Instance").isEnabled(), "Instance is enabled once installed");
        assertFalse(section(panel, "Users & Grants").isEnabled(), "Users stays gated until initialized");
        assertFalse(section(panel, "Databases").isEnabled(), "Databases stays gated until initialized");
    }

    @Test
    void initializedProfileEnablesAllSections() {
        MariaDBConfigurationPanel panel = buildPanel(profile(true, true));
        assertTrue(section(panel, "Instance").isEnabled());
        assertTrue(section(panel, "Users & Grants").isEnabled());
        assertTrue(section(panel, "Databases").isEnabled());
    }

    @Test
    void changedInstanceSettingParticipatesInDirtyContract() throws Exception {
        MariaDBConfigurationPanel panel = buildPanel(profile(true, false));
        java.util.concurrent.atomic.AtomicInteger notifications = new java.util.concurrent.atomic.AtomicInteger();
        try {
            SwingUtilities.invokeAndWait(() -> {
                panel.setOnDirtyStatusChanged(notifications::incrementAndGet);
                assertFalse(panel.hasUnsavedChanges());
                javax.swing.JComboBox<?> port = (javax.swing.JComboBox<?>) panel.initializationEditor().getPropertyComponents()
                        .get(MariadbProfile.CFG_PORT);
                assertNotNull(port);
                port.setSelectedItem("4406");
                assertTrue(panel.hasUnsavedChanges());
                assertNotNull(panel.getUnsavedChangesReport());
            });
            SwingUtilities.invokeAndWait(() -> { });
            assertTrue(notifications.get() > 0);
        } finally {
            SwingUtilities.invokeAndWait(panel::dispose);
        }
    }

    @Test
    void versionSelectionIsHiddenWhenInstalledAndReturnsAfterUninstall() throws Exception {
        MariadbProfile profile = profile(true, false);
        SwingUtilities.invokeAndWait(() -> {
            MariaDBLegacyProfilePanel installer = MariaDBLegacyProfilePanel.downloadContentForProfile(profile);
            JPanel selection = find(installer, "engine.versionSelection", JPanel.class);
            JLabel label = find(installer, "engine.versionSelectionLabel", JLabel.class);
            JLabel selected = find(installer, "engine.selectedVersion", JLabel.class);
            assertNotNull(selection);
            assertNotNull(label);
            assertNotNull(selected);
            assertFalse(selection.isVisible());
            assertFalse(label.isVisible());
            assertFalse(selected.isVisible());
            profile.setInstalledVersion(null);
            installer.updateUIFromData();
            assertTrue(selection.isVisible());
            assertTrue(label.isVisible());
            assertTrue(selected.isVisible());
            profile.setInstalledVersion("11.4");
            installer.updateUIFromData();
            assertFalse(selection.isVisible());
            assertFalse(label.isVisible());
            assertFalse(selected.isVisible());
        });
    }

    @Test
    void uninstalledProfileShowsDownloadAction() {
        MariaDBConfigurationPanel panel = buildPanel(profile(false, false));
        try {
            JButton download = find(section(panel, "Engine & Installation"), "engine.downloadAction", JButton.class);
            JButton remove = find(section(panel, "Engine & Installation"), "engine.removeAction", JButton.class);
            assertNotNull(download, "the Engine section offers the wizard's Download & Install action");
            assertTrue(download.isVisible(), "the download action is visible while the engine is not installed");
            assertFalse(remove.isVisible(), "the remove action is hidden while nothing is installed");

            JButton initialize = find(section(panel, "Instance"), "instance.initializeAction", JButton.class);
            assertNotNull(initialize, "the Instance section offers the wizard's Initialize action");
            // The Instance section is gated (disabled) until installed — the action
            // exists and is visible, just grayed with the section.
            assertTrue(initialize.isVisible(), "the initialize action is visible (grayed with the section)");
        } finally {
            panel.dispose();
        }
    }

    @Test
    void installedProfileShowsRemoveAndHidesDownload() {
        MariaDBConfigurationPanel panel = buildPanel(profile(true, false));
        try {
            JPanel engine = section(panel, "Engine & Installation");
            JButton download = find(engine, "engine.downloadAction", JButton.class);
            JButton remove = find(engine, "engine.removeAction", JButton.class);
            assertFalse(download.isVisible(), "the download action is gone once the engine is installed");
            assertTrue(remove.isVisible(), "the remove action is visible once the engine is installed");

            JButton initialize = find(section(panel, "Instance"), "instance.initializeAction", JButton.class);
            assertTrue(initialize.isVisible(), "the initialize action stays visible until initialized");
        } finally {
            panel.dispose();
        }
    }

    @Test
    void initializedProfileHidesTheInitializeAction() {
        MariaDBConfigurationPanel panel = buildPanel(profile(true, true));
        try {
            JButton initialize = find(section(panel, "Instance"), "instance.initializeAction", JButton.class);
            assertFalse(initialize.isVisible(), "the initialize action is gone once the instance is initialized");
        } finally {
            panel.dispose();
        }
    }

    @Test
    void downloadActionReadinessMirrorsTheInstaller() {
        // The section action's enabled state is the installer's readiness SSOT
        // (version list fetched + a download for the current OS) — the same gate
        // the wizard's primary button uses. A stale enabled state must be
        // re-synchronized by refresh().
        MariaDBConfigurationPanel panel = buildPanel(profile(false, false));
        try {
            JButton download = find(section(panel, "Engine & Installation"), "engine.downloadAction", JButton.class);
            download.setEnabled(!panel.isDownloadReady()); // force a stale state
            panel.refresh();
            assertEquals(panel.isDownloadReady(), download.isEnabled(),
                    "the action's enabled state tracks the installer's readiness after refresh");
        } finally {
            panel.dispose();
        }
    }

    @Test
    void gatingDoesNotEnableIndependentlyDisabledControls() throws Exception {
        MariadbProfile profile = profile(false, false);
        MariaDBConfigurationPanel panel = buildPanel(profile);
        JButton disabled = new JButton();
        disabled.setEnabled(false);
        SwingUtilities.invokeAndWait(() -> {
            section(panel, "Instance").add(disabled, java.awt.BorderLayout.EAST);
            profile.setInstalledVersion("10.11.9");
            panel.refresh();
        });
        assertTrue(section(panel, "Instance").isEnabled());
        assertFalse(disabled.isEnabled());
        SwingUtilities.invokeAndWait(panel::dispose);
    }

    @Test
    void dynamicallyAddedControlsStayDisabledUntilSectionIsAvailable() throws Exception {
        MariadbProfile profile = profile(false, false);
        MariaDBConfigurationPanel panel = buildPanel(profile);
        JButton dynamic = new JButton();
        SwingUtilities.invokeAndWait(() -> {
            section(panel, "Instance").add(dynamic, java.awt.BorderLayout.EAST);
            assertFalse(dynamic.isEnabled());
            dynamic.setEnabled(true);
        });
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(dynamic.isEnabled());
            profile.setInstalledVersion("10.11.9");
            panel.refresh();
            assertTrue(dynamic.isEnabled());
            panel.dispose();
        });
    }

    @Test
    void databaseDraftChangesUpdateUserGrantScopes() throws Exception {
        MariaDBConfigurationPanel panel = buildPanel(profile(true, true));
        SwingUtilities.invokeAndWait(() -> {
            JTextField name = find(panel, "databases.newName", JTextField.class);
            JButton add = find(panel, "databases.add", JButton.class);
            assertNotNull(name);
            assertNotNull(add);
            name.setText("extra_database");
            add.doClick();
            assertTrue(hasLabel(section(panel, "Users & Grants"), "extra_database"));
            panel.dispose();
        });
    }

    @Test
    void databasesEditorStartsWithTheProfilesAdminCredentials() throws Exception {
        MariadbProfile profile = profile(true, true);
        profile.setAdminUsername("custom-admin");
        profile.setAdminPassword("custom-password");
        MariaDBConfigurationPanel panel = buildPanel(profile);
        SwingUtilities.invokeAndWait(() -> {
            Container admin = find(panel, "databases.adminContent", JPanel.class);
            assertNotNull(admin);
            JTextField user = findTextField(admin);
            JPasswordField password = find(admin, null, JPasswordField.class);
            JButton changeCredentials = find(admin, "databases.changeAdminCredentials", JButton.class);
            assertNotNull(user);
            assertNotNull(password);
            assertNotNull(changeCredentials);
            assertTrue(changeCredentials.isVisible());
            assertTrue(changeCredentials.isEnabled());
            assertTrue("custom-admin".equals(user.getText()));
            assertTrue(java.util.Arrays.equals("custom-password".toCharArray(), password.getPassword()));
            panel.dispose();
        });
    }

    @Test
    void adminChangeActionUsesServiceAndUpdatesAdminEditor(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                MariadbProfile profile = spy(MariadbProfile.forInstallation("admin-test"));
                profile.setInstalledVersion("11.4");
                profile.setInstanceInitialized(true);
                doNothing().when(profile).reloadSavedAdminCredentials();
                MariaDBConfigurationPanel panel = new MariaDBConfigurationPanel(profile, new MariaDBServerTasks(profile));
                try {
                    JPanel admin = find(panel, "databases.adminContent", JPanel.class);
                    JTextField user = findTextField(admin);
                    user.setText("unverified-draft");
                    MariadbProvisioningService service = mock(MariadbProvisioningService.class);
                    when(service.changeAdminCredentials("root", "")).thenReturn(
                            new MariadbProvisioningService.ProvisioningResult(
                                    "root", MariadbProvisioningService.Status.EXISTED, null, false));
                    try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class);
                         MockedStatic<MariadbProvisioningService> services = mockStatic(MariadbProvisioningService.class)) {
                        dialogs.when(() -> JOptionPane.showConfirmDialog(any(), any(), eq("Change server admin credentials"),
                                eq(JOptionPane.OK_CANCEL_OPTION), eq(JOptionPane.PLAIN_MESSAGE)))
                                .thenReturn(JOptionPane.OK_OPTION);
                        services.when(() -> MariadbProvisioningService.production(profile)).thenReturn(service);
                        find(panel, "databases.changeAdminCredentials", JButton.class).doClick();
                        verify(service).changeAdminCredentials("root", "");
                        assertEquals("root", user.getText());
                    }
                } finally {
                    panel.dispose();
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void usersSectionChangesTheSameAdministratorAndUpdatesDatabaseAccess(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                MariadbProfile profile = spy(MariadbProfile.forInstallation("admin-users-test"));
                profile.setInstalledVersion("11.4");
                profile.setInstanceInitialized(true);
                doNothing().when(profile).reloadSavedAdminCredentials();
                MariaDBConfigurationPanel panel = new MariaDBConfigurationPanel(profile, new MariaDBServerTasks(profile));
                try {
                    JTextField account = find(panel, "users.adminAccount", JTextField.class);
                    assertEquals("root", account.getText());
                    assertFalse(account.isEditable());
                    MariadbProvisioningService service = mock(MariadbProvisioningService.class);
                    when(service.changeAdminCredentials("new-admin", "new-password")).thenReturn(
                            new MariadbProvisioningService.ProvisioningResult(
                                    "new-admin", MariadbProvisioningService.Status.EXISTED, null, false));
                    try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class);
                         MockedStatic<MariadbProvisioningService> services = mockStatic(MariadbProvisioningService.class)) {
                        dialogs.when(() -> JOptionPane.showConfirmDialog(any(), any(), eq("Change server admin credentials"),
                                eq(JOptionPane.OK_CANCEL_OPTION), eq(JOptionPane.PLAIN_MESSAGE))).thenAnswer(invocation -> {
                                    JPanel fields = invocation.getArgument(1);
                                    findTextField(fields).setText("new-admin");
                                    for (Component component : fields.getComponents()) {
                                        if (component instanceof JPasswordField password) password.setText("new-password");
                                    }
                                    return JOptionPane.OK_OPTION;
                                });
                        services.when(() -> MariadbProvisioningService.production(profile)).thenReturn(service);
                        find(panel, "users.changeAdminCredentials", JButton.class).doClick();
                        verify(service).changeAdminCredentials("new-admin", "new-password");
                        assertEquals("new-admin", account.getText());
                        JPanel admin = find(panel, "databases.adminContent", JPanel.class);
                        assertEquals("new-admin", findTextField(admin).getText());
                        assertEquals("new-password",
                                new String(find(admin, null, JPasswordField.class).getPassword()));
                    }
                } finally {
                    panel.dispose();
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void failedAdminChangeDoesNotReplaceDisplayedOrDatabaseCredentials(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                MariadbProfile profile = spy(MariadbProfile.forInstallation("admin-failure-test"));
                profile.setInstalledVersion("11.4");
                profile.setInstanceInitialized(true);
                doNothing().when(profile).reloadSavedAdminCredentials();
                MariaDBConfigurationPanel panel = new MariaDBConfigurationPanel(profile, new MariaDBServerTasks(profile));
                try {
                    JPanel admin = find(panel, "databases.adminContent", JPanel.class);
                    findTextField(admin).setText("unverified-draft");
                    MariadbProvisioningService service = mock(MariadbProvisioningService.class);
                    when(service.changeAdminCredentials("root", "")).thenReturn(
                            new MariadbProvisioningService.ProvisioningResult(
                                    "root", MariadbProvisioningService.Status.FAILED, "Verification required.", true));
                    try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class);
                         MockedStatic<MariadbProvisioningService> services = mockStatic(MariadbProvisioningService.class)) {
                        dialogs.when(() -> JOptionPane.showConfirmDialog(any(), any(), eq("Change server admin credentials"),
                                eq(JOptionPane.OK_CANCEL_OPTION), eq(JOptionPane.PLAIN_MESSAGE)))
                                .thenReturn(JOptionPane.OK_OPTION);
                        services.when(() -> MariadbProvisioningService.production(profile)).thenReturn(service);
                        find(panel, "users.changeAdminCredentials", JButton.class).doClick();
                        verify(service).changeAdminCredentials("root", "");
                        dialogs.verify(() -> JOptionPane.showMessageDialog(eq(panel), eq("Verification required."),
                                eq("Change admin credentials"), eq(JOptionPane.ERROR_MESSAGE)));
                        assertEquals("root", find(panel, "users.adminAccount", JTextField.class).getText());
                        assertEquals("unverified-draft", findTextField(admin).getText());
                    }
                } finally {
                    panel.dispose();
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void decliningEmptyAdminPasswordDoesNotChangeServer(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                MariadbProfile profile = spy(MariadbProfile.forInstallation("admin-empty-test"));
                profile.setInstalledVersion("11.4");
                profile.setInstanceInitialized(true);
                doNothing().when(profile).reloadSavedAdminCredentials();
                MariaDBConfigurationPanel panel = new MariaDBConfigurationPanel(profile, new MariaDBServerTasks(profile));
                try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class);
                     MockedStatic<MariadbProvisioningService> services = mockStatic(MariadbProvisioningService.class)) {
                    dialogs.when(() -> JOptionPane.showConfirmDialog(any(), any(), eq("Change server admin credentials"),
                            eq(JOptionPane.OK_CANCEL_OPTION), eq(JOptionPane.PLAIN_MESSAGE)))
                            .thenReturn(JOptionPane.OK_OPTION);
                    dialogs.when(() -> JOptionPane.showConfirmDialog(any(), any(), eq("Empty admin password"),
                            eq(JOptionPane.YES_NO_OPTION), eq(JOptionPane.WARNING_MESSAGE)))
                            .thenReturn(JOptionPane.NO_OPTION);
                    find(panel, "users.changeAdminCredentials", JButton.class).doClick();
                    services.verify(() -> MariadbProvisioningService.production(profile), never());
                    assertEquals("root", find(panel, "users.adminAccount", JTextField.class).getText());
                } finally {
                    panel.dispose();
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void committedAdminCredentialsRefreshTheUsersDisplay(@TempDir Path root) throws Exception {
        AtomicReference<MariaDBConfigurationPanel> panelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                MariadbProfile profile = MariadbProfile.forInstallation("admin-refresh-test");
                MariaDBConfigurationPanel panel = new MariaDBConfigurationPanel(profile, new MariaDBServerTasks(profile));
                panelRef.set(panel);
                AtomicReference<BiConsumer<MariadbProfile, Set<String>>> callback = new AtomicReference<>();
                try (MockedStatic<MariadbProvisioningService> services = mockStatic(MariadbProvisioningService.class)) {
                    services.when(() -> MariadbProvisioningService.production(any(MariadbProfile.class), any()))
                            .thenAnswer(invocation -> {
                                callback.set(invocation.getArgument(1));
                                return mock(MariadbProvisioningService.class);
                            });
                    var method = MariaDBConfigurationPanel.class.getDeclaredMethod(
                            "provisioningService", WizardContext.class);
                    method.setAccessible(true);
                    method.invoke(panel, new WizardContext());
                    MariadbProfile saved = MariadbProfile.forInstallation("admin-refresh-test");
                    saved.setAdminUsername("verified-admin");
                    callback.get().accept(saved, Set.of("adminUsername"));
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
        });
        SwingUtilities.invokeAndWait(() -> {
            MariaDBConfigurationPanel panel = panelRef.get();
            try {
                assertEquals("verified-admin", find(panel, "users.adminAccount", JTextField.class).getText());
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void editorDraftsAreReportedByTheDirtyContract() throws Exception {
        MariaDBConfigurationPanel panel = buildPanel(profile(true, true));
        try {
            assertFalse(panel.hasUnsavedChanges(), "a freshly built panel holds no drafts");
            assertNull(panel.getUnsavedChangesReport());

            SwingUtilities.invokeAndWait(() -> {
                // Databases: a pending (never created) row is unsaved.
                JTextField db = find(panel, "databases.newName", JTextField.class);
                JButton dbAdd = find(panel, "databases.add", JButton.class);
                assertNotNull(db, "the databases name field must exist");
                assertNotNull(dbAdd, "the databases add button must exist");
                db.setText("dirty_db");
                dbAdd.doClick();
                // Users: a pending account is unsaved.
                JTextField user = find(panel, "users.newName", JTextField.class);
                JTextField userPass = find(panel, "users.newPassword", JTextField.class);
                JButton userAdd = find(panel, "users.add", JButton.class);
                assertNotNull(user, "the users name field must exist");
                assertNotNull(userPass, "the users password field must exist");
                assertNotNull(userAdd, "the users add button must exist");
                user.setText("dirty_user");
                userPass.setText("dirty-pass-123");
                userAdd.doClick();
            });

            assertTrue(panel.hasUnsavedChanges(),
                    "pending database and user drafts are unsaved changes");
            assertNotNull(panel.getUnsavedChangesReport(),
                    "the report must be present while the editors hold drafts");
        } finally {
            panel.dispose();
        }
    }

    private static <T extends Component> T find(Container container, String name, Class<T> type) {
        for (Component child : container.getComponents()) {
            if (type.isInstance(child) && java.util.Objects.equals(name, child.getName())) return type.cast(child);
            if (child instanceof Container nested) {
                T match = find(nested, name, type);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static JTextField findTextField(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JTextField field && !(field instanceof JPasswordField)) return field;
            if (child instanceof Container nested) {
                JTextField field = findTextField(nested);
                if (field != null) return field;
            }
        }
        return null;
    }

    private static boolean hasLabel(Container container, String text) {
        for (Component child : container.getComponents()) {
            if (child instanceof JLabel label && text.equals(label.getText())) return true;
            if (child instanceof Container nested && hasLabel(nested, text)) return true;
        }
        return false;
    }
}