package application.module.node.gui.wizard;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.gui.MariaDBLegacyProfilePanel;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.steps.DatabaseInstallationStep;
import application.module.node.gui.wizard.steps.MariaDBDatabasesStep;
import application.module.node.gui.wizard.steps.MariaDBInitializationStep;
import application.module.node.gui.wizard.steps.MariaDBProfileNameStep;
import application.module.node.gui.wizard.steps.MariaDBSummaryStep;
import application.module.node.gui.wizard.steps.MariaDBUsersStep;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/**
 * Step-level tests for the MariaDB profile wizard's new steps
 * (the {@code DatabaseStepsTest} pattern) + a full real-step controller
 * walk (name → installation → connection → summary → finish).
 */
@DisplayName("MariaDBProfileWizard steps")
class MariaDBProfileWizardStepsTest {

    @BeforeAll
    static void registerIconFont() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    void installationHeadingTracksTheInstalledProfile() throws Exception {
        javax.swing.JEditorPane[] heading = new javax.swing.JEditorPane[1];
        SwingUtilities.invokeAndWait(() -> {
            var profile = application.module.database.profile.MariadbProfile.forInstallation(
                    "heading-test-" + java.util.UUID.randomUUID());
            profile.setInstalledVersion("11.4");
            MariaDBLegacyProfilePanel installer = MariaDBLegacyProfilePanel.downloadContentForProfile(profile);
            DatabaseInstallationStep step = new DatabaseInstallationStep(false, (engine, name) -> installer,
                    engine -> false);
            WizardContext context = new WizardContext();
            context.setName(profile.getProfileName());
            context.setEngine(DatabaseEngine.MARIADB);
            step.onEnter(context);
            heading[0] = (javax.swing.JEditorPane) ((java.awt.BorderLayout) step.getPanel().getLayout())
                    .getLayoutComponent(java.awt.BorderLayout.NORTH);
            assertFalse(heading[0].isVisible());
            profile.setInstalledVersion(null);
            installer.updateUIFromData();
        });
        SwingUtilities.invokeAndWait(() -> assertTrue(heading[0].isVisible()));
    }

    @Test
    @DisplayName("name step: the suggested name is the 'mariadb' base (free) and suffixed when taken")
    void nameStepSuggestion() {
        MariaDBProfileNameStep free = new MariaDBProfileNameStep(() -> Set.of());
        assertEquals("mariadb", free.resolveSuggested(new WizardContext()));

        MariaDBProfileNameStep taken = new MariaDBProfileNameStep(
                () -> new HashSet<>(Set.of("mariadb", "mariadb_01")));
        assertEquals("mariadb_02", taken.resolveSuggested(new WizardContext()));
    }

    @Test
    @DisplayName("name step: the suggested name is pre-filled in the input (read-only) once the context is bound")
    void nameFieldPrefillOnBind() {
        // 'mariadb' and 'mariadb_01' are taken → the suggested name is 'mariadb_02'.
        MariaDBProfileNameStep step = new MariaDBProfileNameStep(
                () -> new HashSet<>(Set.of("mariadb", "mariadb_01")));
        WizardContext ctx = new WizardContext();
        step.bindContext(ctx);
        javax.swing.JTextField field = nameField(step);
        assertEquals("mariadb_02", field.getText(),
                "the suggested name must be visible in the input field after binding");
        assertFalse(field.isEnabled(), "the field is read-only while the suggested option is selected");
    }

    @Test
    @DisplayName("name step: prefillName selects the custom option, sets the text and mirrors it into the context (D1)")
    void nameStepPrefill() {
        MariaDBProfileNameStep step = new MariaDBProfileNameStep(
                () -> new HashSet<>(Set.of("mariadb", "mariadb_01")));
        WizardContext ctx = new WizardContext();
        step.bindContext(ctx);
        step.prefillName("  my-node-db  ");
        assertTrue(step.isCustomName(), "the prefill must switch to the custom option");
        javax.swing.JTextField field = nameField(step);
        assertEquals("my-node-db", field.getText(), "the prefilled text is trimmed");
        assertTrue(field.isEnabled(), "the custom name is editable");
        assertEquals("my-node-db", ctx.getName(), "the choice is mirrored into the shared context");
        assertNull(step.validate(ctx), "a valid prefilled name must pass validation");

        assertThrows(IllegalArgumentException.class, () -> step.prefillName("  "));
    }

