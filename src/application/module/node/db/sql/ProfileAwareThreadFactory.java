package application.module.node.db.sql;

import application.utils.logging.ProfileLogMdc;

import java.util.Objects;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The HikariCP {@link ThreadFactory} of a node profile's own connection pool,
 * tagging every pool worker thread it creates with the owning profile
 * (via {@link ProfileLogMdc}) at creation.
 * <p>
 * Why this works: a node profile builds its OWN HikariCP pool
 * ({@code DatabaseInstanceBaseImpl}), so a pool worker thread serves exactly one
 * profile for its whole life. The tag is a thread-local that lives as long as
 * the thread, so every JVM-global 3rd-party DB line (HikariCP, jOOQ, JDBC driver)
 * that this worker emits carries the profile name — which the
 * {@code ThirdPartyProfileRouter} appender later reads to route the line to the
 * profile's console while the level policy stays under the System scope.
 * </p>
 * <p>
 * The tag is applied by <b>wrapping the worker's runnable</b> (not by mutating the
 * thread) and is deliberately <b>never cleared</b>: a worker outlives any single
 * task, and its lifetime is bounded by the pool (the profile closes the pool at
 * shutdown), so the tag can never leak into another profile.
 * </p>
 * <p>
 * HikariCP 7.x no longer exposes its default {@code ThreadFactory} as a public
 * top-level class, so this factory is self-contained: it creates a daemon thread
 * named after the profile (so the owning profile is also visible in the console
 * thread column).
 * </p>
 *
 * @see ProfileLogMdc
 */
public final class ProfileAwareThreadFactory implements ThreadFactory {

    private final String profileName;
    private final AtomicInteger threadNumber = new AtomicInteger(1);

    /**
     * @param profileName the owning node profile name (non-null, non-empty)
     * @throws NullPointerException     if {@code profileName} is null
     * @throws IllegalArgumentException if {@code profileName} is empty
     */
    public ProfileAwareThreadFactory(String profileName) {
        Objects.requireNonNull(profileName, "profileName must not be null");
        if (profileName.isEmpty()) {
            throw new IllegalArgumentException("profileName must not be empty");
        }
        this.profileName = profileName;
    }

    @Override
    public Thread newThread(Runnable r) {
        // Tag the worker thread once, at its start: the tag then rides with the thread
        // for its whole life, so every 3rd-party DB line it emits is attributed to the
        // profile. It is never cleared (see the class javadoc).
        Thread t = new Thread(() -> {
            ProfileLogMdc.putProfile(profileName);
            r.run();
        }, threadName());
        t.setDaemon(true);
        return t;
    }

    private String threadName() {
        return profileName + "-hikari-" + threadNumber.getAndIncrement();
    }
}
