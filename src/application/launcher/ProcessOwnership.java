package application.launcher;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OS-backed, per-managed-root process ownership for a shared installation.
 * <p>
 * One Signum Node process owns a shared managed root (the configuration root,
 * the database base directory) for its whole lifetime. Ownership is taken by
 * acquiring an exclusive {@link FileLock} on a lock file
 * ({@code <root>/.signum-node/ownership.lock}) inside the root itself: the
 * lock is granted by the operating system, is released automatically when the
 * owning process exits — including on crash or forced kill — and cannot be
 * beaten by PID comparison or clock skew.
 * </p>
 *
 * <h3>Guarantees</h3>
 * <ul>
 *   <li><b>Fail explicit:</b> a second process that asks for the same root
 *       fails fast with an actionable {@link OwnershipAcquisitionException};
 *       no silent fallback, no stale-lock stealing.</li>
 *   <li><b>Never delete:</b> the lock file is never removed by this class —
 *       a leftover lock file is inert (the lock lives in the OS, not in the
 *       file), so deletion would only add a race, never fix a stuck lock.</li>
 *   <li><b>All-or-nothing:</b> acquiring several roots uses a deterministic
 *       (sorted) order and, on any conflict, releases every already-taken root
 *       again — the caller either owns all requested roots or none.</li>
 *   <li><b>Restart handoff:</b> {@link #acquire(Collection, Duration)} retries
 *       until the budget elapses, which lets the replacement process of
 *       {@code Launcher.restart()} wait for the previous owner's shutdown.</li>
 *   <li><b>In-JVM guard:</b> a duplicate acquisition inside the same JVM fails
 *       explicitly on every platform (POSIX file locks are per-process, so the
 *       OS alone cannot catch this on Linux/macOS).</li>
 * </ul>
 *
 * <h3>Not a lock for everything</h3>
 * This coordinates <em>process</em> exclusivity over shared roots; it is not a
 * read/write lock inside a process. Read-only consumers that never mutate the
 * managed roots do not need (and do not take) ownership.
 *
 * @see ManagedRoots
 * @see OwnershipAcquisitionException
 */
public final class ProcessOwnership implements AutoCloseable {

    /** Hidden directory (inside each managed root) that holds the lock file. */
    private static final String LOCK_DIR = ".signum-node";
    /** Lock file name inside {@link #LOCK_DIR}; never deleted by this class. */
    private static final String LOCK_FILE = "ownership.lock";
    /** Pause between retries in wait-mode acquisition. */
    private static final long WAIT_RETRY_PAUSE_MS = 150;

    /**
     * Canonical roots currently held by this JVM. The OS lock already serializes
     * different processes (on Windows/macOS); on POSIX file locks are advisory
     * per <em>process</em>, so a second acquisition inside this JVM would
     * otherwise "succeed" — the guard keeps the fail-explicit contract uniform.
     */
    private static final Map<Path, ProcessOwnership> HELD_BY_JVM = new ConcurrentHashMap<>();

    /** The roots in acquisition (deterministic) order. */
    private final List<Path> canonicalRoots;
    /** The held locks in acquisition order (released in reverse). */
    private final List<OwnedRoot> held;
    private volatile boolean released;

    private ProcessOwnership(List<Path> canonicalRoots, List<OwnedRoot> held) {
        this.canonicalRoots = Collections.unmodifiableList(new ArrayList<>(canonicalRoots));
        this.held = Collections.unmodifiableList(new ArrayList<>(held));
    }

    /**
     * Acquires ownership of every given managed root, failing fast on conflict.
     * <p>
     * Acquisition is all-or-nothing: if any root is already owned, the roots
     * taken so far are released again and the exception is propagated. The call
     * succeeds when — and only when — all roots are owned by this process.
     * </p>
     *
     * @param roots the managed roots (at least one, none null; order is
     *              irrelevant — roots are canonicalized and sorted)
     * @return the live ownership handle (call {@link #release()} on exit)
     * @throws IllegalArgumentException if {@code roots} is empty
     * @throws OwnershipAcquisitionException if any root is already owned or
     *                cannot be prepared (I/O failure)
     */
    public static ProcessOwnership acquire(Collection<Path> roots) {
        return acquire(roots, null);
    }

    /**
     * Acquires ownership, retrying up to {@code waitBudget} when a root is
     * temporarily held by a process that is shutting down (the
     * {@code Launcher.restart()} replacement-handoff case).
     *
     * @param roots      the managed roots (see {@link #acquire(Collection)})
     * @param waitBudget the total wait budget before failing
     *                   ({@code null} = fail fast, no waiting)
     * @return the live ownership handle
     * @throws OwnershipAcquisitionException if any root stays owned by someone
     *                else until the budget elapses, or cannot be prepared
     */
    public static ProcessOwnership acquire(Collection<Path> roots, Duration waitBudget) {
        Objects.requireNonNull(roots, "roots must not be null");
        if (roots.isEmpty()) {
            throw new IllegalArgumentException("at least one managed root is required");
        }
        List<Path> canonical = canonicalSorted(roots);
        List<OwnedRoot> taken = new ArrayList<>();
        try {
            for (Path root : canonical) {
                taken.add(take(root, waitBudget));
            }
        } catch (OwnershipAcquisitionException e) {
            releaseAll(taken); // all-or-nothing: leave no partial ownership behind
            throw e;
        }
        ProcessOwnership ownership = new ProcessOwnership(canonical, taken);
        for (Path root : canonical) {
            HELD_BY_JVM.put(root, ownership);
        }
        return ownership;
    }

    /**
     * Releases every root of this ownership handle. Idempotent; the lock file
     * itself is left in place (see class javadoc).
     */
    public synchronized void release() {
        if (released) {
            return;
        }
        released = true;
        for (Path root : canonicalRoots) {
            HELD_BY_JVM.remove(root, this);
        }
        for (int i = held.size() - 1; i >= 0; i--) {
            OwnedRoot owned = held.get(i);
            try {
                owned.lock.release();
            } catch (IOException e) {
                // The OS releases the lock when the channel closes and the
                // process exits; release is best-effort by contract.
            }
            closeQuietly(owned.channel);
        }
    }

    /** {@inheritDoc} — equivalent to {@link #release()}. */
    @Override
    public void close() {
        release();
    }

    /**
     * @return the canonical roots in acquisition order
     */
    public List<Path> canonicalRoots() {
        return canonicalRoots;
    }

    /**
     * Reduces a root path to its canonical form: absolute, normalized, and —
     * whenever possible — the real filesystem identity (symlinks resolved,
     * case resolved on case-insensitive filesystems), so that two spellings of
     * the same directory (e.g. {@code conf} vs {@code CONF} on Windows) map to
     * the same ownership key.
     * <p>
     * Side effect: the directory is created when missing, so its real identity
     * can be resolved.
     * </p>
     *
     * @param root the root to canonicalize (never null)
     * @return the canonical path
     * @throws OwnershipAcquisitionException if the directory cannot be
     *                created or resolved
     */
    public static Path canonical(Path root) {
        Objects.requireNonNull(root, "root must not be null");
        try {
            Path absolute = root.toAbsolutePath().normalize();
            if (!Files.exists(absolute)) {
                Files.createDirectories(absolute);
            }
            return absolute.toRealPath();
        } catch (IOException e) {
            throw new OwnershipAcquisitionException("Cannot canonicalize the managed root '" + root + "'", e);
        }
    }

    /**
     * @param root the managed root (never null)
     * @return the hidden directory inside the root that holds ownership files
     *         (the lock file, and launcher-level handoff markers)
     */
    public static Path lockDirectory(Path root) {
        Objects.requireNonNull(root, "root must not be null");
        return root.resolve(LOCK_DIR);
    }

    private static List<Path> canonicalSorted(Collection<Path> roots) {
        List<Path> canonical = new ArrayList<>();
        for (Path root : roots) {
            canonical.add(canonical(root));
        }
        // Deterministic (deadlock-free) acquisition order on every platform.
        canonical.sort(Comparator.comparing(Path::toString, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Path::toString));
        return new ArrayList<>(new LinkedHashSet<>(canonical));
    }

    private static OwnedRoot take(Path root, Duration waitBudget) {
        Path lockFile = root.resolve(LOCK_DIR).resolve(LOCK_FILE);
        try {
            Files.createDirectories(lockFile.getParent());
        } catch (IOException e) {
            throw new OwnershipAcquisitionException(
                    "Cannot prepare the ownership lock directory '" + lockFile.getParent() + "'", e);
        }
        ProcessOwnership alreadyHeld = HELD_BY_JVM.get(root);
        if (alreadyHeld != null && !alreadyHeld.released) {
            throw new OwnershipAcquisitionException(inUseMessage(root));
        }

        long deadlineNanos = waitBudget == null
                ? 0L
                : System.nanoTime() + waitBudget.toNanos();
        FileChannel channel = null;
        while (true) {
            try {
                if (channel == null) {
                    ensureLockFile(lockFile);
                    channel = FileChannel.open(lockFile, StandardOpenOption.READ, StandardOpenOption.WRITE);
                }
                FileLock lock = channel.tryLock();
                if (lock != null) {
                    return new OwnedRoot(root, lockFile, channel, lock);
                }
            } catch (OverlappingFileLockException e) {
                // Another thread in this JVM acquired the root before registration.
            } catch (IOException e) {
                closeQuietly(channel);
                throw new OwnershipAcquisitionException(
                        "Cannot open the ownership lock file '" + lockFile + "'", e);
            }
            if (waitBudget == null || System.nanoTime() >= deadlineNanos) {
                closeQuietly(channel);
                throw new OwnershipAcquisitionException(
                        inUseMessage(root) + (waitBudget == null ? "" : " (waited " + waitBudget + ")"));
            }
            try {
                sleepQuietly(WAIT_RETRY_PAUSE_MS);
            } catch (OwnershipAcquisitionException e) {
                closeQuietly(channel);
                throw e;
            }
        }
    }

    private static String inUseMessage(Path root) {
        return "Managed root '" + root + "' is already owned by another Signum Node process or "
                + "by this JVM. Close the other instance (or let the previous process finish "
                + "shutting down after a restart) and try again.";
    }

    /**
     * Guarantees the lock file exists before opening the channel.
     * <p>
     * Why not just {@code FileChannel.open(lockFile, CREATE)}: on this
     * Windows/JDK combination the bare {@code CREATE} option does not create a
     * missing file (it fails with {@code NoSuchFileException}), so the file is
     * created explicitly — a concurrent creation is the expected, wanted case
     * (another owner is present) and is swallowed.
     * </p>
     *
     * @param lockFile the lock file to ensure
     * @throws IOException if the file cannot be created and does not exist
     */
    private static void ensureLockFile(Path lockFile) throws IOException {
        if (Files.exists(lockFile)) {
            return;
        }
        try {
            Files.createFile(lockFile);
        } catch (java.nio.file.FileAlreadyExistsException concurrentCreation) {
            // a concurrent owner created it first — exactly the conflict we detect
        }
    }

    private static void releaseAll(List<OwnedRoot> taken) {
        for (int i = taken.size() - 1; i >= 0; i--) {
            OwnedRoot owned = taken.get(i);
            try {
                owned.lock.release();
            } catch (IOException e) {
                // best-effort, see release()
            }
            closeQuietly(owned.channel);
        }
    }

    private static void closeQuietly(FileChannel channel) {
        if (channel != null) {
            try {
                channel.close();
            } catch (IOException e) {
                // closing is best-effort; the OS releases on process exit
            }
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OwnershipAcquisitionException("Ownership acquisition was interrupted");
        }
    }

    /** One held root: the lock file, its channel and the OS lock. */
    private static final class OwnedRoot {
        private final Path root;
        private final Path lockFile;
        private final FileChannel channel;
        private final FileLock lock;

        private OwnedRoot(Path root, Path lockFile, FileChannel channel, FileLock lock) {
            this.root = root;
            this.lockFile = lockFile;
            this.channel = channel;
            this.lock = lock;
        }
    }
}
