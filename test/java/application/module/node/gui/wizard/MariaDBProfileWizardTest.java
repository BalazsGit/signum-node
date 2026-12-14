package application.module.node.gui.wizard;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.logging.LoggingAssignmentStore;
import application.utils.config.ModuleIds;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * Tests for {@link MariaDBProfileWizard} — the headless creation core
 * (validation of the collected context + the single file-write entry point
 * that delegates to the server-database profile SSOT) plus a lightweight
 * GUI-construction check of the dialog's shell defaults.
 */
@DisplayName("MariaDBProfileWizard (MariaDB profile wizard)")
class MariaDBProfileWizardTest {

    private static final String MARIADB_URL = "jdbc:mariadb://db.example:3306/appdb";

    @BeforeAll
    static void registerIconFont() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    @DisplayName("validateInput rejects a missing name, a missing connection and a blank user")
    void validateInputRejectsIncomplete() {
        WizardContext empty = new WizardContext();
        assertNotNull(MariaDBProfileWizard.validateInput(empty), "empty context");

        WizardContext noUrl = new WizardContext();
        noUrl.setName("alpha");
        noUrl.setDbUser("user");
        assertNotNull(MariaDBProfileWizard.validateInput(noUrl), "missing url");

        WizardContext noUser = new WizardContext();
        noUser.setName("alpha");
        noUser.setDbJdbcUrl(MARIADB_URL);
        noUser.setDbUser("");
        assertNotNull(MariaDBProfileWizard.validateInput(noUser), "blank user");

        assertNotNull(MariaDBProfileWizard.validateInput(null), "null context");
    }

    @Test
    @DisplayName("validateInput accepts a complete (name, url, user) context")
    void validateInputAcceptsComplete() {
        WizardContext ok = new WizardContext();
        ok.setName("alpha");
        ok.setDbJdbcUrl(MARIADB_URL);
        ok.setDbUser("user");
        assertNull(MariaDBProfileWizard.validateInput(ok));
    }

    @Test
    @DisplayName("finish requires installation and preserves its metadata when adding the connection")
    void createProfileCreatesMariaDbProfileJson(@TempDir Path databaseDir) throws IOException {
        String name = "wiz_mdb";
        Path dir = databaseDir.resolve("MariaDB").resolve(name);
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            WizardContext ctx = new WizardContext();
            ctx.setName(name);
            ctx.setDbJdbcUrl(MARIADB_URL);
            ctx.setDbUser("appuser");
            ctx.setDbPassword("apppass");

            assertThrows(IllegalStateException.class, () -> MariaDBProfileWizard.createProfile(ctx));
            assertFalse(Files.exists(dir));
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("profile.json"),
                    "{\"profileName\":\"wiz_mdb\",\"step1Completed\":true,\"installedVersion\":\"11.4\"}");
            assertEquals(name, MariaDBProfileWizard.createProfile(ctx));

            assertTrue(Files.isDirectory(dir), "the profile directory must exist");
            JsonObject metadata = JsonParser.parseString(Files.readString(dir.resolve("profile.json"))).getAsJsonObject();
            assertTrue(metadata.get("step1Completed").getAsBoolean());
            assertEquals("11.4", metadata.get("installedVersion").getAsString());
            DatabaseConfigurationUtils.DbProfile loaded =
                    DatabaseConfigurationUtils.loadProfile(null, "MariaDB", name);
            assertNotNull(loaded, "loadProfile must resolve the new profile");
            assertEquals(MARIADB_URL, loaded.databases.get(0).url);
            assertEquals("appuser", loaded.databases.get(0).users.get(0).username);
        }
    }

    @Test
    @DisplayName("createProfile rejects an invalid context and creates nothing")
    void createProfileRejectsInvalidContext(@TempDir Path databaseDir) {
        String name = "wiz_mdb_invalid";
        Path dir = databaseDir.resolve("MariaDB").resolve(name);
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            WizardContext bad = new WizardContext();
            bad.setName(name);
            bad.setDbJdbcUrl("not-a-url");
            bad.setDbUser("user");
            assertThrows(IllegalArgumentException.class, () -> MariaDBProfileWizard.createProfile(bad));
            assertFalse(Files.exists(dir), "no profile may be created for invalid input");
        }
    }

    @Test
    void connectionUpdateDoesNotReplaceInvalidMetadata(@TempDir Path databaseDir) throws IOException {
        Path metadata = databaseDir.resolve("MariaDB").resolve("broken").resolve("profile.json");
        Files.createDirectories(metadata.getParent());
        Files.writeString(metadata, "{broken");
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            assertThrows(IllegalStateException.class,
                    () -> ServerDatabaseProfileWizard.createProfile("broken", MARIADB_URL, "user", ""));
            assertEquals("{broken", Files.readString(metadata));
        }
    }

    @Test
    void finishPreservesLegacyLoggingMetadataAndPassword(@TempDir Path root) throws Exception {
        Path databaseDir = root.resolve("database");
        Path conf = root.resolve("conf");
        String name = "logging-isolation-test";
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            paths.when(() -> PathUtils.resolvePath("./conf")).thenReturn(conf);
            LoggingAssignmentStore nodeAssignments = new LoggingAssignmentStore();
            nodeAssignments.setAssignmentForModule(name, ModuleIds.NODE, "node-settings");
            Path nodeMetadata = conf.resolve("node").resolve("profiles.json");
            String nodeBefore = Files.readString(nodeMetadata);
            Path metadata = databaseDir.resolve("MariaDB").resolve(name).resolve("profile.json");
            Files.createDirectories(metadata.getParent());
            Files.writeString(metadata, "{\"step1Completed\":true,\"installedVersion\":\"11.4\","
                    + "\"loggingProfile\":\"legacy-missing\"}");
            WizardContext ctx = new WizardContext();
            ctx.setName(name);
            ctx.setDbJdbcUrl(MARIADB_URL);
            ctx.setDbUser("appuser");
            ctx.setDbPassword(" secret ");
            assertEquals(name, MariaDBProfileWizard.createProfile(ctx));
            assertEquals("legacy-missing", JsonParser.parseString(Files.readString(metadata))
                    .getAsJsonObject().get("loggingProfile").getAsString());
            assertEquals(nodeBefore, Files.readString(nodeMetadata));
            assertEquals(" secret ", DatabaseConfigurationUtils.loadProfile(null, "MariaDB", name)
                    .databases.get(0).users.get(0).password);
        }
    }

    @Test
    @DisplayName("the dialog constructs with 6 steps and the live suggested name in the title (on the EDT)")
    void dialogConstructsWithDefaults() throws Exception {
        final MariaDBProfileWizard[] holder = new MariaDBProfileWizard[1];
        try {
            SwingUtilities.invokeAndWait(() -> holder[0] = new MariaDBProfileWizard(null, null));
            MariaDBProfileWizard dialog = holder[0];
            assertNotNull(dialog);
            assertEquals(6, dialog.getNavigation().getSteps().size());
            assertTrue(dialog.getTitle().startsWith("Create MariaDB Profile"),
                    "the title must carry the wizard base: " + dialog.getTitle());
            assertTrue(dialog.getTitle().contains("mariadb"),
                    "the suggested name must appear live in the title: " + dialog.getTitle());
        } finally {
            if (holder[0] != null) {
                holder[0].dispose();
            }
        }
    }
}

