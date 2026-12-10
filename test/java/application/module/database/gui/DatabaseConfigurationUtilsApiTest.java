package application.module.database.gui;

import application.module.database.utils.DatabaseConfigurationUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0 golden baseline (plan {@code mariadb_profile_panel_redesign_plan.md} §5 P0)
 * for the database-module SSOTs the redesign builds on: profile discovery
 * ({@code getProfileNames}) and the profile-name validation SSOT
 * ({@code isValidProfileName} — the future MariaDB wizard's name step).
 * The MariaDB-specific API golden (fetchMajorReleases) lives in
 * {@code MariaDBProfilePanelGoldenTest}.
 */
@DisplayName("Database configuration utils golden baseline (P0)")
class DatabaseConfigurationUtilsApiTest {

    @Test
    @DisplayName("getProfileNames lists the profile directories (sorted), excluding loose files")
    void getProfileNamesListsDirectoriesSorted() throws IOException {
        String base = "golden_" + System.nanoTime();
        // A MariaDB profile IS a direct subdirectory of database/MariaDB (the
        // profile.json lives inside it) — the discovery unit, not a nested folder.
        Path engineDir = Path.of(DatabaseConfigurationUtils.DATABASE_BASE_DIR, "MariaDB");
        Path alpha = engineDir.resolve(base + "_alpha");
        Path zeta = engineDir.resolve(base + "_zeta");
        Files.createDirectories(alpha);
        Files.createDirectories(zeta);
        Path stray = engineDir.resolve(base + "_stray.txt");
        Files.createFile(stray);
        try {
            List<String> names = DatabaseConfigurationUtils.getProfileNames("ignored", "MariaDB");
            assertTrue(names.contains(base + "_alpha") && names.contains(base + "_zeta"),
                    "both sandbox profile directories are discovered: " + names);
            assertFalse(names.contains(base + "_stray.txt"), "loose files are not profiles");
            List<String> sorted = new ArrayList<>(names);
            sorted.sort(String::compareTo);
            assertEquals(sorted, names, "the discovery order is the sorted (filesystem-prioritized) order");
        } finally {
            DatabaseConfigurationUtils.deleteDirectoryRecursively(alpha);
            DatabaseConfigurationUtils.deleteDirectoryRecursively(zeta);
            Files.deleteIfExists(stray);
        }
    }

    @Test
    @DisplayName("getProfileNames returns an empty list for a missing engine directory")
    void getProfileNamesEmptyForMissingEngine() {
        List<String> names = DatabaseConfigurationUtils.getProfileNames("ignored",
                "NoSuchEngine_" + System.nanoTime());
        assertTrue(names.isEmpty(), "a missing engine directory degrades to an empty profile list");
    }

    @Test
    @DisplayName("isValidProfileName accepts the documented profile-name grammar")
    void isValidProfileNameAcceptsValidNames() {
        assertTrue(DatabaseConfigurationUtils.isValidProfileName("signum"));
        assertTrue(DatabaseConfigurationUtils.isValidProfileName("a"));
        assertTrue(DatabaseConfigurationUtils.isValidProfileName("_underscore"));
        assertTrue(DatabaseConfigurationUtils.isValidProfileName("with-dash_and_9"));
        String max64 = "a" + "b".repeat(63);
        assertEquals(64, max64.length(), "fixture sanity: the longest valid name is exactly 64 characters");
        assertTrue(DatabaseConfigurationUtils.isValidProfileName(max64));
    }

    @Test
    @DisplayName("isValidProfileName rejects blank, leading-digit, leading-dash and overlong names")
    void isValidProfileNameRejectsInvalidNames() {
        assertFalse(DatabaseConfigurationUtils.isValidProfileName(null));
        assertFalse(DatabaseConfigurationUtils.isValidProfileName(""));
        assertFalse(DatabaseConfigurationUtils.isValidProfileName("1leading-digit"));
        assertFalse(DatabaseConfigurationUtils.isValidProfileName("-leading-dash"));
        assertFalse(DatabaseConfigurationUtils.isValidProfileName("a b space"));
        assertFalse(DatabaseConfigurationUtils.isValidProfileName("a" + "b".repeat(64)),
                "65 characters exceed the 64-character limit");
    }
}
