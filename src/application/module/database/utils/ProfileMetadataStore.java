package application.module.database.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * In-process profile-metadata write coordinator shared by every
 * application-managed MariaDB read-modify-write path (the
 * {@code MariadbProfile} model and the generic server-database profile
 * wizard).
 * <p>
 * Guarantees (redesign plan §5.3):
 * <ul>
 * <li>in-process mutations are serialized per canonical profile-metadata
 * file, so concurrent writer instances in the same process never interleave;</li>
 * <li>a read-modify-write re-reads the current document, merges only the
 * intended changes, re-checks for an external modification and replaces the
 * file atomically — a changed source is rejected with
 * {@link ProfileMetadataConflictException} instead of being overwritten;</li>
 * <li>when the file system cannot guarantee an atomic replacement the write
 * fails closed (original file intact, the operation's own temporary file
 * cleaned) — there is no silent non-atomic fallback;</li>
 * <li>a new metadata file is created owner-only, and an update preserves the
 * target file's existing POSIX permissions and/or ACL; an unreadable or
 * unsupported security view fails closed.</li>
 * </ul>
 * <p>
 * Ownership note: this coordinator covers cooperating application threads in
 * the same JVM. Cross-process exclusion of the managed database roots is
 * established at startup by the process-ownership lock
 * ({@code application.launcher.ProcessOwnership}); a non-cooperating external
 * editor can still modify a file between the revision check and the
 * replacement — the pre-save re-check narrows that window but cannot close it.
 * </p>
 * <p>
 * Thread-safety: all methods are safe to call from any thread; the lock is
 * held only for the short metadata transaction (never across dialogs or
 * server calls).
 * </p>
 */
public final class ProfileMetadataStore {

    private static final Logger LOG = LoggerFactory.getLogger(ProfileMetadataStore.class);

    /** Pretty-printing writer for the profile metadata (the same style the profile classes use). */
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();

    /** Prefix of the temporary replacement file (kept in the same directory as the target). */
    private static final String TEMP_PREFIX = ".profile-";

    /** Suffix of the temporary replacement file (hidden on Windows, dot-file on POSIX). */
    private static final String TEMP_SUFFIX = ".tmp";

