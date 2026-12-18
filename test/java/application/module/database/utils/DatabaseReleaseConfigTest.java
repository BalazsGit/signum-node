package application.module.database.utils;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * Tests for {@link DatabaseReleaseConfig}: the pattern-based URL resolution,
 * the platform support checks, and the loading of the
 * {@code database/settings.json} section (through a redirected, temp settings
 * file).
 */
@DisplayName("DatabaseReleaseConfig")
class DatabaseReleaseConfigTest {

    @AfterEach
    void clearCache() {
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
    }

    private static DatabaseReleaseConfig postgres() {
        return new DatabaseReleaseConfig(
                "",
                "https://github.com/zonkyio/embedded-postgres-binaries/releases/download/",
                "v{version}",
                "embedded-postgres-binaries-{os}-{arch}-{version}.zip",
                List.of("windows", "linux", "macos"),
                List.of("amd64", "arm64"),
                "signum",
                "postgres",
                "",
                "signumnode",
                "signum_pwd");
    }

    @Test
    @DisplayName("resolveDownloadUrl: substitutes version, os and arch into the pattern")
    void resolvesUrl() throws DatabaseConfigException {
        String url = postgres().resolveDownloadUrl("17.6.0", "linux", "amd64");
        assertEquals("https://github.com/zonkyio/embedded-postgres-binaries/releases/download/v17.6.0/"
                + "embedded-postgres-binaries-linux-amd64-17.6.0.zip", url);
    }

    @Test
    @DisplayName("resolveDownloadUrl: normalises duplicate and missing slashes at the base")
    void normalisesSlashes() throws DatabaseConfigException {
        DatabaseReleaseConfig noTrailingSlash = new DatabaseReleaseConfig(
                "",
                "https://example.com/download",
                "v{version}",
                "{os}-{arch}-{version}.zip",
                List.of(), List.of(),
                "", "", "", "", "");
        assertEquals("https://example.com/download/v1.0/linux-amd64-1.0.zip",
                noTrailingSlash.resolveDownloadUrl("1.0", "linux", "amd64"));
    }

    @Test
    @DisplayName("supports: an empty supported list places no restriction")
    void emptyListIsUnrestricted() {
        DatabaseReleaseConfig unrestricted = new DatabaseReleaseConfig(
                "", "https://example.com", "{version}", "{os}-{arch}.zip",
                List.of(), List.of(), "", "", "", "", "");
        assertTrue(unrestricted.supports("android", "riscv64"));
    }

    @Test
    @DisplayName("supports: rejects a platform outside the declared lists (case-insensitive)")
    void rejectsUnsupportedPlatform() {
        assertTrue(postgres().supports("LINUX", "AMD64"));
        assertFalse(postgres().supports("android", "amd64"));
        assertFalse(postgres().supports("linux", "riscv64"));
    }

    @Test
    @DisplayName("resolveDownloadUrl: an unsupported platform throws DatabaseConfigException")
    void unsupportedPlatformThrows() {
        DatabaseConfigException ex = assertThrows(DatabaseConfigException.class,
                () -> postgres().resolveDownloadUrl("17.6.0", "android", "amd64"));
        assertTrue(ex.getMessage().contains("android/amd64"));
    }

    @Test
    @DisplayName("resolveDownloadUrl: blank version/os/arch is rejected before any URL is built")
    void blankInputsRejected() {
        assertThrows(IllegalArgumentException.class, () -> postgres().resolveDownloadUrl("", "linux", "amd64"));
        assertThrows(IllegalArgumentException.class, () -> postgres().resolveDownloadUrl("1.0", null, "amd64"));
        assertThrows(IllegalArgumentException.class, () -> postgres().resolveDownloadUrl("1.0", "linux", "  "));
    }

    @Test
    @DisplayName("resolveDownloadUrl: a REST-API (non-pattern) configuration cannot resolve by pattern")
    void restApiEngineCannotResolve() {
        DatabaseReleaseConfig mariaDb = new DatabaseReleaseConfig(
                "https://downloads.mariadb.org/rest-api/mariadb/",
                "https://downloads.mariadb.org/interstitial/",
                null, null, List.of(), List.of(),
                "signum", "root", "", "signumnode", "signum_pwd");
        assertFalse(mariaDb.isPatternBased());
        assertThrows(DatabaseConfigException.class,
                () -> mariaDb.resolveDownloadUrl("11.4.2", "linux", "amd64"));
    }


    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static void writePostgresSettings(Path databaseDir) throws java.io.IOException {
        JsonObject section = new JsonObject();
        section.addProperty("downloadBaseUrl",
                "https://github.com/zonkyio/embedded-postgres-binaries/releases/download/");
        section.addProperty("versionPattern", "v{version}");
        section.addProperty("filePattern", "embedded-postgres-binaries-{os}-{arch}-{version}.zip");
        JsonArray os = new JsonArray();
        os.add("windows");
        os.add("linux");
        section.add("supportedOs", os);
        JsonArray arch = new JsonArray();
        arch.add("amd64");
        section.add("supportedArch", arch);
        section.addProperty("defaultDatabaseName", "signum");
        section.addProperty("defaultAdminUsername", "postgres");
        section.addProperty("defaultAppUsername", "signumnode");
        section.addProperty("defaultAppUserPassword", "signum_pwd");
        JsonObject root = new JsonObject();
        root.add("postgresql", section);
        Files.writeString(databaseDir.resolve("settings.json"), GSON.toJson(root), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("load: reads the postgresql section into a typed record")
    void loadPostgresqlSection(@TempDir Path root) throws Exception {
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
        // The PathUtils mock makes resolvePath(DATABASE_BASE_DIR) return 'root',
        // so the settings file lives at root/settings.json (root stands in for ./database).
        writePostgresSettings(root);
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            DatabaseReleaseConfig config = DatabaseReleaseConfig.load(DatabaseEngine.POSTGRESQL);
            assertEquals("https://github.com/zonkyio/embedded-postgres-binaries/releases/download/",
                    config.downloadBaseUrl());
            assertEquals("v{version}", config.versionPattern());
            assertEquals(List.of("windows", "linux"), config.supportedOs());
            assertEquals(List.of("amd64"), config.supportedArch());
            assertEquals("postgres", config.defaultAdminUsername());
            assertTrue(config.isPatternBased());
        }
    }

    @Test
    @DisplayName("load: a missing engine section throws DatabaseConfigException")
    void loadMissingSectionThrows(@TempDir Path root) throws Exception {
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
        Files.writeString(root.resolve("settings.json"), "{}", StandardCharsets.UTF_8);
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            assertThrows(DatabaseConfigException.class,
                    () -> DatabaseReleaseConfig.load(DatabaseEngine.POSTGRESQL));
        }
    }

    @Test
    @DisplayName("load: a null engine is rejected")
    void loadNullEngineRejected() {
        assertThrows(IllegalArgumentException.class, () -> DatabaseReleaseConfig.load(null));
    }
    }