package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.utils.config.ModuleIds;
import application.utils.logging.LogScope;
import application.utils.logging.NodeLoggerRegistry;
import application.utils.logging.ProfileLogger;

import java.util.HashMap;
import java.util.Map;

/** Shares one daemon follower and log bus between a profile console and the module monitor. */
final class MariaDBProfileLogs {
    private static final Map<String, Entry> ENTRIES = new HashMap<>();

    private MariaDBProfileLogs() {
    }

    static synchronized Lease acquire(MariadbProfile profile) {
        String name = profile.getProfileName();
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("The MariaDB profile name is required");
        }
        Entry entry = ENTRIES.computeIfAbsent(name, Entry::new);
        entry.references++;
        return new Lease(entry, profile);
    }

    static final class Lease implements AutoCloseable {
        private final Entry entry;
        private final MariadbProfile profile;
        private boolean closed;

        private Lease(Entry entry, MariadbProfile profile) {
            this.entry = entry;
            this.profile = profile;
        }

        ProfileLogger logger() {
            return entry.logger;
        }

        void startFollowing() {
            synchronized (MariaDBProfileLogs.class) {
                if (!closed && entry.follower == null) {
                    entry.follower = new MariaDBLogFollower(profile, entry::append);
                    entry.follower.start();
                }
            }
        }

        void updateProfile(MariadbProfile updated) {
            synchronized (MariaDBProfileLogs.class) {
                if (!closed && entry.follower != null) {
                    entry.follower.setProfile(updated);
                }
            }
        }

        @Override
        public void close() {
            synchronized (MariaDBProfileLogs.class) {
                if (closed) return;
                closed = true;
                if (--entry.references == 0) {
                    ENTRIES.remove(entry.name, entry);
                    entry.closed = true;
                    if (entry.follower != null) entry.follower.close();
                    NodeLoggerRegistry.unregister(entry.scope, entry.logger);
                    entry.logger.close();
                }
            }
        }
    }

    private static final class Entry {
        private final String name;
        private final LogScope scope;
        private final ProfileLogger logger;
        private int references;
        private MariaDBLogFollower follower;
        private volatile boolean closed;

        private Entry(String name) {
            this.name = name;
            this.scope = LogScope.of(ModuleIds.DATABASE, ModuleIds.MARIADB, name);
            this.logger = NodeLoggerRegistry.getOrCreate(scope);
        }

        private void append(String line) {
            if (closed || line == null || line.isEmpty()) return;
            if (line.contains("[ERROR]")) {
                logger.error(line);
            } else if (line.contains("[Warning]")) {
                logger.warn(line);
            } else {
                logger.info(line);
            }
        }
    }
}
