package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class PostgresProfileMetadataTest {
    @Test
    void updatingOneRecordPreservesUnknownFieldsAndOtherRecords(@TempDir Path root) throws Exception {
        Path directory = root.resolve("PostgreSQL").resolve("profile");
        java.nio.file.Files.createDirectories(directory);
        Path file = directory.resolve("profile.json");
        java.nio.file.Files.writeString(file, """
                {"custom":"keep",
                 "createdDatabases":[{"id":"db1","name":"one","customDb":"keep"}],
                 "createdUsers":[
                   {"id":"u1","username":"alice","password":"old","host":"localhost","customUser":"keep",
                    "grants":[{"databaseId":"db1","permissions":"CONNECT","customGrant":"keep"}]},
                   {"id":"u2","username":"bob","password":"other","host":"localhost","customOther":"keep"}]}
                """);
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            PostgresProfile profile = PostgresProfile.loadExisting("profile");
            profile.enableMetadataConflictChecks();
            profile.addCreatedDatabase("one", "", "");
            profile.addCreatedUser("alice", "new", "localhost",
                    List.of(new PostgresProfile.UserGrant("db1", "CONNECT")));
            var json = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(file)).getAsJsonObject();
            assertEquals("keep", json.get("custom").getAsString());
            assertEquals("keep", json.getAsJsonArray("createdDatabases").get(0).getAsJsonObject()
                    .get("customDb").getAsString());
            var users = json.getAsJsonArray("createdUsers");
            assertEquals("keep", users.get(0).getAsJsonObject().get("customUser").getAsString());
            assertEquals("keep", users.get(0).getAsJsonObject().getAsJsonArray("grants").get(0)
                    .getAsJsonObject().get("customGrant").getAsString());
            assertEquals("keep", users.get(1).getAsJsonObject().get("customOther").getAsString());
            assertEquals("other", users.get(1).getAsJsonObject().get("password").getAsString());
        }
    }

    @Test
    void attachedProfileRejectsChangedMetadataWithoutOverwritingIt(@TempDir Path root) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            PostgresProfile initial = new PostgresProfile("profile");
            initial.addCreatedDatabase("one", "", "");
            PostgresProfile attached = PostgresProfile.loadExisting("profile");
            attached.enableMetadataConflictChecks();
            PostgresProfile other = PostgresProfile.loadExisting("profile");
            other.addCreatedDatabase("two", "", "");

            assertThrows(java.io.IOException.class, attached::verifyMetadataUnchanged);
            assertThrows(java.io.IOException.class, () -> attached.addCreatedDatabase("three", "", ""));
            PostgresProfile reloaded = PostgresProfile.loadExisting("profile");
            assertEquals(List.of("one", "two"),
                    reloaded.getCreatedDatabases().stream().map(database -> database.name).toList());
        }
    }

    @Test
    void recordingExistingDatabaseKeepsItsIdAndGrants(@TempDir Path root) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            PostgresProfile profile = new PostgresProfile("profile");
            profile.addCreatedDatabase("Ledger", "owner", "CONNECT");
            String id = profile.getCreatedDatabases().get(0).id;
            profile.addCreatedUser("user", "secret", "localhost",
                    List.of(new PostgresProfile.UserGrant(id, "CONNECT")));
            profile.addCreatedDatabase("Ledger", "", "");
            profile.addCreatedDatabase("ledger", "", "");

            PostgresProfile loaded = PostgresProfile.loadExisting("profile");
            assertEquals(2, loaded.getCreatedDatabases().size());
            assertEquals(id, loaded.getCreatedDatabases().get(0).id);
            assertEquals("owner", loaded.getCreatedDatabases().get(0).user);
            assertEquals(id, loaded.getCreatedUsers().get(0).grants.get(0).databaseId);
            var linked = DatabaseConfigurationUtils.loadProfile(null, "PostgreSQL", "profile");
            assertEquals("user", linked.databases.get(0).users.get(0).username);
        }
    }

    @Test
    void updatingRolePreservesIdAndCaseDistinctRoles(@TempDir Path root) throws Exception {
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            PostgresProfile profile = new PostgresProfile("profile");
            profile.addCreatedUser("Alice", "first", "localhost", List.of());
            String id = profile.getCreatedUsers().get(0).id;
            profile.addCreatedUser("alice", "other", "localhost", List.of());
            profile.addCreatedUser("Alice", "updated", "localhost", List.of());

            PostgresProfile loaded = PostgresProfile.loadExisting("profile");
            assertEquals(2, loaded.getCreatedUsers().size());
            assertEquals(id, loaded.getCreatedUsers().get(0).id);
            assertEquals("updated", loaded.getCreatedUsers().get(0).password);
            assertEquals("other", loaded.getCreatedUsers().get(1).password);
        }
    }
}
