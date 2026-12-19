package application.module.database.gui;

import application.module.database.profile.PostgresProfile;
import application.utils.config.ModuleIds;
import application.utils.logging.LogScope;
import application.utils.logging.NodeLoggerRegistry;
import application.utils.logging.ProfileLogger;

import java.util.HashMap;
import java.util.Map;

/**
 * Shares one daemon follower and log bus between a PostgreSQL profile console
 * and the module monitor — the PostgreSQL counterpart of
 * {@link MariaDBProfileLogs} (node P8/F1 parity).
 * <p>
 * The log bus ({@code database/postgresql/<profile>}) is the single funnel of
 * every console line: the GUI subscriber, the System Console forward and the
 * "Show profiles" registry entry. The daemon follower (one per profile,
 * reference-counted here) tails {@code data/postgresql.log} and maps the
 * PostgreSQL severity markers to honest log levels: {@code ERROR:} and
 * {@code FATAL:} lines are errors, {@code WARNING:} lines are warnings,
 * everything else (LOG, INFO, unmarked lines) is info.
 * </p>
 */
final class PostgresProfileLogs {

    private static final Map<String, Entry> ENTRIES = new HashMap<>();

    private PostgresProfileLogs() {
    }

    /**
     * Acquires (or creates) the shared log entry for the given profile.
     *
     * @param profile the PostgreSQL profile owning the log (never null, name required)
     * @return a lease to close when the last consumer of the bus goes away
     */
    static synchronized Lease acquire(PostgresProfile profile) {
        String name = profile.getProfileName();
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("The PostgreSQL profile name is required");
        }
        Entry entry = ENTRIES.computeIfAbsent(name, Entry::new);
        entry.references++;
        return new Lease(entry, profile);
    }

    /** A reference-counted handle on the shared follower + log bus. */
    static final class Lease implements AutoCloseable {
        private final Entry entry;
        private final PostgresProfile profile;
        private boolean closed;

        private Lease(Entry entry, PostgresProfile profile) {
            this.entry = entry;
            this.profile = profile;
        }

        /** The shared log bus (every console line flows through it). */
        ProfileLogger logger() {
            return entry.logger;
        }

        /** Starts the shared daemon follower (idempotent while referenced). */
        void startFollowing() {
            synchronized (PostgresProfileLogs.class) {
                if (!closed && entry.follower == null) {
                    entry.follower = new PostgresLogFollower(profile, entry::append);
                    entry.follower.start();
                }
            }
        }

        /** Swaps the follower's profile reference (e.g. after a rename). */
        void updateProfile(PostgresProfile updated) {
            synchronized (PostgresProfileLogs.class) {
                if (!closed && entry.follower != null) {
                    entry.follower.setProfile(updated);
                }
            }
        }

        /**
         * Releases this reference; the follower and the bus are closed only
         * when the last reference is released.
         */
        @Override
        public void close() {
            synchronized (PostgresProfileLogs.class) {
                if (closed) {
                    return;
                }
                closed = true;
                if (--entry.references == 0) {
                    ENTRIES.remove(entry.name, entry);
                    entry.closed = true;
                    if (entry.follower != null) {
                        entry.follower.close();
                    }
                    NodeLoggerRegistry.unregister(entry.scope, entry.logger);
                    entry.logger.close();
                }
            }
        }
    }

    /** The shared per-profile state (bus + optional follower). */
    private static final class Entry {
        private final String name;
        private final LogScope scope;
        private final ProfileLogger logger;
        private int references;
        private PostgresLogFollower follower;
        private volatile boolean closed;

        private Entry(String name) {
            this.name = name;
            this.scope = LogScope.of(ModuleIds.DATABASE, ModuleIds.POSTGRESQL, name);
            this.logger = NodeLoggerRegistry.getOrCreate(scope);
        }

        /** Emits a daemon line at its honest severity (the PG marker rules). */
        private void append(String line) {
            if (closed || line == null || line.isEmpty()) {
                return;
            }
            if (line.contains("ERROR:") || line.contains("FATAL:")) {
                logger.error(line);
            } else if (line.contains("WARNING:")) {
                logger.warn(line);
            } else {
                logger.info(line);
            }
        }
    }
}
