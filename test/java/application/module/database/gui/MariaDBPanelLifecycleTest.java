package application.module.database.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.NodePlaceholderPanel;
import application.module.node.gui.wizard.MariaDBProfileWizard;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import javax.swing.JTabbedPane;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JPanel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import org.mockito.MockedConstruction;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockConstruction;

/**
 * P3 (plan §5, MariaDBPanel): the container lifecycle against a temporary
 * profile root — add / remove / rename / lazy-load / tab-order persistence
 * (D7) / the DatabaseEnginePanel delegation basics (D4) / dispose.
 * <p>
 * The shared {@code settings.json} is backed up for the duration of the
 * suite (the D7 tab-order / selected-profile writes) and restored afterwards
 * (the same pattern as {@code GlobalSettingsTabOrderTest}).
 * </p>
 */
@DisplayName("MariaDBPanel lifecycle")
class MariaDBPanelLifecycleTest {

    private static final Path SETTINGS = Path
            .of(DatabaseConfigurationUtils.DATABASE_BASE_DIR, "settings.json")
            .toAbsolutePath().normalize();
    private static final Path BACKUP = Path.of("build", "p3_settings_backup.json")
            .toAbsolutePath().normalize();
    private static boolean settingsExisted;

    @TempDir
    static Path root;

    @BeforeAll
    static void backupSettings() throws IOException {
        jiconfont.swing.IconFontSwing.register(
                jiconfont.icons.font_awesome.FontAwesome.getIconFont());
        if (Files.exists(SETTINGS)) {
            Files.createDirectories(BACKUP.getParent());
            Files.copy(SETTINGS, BACKUP, StandardCopyOption.REPLACE_EXISTING);
            settingsExisted = true;
        }
        DatabaseConfigurationUtils.setTabOrder(null);
        DatabaseConfigurationUtils.setSelectedProfile(null);
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
    }

