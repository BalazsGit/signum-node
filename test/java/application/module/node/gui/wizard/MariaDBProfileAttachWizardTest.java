package application.module.node.gui.wizard;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.steps.MariaDBProfileChoiceStep;
import application.utils.io.PathUtils;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link MariaDBProfileAttachWizard} (follow-up plan §2): the
 * attach chain composition, the finish branching (attach → selective merge,
 * new → the original creation flow) and the merge's record preservation.
 */
@DisplayName("MariaDBProfileAttachWizard (attach variant of the profile wizard)")
class MariaDBProfileAttachWizardTest {

    private static final String URL = "jdbc:mariadb://db.example:3307/nodedb";

    @Test
    @DisplayName("the attach chain replaces only the first step; the rest of the chain is identical")
    void attachChainReplacesOnlyTheFirstStep() {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless(),
                "requires a display (the chain steps build Swing UI)");
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
        List<WizardStep> attach = MariaDBProfileAttachWizard.attachSteps();
        assertEquals(6, attach.size());
        assertTrue(attach.get(0) instanceof MariaDBProfileChoiceStep, "step 1 is the choice step");
        List<WizardStep> original = MariaDBProfileWizardController.defaultSteps();
        for (int i = 1; i < attach.size(); i++) {
            assertEquals(original.get(i).getClass(), attach.get(i).getClass(),
                    "step " + (i + 1) + " must keep the original class");
            assertFalse(attach.get(i) == original.get(i),
                    "step " + (i + 1) + " must be a fresh instance (no shared state)");
        }
    }

    @Test
    @DisplayName("the context's attach flag defaults to the original creation flow")
    void attachFlagDefaultsToFalse() {
        assertFalse(new WizardContext().isAttachToExistingProfile());
    }

    @Test
    @DisplayName("finish on an attach session merges selectively: other records are preserved")
    void finishAttachMergesSelectively() throws IOException {
        String name = "attach_merge_" + System.nanoTime();
        Path dir = serverProfileDir(name);
        try {
            // The profile already carries two databases + a second user + an
            // unknown metadata field — none of these may be lost.
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("profile.json"),
                    "{\"custom\":\"keep-me\","
                            + "\"databases\":["
                            + "{\"name\":\"nodedb\",\"url\":\"jdbc:mariadb://old:3306/nodedb\","
                            + "\"users\":[{\"username\":\"siguser\",\"password\":\"oldpass\"},"
                            + "{\"username\":\"otheruser\",\"password\":\"otherpass\"}]},"
                            + "{\"name\":\"extra_db\",\"url\":\"jdbc:mariadb://old:3306/extra_db\","
                            + "\"users\":[{\"username\":\"otheruser\",\"password\":\"otherpass\"}]}"
                            + "]}");

            WizardContext context = new WizardContext();
            context.setName(name);
            context.setAttachToExistingProfile(true);
            context.setDbJdbcUrl(URL);
            context.setPrimaryDatabase("nodedb");
            context.setPrimaryUser("siguser");
            context.setDbPassword("newpass");

            assertEquals(name, MariaDBProfileAttachWizard.finish(context));

            JsonObject json = JsonParser.parseString(Files.readString(dir.resolve("profile.json")))
                    .getAsJsonObject();
            assertEquals("keep-me", json.get("custom").getAsString(), "unknown fields survive");
            JsonArray databases = json.getAsJsonArray("databases");
            assertEquals(2, databases.size(), "the second database survives");

            JsonObject nodeDb = databases.get(0).getAsJsonObject();
            assertEquals(URL, nodeDb.get("url").getAsString(), "the chosen connection is updated");
            JsonArray users = nodeDb.getAsJsonArray("users");
            assertEquals(2, users.size(), "the second user survives");
            assertEquals("newpass", users.get(0).getAsJsonObject().get("password").getAsString());
            assertEquals("otherpass", users.get(1).getAsJsonObject().get("password").getAsString());

            JsonObject extra = databases.get(1).getAsJsonObject();
            assertEquals("jdbc:mariadb://old:3306/extra_db", extra.get("url").getAsString());
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("finish on an attach session appends a new database entry when it is not present")
    void finishAttachAppendsNewDatabase() throws IOException {
        String name = "attach_append_" + System.nanoTime();
        Path dir = serverProfileDir(name);
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("profile.json"),
                    "{\"databases\":[{\"name\":\"nodedb\",\"url\":\"jdbc:mariadb://old:3306/nodedb\","
                            + "\"users\":[{\"username\":\"siguser\",\"password\":\"oldpass\"}]}]}");

            WizardContext context = new WizardContext();
            context.setName(name);
            context.setAttachToExistingProfile(true);
            context.setDbJdbcUrl("jdbc:mariadb://db.example:3307/analytics");
            context.setPrimaryDatabase("analytics");
            context.setPrimaryUser("anadmin");
            context.setDbPassword("");

            MariaDBProfileAttachWizard.finish(context);

            JsonObject json = JsonParser.parseString(Files.readString(dir.resolve("profile.json")))
                    .getAsJsonObject();
            JsonArray databases = json.getAsJsonArray("databases");
            assertEquals(2, databases.size(), "the new database is appended, the old kept");
            assertEquals("nodedb", databases.get(0).getAsJsonObject().get("name").getAsString());
            assertEquals("analytics", databases.get(1).getAsJsonObject().get("name").getAsString());
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("finish on a new-profile session delegates to the original creation flow (install gate)")
    void finishNewProfileDelegatesToCreationFlow() {
        WizardContext context = new WizardContext();
        context.setName("attach_new_" + System.nanoTime());
        context.setDbJdbcUrl(URL);
        context.setDbUser("siguser");
        // No installation exists for this fresh name → the original flow's
        // gate must fire (proof that the creation path, not the merge, ran).
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> MariaDBProfileAttachWizard.finish(context));
        assertTrue(ex.getMessage().contains("installed"));
    }

    @Test
    @DisplayName("the attach finish rejects a missing connection or user")
    void attachFinishRejectsIncompleteInput() {
        WizardContext noUrl = new WizardContext();
        noUrl.setName("x");
        noUrl.setAttachToExistingProfile(true);
        assertThrows(IllegalArgumentException.class,
                () -> MariaDBProfileAttachWizard.finish(noUrl));

        WizardContext noUser = new WizardContext();
        noUser.setName("x");
        noUser.setAttachToExistingProfile(true);
        noUser.setDbJdbcUrl(URL);
        // The context defaults (dbUser/dbName "signum") must not fill the gap —
        // an attach without a selected user is rejected before any write.
        noUser.setDbUser("");
        noUser.setDbName("");
        assertThrows(IllegalArgumentException.class,
                () -> MariaDBProfileAttachWizard.finish(noUser));

        assertFalse(Files.exists(serverProfileDir("x")),
                "no profile may be created for an incomplete attach finish");
    }

    @Test
    @DisplayName("the suggested name prefills the first step's choice (on the EDT)")
    void prefillSetsTheFirstStepChoice() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless(),
                "requires a display (the wizard builds Swing UI)");
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
        final String[] choice = new String[1];
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            MariaDBProfileAttachWizard wizard = new MariaDBProfileAttachWizard(null, null);
            try {
                MariaDBProfileAttachWizard.prefillChoice(wizard, "  suggested-name  ");
                MariaDBProfileChoiceStep first =
                        (MariaDBProfileChoiceStep) wizard.getController().getSteps().get(0);
                choice[0] = first.resolveChoice();
            } finally {
                wizard.dispose();
            }
        });
        assertEquals("suggested-name", choice[0]);
    }

    private static Path serverProfileDir(String name) {
        return PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve("MariaDB")
                .resolve(name);
    }

    private static void deleteRecursively(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException ignored) {
                    // best-effort cleanup: the unique name keeps the tree clean
                }
            });
        } catch (IOException ignored) {
            // best-effort cleanup
        }
    }
}