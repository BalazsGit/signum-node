package application.module.node.db.sql;

import application.utils.logging.ProfileLogMdc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Commit B: {@link ProfileAwareThreadFactory} — the Hikari pool
 * {@link java.util.concurrent.ThreadFactory} that tags each worker thread with the
 * owning profile. Verifies the tag is visible from a task (and persists across
 * pool reuse), that distinct profiles do not leak into each other, the daemon flag
 * and profile-bearing name, and the null/empty constructor contract.
 */
@DisplayName("Commit B - ProfileAwareThreadFactory (pool-thread tagging)")
class ProfileAwareThreadFactoryTest {

    @AfterEach
    void tearDown() {
        // defensive: never let a test thread carry a tag into the next test
        ProfileLogMdc.clearProfile();
    }

    private static String observedProfile(ExecutorService pool) throws Exception {
        Future<String> result = pool.submit(() -> ProfileLogMdc.getProfile());
        return result.get();
    }

    @Test
    @DisplayName("a task on a tagged worker sees the profile, and the tag persists across pool reuse")
    void tagsWorkerAcrossReuse() throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor(new ProfileAwareThreadFactory("mainnet"))) {
            assertEquals("mainnet", observedProfile(pool), "first task runs on a freshly created tagged worker");
            assertEquals("mainnet", observedProfile(pool), "pool reuse keeps the tag (the thread outlives the task)");
        }
    }

    @Test
    @DisplayName("an untagged thread sees no profile (the tag is thread-local to the worker)")
    void untaggedThreadSeesNothing() throws Exception {
        assertNull(ProfileLogMdc.getProfile(), "the calling thread is not tagged");
        try (ExecutorService pool = Executors.newSingleThreadExecutor(new ProfileAwareThreadFactory("mainnet"))) {
            assertEquals("mainnet", observedProfile(pool));
        }
        assertNull(ProfileLogMdc.getProfile(), "the tag never leaks back to the submitting thread");
    }

    @Test
    @DisplayName("distinct profiles do not leak into each other")
    void noCrossProfileLeak() throws Exception {
        try (ExecutorService alpha = Executors.newSingleThreadExecutor(new ProfileAwareThreadFactory("alpha"));
             ExecutorService beta = Executors.newSingleThreadExecutor(new ProfileAwareThreadFactory("beta"))) {
            assertEquals("alpha", observedProfile(alpha));
            assertEquals("beta", observedProfile(beta), "the other profile's worker keeps its own tag");
            assertEquals("alpha", observedProfile(alpha), "alpha is unchanged by beta");
        }
    }

    @Test
    @DisplayName("the created worker is a daemon and its name carries the profile")
    void daemonAndName() {
        Thread t = new ProfileAwareThreadFactory("mainnet").newThread(() -> { });
        assertTrue(t.isDaemon(), "pool worker threads must be daemons");
        assertTrue(t.getName().startsWith("mainnet"), "the thread name carries the profile: " + t.getName());
    }

    @Test
    @DisplayName("the null/empty profile contract")
    void nullAndEmptyContract() {
        assertThrows(NullPointerException.class, () -> new ProfileAwareThreadFactory(null));
        assertThrows(IllegalArgumentException.class, () -> new ProfileAwareThreadFactory(""));
    }
}
