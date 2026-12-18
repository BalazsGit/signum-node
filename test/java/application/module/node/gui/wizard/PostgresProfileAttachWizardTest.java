package application.module.node.gui.wizard;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.configuration.JdbcConfigurationPanel;
import application.module.node.gui.wizard.steps.MariaDBProfileChoiceStep;
import application.module.node.gui.wizard.steps.PostgresDatabasesStep;
import application.module.node.gui.wizard.steps.PostgresUsersStep;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class PostgresProfileAttachWizardTest {
    @BeforeAll
    static void registerIcons() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @Test
    void attachesExactConnectionWithoutModifyingProfile(@TempDir Path root) throws Exception {
        Path directory = root.resolve("PostgreSQL").resolve("existing");
        Files.createDirectories(directory);
        Path metadata = directory.resolve("profile.json");
        String original = """
                {"custom":"keep","databases":[
                  {"name":"first","url":"jdbc:postgresql://remote:5432/first",
                   "users":[{"username":"alice","password":"one"}]},
                  {"name":"second","url":"jdbc:postgresql://remote:5432/second",
                   "users":[{"username":"alice","password":"two"},{"username":"bob","password":"three"}]}]}
                """;
        Files.writeString(metadata, original);
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                PostgresProfileWizardController controller =
                        new PostgresProfileWizardController(PostgresProfileAttachWizard.attachSteps(), Set::of);
                MariaDBProfileChoiceStep choice = (MariaDBProfileChoiceStep) controller.currentStep();
                choice.prefill("existing");
                assertNull(controller.next());
                assertTrue(controller.getContext().isAttachToExistingProfile());
                assertTrue(controller.currentStep() instanceof PostgresDatabasesStep);
                assertFalse(((PostgresDatabasesStep) controller.currentStep()).hasUnsavedChanges());
                assertNull(controller.next());
                assertTrue(controller.currentStep() instanceof PostgresUsersStep);
                assertFalse(((PostgresUsersStep) controller.currentStep()).hasUnsavedChanges());
                assertNull(controller.next());
                JComboBox<?> databases = (JComboBox<?>) named(controller.currentStep().getPanel(), "summary.database");
                JComboBox<?> users = (JComboBox<?>) named(controller.currentStep().getPanel(), "summary.user");
                databases.setSelectedIndex(1);
                users.setSelectedIndex(1);
                assertNull(controller.finish());
                assertEquals("existing", PostgresProfileAttachWizard.finish(controller.getContext()));
                assertEquals("jdbc:postgresql://remote:5432/second", controller.getContext().getDbJdbcUrl());
                assertEquals("bob", controller.getContext().getDbUser());

                ArrayList<JdbcConfigurationPanel.JdbcState> changes = new ArrayList<>();
                JdbcConfigurationPanel jdbc = new JdbcConfigurationPanel("./conf", null, (panel, state) -> changes.add(state));
                jdbc.loadManual("jdbc:postgresql://localhost:5432/old", "old", "old");
                jdbc.linkPostgresSelection("existing", controller.getContext().getDbJdbcUrl(),
                        controller.getContext().getDbUser());
                assertEquals("PostgreSQL:existing", jdbc.getLink());
                assertEquals("jdbc:postgresql://remote:5432/second", jdbc.getJdbcUrl());
                assertEquals("bob", jdbc.getUsername());
                assertEquals("three", jdbc.getPassword());
                assertEquals(jdbc.getState(), changes.get(changes.size() - 1));
            }

        });
        assertEquals(original, Files.readString(metadata));
    }

    @Test
    void finishRejectsAConnectionChangedAfterSelection(@TempDir Path root) throws Exception {
        Path directory = root.resolve("PostgreSQL").resolve("existing");
        Files.createDirectories(directory);
        Path metadata = directory.resolve("profile.json");
        Files.writeString(metadata, """
                {"databases":[{"name":"app","url":"jdbc:postgresql://localhost:5432/app",
                  "users":[{"username":"alice","password":"old"}]}]}
                """);
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            WizardContext context = new WizardContext();
            context.setName("existing");
            context.setAttachToExistingProfile(true);
            context.setDbJdbcUrl("jdbc:postgresql://localhost:5432/app");
            context.setDbUser("alice");
            context.setDbPassword("old");
            Files.writeString(metadata, """
                    {"databases":[{"name":"app","url":"jdbc:postgresql://localhost:5432/app",
                      "users":[{"username":"alice","password":"new"}]}]}
                    """);
            assertThrows(IllegalStateException.class, () -> PostgresProfileAttachWizard.finish(context));
            assertTrue(Files.readString(metadata).contains("\"new\""));
        }
    }

    @Test
    void newProfileChoiceUsesInstallationFlowAndPersistsSelectedConnection(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                PostgresProfileWizardController controller =
                        new PostgresProfileWizardController(PostgresProfileAttachWizard.attachSteps(), Set::of);
                ((MariaDBProfileChoiceStep) controller.currentStep()).prefill("fresh");
                assertNull(controller.next());
                assertFalse(controller.getContext().isAttachToExistingProfile());
                assertEquals(6, controller.getVisibleStepCount());
                assertTrue(controller.currentStep()
                        instanceof application.module.node.gui.wizard.steps.DatabaseInstallationStep);
                Path directory = root.resolve("PostgreSQL").resolve("fresh");
                Files.createDirectories(directory);
                Files.writeString(directory.resolve("profile.json"), "{\"custom\":\"keep\"}");
                WizardContext context = controller.getContext();
                context.setDbJdbcUrl("jdbc:postgresql://localhost:5432/app");
                context.setDbUser("alice");
                context.setDbPassword("secret");
                assertEquals("fresh", PostgresProfileAttachWizard.finish(context));
                var profile = DatabaseConfigurationUtils.loadProfile(null, "PostgreSQL", "fresh");
                assertEquals(context.getDbJdbcUrl(), profile.databases.get(0).url);
                assertEquals("alice", profile.databases.get(0).users.get(0).username);
                assertEquals("secret", profile.databases.get(0).users.get(0).password);
                assertTrue(Files.readString(directory.resolve("profile.json")).contains("\"custom\""));
            } catch (java.io.IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            }
        });
    }

    @Test
    void missingSelectedConnectionDoesNotChangeJdbcState(@TempDir Path root) throws Exception {
        Path directory = root.resolve("PostgreSQL").resolve("existing");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("profile.json"), """
                {"databases":[{"name":"app","url":"jdbc:postgresql://localhost:5432/app",
                  "users":[{"username":"alice","password":"secret"}]}]}
                """);
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
                JdbcConfigurationPanel jdbc = new JdbcConfigurationPanel("./conf", null, (panel, state) -> { });
                jdbc.loadManual("jdbc:postgresql://localhost:5432/old", "old", "old");
                JdbcConfigurationPanel.JdbcState before = jdbc.getState();
                assertThrows(IllegalStateException.class, () -> jdbc.linkPostgresSelection(
                        "existing", "jdbc:postgresql://localhost:5432/app", "missing"));
                assertEquals(before, jdbc.getState());
            }
        });
    }

    private static Component named(Component component, String name) {
        if (name.equals(component.getName())) return component;
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                Component result = named(child, name);
                if (result != null) return result;
            }
        }
        return null;
    }
}
