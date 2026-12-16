package application.launcher;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * In-JVM semantics of {@link ProcessOwnership} (deterministic: the in-JVM
 * guard makes duplicate acquisition fail-explicit on every platform).
 * Cross-process behavior is covered by {@code ProcessOwnershipTwoProcessTest}.
 */
@DisplayName("ProcessOwnership (P2 in-JVM semantics)")
class ProcessOwnershipTest {

    @Test
    void acquireCreatesTheLockFile(@TempDir Path root) {
        ProcessOwnership ownership = ProcessOwnership.acquire(List.of(root));
        try {
            Path lockFile = root.resolve(".signum-node").resolve("ownership.lock");
            assertTrue(Files.isRegularFile(lockFile), "the lock file must exist inside the root");
        } finally {
            ownership.release();
        }
    }

    @Test
    void aSecondAcquireInThisJvmFailsExplicitly(@TempDir Path root) throws Exception {
        ProcessOwnership first = ProcessOwnership.acquire(List.of(root));
        try {
            OwnershipAcquisitionException e = assertThrows(
                    OwnershipAcquisitionException.class,
                    () -> ProcessOwnership.acquire(List.of(root)));
            assertTrue(e.getMessage().contains(root.toRealPath().toString()),
                    "the failure must name the conflicting root: " + e.getMessage());
        } finally {
            first.release();
        }
    }

    @Test
    void releaseAllowsReacquisition(@TempDir Path root) {
        ProcessOwnership first = ProcessOwnership.acquire(List.of(root));
        first.release();
        first.release(); // idempotent
        ProcessOwnership second = ProcessOwnership.acquire(List.of(root));
        second.release();
    }

    @Test
    void theLockFileSurvivesRelease(@TempDir Path root) {
        ProcessOwnership ownership = ProcessOwnership.acquire(List.of(root));
        ownership.release();
        Path lockFile = root.resolve(".signum-node").resolve("ownership.lock");
        assertTrue(Files.isRegularFile(lockFile),
                "stale lock files must NEVER be deleted (the lock lives in the OS)");
    }

    @Test
    void independentRootsCoexist(@TempDir Path base) throws Exception {
        Path a = base.resolve("root-a");
        Path b = base.resolve("root-b");
        ProcessOwnership ownerA = ProcessOwnership.acquire(List.of(a));
        try {
            ProcessOwnership ownerB = ProcessOwnership.acquire(List.of(b));
            try {
                assertEquals(1, ownerB.canonicalRoots().size());
            } finally {
                ownerB.release();
            }
        } finally {
            ownerA.release();
        }
    }

    @Test
    void aDifferentSpellingOfTheSameRootIsRejected(@TempDir Path root) throws Exception {
        Path real = root.toRealPath();
        // Case-aliasing only exists on case-insensitive file systems (Windows/macOS).
        Path alias = Path.of(real.toString().toUpperCase());
        Assumptions.assumeTrue(Files.isSameFile(alias, real),
                "requires a case-insensitive file system");
        ProcessOwnership first = ProcessOwnership.acquire(List.of(root));
        try {
            assertThrows(OwnershipAcquisitionException.class,
                    () -> ProcessOwnership.acquire(List.of(alias)));
        } finally {
            first.release();
        }
    }

    @Test
    void failureIsAllOrNothing(@TempDir Path base) throws Exception {
        Path a = base.resolve("a");
        Path b = base.resolve("b");
        ProcessOwnership ownerB = ProcessOwnership.acquire(List.of(b));
        try {
            assertThrows(OwnershipAcquisitionException.class,
                    () -> ProcessOwnership.acquire(List.of(a, b)));
            // "a" must NOT be left partially held after the failed multi-root acquire:
            ProcessOwnership ownerA = ProcessOwnership.acquire(List.of(a));
            ownerA.release();
        } finally {
            ownerB.release();
        }
    }

    @Test
    void anInJvmConflictFailsFastEvenInWaitMode(@TempDir Path root) {
        // Design: an in-JVM duplicate is a programming error (the "other" owner
        // is ourselves and will never shut down), so it fails immediately even
        // when a wait budget is given. Cross-process wait behavior is covered
        // by ProcessOwnershipTwoProcessTest.
        ProcessOwnership first = ProcessOwnership.acquire(List.of(root));
        try {
            long startNanos = System.nanoTime();
            assertThrows(OwnershipAcquisitionException.class,
                    () -> ProcessOwnership.acquire(List.of(root), Duration.ofMillis(30_000)));
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            assertTrue(elapsedMs < 5_000, "in-JVM conflicts must fail fast, elapsed=" + elapsedMs + "ms");
        } finally {
            first.release();
        }
    }

    @Test
    void anEmptyRootListIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> ProcessOwnership.acquire(List.of()));
    }

    @Test
    void duplicateRootsAreDeduplicated(@TempDir Path root) {
        ProcessOwnership ownership = ProcessOwnership.acquire(List.of(root, root));
        try {
            assertEquals(1, ownership.canonicalRoots().size());
        } finally {
            ownership.release();
        }
    }

    @Test
    void acquisitionOrderIsCanonicalAndSorted(@TempDir Path base) throws Exception {
        Path zzz = base.resolve("zzz");
        Path aaa = base.resolve("aaa");
        ProcessOwnership ownership = ProcessOwnership.acquire(List.of(zzz, aaa));
        try {
            List<Path> roots = ownership.canonicalRoots();
            assertEquals(2, roots.size());
            assertTrue(roots.get(0).toString().compareToIgnoreCase(roots.get(1).toString()) < 0,
                    "roots must be in sorted order: " + roots);
        } finally {
            ownership.release();
        }
    }

    @Test
    void aReleasedOwnershipCanBeReacquiredByAnAlias(@TempDir Path root) throws Exception {
        Path alias = Path.of(root.toRealPath().toString().toUpperCase());
        Assumptions.assumeTrue(Files.isSameFile(alias, root), "requires a case-insensitive file system");
        ProcessOwnership first = ProcessOwnership.acquire(List.of(root));
        first.release();
        ProcessOwnership second = ProcessOwnership.acquire(List.of(alias));
        second.release();
    }

    @Test
    void canonicalIsAbsoluteAndIdempotent(@TempDir Path root) {
        Path once = ProcessOwnership.canonical(root);
        assertFalse(once.startsWith("."), "canonical root must be absolute: " + once);
        assertEquals(once, ProcessOwnership.canonical(once));
    }
}