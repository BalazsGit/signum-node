package application.module.database.utils;

import application.module.database.profile.MariadbProfile;
import application.utils.io.PathUtils;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class DatabaseConfigurationUtilsProfileLoadTest {
    @Test
    void metadataSnapshotRequiresProfileNameAndDocument() {
        assertThrows(IllegalArgumentException.class,
                () -> MariadbProfile.fromMetadataSnapshot(null, new JsonObject()));
        assertThrows(IllegalArgumentException.class,
                () -> MariadbProfile.fromMetadataSnapshot(" ", new JsonObject()));
        assertThrows(IllegalArgumentException.class,
                () -> MariadbProfile.fromMetadataSnapshot("profile", null));
    }

    @Test
    void portableProfileLoadsDatabasesAndOnlyGrantedUsers(@TempDir Path temp) throws Exception {
        String metadata = """
                {
                  "createdDatabases": [
                    {"id":"db1","name":"first"},
                    {"id":"db2","name":"second"}
                  ],
                  "createdUsers": [
                    {"username":"node","password":"one","host":"localhost",
                     "grants":[{"databaseId":"db1","permissions":"SELECT"}]},
                    {"username":"admin","password":"two","host":"%",
                     "grants":[{"databaseId":"global","permissions":"ALL"}]}
                  ]
                }
                """;
        Path file = writeProfile(temp, "valid", metadata);
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp)) {
            DatabaseConfigurationUtils.DbProfile profile =
                    DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "valid");
            assertNotNull(profile);
            assertEquals(2, profile.databases.size());
            assertEquals("jdbc:mariadb://127.0.0.1:3306/first", profile.databases.get(0).url);
            assertEquals(2, profile.databases.get(0).users.size());
            assertEquals("node", profile.databases.get(0).users.get(0).username);
            assertEquals("localhost", profile.databases.get(0).users.get(0).host);
            assertEquals(1, profile.databases.get(1).users.size());
            assertEquals("admin", profile.databases.get(1).users.get(0).username);
            assertEquals(metadata, Files.readString(file));
        }
    }

    @Test
    void portableProfileListsUsersGrantedByDatabaseName(@TempDir Path temp) throws Exception {
        // The provisioning service persists the grant's databaseId as the database NAME
        // (not the DB id), so a user granted on "first" by name must still be listed for
        // that instance — the form the Node Configuration panel actually reads.
        String metadata = """
                {
                  "createdDatabases": [
                    {"id":"db1","name":"first"},
                    {"id":"db2","name":"second"}
                  ],
                  "createdUsers": [
                    {"username":"node","password":"one","host":"localhost",
                     "grants":[{"databaseId":"first","permissions":"SELECT"}]},
                    {"username":"admin","password":"two","host":"%",
                     "grants":[{"databaseId":"first","permissions":"ALL"},
                                {"databaseId":"global","permissions":"ALL"}]}
                  ]
                }
                """;
        Path file = writeProfile(temp, "byname", metadata);
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp)) {
            DatabaseConfigurationUtils.DbProfile profile =
                    DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "byname");
            assertNotNull(profile);
            assertEquals(2, profile.databases.size());
            // "node" is granted on "first" BY NAME: listed on the first instance, absent
            // from the second.
            assertEquals(2, profile.databases.get(0).users.size());
            assertEquals("node", profile.databases.get(0).users.get(0).username);
            assertEquals(1, profile.databases.get(1).users.size());
            assertEquals("admin", profile.databases.get(1).users.get(0).username);
            // "admin" holds both a "first" name grant and a global grant: the global grant
            // lists it on every instance, and the two matching grants collapse to one entry.
            assertEquals("admin", profile.databases.get(0).users.get(1).username);
            assertEquals(metadata, Files.readString(file));
        }
    }

    @Test
    void invalidPortableMetadataDoesNotReturnPartiallyLoadedData(@TempDir Path temp) throws Exception {
        String metadata = """
                {"createdDatabases":[{"id":"db1","name":"first"}],
                 "createdUsers":[{"username":"node","grants":[]}, 5]}
                """;
        Path file = writeProfile(temp, "invalid", metadata);
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp)) {
            assertNull(DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "invalid"));
            assertEquals(metadata, Files.readString(file));
        }
    }

    @Test
    void changedMetadataIsRejectedInsteadOfMixingProfileVersions(@TempDir Path temp) throws Exception {
        Path file = writeProfile(temp, "changing",
                "{\"createdDatabases\":[{\"id\":\"one\",\"name\":\"first\"}]}");
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp);
                MockedStatic<MariadbProfile> profiles = mockStatic(MariadbProfile.class)) {
            profiles.when(() -> MariadbProfile.fromMetadataSnapshot(eq("changing"), any(JsonObject.class)))
                    .thenAnswer(invocation -> {
                        Files.writeString(file,
                                "{\"createdDatabases\":[{\"id\":\"two\",\"name\":\"second\"}]}");
                        return invocation.callRealMethod();
                    });
            assertNull(DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "changing"));
        }
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp)) {
            DatabaseConfigurationUtils.DbProfile reloaded =
                    DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "changing");
            assertNotNull(reloaded);
            assertEquals("second", reloaded.databases.get(0).name);
        }
    }

    @Test
    void validEmptyPortableProfileRemainsAvailable(@TempDir Path temp) throws Exception {
        writeProfile(temp, "empty", "{\"createdDatabases\":[],\"createdUsers\":[]}");
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp)) {
            DatabaseConfigurationUtils.DbProfile profile =
                    DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "empty");
            assertNotNull(profile);
            assertEquals(0, profile.databases.size());
        }
    }

    @Test
    void postgresPortableConnectionsMergeWithGenericConnectionsWithoutChangingMetadata(@TempDir Path temp)
            throws Exception {
        String metadata = """
                {
                  "binaryFolderName":"pgsql",
                  "createdDatabases":[{"id":"db1","name":"first"},{"id":"db2","name":"second"},
                                      {"id":"db3","name":"postgres"}],
                  "createdUsers":[
                    {"username":"node","password":"portable","host":"localhost",
                     "grants":[{"databaseId":"first","permissions":"CONNECT"}]},
                    {"username":"other","password":"secret","host":"localhost",
                     "grants":[{"databaseId":"db2","permissions":"ALL"}]},
                    {"username":"admin","password":"admin-secret","host":"localhost",
                     "grants":[{"databaseId":"global","permissions":"ALL"}]}],
                  "databases":[
                    {"name":"first","url":"jdbc:postgresql://localhost:5544/first",
                     "users":[{"username":"node","password":"generic"}]},
                    {"name":"remote","url":"jdbc:postgresql://remote:5432/remote",
                     "users":[{"username":"remote","password":"remote-secret"}]}]
                }
                """;
        Path root = temp.resolve("PostgreSQL").resolve("profile");
        Files.createDirectories(root.resolve("pgsql").resolve("data"));
        Path file = Files.writeString(root.resolve("profile.json"), metadata);
        Files.writeString(root.resolve("pgsql").resolve("data").resolve("postgresql.conf"), "port = 5544\n");
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp)) {
            var profile = DatabaseConfigurationUtils.loadProfile(null, "PostgreSQL", "profile");
            assertNotNull(profile);
            assertEquals(4, profile.databases.size());
            assertEquals("portable", profile.databases.get(0).users.get(0).password);
            assertEquals("remote-secret", profile.databases.get(1).users.get(0).password);
            assertEquals("jdbc:postgresql://localhost:5544/second", profile.databases.get(2).url);
            assertEquals("other", profile.databases.get(2).users.get(0).username);
            assertEquals(1, profile.databases.get(2).users.size());
            assertEquals("admin", profile.databases.get(3).users.get(0).username);
            assertEquals(metadata, Files.readString(file));
        }
    }

    @Test
    void invalidPostgresPortableMetadataDoesNotReturnPartialGenericConnections(@TempDir Path temp)
            throws Exception {
        Path root = temp.resolve("PostgreSQL").resolve("broken");
        Files.createDirectories(root);
        Files.writeString(root.resolve("profile.json"),
                "{\"databases\":[{\"name\":\"x\",\"url\":\"jdbc:postgresql://localhost/x\"}],"
                        + "\"createdDatabases\":[5]}");
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp)) {
            assertNull(DatabaseConfigurationUtils.loadProfile(null, "PostgreSQL", "broken"));
        }
    }

    @Test
    void missingOrDisappearingMetadataIsNotCreatedOrReportedAsEmpty(@TempDir Path temp) throws Exception {
        Path file = writeProfile(temp, "disappearing", "{\"createdDatabases\":[]}");
        try (MockedStatic<PathUtils> paths = isolatedPaths(temp);
                MockedStatic<MariadbProfile> profiles = mockStatic(MariadbProfile.class)) {
            profiles.when(() -> MariadbProfile.fromMetadataSnapshot(eq("disappearing"), any(JsonObject.class)))
                    .thenAnswer(invocation -> {
                Files.delete(file);
                return mock(MariadbProfile.class);
            });
            assertNull(DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "disappearing"));
            assertFalse(Files.exists(file));
            assertNull(DatabaseConfigurationUtils.loadProfile(null, "MariaDB", "missing"));
            assertFalse(Files.exists(temp.resolve("MariaDB").resolve("missing")));
        }
    }

    private static Path writeProfile(Path root, String name, String content) throws Exception {
        Path directory = root.resolve("MariaDB").resolve(name);
        Files.createDirectories(directory);
        Path file = directory.resolve("profile.json");
        Files.writeString(file, content);
        return file;
    }

    private static MockedStatic<PathUtils> isolatedPaths(Path root) {
        MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
        paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
        return paths;
    }
}