    @AfterAll
    static void restoreSettings() throws IOException {
        if (settingsExisted) {
            Files.copy(BACKUP, SETTINGS, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(BACKUP);
        } else {
            Files.deleteIfExists(SETTINGS);
        }
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
    }

    /** Registers the icon font and constructs the panel (over {@code panelRoot}) on the EDT. */
    private static MariaDBPanel newPanelOnEdt(Path panelRoot)
            throws InterruptedException, java.lang.reflect.InvocationTargetException {
        final MariaDBPanel[] holder = new MariaDBPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
            holder[0] = new MariaDBPanel(panelRoot);
        });
        return holder[0];
    }

    /**
     * Builds a panel over the given profiles (each test gets its OWN panel
     * root — the shared class root accumulates the leftovers of the other
     * tests and would inflate the discovery count) and awaits its tabs.
     */
    private static MariaDBPanel buildWithAwaited(String testKey, String... profiles)
            throws InterruptedException, java.lang.reflect.InvocationTargetException, IOException {
        Path panelRoot = root.resolve("panel-" + testKey);
        for (String profile : profiles) {
            Files.createDirectories(panelRoot.resolve(profile));
        }
        MariaDBPanel panel = newPanelOnEdt(panelRoot);
        await(panel, p -> p.getProfileTabbedPane().getTabCount() == profiles.length, 10_000);
        return panel;
    }

    private static void await(MariaDBPanel panel, java.util.function.Predicate<MariaDBPanel> state,
            long timeoutMs) throws InterruptedException, java.lang.reflect.InvocationTargetException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (poll(panel, state)) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while awaiting panel state", e);
            }
        }
        throw new AssertionError("timed out waiting for: " + state);
    }

    /** Runs the predicate on the EDT (Swing thread-safety). */
    private static boolean poll(MariaDBPanel target, java.util.function.Predicate<MariaDBPanel> predicate)
            throws InterruptedException, java.lang.reflect.InvocationTargetException {
        final java.util.concurrent.atomic.AtomicBoolean result = new java.util.concurrent.atomic.AtomicBoolean(false);
        SwingUtilities.invokeAndWait(() -> result.set(predicate.test(target)));
        return result.get();
    }

    @Test
    @DisplayName("addProfileTab creates a selected tab (and hides the onboarding when visible)")
    void addProfileTabCreatesSelectedTab() throws Exception {
        Path panelRoot = root.resolve("panel-add");
        Files.createDirectories(panelRoot.resolve("lc-add"));
        MariaDBPanel panel = newPanelOnEdt(panelRoot);

        SwingUtilities.invokeAndWait(() -> panel.addProfileTab("lc-add"));

        await(panel, p -> p.getProfileTabbedPane().getTabCount() == 1, 5_000);
        JTabbedPane tabs = panel.getProfileTabbedPane();
        assertEquals("lc-add", tabs.getTitleAt(0), "the profile tab carries the profile name");
        assertEquals(0, tabs.getSelectedIndex(), "the newly added tab is selected");
        assertTrue(Files.isDirectory(panelRoot.resolve("lc-add")), "the profile directory is kept");
        panel.dispose();
    }

    @Test
    @DisplayName("removeProfileTab removes the tab and deletes the profile directory")
    void removeProfileTabRemovesTabAndDirectory() throws Exception {
        Path panelRoot = root.resolve("panel-remove");
        MariaDBPanel panel = buildWithAwaited("remove", "lc-remove");
        assertTrue(Files.isDirectory(panelRoot.resolve("lc-remove")));

        SwingUtilities.invokeAndWait(() -> panel.removeProfileTab("lc-remove"));

        assertEquals(0, panel.getProfileTabbedPane().getTabCount(), "the tab is gone");
        assertFalse(Files.exists(panelRoot.resolve("lc-remove")),
                "the profile directory is deleted with the tab");
        panel.dispose();
    }

    @Test
    @DisplayName("renameProfileTab moves the profile directory and re-titles the tab")
    void renameProfileTabMovesDirectoryAndRetitlesTab() throws Exception {
        Path panelRoot = root.resolve("panel-rename");
        MariaDBPanel panel = buildWithAwaited("rename", "lc-old");

        SwingUtilities.invokeAndWait(() -> panel.renameProfileTab("lc-old", "lc-new"));

        assertEquals("lc-new", panel.getProfileTabbedPane().getTitleAt(0), "the tab is re-titled");
        assertTrue(Files.isDirectory(panelRoot.resolve("lc-new")), "the profile directory moved");
        assertFalse(Files.exists(panelRoot.resolve("lc-old")), "the old directory is gone");
        panel.dispose();
    }

    @Test
    @DisplayName("selecting a placeholder tab lazy-loads the facade panel")
    void selectingPlaceholderLazyLoadsFacadePanel() throws Exception {
        MariaDBPanel panel = buildWithAwaited("lazy", "lc-lazy");
        JTabbedPane tabs = panel.getProfileTabbedPane();
        assertEquals(0, tabs.getSelectedIndex(), "the boot tab (the only one) is selected");
        assertEquals(NodePlaceholderPanel.class, tabs.getComponentAt(0).getClass(),
                "before the await loop the tab is a lightweight placeholder");

        // The facade is heavy — build it on the background executor, generous timeout.
        await(panel, p -> p.getProfileTabbedPane().getComponentAt(0) instanceof MariaDBProfilePanel, 30_000);

        assertTrue(panel.getProfileTabbedPane().getComponentAt(0) instanceof MariaDBProfilePanel,
                "the lazy load replaced the placeholder");
        org.junit.jupiter.api.Assertions.assertNotNull(panel.getProfilePanel("lc-lazy"),
                "the loaded panel is registered by name");
        await(panel, p -> {
            MariaDBProfilePanel profilePanel = p.getProfilePanel("lc-lazy");
            return profilePanel.getInfoBar().getStateLabel().getText().contains(
                    MariaDBStateIcon.resolve(profilePanel.getTasks().getState()).label());
        }, 10_000);
        panel.dispose();
    }

    @Test
    @DisplayName("the persisted tab order (D7) wins over the filesystem discovery order")
    void persistedTabOrderWinsOverDiscoveryOrder() throws Exception {
        DatabaseConfigurationUtils.setTabOrder(List.of("lc-b", "lc-a"));
        MariaDBPanel panel = buildWithAwaited("order", "lc-a", "lc-b");

        JTabbedPane tabs = panel.getProfileTabbedPane();
        assertEquals("lc-b", tabs.getTitleAt(0), "the user order puts 'lc-b' first");
        assertEquals("lc-a", tabs.getTitleAt(1), "'lc-a' follows");
        panel.dispose();
    }

    @Test
    @DisplayName("the DatabaseEnginePanel contract routes to the engine SSOT (D4)")
    void enginePanelDelegationBasics() throws Exception {
        Path panelRoot = root.resolve("panel-deleg");
        MariaDBPanel panel = buildWithAwaited("deleg", "lc-deleg");

        assertEquals("MariaDB", panel.getEngineName(), "the engine name is the MariaDB display name");
        Path profilePath = panel.getProfilePath("lc-deleg");
        assertEquals(panelRoot.resolve("lc-deleg").normalize(), profilePath.normalize(),
                "the profile path resolves under the profile root");
        assertFalse(panel.hasUnsavedChanges(), "no loaded panel, no unsaved changes");
        panel.dispose();
    }

    @Test
    void switchingTabsAndClosingInstallerRefreshesProfilesWithoutDeletingFiles() throws Exception {
        Path panelRoot = root.resolve("panel-refresh");
        MariaDBPanel panel = buildWithAwaited("refresh", "existing");
        JFrame[] frame = new JFrame[1];
        JTabbedPane[] parentTabs = new JTabbedPane[1];
        try {
            await(panel, p -> p.getProfilePanel("existing") != null, 30_000);
            MariaDBProfilePanel original = panel.getProfilePanel("existing");
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new JFrame();
                parentTabs[0] = new JTabbedPane();
                parentTabs[0].addTab("MariaDB", panel);
                parentTabs[0].addTab("Other", new JPanel());
                frame[0].setContentPane(parentTabs[0]);
                frame[0].setSize(500, 400);
                frame[0].setVisible(true);
            });
            Files.createDirectory(panelRoot.resolve("from-tab"));
            SwingUtilities.invokeAndWait(() -> {
                parentTabs[0].setSelectedIndex(1);
                parentTabs[0].setSelectedIndex(0);
            });
            await(panel, p -> p.getProfileTabbedPane().indexOfTab("from-tab") >= 0, 10_000);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("existing", panel.getProfileTabbedPane()
                        .getTitleAt(panel.getProfileTabbedPane().getSelectedIndex()));
                org.junit.jupiter.api.Assertions.assertSame(original, panel.getProfilePanel("existing"));
            });

            Files.createDirectory(panelRoot.resolve("from-profile-tab"));
            SwingUtilities.invokeAndWait(() -> panel.getProfileTabbedPane().setSelectedIndex(
                    panel.getProfileTabbedPane().indexOfTab("from-tab")));
            await(panel, p -> p.getProfileTabbedPane().indexOfTab("from-profile-tab") >= 0, 10_000);
            Files.createDirectory(panelRoot.resolve("from-inner-tab"));
            SwingUtilities.invokeAndWait(() -> {
                panel.getProfileTabbedPane().setSelectedIndex(panel.getProfileTabbedPane().indexOfTab("existing"));
                original.getTabs().setSelectedIndex(1);
            });
            await(panel, p -> p.getProfileTabbedPane().indexOfTab("from-inner-tab") >= 0, 10_000);
            Files.delete(panelRoot.resolve("from-tab"));
            SwingUtilities.invokeAndWait(() -> {
                parentTabs[0].setSelectedIndex(1);
                parentTabs[0].setSelectedIndex(0);
            });
            await(panel, p -> p.getProfileTabbedPane().indexOfTab("from-tab") < 0, 10_000);
            assertTrue(Files.isDirectory(panelRoot.resolve("existing")));

            SwingUtilities.invokeAndWait(() -> {
                try (MockedConstruction<MariaDBProfileWizard> ignored = mockConstruction(
                        MariaDBProfileWizard.class, (wizard, context) ->
                                doAnswer(call -> {
                                    Files.createDirectory(panelRoot.resolve("cancelled-install"));
                                    return null;
                                }).when(wizard).setVisible(eq(true)))) {
                    JPanel trailing = (JPanel) panel.getProfileTabbedPane()
                            .getClientProperty("JTabbedPane.trailingComponent");
                    ((JButton) trailing.getComponent(0)).doClick();
                }
            });
            await(panel, p -> p.getProfileTabbedPane().indexOfTab("cancelled-install") >= 0, 10_000);
            assertTrue(Files.isDirectory(panelRoot.resolve("cancelled-install")));
        } finally {
            if (frame[0] != null) SwingUtilities.invokeAndWait(frame[0]::dispose);
            SwingUtilities.invokeAndWait(panel::dispose);
        }
    }

    @Test
    void refreshReplacesOnboardingWithDiscoveredProfile() throws Exception {
        Path panelRoot = root.resolve("panel-refresh-onboarding");
        Files.createDirectory(panelRoot);
        MariaDBPanel panel = newPanelOnEdt(panelRoot);
        try {
            await(panel, p -> !p.getProfileTabbedPane().isVisible(), 10_000);
            Files.createDirectory(panelRoot.resolve("installed"));
            SwingUtilities.invokeAndWait(panel::refreshProfiles);
            await(panel, p -> p.getProfileTabbedPane().indexOfTab("installed") >= 0, 10_000);
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(panel.getProfileTabbedPane().isVisible());
                assertEquals(panel.getProfileTabbedPane(),
                        ((java.awt.BorderLayout) panel.getLayout()).getLayoutComponent(java.awt.BorderLayout.CENTER));
            });
        } finally {
            SwingUtilities.invokeAndWait(panel::dispose);
        }
    }

    @Test
    void failedDiscoveryKeepsExistingTabs() throws Exception {
        Path panelRoot = root.resolve("panel-failed-scan");
        MariaDBPanel panel = buildWithAwaited("failed-scan", "existing");
        try {
            Files.delete(panelRoot.resolve("existing"));
            Files.delete(panelRoot);
            Files.writeString(panelRoot, "not a directory");
            SwingUtilities.invokeAndWait(panel::refreshProfiles);
            java.util.concurrent.CountDownLatch scanned = new java.util.concurrent.CountDownLatch(1);
            application.utils.gui.GuiExecutors.prepare().execute(scanned::countDown);
            assertTrue(scanned.await(10, java.util.concurrent.TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() ->
                    assertEquals(0, panel.getProfileTabbedPane().indexOfTab("existing")));
        } finally {
            SwingUtilities.invokeAndWait(panel::dispose);
        }
    }

    @Test
    @DisplayName("dispose is idempotent")
    void disposeIsIdempotent() throws Exception {
        MariaDBPanel panel = buildWithAwaited("dispose", "lc-dispose");
        panel.dispose();
        panel.dispose(); // second call must be a no-op
        org.junit.jupiter.api.Assertions.assertNotNull(panel.getProfileTabbedPane(),
                "the panel stays usable after dispose");
    }
}