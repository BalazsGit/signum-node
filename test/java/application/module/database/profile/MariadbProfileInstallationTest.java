package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class MariadbProfileInstallationTest {
    @Test
    void uninstallAndReinstallWithSameProfileKeepsMetadataBaselineConsistent(@TempDir Path databaseDir)
            throws IOException {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            MariadbProfile profile = new MariadbProfile("reinstall");
            Path archive = databaseDir.resolve("MariaDB").resolve("reinstall").resolve("mariadb.zip");
            for (int attempt = 0; attempt < 2; attempt++) {
                try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                    zip.putNextEntry(new ZipEntry("mariadb/bin/test"));
                    zip.write(1);
                    zip.closeEntry();
                }
                profile.install("https://example.invalid/mariadb.zip", "11.4", "x64", null);
                assertTrue(profile.isInstalled());
                if (attempt == 0) {
                    profile.addCreatedDatabase("old_db", "old_user", "ALL");
                    profile.addCreatedUser("old_user", "password", "localhost", java.util.List.of());
                    profile.setConfigFilePath("old-config");
                    profile.saveToProfileJson(Map.of("createdDatabases", profile.getCreatedDatabases(),
                            "configFilePath", "old-config"));
                    profile.uninstall();
                    assertFalse(profile.isInstalled());
                    assertTrue(profile.getCreatedDatabases().isEmpty());
                    assertTrue(profile.getCreatedUsers().isEmpty());
                    assertNull(profile.getConfigFilePath());
                }
            }
            assertTrue(new MariadbProfile("reinstall").isInstalled());
        }
    }

    @Test
    void newProfileIsPublishedOnlyAfterSuccessfulInstallation(@TempDir Path databaseDir) throws IOException {
        Path archive = databaseDir.resolve("source.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("mariadb/bin/test"));
            zip.write(1);
            zip.closeEntry();
        }
        Path target = databaseDir.resolve("MariaDB").resolve("new-profile");
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
             MockedStatic<DatabaseConfigurationUtils> database = mockStatic(DatabaseConfigurationUtils.class)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            database.when(DatabaseConfigurationUtils::getOsName).thenReturn("windows");
            database.when(() -> DatabaseConfigurationUtils.detectRootFolder(any())).thenCallRealMethod();
            database.when(() -> DatabaseConfigurationUtils.extractZip(any(), any(), any(), any())).thenCallRealMethod();
            database.when(() -> DatabaseConfigurationUtils.deleteDirectoryRecursively(any())).thenCallRealMethod();
            database.when(() -> DatabaseConfigurationUtils.downloadFile(anyString(), any(), any(), any()))
                    .thenAnswer(invocation -> {
                        assertFalse(Files.exists(target), "the profile must not exist during download");
                        Files.copy(archive, invocation.<Path>getArgument(1));
                        return null;
                    });

            MariadbProfile profile = MariadbProfile.forInstallation("new-profile");
            assertFalse(Files.exists(target), "opening the installer must not create a profile");
            DatabaseConfigurationUtils.CancelToken cancelled = new DatabaseConfigurationUtils.CancelToken();
            cancelled.cancel();
            assertThrows(IOException.class, () -> profile.install("https://example.invalid/mariadb.zip",
                    "11.4", "x64", null, cancelled));
            assertFalse(Files.exists(target), "a cancelled installation must not create a profile");
            assertFalse(profile.isInstalled());

            profile.install("https://example.invalid/mariadb.zip", "11.4", "x64", null);
            assertTrue(Files.isRegularFile(target.resolve("profile.json")));
            assertTrue(profile.isInstalled());
            assertTrue(new MariadbProfile("new-profile").isInstalled());
            assertEquals(target, profile.getProfileRootPath());
            profile.saveToProfileJson(Map.of("instanceInitialized", true));
            assertTrue(new MariadbProfile("new-profile").isInstanceInitialized(),
                    "the published profile retains the staged metadata baseline");
            try (java.util.stream.Stream<Path> entries = Files.list(databaseDir)) {
                assertFalse(entries.anyMatch(path -> path.getFileName().toString().startsWith(".mariadb-install-")),
                        "temporary installation directories must be cleaned up");
            }
        }
    }

    @Test
    void newInstallationDoesNotReplaceAProfileCreatedConcurrently(@TempDir Path databaseDir) throws IOException {
        Path archive = databaseDir.resolve("source.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("mariadb/bin/test"));
            zip.write(1);
            zip.closeEntry();
        }
        Path target = databaseDir.resolve("MariaDB").resolve("new-profile");
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
             MockedStatic<DatabaseConfigurationUtils> database = mockStatic(DatabaseConfigurationUtils.class)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            database.when(DatabaseConfigurationUtils::getOsName).thenReturn("windows");
            database.when(() -> DatabaseConfigurationUtils.detectRootFolder(any())).thenCallRealMethod();
            database.when(() -> DatabaseConfigurationUtils.extractZip(any(), any(), any(), any())).thenCallRealMethod();
            database.when(() -> DatabaseConfigurationUtils.deleteDirectoryRecursively(any())).thenCallRealMethod();
            database.when(() -> DatabaseConfigurationUtils.downloadFile(anyString(), any(), any(), any()))
                    .thenAnswer(invocation -> {
                        Files.copy(archive, invocation.<Path>getArgument(1));
                        Files.createDirectories(target);
                        Files.writeString(target.resolve("owner.txt"), "existing");
                        return null;
                    });
            MariadbProfile profile = MariadbProfile.forInstallation("new-profile");
            assertThrows(IOException.class,
                    () -> profile.install("https://example.invalid/mariadb.zip", "11.4", "x64", null));
            assertEquals("existing", Files.readString(target.resolve("owner.txt")));
            assertFalse(profile.isInstalled());
        }
    }

    @Test
    void failedMetadataSaveDoesNotMarkInstallationComplete(@TempDir Path databaseDir) throws IOException {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(databaseDir);
            MariadbProfile failing = new MariadbProfile("test-profile") {
                @Override
                public void saveToProfileJson(Map<String, Object> updates) throws IOException {
                    throw new IOException("Cannot save profile");
                }
            };
            Path archive = databaseDir.resolve("MariaDB").resolve("test-profile").resolve("mariadb.zip");
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                zip.putNextEntry(new ZipEntry("mariadb/bin/test"));
                zip.write(1);
                zip.closeEntry();
            }

            assertThrows(IOException.class, () -> failing.install("https://example.invalid/mariadb.zip", "11.4", "x64", null));
            assertFalse(failing.isInstalled());
            assertFalse(failing.isStartable());
            assertNull(failing.getInstalledVersion());
            assertNull(failing.getDownloadedVersion());
            assertNull(failing.getDownloadedOs());
            assertNull(failing.getDownloadedArch());
            assertNull(failing.getBinaryFolderName());

            MariadbProfile retry = new MariadbProfile("test-profile");
            assertFalse(retry.isInstalled());
            retry.install("https://example.invalid/mariadb.zip", "11.4", "x64", null);
            MariadbProfile reloaded = new MariadbProfile("test-profile");
            assertTrue(reloaded.isInstalled());
            assertEquals("11.4", reloaded.getInstalledVersion());
        }
    }
}
