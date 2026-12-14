package application.module.database.profile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MariaDbConnectionReferencesTest {
    @TempDir Path directory;

    @Test
    void findsGenericReferencesButNotUnrelatedAccountRecords() throws Exception {
        Path match = Files.createDirectory(directory.resolve("match"));
        Files.writeString(match.resolve("profile.json"),
                "{\"databases\":[{\"users\":[{\"username\":\"alice\",\"password\":\"secret\"}]}]}");
        Path other = Files.createDirectory(directory.resolve("other"));
        Files.writeString(other.resolve("profile.json"),
                "{\"createdUsers\":[{\"username\":\"alice\"}],\"databases\":[{\"users\":[]}]}");
        MariaDbConnectionReferences.Inspection result = MariaDbConnectionReferences.inspect(directory, "alice");
        assertEquals(List.of("match"), result.profiles());
        assertTrue(result.failures().isEmpty());
        assertFalse(result.toString().contains("secret"));
    }

    @Test
    void malformedOrMissingDirectoryIsReported() throws Exception {
        Path broken = Files.createDirectory(directory.resolve("broken"));
        Files.writeString(broken.resolve("profile.json"), "{\"databases\":{}}");
        assertEquals(List.of("Could not read database profile: broken"),
                MariaDbConnectionReferences.inspect(directory, "alice").failures());
        assertFalse(MariaDbConnectionReferences.inspect(directory.resolve("missing"), "alice").failures().isEmpty());
    }
}
