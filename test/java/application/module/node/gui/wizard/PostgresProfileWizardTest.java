package application.module.node.gui.wizard;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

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
 * Tests for {@link PostgresProfileWizard} — the headless creation core
 * (validation of the collected context + the single file-write entry point
 * that delegates to the server-database profile SSOT) plus a lightweight
 * GUI-construction check of the dialog's shell defaults.
 */
@DisplayName("PostgresProfileWizard (PostgreSQL profile wizard)")
class PostgresProfileWizardTest {

    private static final String PGSQL_URL = "jdbc:postgresql://db.example:5432/appdb";
    private static final String MARIADB_URL = "jdbc:mariadb://db.example:3306/appdb";

    @BeforeAll
    static void registerIconFont() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    @DisplayName("validateInput rejects a missing name, a missing connection and a blank user")
    void validateInputRejectsIncomplete() {
        WizardContext empty = new WizardContext();
        assertNotNull(PostgresProfileWizard.validateInput(empty), "empty context");

        WizardContext noUrl = new WizardContext();
        noUrl.setName("alpha");
        noUrl.setDbUser("user");
        assertNotNull(PostgresProfileWizard.validateInput(noUrl), "missing url");

        WizardContext noUser = new WizardContext();
        noUser.setName("alpha");
        noUser.setDbJdbcUrl(PGSQL_URL);
        noUser.setDbUser("");
        assertNotNull(PostgresProfileWizard.validateInput(noUser), "blank user");

        assertNotNull(PostgresProfileWizard.validateInput(null), "null context");
    }

    @Test
    @DisplayName("validateInput accepts a complete (name, url, user) PostgreSQL context")
    void validateInputAcceptsComplete() {
        WizardContext ok = new WizardContext();
        ok.setName("alpha");
        ok.setDbJdbcUrl(PGSQL_URL);
        ok.setDbUser("user");
        assertNull(PostgresProfileWizard.validateInput(ok));
    }

    @Test
    @DisplayName("validateInput rejects a MariaDB URL (the connection must be PostgreSQL)")
    void validateInputRejectsWrongEngine() {
        WizardContext ctx = new WizardContext();
        ctx.setName("alpha");
        ctx.setDbJdbcUrl(MARIADB_URL);
        ctx.setDbUser("user");
        assertNotNull(PostgresProfileWizard.validateInput(ctx),
                "a MariaDB URL is not a PostgreSQL connection");
    }

    @Test
    @DisplayName("createProfile requires installation, then writes the SSOT profile.json")
    void createProfileCreatesPostgresProfileJson(@TempDir Path databaseDir) throws IOException {
        String name = "wiz_pg";
        Path dir = databaseDir.resolve("PostgreSQL").resolve(name);
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            WizardContext ctx = new WizardContext();
            ctx.setName(name);
            ctx.setDbJdbcUrl(PGSQL_URL);
            ctx.setDbUser("appuser");
            ctx.setDbPassword("apppass");

            // The install gate: the profile.json must exist before finishing.
            assertThrows(IllegalStateException.class, () -> PostgresProfileWizard.createProfile(ctx));
            assertFalse(Files.exists(dir));
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("profile.json"), "{}");
            assertEquals(name, PostgresProfileWizard.createProfile(ctx));

            // The SSOT profile.json carries the PostgreSQL connection.
            DatabaseConfigurationUtils.DbProfile loaded =
                    DatabaseConfigurationUtils.loadProfile(null, "PostgreSQL", name);
            assertNotNull(loaded, "loadProfile must resolve the new profile");
            assertEquals(PGSQL_URL, loaded.databases.get(0).url);
            assertEquals("appuser", loaded.databases.get(0).users.get(0).username);
        }
    }

    @Test
    @DisplayName("createProfile rejects an invalid context and creates nothing")
    void createProfileRejectsInvalidContext(@TempDir Path databaseDir) {
        String name = "wiz_pg_invalid";
        Path dir = databaseDir.resolve("PostgreSQL").resolve(name);
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            WizardContext bad = new WizardContext();
            bad.setName(name);
            bad.setDbJdbcUrl("not-a-url");
            bad.setDbUser("user");
            assertThrows(IllegalArgumentException.class, () -> PostgresProfileWizard.createProfile(bad));
            assertFalse(Files.exists(dir), "no profile may be created for invalid input");
        }
    }

    @Test
    void finishPreservesOtherConnectionsAndProfileMetadata(@TempDir Path databaseDir) throws IOException {
            Path dir = databaseDir.resolve("PostgreSQL").resolve("fixture");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("profile.json"),
                    "{\"installedVersion\":\"17\",\"databases\":[{\"name\":\"other\","
                    + "\"url\":\"jdbc:postgresql://localhost:5432/other\","
                    + "\"users\":[{\"username\":\"otheruser\",\"password\":\"otherpass\"}]}]}");
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(databaseDir);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                context.setDbJdbcUrl(PGSQL_URL);
                context.setDbUser("appuser");
                context.setDbPassword("apppass");
                PostgresProfileWizard.createProfile(context);
                var profile = DatabaseConfigurationUtils.loadProfile(null, "PostgreSQL", "fixture");
                assertEquals(2, profile.databases.size());
                assertEquals("otherpass", profile.databases.get(0).users.get(0).password);
                assertTrue(Files.readString(dir.resolve("profile.json")).contains("\"installedVersion\": \"17\""));
        }
    }

    @Test
    @DisplayName("the dialog constructs with 6 steps and the live suggested name in the title (on the EDT)")
    void dialogConstructsWithDefaults() throws Exception {
        // Constructing the JDialog requires a display; the headless core is covered
        // by the other tests, so skip gracefully when no desktop is available.
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless(),
                "GUI construction requires a display");
        final PostgresProfileWizard[] holder = new PostgresProfileWizard[1];
        try {
            SwingUtilities.invokeAndWait(() -> holder[0] = new PostgresProfileWizard(null, null));
            PostgresProfileWizard dialog = holder[0];
            assertNotNull(dialog);
            assertEquals(6, dialog.getNavigation().getSteps().size());
            assertTrue(dialog.getTitle().startsWith("Create PostgreSQL Profile"),
                    "the title must carry the wizard base: " + dialog.getTitle());
            assertTrue(dialog.getTitle().contains("postgresql"),
                    "the suggested name must appear live in the title: " + dialog.getTitle());
        } finally {
            if (holder[0] != null) {
                holder[0].dispose();
            }
        }
    }
}