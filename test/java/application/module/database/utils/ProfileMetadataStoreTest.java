package application.module.database.utils;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Assumptions;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Behavioral tests for the {@link ProfileMetadataStore} in-process write
 * coordinator (redesign plan §5.3): serialization per profile, preservation of
 * unrelated fields, conflict rejection, fail-closed atomic replacement and
 * credential handling. All cases use isolated temporary directories and never
 * touch a real developer profile.
 */
@DisplayName("ProfileMetadataStore (in-process profile-metadata write coordinator)")
class ProfileMetadataStoreTest {

    @Test
    @DisplayName("read parses the document and never rewrites it")
    void readIsPure(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        byte[] before = "{\"profileName\":\"r\",\"adminPassword\":\"s3cret\"}".getBytes();
        Files.write(file, before);

        JsonObject json = ProfileMetadataStore.read(file);

        assertEquals("r", json.get("profileName").getAsString());
        assertArrayEquals(before, Files.readAllBytes(file), "a read must not rewrite the file");
    }

    @Test
    @DisplayName("read of an absent file is reported, not defaulted")
    void readOfAbsentFileThrows(@TempDir Path dir) {
        assertThrows(NoSuchFileException.class, () -> ProfileMetadataStore.read(dir.resolve("missing.json")));
    }

    @Test
    @DisplayName("createIfAbsent writes the document and refuses to replace an existing file")
    void createIfAbsent(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        JsonObject doc = new JsonObject();
        doc.addProperty("adminPassword", "s3cret");

        ProfileMetadataStore.createIfAbsent(file, doc);
        assertTrue(Files.isRegularFile(file));
        assertEquals("s3cret", JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                .get("adminPassword").getAsString());

        // An unexpected existing file is surfaced, never silently overwritten.
        JsonObject other = new JsonObject();
        other.addProperty("profileName", "attacker");
        assertThrows(java.nio.file.FileAlreadyExistsException.class,
                () -> ProfileMetadataStore.createIfAbsent(file, other));
        assertNull(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("profileName"),
                "the pre-existing file must remain untouched");
    }

    @Test
    @DisplayName("update merges intended changes and preserves unrelated fields")
    void updatePreservesUnrelatedFields(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{\"loggingProfile\":\"legacy\",\"instanceInitialized\":false}");

        JsonObject committed = ProfileMetadataStore.update(file, current -> {
            current.addProperty("installedVersion", "11.4");
            return current;
        });

        assertEquals("legacy", committed.get("loggingProfile").getAsString());
        JsonObject onDisk = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertEquals("legacy", onDisk.get("loggingProfile").getAsString(), "unrelated field preserved on disk");
        assertEquals("11.4", onDisk.get("installedVersion").getAsString());
        assertEquals(false, onDisk.get("instanceInitialized").getAsBoolean(), "untouched field keeps its value");
    }

    @Test
    void updatePreservesNullValuesInCommittedMetadata(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{\"unrelated\":null,\"nested\":{\"value\":null}}");
        JsonObject committed = ProfileMetadataStore.update(file, current -> {
            current.add("installedVersion", com.google.gson.JsonNull.INSTANCE);
            return current;
        });
        assertEquals(committed, ProfileMetadataStore.read(file));
        assertTrue(committed.get("unrelated").isJsonNull());
        assertTrue(committed.getAsJsonObject("nested").get("value").isJsonNull());
        assertTrue(committed.get("installedVersion").isJsonNull());
    }