    /** Owner-only POSIX permission set applied to the replacement before any secret bytes are written. */
    private static final EnumSet<PosixFilePermission> OWNER_ONLY =
            EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);

    /** Per-canonical-path in-process write locks (bounded by the number of profiles; never evicted). */
    private static final Map<String, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    private ProfileMetadataStore() {
    }

    /**
     * Reads and validates an existing profile metadata document. This is a
     * pure read: it never creates, rewrites or repairs the file.
     *
     * @param file the profile metadata file (must not be null)
     * @return the parsed JSON object (never null)
     * @throws IOException if the file does not exist, is unreadable or is not
     *                     a valid JSON object
     */
    public static JsonObject read(Path file) throws IOException {
        if (file == null) {
            throw new IllegalArgumentException("file must not be null");
        }
        return parse(file, Files.readAllBytes(file)); // missing file → FileNotFoundException
    }

    /**
     * Atomically creates the metadata file with the given document.
     *
     * @param file     the profile metadata file (must not be null)
     * @param document the JSON document to write (must not be null)
     * @throws java.nio.file.FileAlreadyExistsException if the file already
     *         exists (an unexpected existing file is surfaced, never silently
     *         replaced)
     * @throws IOException if the file cannot be created
     */
    public static void createIfAbsent(Path file, JsonObject document) throws IOException {
        if (file == null || document == null) {
            throw new IllegalArgumentException("file and document must not be null");
        }
        ReentrantLock lock = lockFor(file);
        lock.lock();
        try {
            if (fileExists(file)) {
                throw new java.nio.file.FileAlreadyExistsException(file.toString());
            }
            replaceAtomically(file, document, false);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Serialized read-modify-write of a profile metadata file: re-reads the
     * current document (an empty object when the file does not exist yet),
     * applies the mutator to merge the intended changes, re-checks that the
     * file was not modified externally in between, and replaces it
     * atomically.
     * <p>
     * The mutator receives a live copy of the current document and must
     * return the complete document to commit — fields already present in the
     * file that the mutator leaves untouched are preserved.
     * </p>
     *
     * @param file    the profile metadata file (must not be null)
     * @param mutator the merge function (must not be null or return null)
     * @return the committed JSON document
     * @throws ProfileMetadataConflictException if the file changed after the
     *         read and before the commit (the original is left intact)
     * @throws IOException if the file cannot be read or replaced
     */
    public static JsonObject update(Path file, Function<JsonObject, JsonObject> mutator) throws IOException {
        return update(file, java.util.Collections.emptyMap(), mutator);
    }

    /**
     * Updates only if the specified fields still have their previously read values.
     * A null expected value means the field was absent.
     */
    public static JsonObject update(Path file, Map<String, com.google.gson.JsonElement> expectedFields,
            Function<JsonObject, JsonObject> mutator) throws IOException {
        if (file == null || mutator == null) {
            throw new IllegalArgumentException("file and mutator must not be null");
        }
        if (expectedFields == null) {
            throw new IllegalArgumentException("expectedFields must not be null");
        }
        ReentrantLock lock = lockFor(file);
        lock.lock();
        try {
            byte[] before = readFileOrNull(file);
            JsonObject current = before == null ? new JsonObject() : parse(file, before);
            for (Map.Entry<String, com.google.gson.JsonElement> expected : expectedFields.entrySet()) {
                if (!java.util.Objects.equals(expected.getValue(), current.get(expected.getKey()))) {
                    throw new ProfileMetadataConflictException(file);
                }
            }
            JsonObject committed = mutator.apply(current);
            if (committed == null) {
                throw new IllegalStateException("The metadata mutator returned null; refusing to write empty metadata for "
                        + file);
            }
            byte[] after = readFileOrNull(file);
            if (before == null ? after != null : !Arrays.equals(before, after)) {
                throw new ProfileMetadataConflictException(file);
            }
            replaceAtomically(file, committed, before != null);
            return committed;
        } finally {
            lock.unlock();
        }
    }

    // ── internals ────────────────────────────────────────────────────────────

    private static ReentrantLock lockFor(Path file) {
        String key = file.toAbsolutePath().normalize().toString();
        return LOCKS.computeIfAbsent(key, k -> new ReentrantLock());
    }

    private static byte[] readFileOrNull(Path file) throws IOException {
        try {
            return Files.readAllBytes(file);
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    private static boolean fileExists(Path file) throws IOException {
        try {
            Files.readAttributes(file, BasicFileAttributes.class);
            return true;
        } catch (NoSuchFileException missing) {
            return false;
        }
    }

    private static JsonObject parse(Path file, byte[] bytes) throws IOException {
        try {
            JsonObject json = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            if (json == null) {
                throw new IOException("Empty or non-object profile metadata: " + file);
            }
            return json;
        } catch (RuntimeException parseError) {
            throw new IOException("Invalid profile metadata: " + file, parseError);
        }
    }

    /**
     * Prepares the replacement in the target directory with the given
     * permissions/ACL before writing any secret-bearing bytes, flushes to disk and
     * performs an atomic replacement. On any failure the original file stays
     * intact and only this operation's temporary file is removed (fail closed
     * — never a non-atomic fallback).
     *
     * @param targetExists whether the operation is replacing an existing target
     */
    private static void replaceAtomically(Path file, JsonObject document, boolean targetExists) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        if (dir != null) {
            Files.createDirectories(dir);
        }
        FileSecurity security = captureSecurity(file, targetExists);
        Path temp = Files.createTempFile(dir, TEMP_PREFIX, TEMP_SUFFIX);
        try {
            applySecurity(temp, security, targetExists);
            writeFully(temp, GSON.toJson(document).getBytes(StandardCharsets.UTF_8));
            moveAtomically(temp, file);
        } catch (IOException | RuntimeException ex) {
            cleanupTemp(temp);
            throw ex;
        }
    }

    /**
     * Captures the target's security attributes. Unsupported protection or an
     * attribute-read failure is an error, not permission to fall back to a
     * broader/default ACL (redesign plan §5.3).
     */
    private static FileSecurity captureSecurity(Path file, boolean targetExists) throws IOException {
        PosixFileAttributeView posixView = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        EnumSet<PosixFilePermission> permissions = null;
        if (posixView != null && targetExists) {
            try {
                PosixFileAttributes attributes = posixView.readAttributes();
                permissions = EnumSet.noneOf(PosixFilePermission.class);
                permissions.addAll(attributes.permissions());
            } catch (IOException | RuntimeException e) {
                throw new IOException("Could not read the existing POSIX permissions for " + file, e);
            }
        }

        AclFileAttributeView aclView = Files.getFileAttributeView(file, AclFileAttributeView.class);
        List<AclEntry> acl = null;
        UserPrincipal owner = null;
        if (aclView != null && targetExists) {
            try {
                acl = List.copyOf(aclView.getAcl());
                owner = aclView.getOwner();
            } catch (IOException | RuntimeException e) {
                throw new IOException("Could not read the existing ACL for " + file, e);
            }
        }
        if (posixView == null && aclView == null) {
            throw new IOException("Cannot verify restrictive file permissions or ACLs for " + file);
        }
        return new FileSecurity(posixView != null, permissions, aclView != null, acl, owner);
    }

    /**
     * Applies security attributes before any secret-bearing bytes are written.
     * New files are restricted to their owner; updates preserve the original
     * permissions and ACL.
     */
    private static void applySecurity(Path temp, FileSecurity security, boolean targetExists) throws IOException {
        if (security.posixSupported) {
            if (Files.getFileAttributeView(temp, PosixFileAttributeView.class) == null) {
                throw new IOException("POSIX permission support disappeared while preparing " + temp);
            }
            Files.setPosixFilePermissions(temp,
                    targetExists ? security.posixPermissions : OWNER_ONLY);
        }
        if (security.aclSupported) {
            AclFileAttributeView tempView = Files.getFileAttributeView(temp, AclFileAttributeView.class);
            if (tempView == null) {
                throw new IOException("ACL support disappeared while preparing " + temp);
            }
            if (targetExists) {
                if (security.acl == null || security.owner == null) {
                    throw new IOException("Could not preserve the existing ACL for " + temp);
                }
                if (!security.owner.equals(tempView.getOwner())) {
                    tempView.setOwner(security.owner);
                }
                tempView.setAcl(security.acl);
            } else if (!security.posixSupported) {
                tempView.setAcl(ownerOnlyAcl(tempView.getOwner()));
            }
        }
    }

    private static List<AclEntry> ownerOnlyAcl(UserPrincipal owner) {
        AclEntry entry = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .setFlags(EnumSet.noneOf(AclEntryFlag.class))
                .build();
        return List.of(entry);
    }

    private record FileSecurity(boolean posixSupported, EnumSet<PosixFilePermission> posixPermissions,
            boolean aclSupported, List<AclEntry> acl, UserPrincipal owner) {
    }

    private static void writeFully(Path temp, byte[] bytes) throws IOException {
        try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
            out.write(bytes);
            out.flush();
            out.getFD().sync();
        }
    }

    private static void moveAtomically(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            throw new IOException("Atomic replacement of " + target
                    + " is not supported by this file system — the original profile metadata was left intact.", e);
        } catch (IOException e) {
            throw new IOException("Could not atomically replace " + target
                    + " (check that the file is not read-only or locked) — the original profile metadata was left intact.",
                    e);
        }
    }

    private static void cleanupTemp(Path temp) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            LOG.warn("Could not clean up the temporary metadata file {}", temp, e);
        }
    }
}