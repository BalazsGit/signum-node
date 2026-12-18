package application.module.database.gui;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Discovers PostgreSQL profile log changes independently of whether a profile tab
 * is open — the PostgreSQL counterpart of {@link MariaDBLogMonitor}.
 * <p>
 * Scans the PostgreSQL engine directory for profiles and notifies registered
 * listeners when a profile's {@code profile.json} changes (a new profile, a
 * removed profile, or an updated profile). The appearance and behaviour are
 * identical to the MariaDB log monitor (the same discovery rhythm), while the
 * engine path and the profile type are PG-specific (no shared mutable state).
 * </p>
 */
public final class PostgresLogMonitor implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresLogMonitor.class);

    /** The reconciliation interval (2 s, MariaDBLogMonitor parity). */
    private static final long RECONCILE_PERIOD_SECONDS = 2;

    /**
     * Listener of a {@link PostgresLogMonitor} instance. Callbacks happen on the
     * monitor's reconciliation thread.
     */
    public interface Listener {
        /** Called when a profile's {@code profile.json} first appears or changes. */
        void onProfileChanged(String profileName);

        /** Called when a profile is removed from the engine directory. */
        default void onProfileRemoved(String profileName) {
        }
    }

    private final Path enginePath;
    private final Map<String, Long> fingerprints = new HashMap<>();
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private ScheduledExecutorService executor;
    private boolean closed;

    /**
     * Creates a log monitor for the default PostgreSQL engine directory.
     */
    public PostgresLogMonitor() {
        this(PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR).resolve("PostgreSQL"));
    }

    PostgresLogMonitor(Path enginePath) {
        this.enginePath = enginePath;
    }

    public void addListener(Listener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public synchronized void start() {
        if (closed) {
            throw new IllegalStateException("Postgres log monitor is closed");
        }
        if (executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "Postgres-profile-log-discovery");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::reconcile, 0, RECONCILE_PERIOD_SECONDS, TimeUnit.SECONDS);
    }
    synchronized void reconcile() {
        if (closed) {
            return;
        }
        Set<String> seen = new HashSet<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(enginePath)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                if (!DatabaseConfigurationUtils.isValidProfileName(name)) {
                    continue;
                }
                Path metadata = entry.resolve("profile.json");
                try {
                    BasicFileAttributes attributes = Files.readAttributes(metadata, BasicFileAttributes.class);
                    if (!attributes.isRegularFile()) {
                        continue;
                    }
                    seen.add(name);
                    long modified = attributes.lastModifiedTime().toMillis();
                    Long previous = fingerprints.get(name);
                    if (previous == null || !previous.equals(modified)) {
                        fingerprints.put(name, modified);
                        for (Listener listener : listeners) {
                            try {
                                listener.onProfileChanged(name);
                            } catch (Exception e) {
                                LOG.warn("Log monitor listener failed for '{}': {}", name, e.getMessage());
                            }
                        }
                    }
                } catch (NoSuchFileException e) {
                    // A removed or not-yet-published profile has no log to follow.
                } catch (Exception e) {
                    LOG.warn("Cannot monitor Postgres profile '{}': {}", name, e.getMessage());
                }
            }
        } catch (NoSuchFileException e) {
            // The engine directory does not exist until the first installation.
        } catch (Exception e) {
            LOG.warn("Postgres log discovery failed: {}", e.getMessage());
            return;
        }
        for (String name : new HashSet<>(fingerprints.keySet())) {
            if (!seen.contains(name)) {
                fingerprints.remove(name);
                for (Listener listener : listeners) {
                    try {
                        listener.onProfileRemoved(name);
                    } catch (Exception ex) {
                        LOG.warn("Log monitor removal listener failed for '{}': {}", name, ex.getMessage());
                    }
                }
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (executor != null) {
            executor.shutdownNow();
        }
        fingerprints.clear();
        listeners.clear();
    }
}

