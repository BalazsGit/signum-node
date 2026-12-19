package application.module.database.gui;

import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.TitledBorder;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class PostgreSQLConfigurationPanelTest {
    @Test
    void vendorReleaseAppearsInVersionSelectorModel() {
        var release = new application.module.database.api.PostgresWindowsReleases.Release(
                "17", "12", "4", "https://get.enterprisedb.com/postgresql/postgresql-17.12-4-windows-x64-binaries.zip");
        var olderRevision = new application.module.database.api.PostgresWindowsReleases.Release(
                "17", "12", "2", "https://get.enterprisedb.com/postgresql/postgresql-17.12-2-windows-x64-binaries.zip");
        var versions = PostgreSQLConfigurationPanel.vendorVersionModels(java.util.List.of(release, olderRevision));
        assertEquals("17", versions.get(0).name);
        assertEquals("12", versions.get(0).subVersions.get(0).name);
        assertEquals("17.12.4.zip", versions.get(0).subVersions.get(0).downloads.get(0).file);
        assertEquals("17.12.2.zip", versions.get(0).subVersions.get(0).downloads.get(1).file);
    }

    @Test
    void installedProfileRetainsItsVersionAndBinaryDirectory(@TempDir Path databaseDir) throws Exception {
        Path root = databaseDir.resolve("PostgreSQL").resolve("fixture");
        Files.createDirectories(root);
        Path zip = root.resolve("fixture.zip");
        try (java.util.zip.ZipOutputStream out =
                new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new java.util.zip.ZipEntry("postgres/bin/initdb"));
            out.write(new byte[] {1});
            out.closeEntry();
        }
        try (MockedStatic<application.utils.io.PathUtils> paths =
                mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> application.utils.io.PathUtils.resolvePath(
                    application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(databaseDir);
            application.module.database.profile.PostgresProfile profile =
                    new application.module.database.profile.PostgresProfile("fixture");
            profile.install("https://example.invalid/fixture.zip", "17.6.0", "x64", (message, percent) -> {});
            application.module.database.profile.PostgresProfile reloaded =
                    PostgreSQLConfigurationPanel.readProfile("fixture");
            assertTrue(reloaded.isStep1Completed());
            assertEquals("17.6.0", reloaded.getInstalledVersion());
            assertEquals(root.resolve("postgres"), reloaded.getBaseDir());
        }
    }

    @Test
    void initializationDoesNotDeleteExistingData(@TempDir Path databaseDir) throws Exception {
        Path root = databaseDir.resolve("PostgreSQL").resolve("fixture");
        Path bin = root.resolve("bin");
        Path data = root.resolve("data");
        Files.createDirectories(bin);
        Files.createDirectories(data);
        String executable = "windows".equalsIgnoreCase(
                application.module.database.utils.DatabaseConfigurationUtils.getOsName())
                ? "initdb.exe" : "initdb";
        Files.createFile(bin.resolve(executable));
        Path existing = Files.writeString(data.resolve("existing"), "keep");
        try (MockedStatic<application.utils.io.PathUtils> paths =
                mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> application.utils.io.PathUtils.resolvePath(
                    application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(databaseDir);
            application.module.database.profile.PostgresProfile profile =
                    new application.module.database.profile.PostgresProfile("fixture");
            org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                    () -> profile.initializeInstance((message, percent) -> {}));
            assertEquals("keep", Files.readString(existing));
        }
    }

    @Test
    void invalidConfigurationIsRejectedBeforeCreatingDataDirectory(@TempDir Path databaseDir) throws Exception {
        Path root = databaseDir.resolve("PostgreSQL").resolve("fixture");
        Path bin = Files.createDirectories(root.resolve("bin"));
        String executable = "windows".equalsIgnoreCase(
                application.module.database.utils.DatabaseConfigurationUtils.getOsName()) ? "initdb.exe" : "initdb";
        Files.createFile(bin.resolve(executable));
        try (MockedStatic<application.utils.io.PathUtils> paths =
                mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> application.utils.io.PathUtils.resolvePath(
                    application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(databaseDir);
            var profile = new application.module.database.profile.PostgresProfile("fixture");
            profile.getConfiguration().put("shared_buffers", "128MB\nport=1");
            org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                    () -> profile.initializeInstance((message, percent) -> {}));
            assertFalse(Files.exists(root.resolve("data")));
        }
    }

    @Test
    void initializationPassesStagedCredentialsAndPortToInitdb(@TempDir Path databaseDir) throws Exception {
        Path root = databaseDir.resolve("PostgreSQL").resolve("fixture");
        Path bin = Files.createDirectories(root.resolve("bin"));
        String os = application.module.database.utils.DatabaseConfigurationUtils.getOsName();
        Files.createFile(bin.resolve("windows".equalsIgnoreCase(os) ? "initdb.exe" : "initdb"));
        Files.writeString(root.resolve("profile.json"), "{}");
        try (MockedStatic<application.utils.io.PathUtils> paths =
                mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS);
                MockedStatic<application.module.database.utils.DatabaseConfigurationUtils> database =
                        mockStatic(application.module.database.utils.DatabaseConfigurationUtils.class)) {
            paths.when(() -> application.utils.io.PathUtils.resolvePath(
                    application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(databaseDir);
            database.when(application.module.database.utils.DatabaseConfigurationUtils::getOsName).thenReturn(os);
            database.when(() -> application.module.database.utils.DatabaseConfigurationUtils.executeExternalProcess(
                    org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any(java.io.File.class),
                    org.mockito.ArgumentMatchers.eq("Postgres Init"), org.mockito.ArgumentMatchers.any()))
                    .thenAnswer(invocation -> {
                        java.util.List<String> command = invocation.getArgument(0);
                        assertEquals("custom_admin", command.get(command.indexOf("-U") + 1));
                        String passwordArg = command.stream().filter(arg -> arg.startsWith("--pwfile="))
                                .findFirst().orElseThrow();
                        assertEquals("secret", Files.readString(Path.of(passwordArg.substring("--pwfile=".length()))));
                        Files.writeString(root.resolve("data").resolve("postgresql.conf"), "# initdb defaults\n");
                        return null;
                    });
            var profile = new application.module.database.profile.PostgresProfile("fixture");
            profile.configureInitialization("custom_admin", "secret", java.util.Map.of("port", "5544"));
            profile.initializeInstance((message, percent) -> {});
            assertTrue(profile.isStep2Completed());
            assertTrue(Files.readString(root.resolve("data").resolve("postgresql.conf")).contains("port = '5544'"));
            var reloaded = application.module.database.profile.PostgresProfile.loadExisting("fixture");
            assertEquals("custom_admin", reloaded.getAdminUsername());
            assertEquals("secret", reloaded.getAdminPassword());
            assertEquals("5544", reloaded.getPort());
            try (var files = Files.list(root)) {
                assertFalse(files.anyMatch(path -> path.getFileName().toString().startsWith("postgres-init-")));
            }
        }
    }

    @Test
    void profileInitializationUsesVisibleAdminAndPortInputs(@TempDir Path databaseDir) throws Exception {
        Path root = Files.createDirectories(databaseDir.resolve("PostgreSQL").resolve("fixture"));
        Path metadata = root.resolve("profile.json");
        String original = "{\"step1Completed\":true}";
        Files.writeString(metadata, original);
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                    mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS);
                    MockedStatic<application.module.database.utils.DatabaseReleaseConfig> releases =
                            mockStatic(application.module.database.utils.DatabaseReleaseConfig.class)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(
                        application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                releases.when(() -> application.module.database.utils.DatabaseReleaseConfig.load(
                        DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL))
                        .thenReturn(new application.module.database.utils.DatabaseReleaseConfig(
                                "invalid-url", "", null, null, java.util.List.of(), java.util.List.of(),
                                "", "", "", "", ""));
                IconFontSwing.register(FontAwesome.getIconFont());
                PostgreSQLConfigurationPanel panel = PostgreSQLConfigurationPanel.forProfile("fixture");
                var port = (javax.swing.JTextField) panel.getPropertyComponents().get("port");
                var admin = (javax.swing.JTextField) panel.getPropertyComponents().get("adminUsername");
                var password = (javax.swing.JPasswordField) panel.getPropertyComponents().get("adminPassword");
                assertTrue(admin.isEnabled());
                assertTrue(password.isEnabled());
                assertEquals(port.getParent(), admin.getParent());
                assertEquals(port.getParent(), password.getParent());
                javax.swing.JButton reset = findNamedButton(panel, "initialization.resetSaved");
                assertNotNull(reset);
                assertFalse(reset.isEnabled());
                assertEquals(GuiColors.getSaved(), password.getForeground());
                password.setText("pending");
                assertEquals(GuiColors.getUnsaved(), password.getForeground());
                assertTrue(reset.isEnabled());
                reset.doClick();
                assertEquals(GuiColors.getSaved(), password.getForeground());
                assertEquals("", new String(password.getPassword()));
                assertFalse(reset.isEnabled());
                admin.setText("custom_admin");
                password.setText("");
                org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                        panel::stageInitializationInputs);
                password.setText("secret");
                for (String invalidPort : java.util.List.of("0", "65536", "invalid")) {
                    port.setText(invalidPort);
                    org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                            panel::stageInitializationInputs);
                }
                assertEquals("postgres", panel.profile().getAdminUsername());
                assertEquals("5432", panel.profile().getPort());
                port.setText("5544");
                panel.stageInitializationInputs();
                assertEquals("custom_admin", panel.profile().getAdminUsername());
                assertEquals("secret", panel.profile().getAdminPassword());
                assertEquals("5544", panel.profile().getPort());
                assertEquals(original, Files.readString(metadata));
                assertFalse(Files.exists(root.resolve("data")));
            } catch (java.io.IOException ex) {
                throw new AssertionError(ex);
            }
        });
    }

    @Test
    void engineControlsReflectInstallationState(@TempDir Path databaseDir) throws Exception {
        Path root = Files.createDirectories(databaseDir.resolve("PostgreSQL").resolve("fixture"));
        Path metadata = root.resolve("profile.json");
        Files.writeString(metadata, "{\"step1Completed\":true,\"installedVersion\":\"17.6.4\"}");
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                    mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS);
                    MockedStatic<application.module.database.utils.DatabaseReleaseConfig> releases =
                            mockStatic(application.module.database.utils.DatabaseReleaseConfig.class)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(
                        application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                releases.when(() -> application.module.database.utils.DatabaseReleaseConfig.load(
                        DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL))
                        .thenReturn(new application.module.database.utils.DatabaseReleaseConfig(
                                "invalid-url", "", null, null, java.util.List.of(), java.util.List.of(),
                                "", "", "", "", ""));
                IconFontSwing.register(FontAwesome.getIconFont());
                PostgreSQLConfigurationPanel panel = PostgreSQLConfigurationPanel.forProfile("fixture");
                assertTrue(hasVisibleLabel(panel, "Installed PostgreSQL version: 17.6.4"));
                assertFalse(findComponent(panel, javax.swing.JButton.class, "Download & Install").isVisible());
                assertTrue(findComponent(panel, javax.swing.JButton.class, "Remove & Uninstall").isVisible());
                assertFalse(hasVisibleLabel(panel, "Version:"));
                assertTrue(hasVisibleLabel(panel, "Profile Directory: " + root.toAbsolutePath()));
                try {
                    Files.writeString(metadata, "{}");
                } catch (java.io.IOException ex) {
                    throw new AssertionError(ex);
                }
                panel.bindProfile(PostgreSQLConfigurationPanel.readProfile("fixture"));
                assertTrue(findComponent(panel, javax.swing.JButton.class, "Download & Install").isVisible());
                assertFalse(findComponent(panel, javax.swing.JButton.class, "Remove & Uninstall").isVisible());
                assertTrue(hasVisibleLabel(panel, "Version:"));
            }
        });
    }

    @Test
    void provisioningStepsLoadTheSelectedProfilesSavedConfiguration(@TempDir Path databaseDir) throws Exception {
        Path root = databaseDir.resolve("PostgreSQL").resolve("fixture");
        Path config = root.resolve("custom").resolve("data").resolve("postgresql.conf");
        Files.createDirectories(config.getParent());
        Files.writeString(config, "port = 5544\n");
        Files.writeString(root.resolve("profile.json"),
                "{\"binaryFolderName\":\"custom\",\"adminUsername\":\"saved_admin\",\"adminPassword\":\"saved\"}");
        try (MockedStatic<application.utils.io.PathUtils> paths =
                mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> application.utils.io.PathUtils.resolvePath(
                    application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(databaseDir);
            application.module.node.gui.wizard.WizardContext context =
                    new application.module.node.gui.wizard.WizardContext();
            context.setName("fixture");
            var databaseService = application.module.node.gui.wizard.steps.PostgresDatabasesStep.defaultService(context);
            assertEquals("5544", databaseService.getProfile().getPort());
            assertEquals("saved_admin", databaseService.getProfile().getAdminUsername());
            context.setAdminUsername("verified_admin");
            context.setAdminPassword("verified");
            var userService = application.module.node.gui.wizard.steps.PostgresUsersStep.defaultService(context);
            assertEquals("5544", userService.getProfile().getPort());
            assertEquals("verified_admin", userService.getProfile().getAdminUsername());
            assertEquals("verified", userService.getProfile().getAdminPassword());
            context.setName("missing");
            org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                    () -> application.module.node.gui.wizard.steps.PostgresDatabasesStep.defaultService(context));
        }
    }

    @Test
    void configurationSavePreservesOtherLinesAndRejectsExternalChanges(@TempDir Path databaseDir) throws Exception {
            Path root = databaseDir.resolve("PostgreSQL").resolve("fixture");
            Path config = root.resolve("data").resolve("postgresql.conf");
            Files.createDirectories(config.getParent());
            Files.writeString(root.resolve("profile.json"), "{}");
            Files.writeString(config, "# original\nport = 5432 # previous\nshared_buffers = '128MB'\n");
            try (MockedStatic<application.utils.io.PathUtils> paths =
                    mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(
                        application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                var profile = application.module.database.profile.PostgresProfile.loadExisting("fixture");
                profile.saveConfiguration(java.util.Map.of("port", "5544"));
                String saved = Files.readString(config);
                assertTrue(saved.contains("# original\n"));
                assertTrue(saved.contains("port = '5544'"));
                assertTrue(saved.contains("shared_buffers = '128MB'"));
                Files.writeString(config, saved + "# external change\n");
                org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                        () -> profile.saveConfiguration(java.util.Map.of("port", "5555")));
                assertEquals(saved + "# external change\n", Files.readString(config));
                var loaded = application.module.database.profile.PostgresProfile.loadExisting("fixture");
                org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                        () -> loaded.saveConfiguration(java.util.Map.of("port", "5555\nshared_buffers=0")));
                assertEquals(saved + "# external change\n", Files.readString(config));
        }
    }

    @Test
    void metadataUpdatePreservesOtherFieldsAndRejectsCorruptJson(@TempDir Path databaseDir) throws Exception {
            Path root = databaseDir.resolve("PostgreSQL").resolve("fixture");
            Files.createDirectories(root);
            Path metadata = root.resolve("profile.json");
            Files.writeString(metadata, "{\"other\":\"keep\"}");
            try (MockedStatic<application.utils.io.PathUtils> paths =
                    mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(
                        application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                var profile = new application.module.database.profile.PostgresProfile("fixture");
                profile.saveToProfileJson(java.util.Map.of("step2Completed", true));
                var saved = com.google.gson.JsonParser.parseString(Files.readString(metadata)).getAsJsonObject();
                assertEquals("keep", saved.get("other").getAsString());
                assertTrue(saved.get("step2Completed").getAsBoolean());
                Files.writeString(metadata, "{broken");
                org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                        () -> profile.saveToProfileJson(java.util.Map.of("step2Completed", true)));
                assertEquals("{broken", Files.readString(metadata));
        }
    }

    @Test
    void postgresTabStripUsesTheSharedMariaDbNewProfileButton(@TempDir Path databaseDir) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            IconFontSwing.register(FontAwesome.getIconFont());
            PostgresPanel panel = new PostgresPanel(databaseDir);
            try {
                javax.swing.JTabbedPane tabs = (javax.swing.JTabbedPane) panel.getComponent(0);
                JPanel trailing = (JPanel) tabs.getClientProperty("JTabbedPane.trailingComponent");
                assertNotNull(trailing);
                assertTrue(trailing.getComponent(0) instanceof ProfileTabNewButton);
                javax.swing.JButton button = (javax.swing.JButton) trailing.getComponent(0);
                assertNotNull(button.getIcon());
                assertEquals(Boolean.TRUE, tabs.getClientProperty("JTabbedPane.tabClosable"));
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void profileConfigurationUsesSectionsAndTheSelectedProfile(@TempDir Path databaseDir) throws Exception {
        Path first = databaseDir.resolve("PostgreSQL").resolve("first");
        Path second = databaseDir.resolve("PostgreSQL").resolve("second");
        Files.createDirectories(first);
        Files.createDirectories(second);
        Files.writeString(first.resolve("profile.json"), "{\"installedVersion\":\"15.0.0\"}");
        Files.writeString(second.resolve("profile.json"), "{\"installedVersion\":\"17.0.0\"}");
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                    mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(
                        application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                IconFontSwing.register(FontAwesome.getIconFont());
                PostgreSQLConfigurationPanel panel = PostgreSQLConfigurationPanel.forProfile("second");
                assertEquals("second", panel.getLoadedProfileName());
                assertEquals("17.0.0", panel.profile().getInstalledVersion());
                for (String title : java.util.List.of("Engine & Installation", "Instance",
                        "Databases", "Users & Grants")) {
                    assertTrue(hasTitledSection(panel, title), title);
                }
                assertFalse(hasVisibleLabel(panel, "Console Output"));
                assertFalse(hasVisibleLabel(panel, "Profile:"));
            }
        });
    }

    @Test
    void initializedProfileEmbedsTheWizardDatabaseAndUserSteps(@TempDir Path databaseDir) throws Exception {
        Path root = databaseDir.resolve("PostgreSQL").resolve("embedded");
        Files.createDirectories(root);
        Files.writeString(root.resolve("profile.json"),
                "{\"installedVersion\":\"17.0.0\",\"step2Completed\":true}");
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                    mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(
                        application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                IconFontSwing.register(FontAwesome.getIconFont());
                PostgreSQLConfigurationPanel panel = PostgreSQLConfigurationPanel.forProfile("embedded");
                assertNotNull(findNamedButton(panel, "databases.saveAll"));
                assertNotNull(findNamedButton(panel, "users.saveAll"));
                assertNotNull(findNamedButton(panel, "databases.resetSaved"));
                assertNotNull(findNamedButton(panel, "users.resetSaved"));
                assertNotNull(findNamedButton(panel, "users.checkServer"));
                assertNotNull(findNamedButton(panel, "databases.adminToggle"));
                assertFalse(hasVisibleLabel(panel, "Run Setup (Apply SQL)"));
                assertFalse(hasVisibleLabel(panel, "Users and permissions"));
                assertFalse(panel.hasUnsavedChanges());
            }
        });
    }

    @Test
    void profileSearchAndValueFiltersKeepTheOriginalEditor(@TempDir Path databaseDir) throws Exception {
        Path root = databaseDir.resolve("PostgreSQL").resolve("fixture");
        Files.createDirectories(root);
        Files.writeString(root.resolve("profile.json"), "{}");
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                    mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(
                        application.module.database.utils.DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                IconFontSwing.register(FontAwesome.getIconFont());
                PostgreSQLConfigurationPanel panel = PostgreSQLConfigurationPanel.forProfile("fixture");
                javax.swing.JTextField port = (javax.swing.JTextField) panel.getPropertyComponents().get("port");
                Container originalParent = port.getParent();
                application.utils.gui.SearchMatchPanel search =
                        findComponent(panel, application.utils.gui.SearchMatchPanel.class, null);
                search.getSearchField().setText("port");
                assertTrue(search.getMatchIndicatorText().matches("1/\\d+"));
                assertTrue(search.getMatchIndicatorLabel().isVisible());
                search.getSearchField().setText("");
                assertFalse(search.getMatchIndicatorLabel().isVisible());
                assertEquals(originalParent, port.getParent());
                javax.swing.JCheckBox unsaved = findComponent(panel, javax.swing.JCheckBox.class, "Unsaved");
                port.setText("5544");
                unsaved.doClick();
                assertFalse(port.isVisible());
                unsaved.doClick();
                assertTrue(port.isVisible());
            }
        });
    }

    private static <T extends Component> T findComponent(Component component, Class<T> type, String text) {
        if (type.isInstance(component)
                && (text == null || component instanceof javax.swing.AbstractButton button
                        && text.equals(button.getText()))) {
            return type.cast(component);
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                T found = findComponent(child, type, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static javax.swing.JButton findNamedButton(Component component, String name) {
        if (component instanceof javax.swing.JButton button && name.equals(button.getName())) {
            return button;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                javax.swing.JButton button = findNamedButton(child, name);
                if (button != null) {
                    return button;
                }
            }
        }
        return null;
    }

    private static boolean hasTitledSection(Component component, String title) {
        if (component instanceof JPanel panel && panel.getBorder() instanceof TitledBorder border
                && title.equals(border.getTitle())) {
            return true;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (hasTitledSection(child, title)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasVisibleLabel(Component component, String text) {
        if (!component.isVisible()) {
            return false;
        }
        if (component instanceof JLabel label && text.equals(label.getText())) {
            return true;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (hasVisibleLabel(child, text)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void propertiesAndCredentialsKeepTheSharedGapWhenResized() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            IconFontSwing.register(FontAwesome.getIconFont());
            PostgreSQLConfigurationPanel panel = new PostgreSQLConfigurationPanel();
            panel.loadProfile("layout-test-" + System.nanoTime(), new GlobalSettings());
            JComponent input = panel.getPropertyComponents().get("port");
            assertNotNull(input);
            JPanel rows = (JPanel) input.getParent();
            JLabel label = null;
            for (var component : rows.getComponents()) {
                if (component instanceof JLabel candidate && "port".equals(candidate.getText())) {
                    label = candidate;
                    break;
                }
            }
            assertNotNull(label);
            int previousX = -1;
            for (int width : new int[] {700, 500, 700}) {
                rows.setSize(width, rows.getPreferredSize().height);
                rows.doLayout();
                assertEquals(GuiConstants.KEY_VALUE_GAP, input.getX() - label.getX() - label.getWidth());
                if (previousX >= 0) {
                    assertEquals(previousX, input.getX(), "the label column must not resize");
                }
                previousX = input.getX();
            }

            JComponent admin = panel.getPropertyComponents().get("adminUsername");
            assertNotNull(admin);
            JPanel credentials = (JPanel) admin.getParent();
            int adminPreviousX = -1;
            for (int width : new int[] {700, 500, 700}) {
                credentials.setSize(width, credentials.getPreferredSize().height);
                credentials.doLayout();
                int labelRight = java.util.Arrays.stream(credentials.getComponents())
                        .filter(component -> component instanceof JLabel candidate
                                && ("Admin Username".equals(candidate.getText())
                                        || "Admin Password".equals(candidate.getText())))
                        .mapToInt(component -> component.getX() + component.getWidth())
                        .max().orElseThrow();
                assertEquals(GuiConstants.KEY_VALUE_GAP, admin.getX() - labelRight);
                if (adminPreviousX >= 0) {
                    assertEquals(adminPreviousX, admin.getX(), "the credential column must not resize");
                }
                adminPreviousX = admin.getX();
            }
        });
    }

    @Test
    void editedRowLabelSharesTheUnsavedStateColor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            IconFontSwing.register(FontAwesome.getIconFont());
            PostgreSQLConfigurationPanel panel = new PostgreSQLConfigurationPanel();
            panel.loadProfile("label-color-" + System.nanoTime(), new GlobalSettings());
            JComponent input = panel.getPropertyComponents().get("port");
            assertNotNull(input, "the port row input is present");
            JPanel rows = (JPanel) input.getParent();
            JLabel label = null;
            for (var component : rows.getComponents()) {
                if (component instanceof JLabel candidate && "port".equals(candidate.getText())) {
                    label = candidate;
                    break;
                }
            }
            assertNotNull(label, "the port row label is present");
            assertEquals(input.getForeground(), label.getForeground(),
                    "the row label shares the value's initial state color");
            javax.swing.JTextField port = (javax.swing.JTextField) input;
            String original = port.getText();
            port.setText(original.equals("5433") ? "5432" : "5433");
            assertEquals(GuiColors.getUnsaved(), label.getForeground(),
                    "the edited row label shares the unsaved state color");
            assertTrue(label.getText().endsWith(" *"),
                    "the unsaved row label carries the asterisk, was: " + label.getText());
            port.setText(original);
            assertNotEquals(GuiColors.getUnsaved(), label.getForeground(),
                    "restoring the saved value clears the unsaved label color");
            assertFalse(label.getText().endsWith(" *"),
                    "the saved row label carries no asterisk, was: " + label.getText());
        });
    }

    @Test
    void versionListingUrlPrefersTheConfiguredEndpoint() {
        application.module.database.utils.DatabaseReleaseConfig config = new application.module.database.utils.DatabaseReleaseConfig(
                "https://example.com/releases", "", null, null,
                java.util.List.of(), java.util.List.of(), "", "", "", "", "");
        assertEquals("https://example.com/releases",
                PostgreSQLConfigurationPanel.resolveVersionListingUrl(config),
                "a configured versionInfoUrl must be used verbatim");
    }

    @Test
    void versionListingUrlFallsBackToTheVendorWhenBlank() {
        application.module.database.utils.DatabaseReleaseConfig config = new application.module.database.utils.DatabaseReleaseConfig(
                "", "", null, null,
                java.util.List.of(), java.util.List.of(), "", "", "", "", "");
        String endpoint = PostgreSQLConfigurationPanel.resolveVersionListingUrl(config);
        assertNotNull(endpoint, "the endpoint must never be null");
        assertEquals(application.module.database.api.PostgresWindowsReleases.RELEASE_PAGE, endpoint);
    }

    @Test
    void versionListingUrlFallsBackWhenConfigIsNull() {
        assertEquals(
                application.module.database.api.PostgresWindowsReleases.RELEASE_PAGE,
                PostgreSQLConfigurationPanel.resolveVersionListingUrl(null),
                "a null configuration must fall back to the built-in default");
    }

    @Test
    void historicalDefaultEndpointsUseTheVendorWithoutReplacingCustomEndpoints() {
        for (String endpoint : java.util.List.of(
                "https://example.com/api/postgresql/versions.json",
                "https://api.github.com/repos/zonkyio/embedded-postgres-binaries/releases?per_page=100")) {
            var config = new application.module.database.utils.DatabaseReleaseConfig(endpoint, "", null, null,
                    java.util.List.of(), java.util.List.of(), "", "", "", "", "");
            assertEquals(application.module.database.api.PostgresWindowsReleases.RELEASE_PAGE,
                    PostgreSQLConfigurationPanel.resolveVersionListingUrl(config));
        }
    }

    @Test
    void legacySettingsFileSelectsVendorWithoutChangingSettings() throws Exception {
        var settings = com.google.gson.JsonParser.parseString(
                "{\"postgresql\":{\"versionListUrl\":\"https://example.com/api/postgresql/versions.json\"}}")
                .getAsJsonObject();
        var original = settings.deepCopy();
        try (MockedStatic<application.module.database.utils.DatabaseConfigurationUtils> database =
                mockStatic(application.module.database.utils.DatabaseConfigurationUtils.class)) {
            database.when(application.module.database.utils.DatabaseConfigurationUtils::loadGlobalSettings)
                    .thenReturn(settings);
            var config = application.module.database.utils.DatabaseReleaseConfig.load(
                    DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL);
            assertEquals(application.module.database.api.PostgresWindowsReleases.RELEASE_PAGE,
                    PostgreSQLConfigurationPanel.resolveVersionListingUrl(config));
            assertEquals(original, settings);
        }
    }

    @Test
    void grantsForProvisioningMapsGlobalAndUuidTargetsToTheServiceForm() {
        application.module.database.profile.PostgresProfile.DatabaseInfo db =
                new application.module.database.profile.PostgresProfile.DatabaseInfo("abc123", "signum", "", "");
        application.module.database.profile.PostgresProfile.UserGrant global =
                new application.module.database.profile.PostgresProfile.UserGrant("global", "ALL");
        application.module.database.profile.PostgresProfile.UserGrant onDb =
                new application.module.database.profile.PostgresProfile.UserGrant("abc123", "SELECT");

        java.util.Map<String, String> result = PostgreSQLConfigurationPanel.grantsForProvisioning(
                java.util.List.of(db), java.util.List.of(global, onDb));

        assertEquals(2, result.size(), "one entry per grant row");
        assertEquals(application.module.database.profile.PostgresProvisioningService.ALL_PERMISSIONS,
                result.get(application.module.database.profile.PostgresProvisioningService.GLOBAL_GRANT),
                "the 'global' target must map to the service's * token");
        assertEquals(application.module.database.profile.PostgresProvisioningService.ALL_PERMISSIONS,
                result.get("signum"),
                "a UUID target must be resolved to the database name");
    }

    @Test
    void grantsForProvisioningAppliesValidDatabaseLevelTokens() {
        application.module.database.profile.PostgresProfile.DatabaseInfo db =
                new application.module.database.profile.PostgresProfile.DatabaseInfo("abc123", "signum", "", "");
        application.module.database.profile.PostgresProfile.UserGrant connectCreate =
                new application.module.database.profile.PostgresProfile.UserGrant("abc123", "CONNECT, CREATE");

        java.util.Map<String, String> result = PostgreSQLConfigurationPanel.grantsForProvisioning(
                java.util.List.of(db), java.util.List.of(connectCreate));

        assertEquals("CONNECT, CREATE", result.get("signum"),
                "valid database-level tokens are applied, not forced to ALL");
    }

    @Test
    void grantsForProvisioningDegradesLegacyTableLevelTokensToAll() {
        application.module.database.profile.PostgresProfile.UserGrant legacy =
                new application.module.database.profile.PostgresProfile.UserGrant("global", "SELECT, INSERT");

        java.util.Map<String, String> result =
                PostgreSQLConfigurationPanel.grantsForProvisioning(java.util.List.of(), java.util.List.of(legacy));

        assertEquals(application.module.database.profile.PostgresProvisioningService.ALL_PERMISSIONS,
                result.get(application.module.database.profile.PostgresProvisioningService.GLOBAL_GRANT),
                "legacy table-level tokens are not valid database privileges, so they degrade to ALL");
    }
}
