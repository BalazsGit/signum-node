package application.launcher;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cross-process behavior of {@link ProcessOwnership}, verified with real
 * second JVM processes ({@link OwnershipProbe}) against isolated temp roots —
 * the acceptance cases of the GUI redesign plan:
 * <ul>
 *   <li>same root → the second process is rejected (non-zero exit),</li>
 *   <li>independent roots → both may be held,</li>
 *   <li>released ownership is picked up by the next process,</li>
 *   <li>a wait-budget acquisition times out explicitly while the root is held,</li>
 *   <li>the lock file survives the holder's exit (never deleted).</li>
 * </ul>
 */
@DisplayName("ProcessOwnership (P2 real two-process cases)")
class ProcessOwnershipTwoProcessTest {

    /** Exit code of {@code OwnershipProbe} when the root is already owned. */
    private static final int PROBE_REJECTED = 3;
    /** How long the probe waits for an acquisition in wait-mode tests. */
    private static final long PROBE_WAIT_MS = 800;
    /** How long the holder keeps the root (long enough to outlive the probe). */
    private static final long HOLDER_HOLD_MS = 3000;
    /** How long the test waits after starting the holder before probing. */
    private static final long PROBE_GRACE_MS = 1200;
    /** Max time a probe JVM is allowed to take (JVM boot + work). */
    private static final long PROBE_TIMEOUT_S = 20;

    @Test
    void theSecondProcessOnTheSameRootIsRejected(@TempDir Path root) throws Exception {
        Process holder = start("hold", root, HOLDER_HOLD_MS);
        try {
            Thread.sleep(PROBE_GRACE_MS); // let the holder take the OS lock
            Process probe = start("try", root, 0);
            assertTrue(probe.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS));
            assertEquals(PROBE_REJECTED, probe.exitValue(),
                    "a duplicate process must be rejected, not silently started");
        } finally {
            if (!holder.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS)) {
                holder.destroyForcibly();
            }
        }
    }

    @Test
    void independentRootsMayBothBeHeld(@TempDir Path base) throws Exception {
        Path shared = base.resolve("shared");
        Path other = base.resolve("other");
        Process holder = start("hold", shared, 1500);
        try {
            Thread.sleep(PROBE_GRACE_MS);
            Process probe = start("try", other, 0);
            assertTrue(probe.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS));
            assertEquals(0, probe.exitValue(),
                    "an independent root must be acquirable while another root is held");
        } finally {
            if (!holder.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS)) {
                holder.destroyForcibly();
            }
        }
    }

    @Test
    void releasedOwnershipIsPickedUpByTheNextProcess(@TempDir Path root) throws Exception {
        Process holder = start("hold", root, 800);
        assertTrue(holder.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS));
        assertEquals(0, holder.exitValue());
        Process probe = start("try", root, 0);
        assertTrue(probe.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS));
        assertEquals(0, probe.exitValue(), "after the owner exits, the root must be acquirable");
    }

    @Test
    void aWaitBudgetTimesOutExplicitlyWhileTheRootIsHeld(@TempDir Path root) throws Exception {
        Process holder = start("hold", root, HOLDER_HOLD_MS);
        try {
            Thread.sleep(PROBE_GRACE_MS);
            Process probe = start("try-wait", root, PROBE_WAIT_MS);
            assertTrue(probe.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS));
            assertEquals(PROBE_REJECTED, probe.exitValue(),
                    "a wait-budget acquisition must fail explicitly while the root stays held");
        } finally {
            if (!holder.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS)) {
                holder.destroyForcibly();
            }
        }
    }

    @Test
    void theLockFileSurvivesTheHolderExit(@TempDir Path root) throws Exception {
        Process holder = start("hold", root, 700);
        assertTrue(holder.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS));
        assertEquals(0, holder.exitValue());
        Path lockFile = root.resolve(".signum-node").resolve("ownership.lock");
        assertTrue(Files.isRegularFile(lockFile),
                "the lock file must never be deleted, even after the owner exits");
    }

    @Test
    void ownershipRemainsHeldWhileShutdownHooksRun(@TempDir Path root) throws Exception {
        Process holder = start("shutdown", root, 4000);
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!Files.exists(root.resolve("shutdown-started")) && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            assertTrue(Files.exists(root.resolve("shutdown-started")), "shutdown hook did not start");
            Process probe = start("try", root, 0);
            assertTrue(probe.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS));
            assertEquals(PROBE_REJECTED, probe.exitValue(), "ownership must cover shutdown hooks");
        } finally {
            if (!holder.waitFor(PROBE_TIMEOUT_S, TimeUnit.SECONDS)) {
                holder.destroyForcibly();
            }
        }
    }

    /** Starts a probe JVM: {@code java -cp <main classes><test classes> OwnershipProbe <mode> <root> <ms>}. */
    private static Process start(String mode, Path root, long millis) throws IOException {
        String javaExe = Path.of(System.getProperty("java.home"), "bin", javaExecutableName()).toString();
        ProcessBuilder builder = new ProcessBuilder(
                javaExe, "-cp", probeClassPath(), "application.launcher.OwnershipProbe",
                mode, root.toString(), String.valueOf(millis));
        builder.redirectErrorStream(true);
        return builder.start();
    }

    private static String javaExecutableName() {
        return System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java";
    }

    /**
     * Minimal classpath for the probe: the launcher's compiled classes (main)
     * plus the probe's own compiled classes (test) — the ownership core is
     * JDK-only, so no other jars are needed.
     */
    private static String probeClassPath() {
        try {
            String main = Path.of(ProcessOwnership.class
                    .getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            String test = Path.of(OwnershipProbe.class
                    .getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            return main + File.pathSeparator + test;
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot resolve the probe classpath", e);
        }
    }
}