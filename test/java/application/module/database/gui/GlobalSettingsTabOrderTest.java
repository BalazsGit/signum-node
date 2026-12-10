package application.module.database.gui;

import application.module.database.utils.DatabaseConfigurationUtils;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0 (plan {@code mariadb_profile_panel_redesign_plan.md} §5 P0, D7): the
 * new {@code GlobalSettings.tabOrder} / {@code selectedProfile} fields and
 * the settings.json load/save SSOT in
 * {@link DatabaseConfigurationUtils} — the persistence foundation the P3
 * {@code MariaDBPanel} tab-order / boot-tab feature will build on.
 * <p>
 * The dev checkout's {@code database/settings.json} is backed up for the
 * duration of the suite and restored afterwards (the tests must never leave
 * test tab orders in a real settings file).
 * </p>
 */
@DisplayName("GlobalSettings tab order and selected profile (D7)")
class GlobalSettingsTabOrderTest {

    private static final Path SETTINGS = Path
            .of(DatabaseConfigurationUtils.DATABASE_BASE_DIR, "settings.json")
            .toAbsolutePath().normalize();
    private static final Path BACKUP = Path.of("build", "p0_settings_backup.json")
            .toAbsolutePath().normalize();
    private static boolean fileExisted;

    @BeforeAll
    static void backupSettingsFile() throws IOException {
        if (Files.exists(SETTINGS)) {
            Files.createDirectories(BACKUP.getParent());
            Files.copy(SETTINGS, BACKUP, StandardCopyOption.REPLACE_EXISTING);
            fileExisted = true;
        }
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
    }

    @AfterAll
    static void restoreSettingsFile() throws IOException {
        if (fileExisted) {
            Files.copy(BACKUP, SETTINGS, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(BACKUP);
        } else {
            Files.deleteIfExists(SETTINGS);
        }
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
    }

    @Test
    @DisplayName("a fresh GlobalSettings has no tab order and no selected profile")
    void defaultsAreUnset() {
        GlobalSettings settings = new GlobalSettings();
        assertNull(settings.getTabOrder(), "no custom order by default (the node ProfileConfig pattern)");
        assertNull(settings.getSelectedProfile());
    }

    @Test
    @DisplayName("the tab order and selected profile survive a Gson round trip")
    void gsonRoundTripPreservesFields() {
        GlobalSettings settings = new GlobalSettings();
        settings.setTabOrder(List.of("beta", "alpha"));
        settings.setSelectedProfile("alpha");

        Gson gson = new Gson();
        GlobalSettings copy = gson.fromJson(gson.toJson(settings), GlobalSettings.class);

        assertEquals(List.of("beta", "alpha"), copy.getTabOrder(), "tabOrder keeps its order");
        assertEquals("alpha", copy.getSelectedProfile());
    }

    @Test
    @DisplayName("setTabOrder persists to settings.json (a cleared-cache disk read sees it)")
    void tabOrderPersistsToDisk() {
        // Order-independence: start from the known-cleared state.
        DatabaseConfigurationUtils.setTabOrder(null);
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
        assertNull(DatabaseConfigurationUtils.getTabOrder(), "the cleared file carries no tab order");

        DatabaseConfigurationUtils.setTabOrder(List.of("beta", "alpha"));
        assertEquals(List.of("beta", "alpha"), DatabaseConfigurationUtils.getTabOrder());

        // Force a re-read from disk: the value must come from the FILE, not
        // merely from the in-memory cache.
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
        assertEquals(List.of("beta", "alpha"), DatabaseConfigurationUtils.getTabOrder(),
                "the persisted file carries the tab order");
        JsonObject fromDisk = DatabaseConfigurationUtils.loadGlobalSettings();
        assertTrue(fromDisk.has("tabOrder"), "the settings.json 'tabOrder' member is present");
    }

    @Test
    @DisplayName("setSelectedProfile persists to settings.json (a cleared-cache disk read sees it)")
    void selectedProfilePersistsToDisk() {
        DatabaseConfigurationUtils.setSelectedProfile("alpha");
        assertEquals("alpha", DatabaseConfigurationUtils.getSelectedProfile());

        DatabaseConfigurationUtils.clearGlobalSettingsCache();
        assertEquals("alpha", DatabaseConfigurationUtils.getSelectedProfile(),
                "the persisted file carries the selected profile");
    }

    @Test
    @DisplayName("setting null removes the tab order and selected profile from the file")
    void clearingRemovesTheKeys() {
        DatabaseConfigurationUtils.setTabOrder(List.of("alpha"));
        DatabaseConfigurationUtils.setSelectedProfile("alpha");

        DatabaseConfigurationUtils.setTabOrder(null);
        DatabaseConfigurationUtils.setSelectedProfile(null);

        DatabaseConfigurationUtils.clearGlobalSettingsCache();
        assertNull(DatabaseConfigurationUtils.getTabOrder(), "null clears the persisted tab order");
        assertNull(DatabaseConfigurationUtils.getSelectedProfile(), "null clears the persisted selected profile");
        JsonObject fromDisk = DatabaseConfigurationUtils.loadGlobalSettings();
        assertFalse(fromDisk.has("tabOrder"), "the cleared tab order is absent from settings.json");
        assertFalse(fromDisk.has("selectedProfile"), "the cleared selected profile is absent from settings.json");
    }

    @Test
    @DisplayName("the GlobalSettings POJO reads the persisted values from settings.json")
    void pojoReadsPersistedValues() {
        DatabaseConfigurationUtils.setTabOrder(List.of("gamma", "delta"));
        DatabaseConfigurationUtils.setSelectedProfile("delta");

        JsonObject settingsJson = DatabaseConfigurationUtils.loadGlobalSettings();
        GlobalSettings pojo = new Gson().fromJson(settingsJson, GlobalSettings.class);

        assertEquals(List.of("gamma", "delta"), pojo.getTabOrder(), "the POJO maps the SSOT tab order");
        assertEquals("delta", pojo.getSelectedProfile(), "the POJO maps the SSOT selected profile");
    }
}

