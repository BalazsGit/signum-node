package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariaDbInstanceFacts;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** Discovers profile logs independently of whether a profile tab is open. */
public final class MariaDBLogMonitor implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(MariaDBLogMonitor.class);
    private final Path enginePath;
    private final Function<String, MariadbProfile> profileFactory;
    private final Map<String, WatchedProfile> profiles = new HashMap<>();
    private final Map<String, String> failures = new HashMap<>();
    private ScheduledExecutorService executor;
    private boolean closed;

    public MariaDBLogMonitor() {
        this(PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR).resolve("MariaDB"),
                MariadbProfile::forInstallation);
    }

    MariaDBLogMonitor(Path enginePath, Function<String, MariadbProfile> profileFactory) {
        this.enginePath = enginePath;
        this.profileFactory = profileFactory;
    }

    public synchronized void start() {
        if (closed) throw new IllegalStateException("MariaDB log monitor is closed");
        if (executor != null) return;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "MariaDB-profile-log-discovery");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::reconcile, 0, 2, TimeUnit.SECONDS);
    }

    synchronized void reconcile() {
        if (closed) return;
        Set<String> seen = new HashSet<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(enginePath)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                if (!DatabaseConfigurationUtils.isValidProfileName(name)) continue;
                Path metadata = entry.resolve("profile.json");
                try {
                    BasicFileAttributes attributes = Files.readAttributes(metadata, BasicFileAttributes.class);
                    if (!attributes.isRegularFile()) continue;
                    seen.add(name);
                    Fingerprint fingerprint = new Fingerprint(attributes.fileKey(), attributes.size(),
                            attributes.lastModifiedTime());
                    WatchedProfile existing = profiles.get(name);
                    if (existing == null || !existing.fingerprint.equals(fingerprint)) {
                        MariaDbInstanceFacts.read(metadata);
                        MariadbProfile profile = profileFactory.apply(name);
                        if (existing == null) {
                            MariaDBProfileLogs.Lease lease = MariaDBProfileLogs.acquire(profile);
                            try {
                                lease.startFollowing();
                                lease.updateProfile(profile);
                                profiles.put(name, new WatchedProfile(lease, fingerprint));
                            } catch (RuntimeException e) {
                                lease.close();
                                throw e;
                            }
                        } else {
                            existing.lease.updateProfile(profile);
                            profiles.put(name, new WatchedProfile(existing.lease, fingerprint));
                        }
                    }
                    failures.remove(name);
                } catch (NoSuchFileException e) {
                    // A removed or not-yet-published profile has no log to follow.
                } catch (IOException | RuntimeException e) {
                    seen.add(name);
                    reportFailure(name, e);
                }
            }
        } catch (NoSuchFileException e) {
            // The engine directory does not exist until the first installation.
        } catch (IOException | RuntimeException e) {
            reportFailure("<discovery>", e);
            return;
        }
        failures.remove("<discovery>");
        for (String name : new HashSet<>(profiles.keySet())) {
            if (!seen.contains(name)) {
                profiles.remove(name).lease.close();
                failures.remove(name);
            }
        }
    }

    private void reportFailure(String name, Exception error) {
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        if (!message.equals(failures.put(name, message))) {
            LOG.warn("Cannot monitor MariaDB profile '{}': {}", name, message);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (executor != null) executor.shutdownNow();
        profiles.values().forEach(profile -> profile.lease.close());
        profiles.clear();
        failures.clear();
    }

    private record Fingerprint(Object key, long size, FileTime modified) { }
    private record WatchedProfile(MariaDBProfileLogs.Lease lease, Fingerprint fingerprint) { }
}