    private static javax.swing.JTextField portField(MariaDBLegacyProfilePanel panel) {
        Object component = panel.getPropertyComponents().get("port");
        if (component instanceof JComboBox<?> combo) {
            return (javax.swing.JTextField) combo.getEditor().getEditorComponent();
        }
        return (javax.swing.JTextField) component;
    }

    private static javax.swing.JTextField nameField(MariaDBProfileNameStep step) {
        for (java.awt.Component comp : step.getPanel().getComponents()) {
            if (comp instanceof java.awt.Container container) {
                for (java.awt.Component inner : container.getComponents()) {
                    if (inner instanceof javax.swing.JTextField field) {
                        return field;
                    }
                }
            }
        }
        throw new IllegalStateException("the name input field must exist");
    }

    @Test
    @DisplayName("name step: an invalid custom name is rejected, a valid one passes")
    void nameStepValidation() {
        MariaDBProfileNameStep step = new MariaDBProfileNameStep(() -> Set.of("exists"));
        WizardContext ctx = new WizardContext();
        // suggested mode: the name is 'mariadb' (free) → valid
        assertNull(step.validate(ctx), "the suggested name must be valid");
        // switch to custom mode and type a TAKEN name → rejected
        selectCustom(step);
        setTextField(step, "exists");
        assertNotNull(step.validate(ctx), "a taken name must be rejected");
        // a valid free name passes
        setTextField(step, "my-db");
        assertNull(step.validate(ctx), "a valid free name must pass");
        // an invalid (digit-start) name is rejected by the SSOT format rule
        setTextField(step, "1bad");
        assertNotNull(step.validate(ctx), "an invalid name must be rejected");
    }

    private static void selectCustom(MariaDBProfileNameStep step) {
        for (java.awt.Component comp : step.getPanel().getComponents()) {
            if (comp instanceof java.awt.Container container) {
                for (java.awt.Component inner : container.getComponents()) {
                    if (inner instanceof javax.swing.JRadioButton r && "Custom name".equals(r.getText())) {
                        r.doClick();
                        return;
                    }
                }
            }
        }
        throw new IllegalStateException("the 'Custom name' radio must exist");
    }

