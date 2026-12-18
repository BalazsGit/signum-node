package application.module.database.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PostgresWindowsReleasesTest {
    @Test
    void parsesOnlySupportedVendorChecksummedWindowsReleases() {
        String base = "https://get.enterprisedb.com/postgresql/postgresql-";
        String html = base + "17.12-4-windows-x64-binaries.zip.sha256 "
                + base + "17.12-4-windows-x64-binaries.zip.sha256 "
                + base + "16.8-1-windows-x64-binaries.zip.sha256 "
                + base + "18.1-1-linux-x64-binaries.zip.sha256 "
                + "https://other.invalid/postgresql-19.0-1-windows-x64-binaries.zip.sha256";
        var releases = PostgresWindowsReleases.parse(html);
        assertEquals(1, releases.size());
        assertEquals("17.12.4", releases.get(0).version());
        assertEquals(base + "17.12-4-windows-x64-binaries.zip", releases.get(0).archiveUrl());
    }

    @Test
    void rejectsReleaseWithMismatchedOrUntrustedArchive() {
        var release = new PostgresWindowsReleases.Release("17", "12", "4", "https://other.invalid/file.zip");
        assertThrows(java.io.IOException.class, () -> PostgresWindowsReleases.checksum(release));
    }
}
