package application.module.database.profile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import application.module.database.api.PostgresWindowsReleases;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class PostgresArchiveChecksumTest {
    @Test
    void installerVerifiesArchiveAndDoesNotReplaceExistingInstall(@TempDir Path temp) throws Exception {
        Path zip = temp.resolve("fixture.zip");
        try (var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))) {
            for (String file : java.util.List.of("initdb.exe", "pg_ctl.exe", "postgres.exe")) {
                out.putNextEntry(new java.util.zip.ZipEntry("pgsql/bin/" + file));
                out.write(file.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        String hash = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(zip)));
        var release = new PostgresWindowsReleases.Release("17", "12", "4",
                "https://get.enterprisedb.com/postgresql/postgresql-17.12-4-windows-x64-binaries.zip");
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
                MockedStatic<PostgresWindowsReleases> vendor = mockStatic(PostgresWindowsReleases.class)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(temp);
            vendor.when(() -> PostgresWindowsReleases.checksum(release)).thenReturn(hash);
            vendor.when(() -> PostgresWindowsReleases.download(eq(release), any(Path.class), any(), any()))
                    .thenAnswer(call -> {
                        Path target = call.getArgument(1);
                        Files.copy(zip, target);
                        return null;
                    });
            PostgresProfile profile = new PostgresProfile("fixture");
            profile.installWindowsRelease(release, (message, percent) -> { });
            Path binary = temp.resolve("PostgreSQL").resolve("fixture").resolve("pgsql").resolve("bin")
                    .resolve("initdb.exe");
            assertTrue(Files.isRegularFile(binary));
            assertTrue(PostgresProfile.loadExisting("fixture").isStep1Completed());
            assertThrows(IOException.class, () -> profile.installWindowsRelease(release, (message, percent) -> { }));
            assertEquals("initdb.exe", Files.readString(binary));

            vendor.when(() -> PostgresWindowsReleases.checksum(release))
                    .thenReturn("0000000000000000000000000000000000000000000000000000000000000000");
            PostgresProfile tampered = new PostgresProfile("tampered");
            assertThrows(IOException.class, () -> tampered.installWindowsRelease(release, (message, percent) -> { }));
            assertTrue(Files.notExists(temp.resolve("PostgreSQL").resolve("tampered").resolve("pgsql")));
            assertTrue(Files.notExists(temp.resolve("PostgreSQL").resolve("tampered").resolve("profile.json")));
            try (var files = Files.list(temp.resolve("PostgreSQL").resolve("tampered"))) {
                assertTrue(files.findAny().isEmpty());
            }
        }
    }

    @Test
    void missingBinariesLeaveNoInstallationOrStagingFiles(@TempDir Path temp) throws Exception {
        Path zip = temp.resolve("incomplete.zip");
        try (var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new java.util.zip.ZipEntry("pgsql/bin/initdb.exe"));
            out.write(1);
            out.closeEntry();
        }
        String hash = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(zip)));
        var release = new PostgresWindowsReleases.Release("17", "12", "4",
                "https://get.enterprisedb.com/postgresql/postgresql-17.12-4-windows-x64-binaries.zip");
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
                MockedStatic<PostgresWindowsReleases> vendor = mockStatic(PostgresWindowsReleases.class)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(temp);
            vendor.when(() -> PostgresWindowsReleases.checksum(release)).thenReturn(hash);
            vendor.when(() -> PostgresWindowsReleases.download(eq(release), any(Path.class), any(), any()))
                    .thenAnswer(call -> {
                        Path target = call.getArgument(1);
                        Files.copy(zip, target);
                        return null;
                    });
            PostgresProfile profile = new PostgresProfile("incomplete");
            assertThrows(IOException.class, () -> profile.installWindowsRelease(release, (message, percent) -> { }));
            try (var files = Files.list(temp.resolve("PostgreSQL").resolve("incomplete"))) {
                assertTrue(files.findAny().isEmpty());
            }
        }
    }

    @Test
    void rejectsModifiedArchive(@TempDir Path temp) throws IOException {
        Path archive = Files.writeString(temp.resolve("archive.zip"), "abc");
        PostgresProfile.verifyArchiveChecksum(archive,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        Files.writeString(archive, "changed");
        assertThrows(IOException.class, () -> PostgresProfile.verifyArchiveChecksum(archive,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
    }
}
