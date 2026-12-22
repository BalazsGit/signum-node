package application.utils.logging;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Commit A: {@link ProfileLogMdc} — the SSOT wrapper over the log4j2
 * {@code ThreadContext}. Covers put/get/clear, the fixed key constant, the
 * null-contract, and {@code runWithProfile}'s restore semantics (a pre-existing
 * tag, the no-previous-value case, nesting, and exception safety).
 * <p>
 * The tag is thread-local, so every test ends by clearing it (see
 * {@link #tearDown()}) to guarantee no cross-test leakage.
 * </p>
 */
@DisplayName("Commit A - ProfileLogMdc (ThreadContext SSOT)")
class ProfileLogMdcTest {

    @AfterEach
    void tearDown() {
        ProfileLogMdc.clearProfile();
    }

    @Test
    @DisplayName("the routing key is the documented SSOT constant")
    void keyIsDocumented() {
        assertEquals("signum.profile", ProfileLogMdc.THREAD_PROFILE_KEY);
    }

    @Test
    @DisplayName("put stores the tag, get reads it back, clear removes it")
    void putGetClear() {
        assertNull(ProfileLogMdc.getProfile(), "a fresh thread has no tag");
        ProfileLogMdc.putProfile("mainnet");
        assertEquals("mainnet", ProfileLogMdc.getProfile());
        ProfileLogMdc.clearProfile();
        assertNull(ProfileLogMdc.getProfile());
    }

    @Test
    @DisplayName("put rejects a null profile (explicit contract)")
    void putRejectsNull() {
        assertThrows(NullPointerException.class, () -> ProfileLogMdc.putProfile(null));
    }

    @Test
    @DisplayName("runWithProfile tags for the task and clears when there was no previous tag")
    void runRestoresNoPrevious() {
        assertNull(ProfileLogMdc.getProfile());
        ProfileLogMdc.runWithProfile("mainnet", () ->
                assertEquals("mainnet", ProfileLogMdc.getProfile()));
        assertNull(ProfileLogMdc.getProfile(), "the tag is removed after the task (no previous value)");
    }

    @Test
    @DisplayName("runWithProfile restores a pre-existing tag after the task")
    void runRestoresPrevious() {
        ProfileLogMdc.putProfile("outer");
        ProfileLogMdc.runWithProfile("inner", () ->
                assertEquals("inner", ProfileLogMdc.getProfile()));
        assertEquals("outer", ProfileLogMdc.getProfile(), "the previous tag is restored");
    }

    @Test
    @DisplayName("runWithProfile is safe to nest and restores across the whole nesting")
    void runNesting() {
        ProfileLogMdc.runWithProfile("A", () -> {
            assertEquals("A", ProfileLogMdc.getProfile());
            ProfileLogMdc.runWithProfile("C", () ->
                    assertEquals("C", ProfileLogMdc.getProfile()));
            assertEquals("A", ProfileLogMdc.getProfile(), "the outer tag is visible again");
        });
        assertNull(ProfileLogMdc.getProfile());
    }

    @Test
    @DisplayName("runWithProfile restores the tag even when the task throws")
    void runRestoresOnException() {
        ProfileLogMdc.putProfile("outer");
        assertThrows(IllegalStateException.class,
                () -> ProfileLogMdc.runWithProfile("inner", () -> {
                    throw new IllegalStateException("boom");
                }));
        assertEquals("outer", ProfileLogMdc.getProfile());
    }
}