    @Test
    @DisplayName("update creates the file when it does not exist yet")
    void updateCreatesMissingFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        assertFalse(Files.exists(file));
        JsonObject committed = ProfileMetadataStore.update(file, current -> {
            current.addProperty("profileName", "fresh");
            return current;
        });
        assertEquals("fresh", committed.get("profileName").getAsString());
        assertTrue(Files.isRegularFile(file));
    }

    @Test
    void createdMetadataIsOwnerOnlyOnPosix(@TempDir Path dir) throws IOException {
        Assumptions.assumeTrue(Files.getFileAttributeView(dir, PosixFileAttributeView.class) != null);
        Path file = dir.resolve("profile.json");
        ProfileMetadataStore.createIfAbsent(file, new JsonObject());
        assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                Files.getPosixFilePermissions(file));
    }

    @Test
    void updatePreservesOriginalPosixPermissions(@TempDir Path dir) throws IOException {
        Assumptions.assumeTrue(Files.getFileAttributeView(dir, PosixFileAttributeView.class) != null);
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{\"a\":1}");
        // A non-default, user-chosen permission set (0640): an update must keep it
        // rather than impose the owner-only default (redesign plan §5.3).
        Set<PosixFilePermission> original = Set.of(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.GROUP_READ);
        Files.setPosixFilePermissions(file, original);

        ProfileMetadataStore.update(file, current -> {
            current.addProperty("b", 2);
            return current;
        });

        assertEquals(original, Files.getPosixFilePermissions(file),
                "an update must preserve the original file's permissions");
        assertEquals(2, JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("b").getAsInt(),
                "the update itself must still be committed");
    }

    @Test
    void updatePreservesOriginalAcl(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        AclFileAttributeView view = Files.getFileAttributeView(file, AclFileAttributeView.class);
        Assumptions.assumeTrue(view != null, "ACL attribute view is unavailable");
        Files.writeString(file, "{\"a\":1}");
        List<AclEntry> original = view.getAcl();

        ProfileMetadataStore.update(file, current -> {
            current.addProperty("b", 2);
            return current;
        });

        assertEquals(original,
                Files.getFileAttributeView(file, AclFileAttributeView.class).getAcl());
    }

    @Test
    void createdMetadataIsOwnerOnlyOnAclFileSystems(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        AclFileAttributeView view = Files.getFileAttributeView(file, AclFileAttributeView.class);
        Assumptions.assumeTrue(view != null, "ACL attribute view is unavailable");

        ProfileMetadataStore.createIfAbsent(file, new JsonObject());

        AclFileAttributeView writtenView = Files.getFileAttributeView(file, AclFileAttributeView.class);
        List<AclEntry> acl = writtenView.getAcl();
        assertEquals(1, acl.size(), "new metadata has one explicit owner ACE");
        assertEquals(writtenView.getOwner(), acl.get(0).principal());
    }

    @Test
    void failedPosixRestrictionLeavesOriginalIntact(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{\"original\":true}");
        PosixFileAttributes attributes = mock(PosixFileAttributes.class);
        when(attributes.permissions()).thenReturn(Set.of(PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE));
        PosixFileAttributeView view = mock(PosixFileAttributeView.class);
        when(view.readAttributes()).thenReturn(attributes);
        try (MockedStatic<Files> files = mockStatic(Files.class, CALLS_REAL_METHODS)) {
            files.when(() -> Files.getFileAttributeView(any(Path.class), eq(PosixFileAttributeView.class)))
                    .thenReturn(view);
            files.when(() -> Files.setPosixFilePermissions(any(Path.class), any()))
                    .thenThrow(new IOException("permissions unavailable"));
            IOException error = assertThrows(IOException.class, () -> ProfileMetadataStore.update(file, current -> {
                current.addProperty("adminPassword", "secret");
                return current;
            }));
            assertEquals("permissions unavailable", error.getMessage());
        }
        assertEquals("{\"original\":true}", Files.readString(file));
        try (var entries = Files.list(dir)) {
            assertFalse(entries.anyMatch(path -> path.getFileName().toString().startsWith(".profile-")));
        }
    }

    @Test
    void unreadableExistingPermissionsFailClosed(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{\"original\":true}");
        PosixFileAttributeView view = mock(PosixFileAttributeView.class);
        when(view.readAttributes()).thenThrow(new IOException("permissions unavailable"));
        try (MockedStatic<Files> files = mockStatic(Files.class, CALLS_REAL_METHODS)) {
            files.when(() -> Files.getFileAttributeView(any(Path.class), eq(PosixFileAttributeView.class)))
                    .thenReturn(view);
            IOException error = assertThrows(IOException.class, () -> ProfileMetadataStore.update(file, current -> {
                current.addProperty("adminPassword", "secret");
                return current;
            }));
            assertTrue(error.getMessage().contains("Could not read the existing POSIX permissions"));
        }
        assertEquals("{\"original\":true}", Files.readString(file));
        try (var entries = Files.list(dir)) {
            assertFalse(entries.anyMatch(path -> path.getFileName().toString().startsWith(".profile-")));
        }
    }

    @Test
    @DisplayName("update rejects a file that changed after the read (conflict)")
    void updateRejectsConcurrentExternalChange(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{\"a\":1}");

        ProfileMetadataConflictException error = assertThrows(ProfileMetadataConflictException.class,
                () -> ProfileMetadataStore.update(file, current -> {
                    // Simulate an external editor rewriting the file between read and commit.
                    try {
                        Files.writeString(file, "{\"a\":2,\"external\":true}");
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    current.addProperty("a", 99);
                    return current;
                }));
        assertTrue(error.getMessage().contains("changed"));

        JsonObject onDisk = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertEquals(2, onDisk.get("a").getAsInt(), "the externally changed value must win");
        assertTrue(onDisk.has("external"));
    }

    @Test
    @DisplayName("update fails closed when the atomic move is blocked (original intact, no temp left)")
    void updateFailClosedOnBlockedMove(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{\"original\":true}");
        // Make the target read-only so the atomic replacement cannot replace it.
        assertTrue(file.toFile().setReadOnly());

        IOException error = assertThrows(IOException.class,
                () -> ProfileMetadataStore.update(file, current -> {
                    current.addProperty("hacked", true);
                    return current;
                }));
        assertTrue(error.getMessage().contains("intact"), "the failure must be actionable: " + error.getMessage());

        // The original file is untouched and no temporary file was leaked.
        assertTrue(JsonParser.parseString(Files.readString(file)).getAsJsonObject().has("original"));
        try (var stream = Files.list(dir)) {
            assertFalse(stream.anyMatch(p -> p.getFileName().toString().startsWith(".profile-")),
                    "no temporary replacement file may be left behind");
        }
    }

    @Test
    @DisplayName("concurrent in-process writers to the same profile never lose an update")
    void concurrentWritersDoNotLoseUpdates(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{}");
        int writers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(writers);
        AtomicInteger failures = new AtomicInteger();
        try {
            for (int i = 0; i < writers; i++) {
                final int id = i;
                pool.submit(() -> {
                    try {
                        start.await();
                        ProfileMetadataStore.update(file, current -> {
                            current.addProperty("writer_" + id, id);
                            return current;
                        });
                    } catch (Exception e) {
                        failures.incrementAndGet();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(20, TimeUnit.SECONDS));
            assertEquals(0, failures.get(), "no writer should have failed");
            JsonObject onDisk = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            for (int i = 0; i < writers; i++) {
                assertTrue(onDisk.has("writer_" + i), "writer " + i + " update must not be lost");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("two writer instances in the same process serialize on the same canonical path")
    void twoInstancesSerializeOnSamePath(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{\"base\":\"keep\"}");
        assertDoesNotThrow(() -> {
            ProfileMetadataStore.update(file, c -> {
                c.addProperty("first", true);
                return c;
            });
            ProfileMetadataStore.update(file, c -> {
                c.addProperty("second", true);
                return c;
            });
        });
        JsonObject onDisk = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertEquals("keep", onDisk.get("base").getAsString());
        assertTrue(onDisk.get("first").getAsBoolean());
        assertTrue(onDisk.get("second").getAsBoolean(), "the second writer's change must survive");
    }

    @Test
    @DisplayName("a null mutator result is refused without writing")
    void nullMutatorResultRefused(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, "{}");
        assertThrows(IllegalStateException.class, () -> ProfileMetadataStore.update(file, current -> null));
        assertEquals("{}", Files.readString(file).trim(), "the file must remain untouched");
    }
}