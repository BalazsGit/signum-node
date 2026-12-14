package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MariadbProfileSelectiveConfigTest {
    @Test
    void removingUsersPersistsLastRemovalAndRollsBackOnFailure() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
            profile.setStep1Completed(true);
            profile.setStep2Completed(true);
            profile.setStep3Completed(true);
            profile.addCreatedUser("node", "pw1", "localhost", List.of());
            profile.addCreatedUser("node", "pw2", "%", List.of());
            String first = profile.getCreatedUsers().get(0).id;
            String second = profile.getCreatedUsers().get(1).id;
            profile.removeUser(first);
            assertEquals("%", new MariadbProfile("test").getCreatedUsers().get(0).host);
            assertTrue(profile.isReady());
            doThrow(new IOException("write failed")).when(profile).saveToProfileJson(anyMap());
            assertThrows(IOException.class, () -> profile.removeUser(second));
            assertEquals(1, profile.getCreatedUsers().size());
            assertTrue(profile.isStep3Completed());
            assertTrue(profile.isReady());
            doCallRealMethod().when(profile).saveToProfileJson(anyMap());
            profile.removeUser(second);
            MariadbProfile reloaded = new MariadbProfile("test");
            assertTrue(reloaded.getCreatedUsers().isEmpty());
            assertFalse(reloaded.isStep3Completed());
            assertFalse(reloaded.isReady());
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void updatingUserGrantsPreservesIdentityAndPersistsOrRollsBackOnFailure() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
            profile.addCreatedUser("node", "secret", "localhost",
                    List.of(new MariadbProfile.UserGrant("database-id", "SELECT")));
            String id = profile.getCreatedUsers().get(0).id;
            profile.updateUserGrants("node", "localhost",
                    List.of(new MariadbProfile.UserGrant("database-id", "INSERT")));
            MariadbProfile reloaded = new MariadbProfile("test");
            assertEquals(id, reloaded.getCreatedUsers().get(0).id);
            assertEquals("secret", reloaded.getCreatedUsers().get(0).password);
            assertEquals("INSERT", reloaded.getCreatedUsers().get(0).grants.get(0).permissions);
            doThrow(new IOException("write failed")).when(profile).saveToProfileJson(anyMap());
            assertThrows(IOException.class, () -> profile.updateUserGrants("node", "localhost",
                    List.of(new MariadbProfile.UserGrant("database-id", "UPDATE"))));
            assertEquals("INSERT", profile.getCreatedUsers().get(0).grants.get(0).permissions);
            assertEquals("INSERT", new MariadbProfile("test").getCreatedUsers().get(0).grants.get(0).permissions);
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void insertsMissingSectionAndPreservesExistingContent() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = MariadbProfile.forInstallation("test");
            Files.createDirectories(profile.getConfigPath().getParent());
            Files.writeString(profile.getConfigPath(), "[client]\nport=9999 # keep");
            profile.updateConfigFileValues(Map.of("port", "4406"));
            assertEquals("[client]\nport=9999 # keep\n[mysqld]\nport=4406\n",
                    Files.readString(profile.getConfigPath()));
            assertEquals("4406", profile.readConfigFileValues().get("port"));
            assertTrue(profile.isKeyInConfigFile("port"));
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void updatesDuplicatesAndSelectedFlagsWithoutTouchingOtherDirectives() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = MariadbProfile.forInstallation("test");
            Files.createDirectories(profile.getConfigPath().getParent());
            String original = "[mysqld]\nport=3306 # first\nskip-networking # standalone=flag\n"
                    + "!includedir /etc/mysql/conf.d\n[mysqld]\nport=3307 ; second\n[client]\nport=22\n";
            Files.writeString(profile.getConfigPath(), original);
            Map<String, String> updates = new LinkedHashMap<>();
            updates.put("port", "4406");
            updates.put("skip-networking", "1");
            updates.put("max_connections", "150");
            profile.updateConfigFileValues(updates);
            assertEquals("[mysqld]\nport=4406 # first\nskip-networking=1 # standalone=flag\n"
                    + "!includedir /etc/mysql/conf.d\nmax_connections=150\n"
                    + "[mysqld]\nport=4406 ; second\n[client]\nport=22\n",
                    Files.readString(profile.getConfigPath()));
            assertEquals("4406", profile.readConfigFileValues().get("port"));
            assertTrue(profile.isKeyInConfigFile("skip-networking"));
            assertTrue(profile.isKeyInConfigFile("max_connections"));
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void handlesBomAndEmptyValueWithComment() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = MariadbProfile.forInstallation("test");
            Files.createDirectories(profile.getConfigPath().getParent());
            Files.writeString(profile.getConfigPath(), "\uFEFF[mysqld]\nport= # keep\n");
            profile.updateConfigFileValues(Map.of("port", "4406"));
            assertEquals("\uFEFF[mysqld]\nport= 4406 # keep\n", Files.readString(profile.getConfigPath()));
            assertEquals("4406", profile.readConfigFileValues().get("port"));
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void invalidInputAndUnavailablePathDoNotAlterExistingFile() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
            Files.createDirectories(profile.getConfigPath().getParent());
            Path config = profile.getConfigPath();
            Files.writeString(config, "[mysqld]\nport=3306\n");
            assertThrows(IOException.class, () -> profile.updateConfigFileValues(Map.of("port", "4\nattack=1")));
            assertEquals("[mysqld]\nport=3306\n", Files.readString(config));
            assertFalse(profile.isKeyInConfigFile("port"));
            IOException comment = assertThrows(IOException.class,
                    () -> profile.updateConfigFileValues(Map.of("port", "foo # bar")));
            assertTrue(comment.getMessage().contains("quote the value"));
            assertEquals("[mysqld]\nport=3306\n", Files.readString(config));
            doReturn(null).when(profile).getConfigPath();
            assertThrows(IOException.class, () -> profile.updateConfigFileValues(Map.of("port", "4406")));
            assertEquals("[mysqld]\nport=3306\n", Files.readString(config));
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void wizardInitializationPreservesFileAndWritesAllCurrentValues() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS);
                MockedStatic<DatabaseConfigurationUtils> database =
                        mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            database.when(() -> DatabaseConfigurationUtils.executeExternalProcess(anyList(), any(),
                    eq("MariaDB Init"), any())).thenAnswer(invocation -> null);
            MariadbProfile profile = MariadbProfile.forInstallation("test");
            profile.setStep1Completed(true);
            profile.getConfiguration().put("port", "4406");
            profile.addVisibleProperty("max_connections", "150");
            Files.createDirectories(profile.getConfigPath().getParent());
            String original = "# header\n[client]\nport=9999\n[mysqld]\n"
                    + "skip-networking # flag\nport=3306 # keep\n[other]\nfoo=bar\n";
            Files.writeString(profile.getConfigPath(), original);
            Files.createDirectories(profile.getInstallExecutablePath().getParent());
            Files.writeString(profile.getInstallExecutablePath(), "");
            profile.initializeInstancePreservingConfig(mock(DatabaseConfigurationUtils.ProgressListener.class));
            String actual = Files.readString(profile.getConfigPath());
            assertEquals(original.replace("port=3306 # keep\n",
                    "port=4406 # keep\ndatadir=\"./data\"\nmax_connections=150\n"), actual);
            assertTrue(profile.isStep2Completed());
            assertTrue(profile.isKeyInConfigFile("skip-networking"));
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void selectiveReplacementPreservesExistingPosixPermissions() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = MariadbProfile.forInstallation("test");
            Files.createDirectories(profile.getConfigPath().getParent());
            Assumptions.assumeTrue(Files.getFileStore(root).supportsFileAttributeView("posix"));
            Path config = profile.getConfigPath();
            Files.writeString(config, "[mysqld]\nport=3306\n");
            var permissions = EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.GROUP_READ, PosixFilePermission.OTHERS_READ);
            Files.setPosixFilePermissions(config, permissions);
            PosixFileAttributes before = Files.readAttributes(config, PosixFileAttributes.class);
            profile.updateConfigFileValues(Map.of("port", "4406"));
            PosixFileAttributes after = Files.readAttributes(config, PosixFileAttributes.class);
            assertEquals(permissions, after.permissions());
            assertEquals(before.owner(), after.owner());
            assertEquals(before.group(), after.group());
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void selectiveReplacementPreservesExistingAcl() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = MariadbProfile.forInstallation("test");
            Files.createDirectories(profile.getConfigPath().getParent());
            Assumptions.assumeTrue(Files.getFileStore(root).supportsFileAttributeView("acl"));
            Path config = profile.getConfigPath();
            Files.writeString(config, "[mysqld]\nport=3306\n");
            AclFileAttributeView view = Files.getFileAttributeView(config, AclFileAttributeView.class);
            var owner = view.getOwner();
            AclEntry ownerAccess = AclEntry.newBuilder().setType(AclEntryType.ALLOW)
                    .setPrincipal(owner).setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
            view.setAcl(List.of(ownerAccess));
            List<AclEntry> expected = view.getAcl();
            profile.updateConfigFileValues(Map.of("port", "4406"));
            AclFileAttributeView updated = Files.getFileAttributeView(config, AclFileAttributeView.class);
            assertEquals(expected, updated.getAcl());
            assertEquals(owner, updated.getOwner());
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void initializationWriteFailureIsReportedWithoutChangingFile() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
            Files.createDirectories(profile.getConfigPath().getParent());
            String original = "# keep\n[mysqld]\nport=3306\n";
            Files.writeString(profile.getConfigPath(), original);
            doThrow(new IOException("write denied")).when(profile).updateConfigFileValues(anyMap());
            IOException error = assertThrows(IOException.class, () -> profile.initializeInstancePreservingConfig(
                    mock(DatabaseConfigurationUtils.ProgressListener.class)));
            assertEquals("write denied", error.getMessage());
            assertEquals(original, Files.readString(profile.getConfigPath()));
            assertFalse(profile.isStep2Completed());
        } finally {
            deleteRoot(root);
        }
    }

    @Test
    void legacyInitializationStillUsesLegacyWriter() throws Exception {
        Path root = Path.of("build", "mariadb-profile-test", UUID.randomUUID().toString()).toAbsolutePath();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
            assertThrows(IOException.class, () -> profile.initializeInstance(
                    mock(DatabaseConfigurationUtils.ProgressListener.class)));
            verify(profile).writeConfigFile();
            verify(profile, never()).updateConfigFileValues(anyMap());
        } finally {
            deleteRoot(root);
        }
    }

    private static void deleteRoot(Path root) throws IOException {
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
