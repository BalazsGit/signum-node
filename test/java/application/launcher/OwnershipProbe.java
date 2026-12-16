package application.launcher;

import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;

/**
 * Standalone probe main used by {@code ProcessOwnershipTwoProcessTest} to run
 * ownership acquisition inside a real second JVM.
 * <p>
 * Intentionally dependency-free (JDK + the launcher classes only) so the test
 * can launch it with a minimal classpath ({@code build/classes/java/main} +
 * {@code build/classes/java/test}).
 * </p>
 * <p>
 * Usage: {@code OwnershipProbe <mode> <root> <millis>}
 * </p>
 * <ul>
 *   <li>{@code hold} — acquire, sleep {@code millis}, release, exit 0</li>
 *   <li>{@code try} — acquire fail-fast, release, exit 0</li>
 *   <li>{@code try-wait} — acquire with a {@code millis} wait budget, release, exit 0</li>
 * </ul>
 * Exit codes: 0 = acquired (and released); 3 = rejected as a duplicate;
 * 4 = interrupted; 1 = unexpected failure (bad arguments, I/O, ...).
 */
public final class OwnershipProbe {

    private OwnershipProbe() {
        // probe — never instantiated
    }

    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("usage: OwnershipProbe <hold|try|try-wait> <root> <millis>");
            System.exit(1);
        }
        String mode = args[0];
        Path root = Path.of(args[1]);
        long millis = Long.parseLong(args[2]);
        try {
            if ("shutdown".equals(mode)) {
                ProcessOwnership.acquire(List.of(root));
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try {
                        Files.writeString(root.resolve("shutdown-started"), "started");
                        Thread.sleep(millis);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }));
            } else if ("hold".equals(mode)) {
                ProcessOwnership ownership = ProcessOwnership.acquire(List.of(root));
                Thread.sleep(millis);
                ownership.release();
            } else if ("try".equals(mode)) {
                ProcessOwnership ownership = ProcessOwnership.acquire(List.of(root));
                ownership.release();
            } else if ("try-wait".equals(mode)) {
                ProcessOwnership ownership = ProcessOwnership.acquire(List.of(root), Duration.ofMillis(millis));
                ownership.release();
            } else {
                System.exit(1);
            }
            System.exit(0);
        } catch (OwnershipAcquisitionException e) {
            System.exit(3);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.exit(4);
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
    }
}