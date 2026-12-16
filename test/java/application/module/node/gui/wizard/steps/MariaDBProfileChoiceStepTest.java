package application.module.node.gui.wizard.steps;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.WizardContext;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link MariaDBProfileChoiceStep} (follow-up plan §2): the
 * session-identity rules (attach vs new name, loadable-existing, case
 * collision, new-name validation) and the stale-connection guard on switch.
 */
@DisplayName("MariaDBProfileChoiceStep (attach wizard first step)")
class MariaDBProfileChoiceStepTest {

    private static Set<String> names(String... existing) {
        return new HashSet<>(java.util.Arrays.asList(existing));
    }

    @Test
    @DisplayName("a blank choice is rejected")
    void blankChoiceIsRejected() {
        MariaDBProfileChoiceStep step = new MariaDBProfileChoiceStep(
                () -> names("alpha"), n -> true);
        assertNotNull(step.validate(new WizardContext()));
    }

    @Test
    @DisplayName("an exact existing profile is attach mode and loads as such on exit")
    void exactExistingProfileIsAttachMode() {
        MariaDBProfileChoiceStep step = new MariaDBProfileChoiceStep(
                () -> names("alpha"), n -> true);
        step.getChoiceCombo().setSelectedItem("alpha");
        assertNull(step.validate(new WizardContext()));
        WizardContext context = new WizardContext();
        step.onExit(context);
        assertTrue(context.isAttachToExistingProfile());
        assertEquals("alpha", context.getName());
        assertNull(context.getCustomName());
        assertNull(context.getDbJdbcUrl(), "no connection data before a loadable profile load");
    }

    @Test
    @DisplayName("an existing profile whose metadata cannot load is an explicit error (never new)")
    void unreadableExistingProfileIsAnExplicitError() {
        MariaDBProfileChoiceStep step = new MariaDBProfileChoiceStep(
                () -> names("alpha"), n -> false);
        step.getChoiceCombo().setSelectedItem("alpha");
        String error = step.validate(new WizardContext());
        assertNotNull(error, "an unreadable profile must never validate");
        assertTrue(error.contains("could not be read"));
    }

    @Test
    @DisplayName("a case-insensitive-only collision is rejected")
    void caseInsensitiveCollisionIsRejected() {
        MariaDBProfileChoiceStep step = new MariaDBProfileChoiceStep(
                () -> names("MyDb"), n -> true);
        step.getChoiceCombo().setSelectedItem("mydb");
        String error = step.validate(new WizardContext());
        assertNotNull(error, "a case collision must not become a new profile");
        assertTrue(error.contains("MyDb"));
    }

    @Test
    @DisplayName("a new profile name is validated by the SSOT rules and exits as new mode")
    void newProfileNameIsValidated() {
        MariaDBProfileChoiceStep step = new MariaDBProfileChoiceStep(
                () -> names("alpha"), n -> true);
        step.getChoiceCombo().setSelectedItem("1abc");
        assertNotNull(step.validate(new WizardContext()), "invalid new names are rejected");

        step.getChoiceCombo().setSelectedItem("newprof");
        assertNull(step.validate(new WizardContext()));
        WizardContext context = new WizardContext();
        step.onExit(context);
        assertFalse(context.isAttachToExistingProfile());
        assertEquals("newprof", context.getName());
        assertEquals("newprof", context.getCustomName());
    }

