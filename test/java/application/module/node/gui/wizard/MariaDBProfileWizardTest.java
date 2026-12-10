package application.module.node.gui.wizard;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    private static Path serverProfileDir(String engine, String name) {
        return PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve(engine)
                .resolve(name);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort test cleanup
                }
            });
        }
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
    @DisplayName("createProfile writes a linkable ./database/MariaDB/<name>/profile.json via the SSOT")
    void createProfileCreatesMariaDbProfileJson() throws IOException {
        String name = "wiz_mdb_" + System.nanoTime();
        Path dir = serverProfileDir("MariaDB", name);
        try {
            WizardContext ctx = new WizardContext();
            ctx.setName(name);
            ctx.setDbJdbcUrl(MARIADB_URL);
            ctx.setDbUser("appuser");
            ctx.setDbPassword("apppass");

            assertEquals(name, MariaDBProfileWizard.createProfile(ctx));

            assertTrue(Files.isDirectory(dir), "the profile directory must exist");
            DatabaseConfigurationUtils.DbProfile loaded =
                    DatabaseConfigurationUtils.loadProfile(null, "MariaDB", name);
            assertNotNull(loaded, "loadProfile must resolve the new profile");
            assertEquals(MARIADB_URL, loaded.databases.get(0).url);
            assertEquals("appuser", loaded.databases.get(0).users.get(0).username);
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("createProfile rejects an invalid context and creates nothing")
    void createProfileRejectsInvalidContext() throws IOException {
        String name = "wiz_mdb_invalid_" + System.nanoTime();
        Path dir = serverProfileDir("MariaDB", name);
        try {
            WizardContext bad = new WizardContext();
            bad.setName(name);
            bad.setDbJdbcUrl("not-a-url");
            bad.setDbUser("user");
            assertThrows(IllegalArgumentException.class, () -> MariaDBProfileWizard.createProfile(bad));
            assertFalse(Files.exists(dir), "no profile may be created for invalid input");
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("the dialog constructs with 4 steps and the live suggested name in the title (on the EDT)")
    void dialogConstructsWithDefaults() throws Exception {
        final MariaDBProfileWizard[] holder = new MariaDBProfileWizard[1];
        try {
            SwingUtilities.invokeAndWait(() -> holder[0] = new MariaDBProfileWizard(null, null));
            MariaDBProfileWizard dialog = holder[0];
            assertNotNull(dialog);
            assertEquals(4, dialog.getNavigation().getSteps().size());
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

