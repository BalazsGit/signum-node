package application.module.node.profile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MariaDbUserReferencesTest {
    @TempDir Path directory;

    @Test
    void findsPossibleMariaDbReferencesWithoutExposingConnectionDetails() throws Exception {
        Files.writeString(directory.resolve("match.properties"),
                "DB.Url=jdbc:mariadb://remote:3307/test\nDB.Username=alice\nDB.Password=secret\n");
        Files.writeString(directory.resolve("mysql.properties"),
                "DB.Url=jdbc:mysql://localhost/test\nDB.Username=alice\n");
        Files.writeString(directory.resolve("other.properties"),
                "DB.Url=jdbc:mariadb://localhost/test\nDB.Username=bob\n");
        Files.writeString(directory.resolve("sqlite.properties"),
                "DB.Url=jdbc:sqlite:test\nDB.Username=alice\n");
        MariaDbUserReferences.Inspection result = MariaDbUserReferences.inspect(directory, "alice");
        assertEquals(List.of("match", "mysql"), result.profiles());
        assertTrue(result.failures().isEmpty());
        assertFalse(result.toString().contains("secret"));
    }

    @Test
    void malformedOrMissingProfilesAreReportedAsIncomplete() throws Exception {
        Files.writeString(directory.resolve("broken.properties"), "DB.Username=\\uXXXX\n");
        assertEquals(List.of("Could not read node profile: broken"),
                MariaDbUserReferences.inspect(directory, "alice").failures());
        assertFalse(MariaDbUserReferences.inspect(directory.resolve("missing"), "alice").failures().isEmpty());
    }
}
