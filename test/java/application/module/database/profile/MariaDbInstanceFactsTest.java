package application.module.database.profile;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1 — the persisted facts reader: explicit errors instead of success-shaped
 * defaults, and a secrets-free snapshot from a live profile.
 */
@DisplayName("MariaDbInstanceFacts (P1 read-only facts)")
class MariaDbInstanceFactsTest {

    @Test
    void readsPersistedFactsWithoutRewritingTheFile(@TempDir Path root) throws IOException {
        Path metadata = root.resolve("profile.json");
        String content = "{\n"
                + "  \"profileName\": \"facts-test\",\n"
                + "  \"installedVersion\": \"11.4.0\",\n"
                + "  \"downloadedVersion\": \"11.4.0\",\n"
                + "  \"binaryFolderName\": \"mariadb-11.4.0\",\n"
                + "  \"instanceInitialized\": true,\n"
                + "  \"adminUsername\": \"root\",\n"
                + "  \"createdDatabases\": [{\"id\": \"a\", \"name\": \"signum\"}],\n"
                + "  \"createdUsers\": [{\"id\": \"b\", \"username\": \"node\", \"password\": \"x\"}]\n"
                + "}\n";
        Files.writeString(metadata, content);

        MariaDbInstanceFacts facts = MariaDbInstanceFacts.read(metadata);

        assertEquals("facts-test", facts.profileName());
        assertEquals("11.4.0", facts.installedVersion());
        assertEquals("mariadb-11.4.0", facts.binaryFolderName());
        assertTrue(facts.instanceInitialized());
        assertTrue(facts.adminCredentialsRecorded());
        assertEquals(1, facts.recordedDatabases());
        assertEquals(1, facts.recordedUsers());
        assertEquals(content, Files.readString(metadata), "the read must not rewrite the file");
    }

    @Test
    void missingMetadataIsReportedNotDefaulted(@TempDir Path root) {
        Path metadata = root.resolve("absent.json");
        assertThrows(java.nio.file.NoSuchFileException.class, () -> MariaDbInstanceFacts.read(metadata));
    }

    @Test
    void malformedMetadataIsRejected(@TempDir Path root) throws IOException {
        Path metadata = root.resolve("profile.json");
        Files.writeString(metadata, "{ this is not json");
        MariaDbFactsReadException error =
                assertThrows(MariaDbFactsReadException.class, () -> MariaDbInstanceFacts.read(metadata));
        assertTrue(error.getMessage().contains("profile.json"));
    }

    @Test
    void wrongFieldTypeIsRejected(@TempDir Path root) throws IOException {
        Path metadata = root.resolve("profile.json");
        Files.writeString(metadata, "{\"installedVersion\": 11400}");
        MariaDbFactsReadException error =
                assertThrows(MariaDbFactsReadException.class, () -> MariaDbInstanceFacts.read(metadata));
        assertTrue(error.getMessage().contains("installedVersion"));
    }

    @Test
    void nullPathIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> MariaDbInstanceFacts.read(null));
    }

    @Test
    void unknownExtraFieldsAreIgnoredWithoutFailure(@TempDir Path root) throws IOException {
        Path metadata = root.resolve("profile.json");
        Files.writeString(metadata, "{\"profileName\": \"x\", \"someFutureField\": [1, 2]}");
        MariaDbInstanceFacts facts = MariaDbInstanceFacts.read(metadata);
        assertEquals("x", facts.profileName());
        assertNull(facts.installedVersion());
        assertNull(facts.instanceInitialized());
    }

    @Test
    void fromProfileExcludesSecretsAndCreatesNoFile() {
        String name = "facts-from-" + UUID.randomUUID();
        MariadbProfile profile = MariadbProfile.forInstallation(name);
        profile.setAdminPassword("secret-value");
        profile.addCreatedDatabase("signum", "node", "ALL");

        MariaDbInstanceFacts facts = MariaDbInstanceFacts.from(profile);

        assertTrue(facts.adminCredentialsRecorded());
        assertEquals(1, facts.recordedDatabases());
        assertEquals(0, facts.recordedUsers());
        Path metadata = Path.of("database", "MariaDB", name, "profile.json");
        assertFalse(Files.exists(metadata), "snapshotting a deferred profile must not create metadata");
    }

    @Test
    void blankAdministratorIsNotRecorded() {
        MariadbProfile profile = MariadbProfile.forInstallation("facts-blank-" + UUID.randomUUID());
        profile.setAdminUsername("   ");
        assertFalse(MariaDbInstanceFacts.from(profile).adminCredentialsRecorded());
    }
}