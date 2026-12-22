package application.utils.logging;

import org.apache.logging.log4j.ThreadContext;

import java.util.Objects;

/**
 * The single source of truth (SSOT) for the per-profile log-routing tag carried
 * by the log4j2 {@link ThreadContext} (the "MDC" of the log4j world; via the
 * {@code log4j-slf4j2-impl} bridge, {@code org.slf4j.MDC} points at the same map).
 * <p>
 * A node profile's own HikariCP pool worker threads set this tag once, at thread
 * creation (via {@code ProfileAwareThreadFactory}), so every JVM-global 3rd-party
 * DB line (HikariCP / jOOQ / JDBC driver) emitted on those threads carries the
 * owning profile name. The {@code ThirdPartyProfileRouter} appender reads the tag
 * from the GLOBAL LoggerContext to route such a line to the profile's
 * {@link ProfileLogger} — while the level policy stays under the System scope (no
 * per-profile level duplication).
 * </p>
 * <p>
 * <b>Thread-safety:</b> the tag is thread-local (log4j2 {@code ThreadContext} is a
 * {@code ThreadLocal}). A value set on one thread is invisible to the others and
 * never leaks across pool reuse: the writer sets it at thread creation and the
 * reader observes it only on that same thread. This class is a stateless static
 * utility and holds no mutable state of its own.
 * </p>
 *
 * @see ProfileLogger
 * @see ThreadContext
 */
public final class ProfileLogMdc {

    /**
     * The unique {@link ThreadContext} key of the routing tag (SSOT — never inline
     * this literal anywhere else).
     */
    public static final String THREAD_PROFILE_KEY = "signum.profile";

    private ProfileLogMdc() {
        // utility class — never instantiated
    }

    /**
     * Tags the current thread with the given owning profile.
     *
     * @param profile the profile name (non-null)
     * @throws NullPointerException if {@code profile} is null
     */
    public static void putProfile(String profile) {
        ThreadContext.put(THREAD_PROFILE_KEY, Objects.requireNonNull(profile, "profile must not be null"));
    }

    /**
     * @return the profile tag of the current thread, or {@code null} when the thread
     *         is not tagged (the common case for every non-pool thread)
     */
    public static String getProfile() {
        return ThreadContext.get(THREAD_PROFILE_KEY);
    }

    /**
     * Removes the profile tag from the current thread.
     */
    public static void clearProfile() {
        ThreadContext.remove(THREAD_PROFILE_KEY);
    }

    /**
     * Runs the task with the current thread tagged to the given profile, then
     * restores the thread's previous tag — including the "no tag" case — even if
     * the task throws. Safe to nest.
     *
     * @param profile the profile to tag the thread with for the duration of the task (non-null)
     * @param task    the task to run (non-null)
     * @throws NullPointerException if {@code profile} or {@code task} is null
     */
    public static void runWithProfile(String profile, Runnable task) {
        Objects.requireNonNull(profile, "profile must not be null");
        Objects.requireNonNull(task, "task must not be null");
        final String previous = ThreadContext.get(THREAD_PROFILE_KEY);
        ThreadContext.put(THREAD_PROFILE_KEY, profile);
        try {
            task.run();
        } finally {
            if (previous == null) {
                ThreadContext.remove(THREAD_PROFILE_KEY);
            } else {
                ThreadContext.put(THREAD_PROFILE_KEY, previous);
            }
        }
    }
}
