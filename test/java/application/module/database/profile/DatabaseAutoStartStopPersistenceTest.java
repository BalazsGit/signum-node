package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.ProfileMetadataStore;
import application.utils.io.PathUtils;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * The database profile is the single source of truth for the auto start/stop
 * flags: they are persisted to the profile's metadata file and survive a
 * reload. The same flag is reachable from the Node Configuration panel (which
 * edits the currently-linked profile), but it always lands in the database
 * profile's file.
 */
class DatabaseAutoStartStopPersistenceTest {

    @Test
    void mariadbPersistsAndReloadsAutoStartStop(@TempDir Path root) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = new MariadbProfile("profile");
            profile.setAutoStartAndStop(true, false);
            assertTrue(profile.isAutoStart());
            assertFalse(profile.isAutoStop());

            MariadbProfile loaded = new MariadbProfile("profile");
            assertTrue(loaded.isAutoStart(), "autoStart must survive a reload");
            assertFalse(loaded.isAutoStop(), "autoStop must survive a reload");
        }
    }

    @Test
    void postgresPersistsAndReloadsAutoStartStop(@TempDir Path root) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            PostgresProfile profile = new PostgresProfile("profile");
            profile.setAutoStartAndStop(true, true);

            PostgresProfile loaded = PostgresProfile.loadExisting("profile");
            assertTrue(loaded.isAutoStart(), "autoStart must survive a reload");
            assertTrue(loaded.isAutoStop(), "autoStop must survive a reload");
        }
    }

    @Test
    void defaultsAreDisabledWhenAbsent(@TempDir Path root) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            // A fresh profile with no explicit flags defaults to disabled.
            assertFalse(new MariadbProfile("fresh-m").isAutoStart());
            assertFalse(new MariadbProfile("fresh-m").isAutoStop());
            assertFalse(new PostgresProfile("fresh-p").isAutoStart());
            assertFalse(new PostgresProfile("fresh-p").isAutoStop());
        }
    }

    /**
     * The admin-credential keys are written at different points in the profile's
     * lifecycle, so their first insertion order is not the desired pairing. A
     * save must re-canonicalize the metadata file so that {@code adminPassword}
     * always directly follows {@code adminUsername}.
     */
    @Test
    void adminPasswordIsOrderedDirectlyAfterAdminUsername(@TempDir Path root) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = new MariadbProfile("profile");
            // Write the password first, then the username (the "wrong" order), and
            // confirm the next save re-canonicalizes the pair.
            profile.saveToProfileJson(Map.of("adminPassword", "secret"));
            profile.saveToProfileJson(Map.of("adminUsername", "root"));
            profile.saveToProfileJson(Map.of("autoStop", true));

            JsonObject doc = ProfileMetadataStore.read(profile.getProfileRootPath().resolve("profile.json"));
            List<String> keys = new ArrayList<>();
            doc.keySet().forEach(keys::add);
            int user = keys.indexOf("adminUsername");
            assertTrue(user >= 0, "adminUsername must be present");
            assertEquals("adminPassword", keys.get(user + 1),
                    "adminPassword must directly follow adminUsername in the metadata file");
        }
    }
}