    @Test
    @DisplayName("selecting an existing profile loads its saved connection data (sandbox profile)")
    void selectingLoadsTheProfileConnection() throws IOException {
        String name = "choice_load_" + System.nanoTime();
        Path dir = serverProfileDir(name);
        try {
            writeConnection(dir, "jdbc:mariadb://db.internal:3307/signdb", "signdb", "siguser", "stored");

            MariaDBProfileChoiceStep step = new MariaDBProfileChoiceStep();
            step.getChoiceCombo().setSelectedItem(name);
            assertNull(step.validate(new WizardContext()),
                    "a sandbox profile with valid metadata must attach");

            WizardContext context = new WizardContext();
            step.onExit(context);
            assertTrue(context.isAttachToExistingProfile());
            assertEquals("jdbc:mariadb://db.internal:3307/signdb", context.getDbJdbcUrl());
            assertEquals("signdb", context.getDbName());
            assertEquals("siguser", context.getDbUser());
            assertEquals("stored", context.getDbPassword());
            assertEquals("siguser", context.getPrimaryUser());
            assertEquals("signdb", context.getPrimaryDatabase());
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("selecting an existing profile prefills the database and user drafts (follow-up plan §2.1)")
    void selectingPrefillsTheDatabaseAndUserDrafts() throws IOException {
        String name = "choice_drafts_" + System.nanoTime();
        Path dir = serverProfileDir(name);
        try {
            // Two databases; "shared" is scoped to both, "alphauser" to the
            // first — the drafts must carry both databases and aggregate the
            // shared account's grants across them.
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("profile.json"),
                    "{\"databases\":["
                            + "{\"name\":\"alpha\",\"url\":\"jdbc:mariadb://h:3307/alpha\","
                            + "\"users\":[{\"username\":\"shared\",\"password\":\"p1\"},"
                            + "{\"username\":\"alphauser\",\"password\":\"p2\"}]},"
                            + "{\"name\":\"beta\",\"url\":\"jdbc:mariadb://h:3307/beta\","
                            + "\"users\":[{\"username\":\"shared\",\"password\":\"p1\"}]}"
                            + "]}");

            MariaDBProfileChoiceStep step = new MariaDBProfileChoiceStep();
            step.getChoiceCombo().setSelectedItem(name);
            assertNull(step.validate(new WizardContext()), "a loadable profile must attach");

            WizardContext context = new WizardContext();
            step.onExit(context);
            assertTrue(context.isAttachToExistingProfile());

            List<String> databases = new ArrayList<>();
            for (WizardContext.DatabaseDraft draft : context.getDatabasesDraft()) {
                databases.add(draft.name());
            }
            assertEquals(java.util.List.of("alpha", "beta"), databases);

            Map<String, WizardContext.UserDraft> users = new LinkedHashMap<>();
            for (WizardContext.UserDraft user : context.getUsersDraft()) {
                users.put(user.name() + "@" + user.host(), user);
            }
            assertEquals(2, users.size(), "the distinct accounts are shared + alphauser");

            WizardContext.UserDraft shared = users.get("shared@localhost");
            assertNotNull(shared, "the shared account must be prefilled (host defaults to localhost)");
            assertEquals("p1", shared.password());
            assertTrue(hasGrantOn(shared, "alpha"), "shared must grant on alpha");
            assertTrue(hasGrantOn(shared, "beta"), "shared's grants aggregate across databases");

            WizardContext.UserDraft alphauser = users.get("alphauser@localhost");
            assertNotNull(alphauser, "the per-database account must be prefilled");
            assertEquals("p2", alphauser.password());
            assertTrue(hasGrantOn(alphauser, "alpha"), "alphauser must grant on alpha");
            assertFalse(hasGrantOn(alphauser, "beta"), "alphauser must not gain beta's grant");
        } finally {
            deleteRecursively(dir);
        }
    }

    private static boolean hasGrantOn(WizardContext.UserDraft user, String database) {
        return user.grants().stream().anyMatch(grant ->
                grant.database() != null && database.equalsIgnoreCase(grant.database()));
    }

    @Test
    @DisplayName("switching the choice clears the previous profile's loaded connection data")
    void switchingChoiceClearsPreviouslyLoadedData() throws IOException {
        String nameA = "choice_a_" + System.nanoTime();
        String nameB = "choice_b_" + System.nanoTime();
        Path dirA = serverProfileDir(nameA);
        Path dirB = serverProfileDir(nameB);
        try {
            writeConnection(dirA, "jdbc:mariadb://hostA:3307/dba", "dba", "userA", "passA");
            writeConnection(dirB, "jdbc:mariadb://hostB:3308/dbb", "dbb", "userB", "passB");

            MariaDBProfileChoiceStep step = new MariaDBProfileChoiceStep();
            WizardContext context = new WizardContext();

            step.getChoiceCombo().setSelectedItem(nameA);
            step.onExit(context);
            assertEquals("jdbc:mariadb://hostA:3307/dba", context.getDbJdbcUrl());

            // Switch to the other profile: A's data must not leak into B's session.
            step.getChoiceCombo().setSelectedItem(nameB);
            step.onExit(context);
            assertEquals("jdbc:mariadb://hostB:3308/dbb", context.getDbJdbcUrl());
            assertEquals("dbb", context.getDbName());

            // Switch to a NEW name: no connection data at all (fresh session).
            step.getChoiceCombo().setSelectedItem("freshname");
            step.onExit(context);
            assertFalse(context.isAttachToExistingProfile());
            assertNull(context.getDbJdbcUrl());
            assertEquals("", context.getDbUser());
        } finally {
            deleteRecursively(dirA);
            deleteRecursively(dirB);
        }
    }

    private static void writeConnection(Path dir, String url, String db, String user,
            String pass) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("profile.json"),
                "{\"databases\":[{\"name\":\"" + db + "\",\"url\":\"" + url + "\","
                        + "\"users\":[{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}]}]}");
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