    private static void setTextField(MariaDBProfileNameStep step, String text) {
        for (java.awt.Component comp : step.getPanel().getComponents()) {
            if (comp instanceof javax.swing.JTextField field) {
                field.setText(text);
                return;
            }
            if (comp instanceof java.awt.Container container) {
                for (java.awt.Component inner : container.getComponents()) {
                    if (inner instanceof javax.swing.JTextField field) {
                        field.setText(text);
                        return;
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("summary step: onExit composes the node connection (url + user + password) from the drafts")
    void summaryCollectsNodeConnection() {
        MariaDBSummaryStep step = new MariaDBSummaryStep();
        WizardContext ctx = new WizardContext();
        ctx.setName("wiz");
        ctx.setDatabasesDraft(List.of(
                new WizardContext.DatabaseDraft("signum", "Node database"),
                new WizardContext.DatabaseDraft("audit", "Audit logs")));
        ctx.setUsersDraft(List.of(
                new WizardContext.UserDraft("node_signum", "localhost", "secret123",
                        List.of(new WizardContext.GrantDraft("signum", "ALL")))));
        step.onEnter(ctx);
        step.onExit(ctx);
        assertEquals("jdbc:mariadb://localhost:3306/signum", ctx.getDbJdbcUrl());
        assertEquals("node_signum", ctx.getDbUser());
        assertEquals("secret123", ctx.getDbPassword());
    }

    @Test
    void realInstallationKeepsNameAndMetadataThroughFinish(@TempDir Path databaseDir) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("mariadb/bin/test"));
            zip.write(1);
            zip.closeEntry();
        }
        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mariadb.zip", exchange -> {
            byte[] data = bytes.toByteArray();
            exchange.sendResponseHeaders(200, data.length);
            try (java.io.OutputStream body = exchange.getResponseBody()) {
                body.write(data);
            }
        });
        server.start();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<application.utils.io.PathUtils> paths =
                             mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> application.utils.io.PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(databaseDir);
                    MariaDBProfileNameStep name = new MariaDBProfileNameStep(
                            () -> new HashSet<>(DatabaseConfigurationUtils.getProfileNames(null, "MariaDB")));
                    DatabaseInstallationStep download = new DatabaseInstallationStep(false);
                    MariaDBInitializationStep initialize = new MariaDBInitializationStep(
                            download::createInitializationPanel, download::ownsInitializationPanel);
                    MariaDBProfileWizardController controller = new MariaDBProfileWizardController(
                            List.of(name, download, initialize, new MariaDBDatabasesStep(),
                                    new MariaDBUsersStep(), new MariaDBSummaryStep()),
                            () -> new HashSet<>(DatabaseConfigurationUtils.getProfileNames(null, "MariaDB")));
                    // Seed the drafts so the databases/users steps validate and the
                    // summary composes the expected node connection (signum/signum).
                    controller.getContext().setDatabasesDraft(List.of(
                            new WizardContext.DatabaseDraft("signum", "Node database")));
                    controller.getContext().setUsersDraft(List.of(
                            new WizardContext.UserDraft("signum", "localhost", "",
                                    List.of(new WizardContext.GrantDraft("signum", "ALL")))));
                    Path target = databaseDir.resolve("MariaDB").resolve("mariadb");
                    assertNull(controller.next());
                    assertFalse(Files.exists(target));
                    assertNull(controller.back());
                    assertEquals("mariadb", nameField(name).getText());
                    assertNull(controller.next());
                    MariaDBLegacyProfilePanel installer = find(download.getPanel(), MariaDBLegacyProfilePanel.class);
                    try {
                        installer.getProfile().install("http://127.0.0.1:" + server.getAddress().getPort()
                                + "/mariadb.zip", "11.4", "x64", new DatabaseConfigurationUtils.ProgressListener() {
                                    @Override public void onProgress(String message, int progress) { }
                                    @Override public void onLog(String line) { }
                                });
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                    installer.updateUIFromData();
                    assertNull(controller.next());
                    assertTrue(controller.getContext().getSessionDbProfilesCreated().contains("mariadb"));
                    assertNull(controller.back());
                    assertNull(controller.back());
                    assertEquals("mariadb", nameField(name).getText());
                    assertNull(controller.next());
                    assertEquals(target, installer.getProfile().getProfileRootPath());
                    assertNull(controller.next());
                    assertNotNull(controller.next(), "initialization is required before proceeding");
                    installer.getProfile().setInstanceInitialized(true);
                    assertNull(controller.next());
                    assertNull(controller.next());
                    assertNull(controller.next());
                    assertNull(controller.finish());
                    assertEquals("mariadb", MariaDBProfileWizard.createProfile(controller.getContext()));
                    assertTrue(new application.module.database.profile.MariadbProfile("mariadb").isInstalled());
                    assertEquals("jdbc:mariadb://localhost:3306/signum",
                            DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "mariadb").databases.get(0).url);
                }
            });
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("summary step: renders the final context; validate catches a missing node account")
    void summaryStepRenders() {
        MariaDBSummaryStep step = new MariaDBSummaryStep();
        WizardContext incomplete = new WizardContext();
        incomplete.setName("alpha");
        incomplete.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft("signum", "Node")));
        assertNotNull(step.validate(incomplete), "a missing node account must be caught");

        WizardContext complete = new WizardContext();
        complete.setName("alpha");
        complete.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft("signum", "Node database")));
        complete.setUsersDraft(List.of(new WizardContext.UserDraft("signum", "localhost", "pw",
                List.of(new WizardContext.GrantDraft("signum", "ALL")))));
        step.onEnter(complete);
        String rendered = MariaDBSummaryStep.render(complete);
        assertTrue(rendered.contains("signum"), "the node database must be listed");
        assertTrue(rendered.contains("signum@localhost"), "the node account must be listed");
        assertTrue(!rendered.contains("pw"), "the password must be masked, never rendered");
        assertTrue(rendered.contains("Node connection: jdbc:mariadb://localhost:3306/signum"), rendered);
        assertNull(step.validate(complete), "a complete context must pass");
    }

    @Test
    @DisplayName("full real-step walk: name → download → initialize → databases → users → summary → finish")
    void fullWalkWithRealSteps() {
        // This walk isolates navigation; initialization validation is tested separately.
        DatabaseInstallationStep download =
                new DatabaseInstallationStep(false, (engine, name) -> new javax.swing.JPanel(), engine -> true);
        MariaDBInitializationStep init =
                new MariaDBInitializationStep(name -> new javax.swing.JPanel()) {
                    @Override
                    public String validate(WizardContext context) {
                        return null;
                    }
                };
        MariaDBProfileWizardController c = new MariaDBProfileWizardController(
                java.util.Arrays.asList(
                        new MariaDBProfileNameStep(() -> Set.of()),
                        download,
                        init,
                        new MariaDBDatabasesStep(),
                        new MariaDBUsersStep(),
                        new MariaDBSummaryStep()),
                () -> Set.of());
        WizardContext ctx = c.getContext();
        // Seed the drafts so the databases/users steps validate and the summary
        // composes the expected node connection (mariadb/signum).
        ctx.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft("mariadb", "Node database")));
        ctx.setUsersDraft(List.of(new WizardContext.UserDraft("signum", "localhost", "",
                List.of(new WizardContext.GrantDraft("mariadb", "ALL")))));

        assertEquals("mariadb", ctx.getName(), "the suggested name must be live from the start");
        assertEquals("mariadb-profile-name", c.currentStep().getId());

        assertNull(c.next(), "name step → download");
        assertEquals("database-installation", c.currentStep().getId());

        assertNull(c.next(), "download → initialize");
        assertEquals("mariadb-initialization", c.currentStep().getId());

        assertNull(c.next(), "initialize → databases");
        assertEquals("mariadb-databases", c.currentStep().getId());

        assertNull(c.next(), "databases → users");
        assertEquals("mariadb-users", c.currentStep().getId());

        assertNull(c.next(), "users → summary");
        assertEquals("mariadb-summary", c.currentStep().getId());
        assertTrue(c.isLastStep());

        assertNull(c.finish(), "finish must complete the wizard");
        assertEquals("mariadb", ctx.getName());
        assertNotNull(ctx.getDbJdbcUrl(), "the connection must be composed at finish");
        assertEquals("jdbc:mariadb://localhost:3306/mariadb", ctx.getDbJdbcUrl());
        assertEquals("signum", ctx.getDbUser());
        assertFalse(ctx.isDbInstallSkipped(), "the MariaDB download step is not skipped in this wizard");
        assertEquals(DatabaseEngine.MARIADB, ctx.getEngine());
    }

    @Test
    void installationStateAndProfileStayConsistentAcrossBackNavigation(@TempDir Path databaseDir) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                         mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                Set<String> taken = new HashSet<>(Set.of("mariadb"));
                MariaDBProfileNameStep name = new MariaDBProfileNameStep(() -> taken);
                DatabaseInstallationStep download = new DatabaseInstallationStep(false, (engine, profileName) -> {
                    return MariaDBLegacyProfilePanel.downloadContent(profileName);
                }, engine -> true);
                MariaDBInitializationStep initialize = new MariaDBInitializationStep(
                        download::createInitializationPanel, download::ownsInitializationPanel);
                MariaDBProfileWizardController controller = new MariaDBProfileWizardController(
                        List.of(name, download, initialize), () -> taken);

                assertNull(controller.next());
                assertEquals("mariadb_01", controller.getContext().getName());
                assertFalse(controller.getContext().getSessionDbProfilesCreated().contains("mariadb_01"));
                assertFalse(java.nio.file.Files.exists(databaseDir.resolve("MariaDB").resolve("mariadb_01")));
                assertNull(controller.back());
                taken.add("mariadb_02");
                assertEquals("mariadb_01", nameField(name).getText());
                assertNull(controller.next());
                MariaDBLegacyProfilePanel installer = find(download.getPanel(), MariaDBLegacyProfilePanel.class);
                assertNotNull(installer);
                assertNotNull(findLabel(installer, "Profile Directory: "
                        + databaseDir.resolve("MariaDB").resolve("mariadb_01").toAbsolutePath()));
                assertEquals("Download & Install", download.getPrimaryButtonLabel(controller.getContext()));
                assertNotNull(download.validate(controller.getContext()),
                        "another installed profile must not satisfy this profile's prerequisite");

                installer.getProfile().setInstalledVersion("11.4");
                installer.getProfile().setInstanceInitialized(true);
                controller.getContext().markDbProfileCreated("mariadb_01");
                taken.add("mariadb_01");
                installer.updateUIFromData();
                assertNull(download.getPrimaryButtonLabel(controller.getContext()));
                assertNull(controller.next());
                MariaDBLegacyProfilePanel initialization = find(initialize.getPanel(), MariaDBLegacyProfilePanel.class);
                assertNotNull(initialization);
                assertSame(installer.getProfile(), initialization.getProfile());
                assertNotNull(findLabel(initialization, "MariaDB instance initialized."));
                portField(initialization).setText("3311");

                assertNull(controller.back());
                assertNull(controller.back());
                assertEquals("mariadb_01", nameField(name).getText(),
                        "returning to the name step must retain the session's profile");
                assertNull(controller.next());
                assertSame(installer, find(download.getPanel(), MariaDBLegacyProfilePanel.class));
                assertEquals("mariadb_01", controller.getContext().getName());
                assertNull(controller.next());
                assertSame(initialization, find(initialize.getPanel(), MariaDBLegacyProfilePanel.class));
                assertEquals("3311", portField(initialization).getText());

                assertNull(controller.back());
                // "not installed" must also clear the initialized fact (mirrors the old
                // setStep1Completed(false) cascade so the state is installed=false, initialized=false)
                installer.getProfile().setInstalledVersion(null);
                installer.getProfile().setInstanceInitialized(false);
                installer.updateUIFromData();
                assertEquals("Download & Install", download.getPrimaryButtonLabel(controller.getContext()));
                assertNotNull(download.validate(controller.getContext()));
                assertNotNull(findLabel(installer, "No MariaDB version installed for this profile."));
                // installed but not initialized
                installer.getProfile().setInstalledVersion("11.4");
                installer.updateUIFromData();
                assertNull(controller.next());
                assertNotNull(findLabel(initialization, "MariaDB instance not initialized."));
                assertEquals("3311", portField(initialization).getText(),
                        "refreshing installation state must preserve unsaved input");

                assertNull(controller.back());
                assertNull(controller.back());
                selectCustom(name);
                setTextField(name, "other_profile");
                assertNull(controller.next());
                MariaDBLegacyProfilePanel otherInstaller = find(download.getPanel(), MariaDBLegacyProfilePanel.class);
                assertNotSame(installer, otherInstaller);
                assertEquals("other_profile", otherInstaller.getMariaDBProfileName());
                assertNotNull(findLabel(otherInstaller, "Profile Directory: "
                        + databaseDir.resolve("MariaDB").resolve("other_profile").toAbsolutePath()));
                assertEquals("Download & Install", download.getPrimaryButtonLabel(controller.getContext()));
                assertNotNull(download.validate(controller.getContext()));
                otherInstaller.getProfile().setInstalledVersion("11.4");
                otherInstaller.updateUIFromData();
                assertNull(controller.back());
                setTextField(name, "mariadb_01");
                assertNull(controller.next());
                MariaDBLegacyProfilePanel reloadedInstaller = find(download.getPanel(), MariaDBLegacyProfilePanel.class);
                assertNotSame(installer, reloadedInstaller);
                reloadedInstaller.getProfile().setInstalledVersion("11.4");
                reloadedInstaller.updateUIFromData();
                assertNull(controller.next());
                MariaDBLegacyProfilePanel reloadedInitialization = find(initialize.getPanel(), MariaDBLegacyProfilePanel.class);
                assertNotSame(initialization, reloadedInitialization);
                assertSame(reloadedInstaller.getProfile(), reloadedInitialization.getProfile(),
                        "returning to a previous name must not reuse a stale profile instance");

                assertNull(controller.back());
                assertNull(controller.back());
                setTextField(name, "other_profile");
                assertNull(controller.next());
                otherInstaller = find(download.getPanel(), MariaDBLegacyProfilePanel.class);
                otherInstaller.getProfile().setInstalledVersion("11.4");
                otherInstaller.updateUIFromData();
                assertNull(controller.next());
                MariaDBLegacyProfilePanel otherInitialization = find(initialize.getPanel(), MariaDBLegacyProfilePanel.class);
                assertNotSame(reloadedInitialization, otherInitialization);
                assertSame(otherInstaller.getProfile(), otherInitialization.getProfile());
            }
        });
    }

    private static <T extends JComponent> T find(Container root, Class<T> type) {
        for (Component component : root.getComponents()) {
            if (type.isInstance(component)) {
                return type.cast(component);
            }
            if (component instanceof Container child) {
                T found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JLabel findLabel(Container root, String text) {
        for (Component component : root.getComponents()) {
            if (component instanceof JLabel label && text.equals(label.getText())) {
                return label;
            }
            if (component instanceof Container child) {
                JLabel found = findLabel(child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("initialize step: requires a named and initialized profile")
    void initializationStepValidation() {
        MariaDBInitializationStep step = new MariaDBInitializationStep(name -> new javax.swing.JPanel());
        WizardContext missingName = new WizardContext();
        assertNotNull(step.validate(missingName), "a missing profile name must be rejected");

        WizardContext named = new WizardContext();
        named.setName("alpha");
        step.onEnter(named);
        assertNotNull(step.validate(named), "a name alone must not bypass initialization");
        assertEquals("mariadb-initialization", step.getId());
        assertEquals("Initialize the database", step.getTitle());
    }

    @Test
    void initializationRequiresCompletionAndSavesChangesBeforeAdvancing(@TempDir Path databaseDir)
            throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<application.utils.io.PathUtils> paths =
                         mockStatic(application.utils.io.PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> application.utils.io.PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                var profile = spy(application.module.database.profile.MariadbProfile.forInstallation("alpha"));
                profile.setInstalledVersion("11.4");
                MariaDBInitializationStep step = new MariaDBInitializationStep(
                        name -> MariaDBLegacyProfilePanel.initializeContentForProfile(profile));
                WizardContext context = new WizardContext();
                context.setName("alpha");
                step.onEnter(context);
                assertEquals("Save & Initialize Database", step.getPrimaryButtonLabel(context));
                assertNotNull(step.validate(context));

                profile.setInstanceInitialized(true);
                try {
                    profile.writeConfigFile();
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
                step.onEnter(context);
                assertNull(step.validate(context));
                assertNull(step.getPrimaryButtonLabel(context));

                MariaDBLegacyProfilePanel embedded = find(step.getPanel(), MariaDBLegacyProfilePanel.class);
                portField(embedded).setText("4406");
                assertEquals("Save & Next", step.getPrimaryButtonLabel(context));
                portField(embedded).setText(profile.getPort());
                assertNull(step.getPrimaryButtonLabel(context), "reverting the edit restores Next");
                clearInvocations(profile);
                assertFalse(step.performPrimaryAction(null, context));
                try {
                    verify(profile, never()).writeConfigFile();
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
                portField(embedded).setText("4406");
                assertFalse(step.performPrimaryAction(null, context));
                assertNull(step.getPrimaryButtonLabel(context));
                try {
                    assertTrue(Files.readString(profile.getConfigPath()).contains("port=4406"));
                    Files.delete(profile.getConfigPath());
                    Files.createDirectory(profile.getConfigPath());
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
                portField(embedded).setText("5506");
                javax.swing.Timer closeError = new javax.swing.Timer(50, event -> {
                    for (java.awt.Window window : java.awt.Window.getWindows()) {
                        if (window instanceof javax.swing.JDialog dialog
                                && dialog.isShowing() && "Error".equals(dialog.getTitle())) {
                            dialog.dispose();
                        }
                    }
                });
                closeError.setRepeats(false);
                closeError.start();
                assertTrue(step.performPrimaryAction(null, context), "failed saves must not advance");
                closeError.stop();
                assertEquals("4406", profile.getPort(), "a failed write must not become the saved baseline");
                assertEquals("Save & Next", step.getPrimaryButtonLabel(context));
            }
        });
    }

    @Test
    @DisplayName("installation step: the MariaDB embedded panel is the installer (version + download), not the 'Create Profile' CTA")
    void installationStepEmbedsMariaDbInstallerContent() throws Exception {
        java.util.concurrent.atomic.AtomicReference<JComponent> panelRef = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> error = new java.util.concurrent.atomic.AtomicReference<>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            try {
                panelRef.set(DatabaseInstallationStep.defaultEmbeddedPanel(DatabaseEngine.MARIADB, "install-test"));
            } catch (Throwable t) {
                error.set(t);
            }
        });
        if (error.get() != null) {
            throw new IllegalStateException("failed to build the MariaDB installer content", error.get());
        }
        JComponent panel = panelRef.get();
        assertNotNull(panel, "the MariaDB installation step must embed an installer panel");
        assertTrue(panel instanceof application.module.database.gui.MariaDBLegacyProfilePanel,
                "the MariaDB installation step must embed the version-selection + download installer content");
        assertFalse(panel instanceof application.module.database.gui.MariaDBPanel,
                "the installation step must NOT show the 'Create MariaDB Profile' container/CTA");
    }
}

