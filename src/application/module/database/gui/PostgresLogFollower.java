package application.module.database.gui;

import application.module.database.profile.PostgresProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Follows the PostgreSQL profile log file and emits new lines to a listener —
 * the PostgreSQL counterpart of {@link MariaDBLogFollower}.
 * <p>
 * Tails the log file (up to the last 1 MB) on a background thread (500 ms poll
 * interval, MariaDBLogFollower parity) and emits each new line to the output
 * consumer. The profile is a {@link PostgresProfile} (PG-specific) so it is
 * fully isolated from the MariaDB log follower (no shared mutable state).
 * </p>
 */
final class PostgresLogFollower implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresLogFollower.class);

    /** The maximum number of bytes to tail (1 MB, MariaDBLogFollower parity). */
    private static final int TAIL_BYTES = 1024 * 1024;

    private volatile PostgresProfile profile;
    private final Consumer<String> output;
    private final ScheduledExecutorService executor;
    private long position;
    private boolean skipPartial;

    PostgresLogFollower(PostgresProfile profile, Consumer<String> output) {
        this.profile = profile;
        this.output = output;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "Postgres-log-follow-" + profile.getProfileName());
            thread.setDaemon(true);
            return thread;
        });
    }

    void start() {
        output.accept("[log] Following profile log files.");
        executor.scheduleWithFixedDelay(this::poll, 0, 500, TimeUnit.MILLISECONDS);
    }

    void setProfile(PostgresProfile profile) {
        this.profile = profile;
    }

    private void poll() {
        try {
            PostgresProfile profile = this.profile;
            if (profile == null) {
                return;
            }
            Path data = profile.getDataPath();
            if (data == null) {
                return;
            }
            Path logFile = data.resolve("postgresql.log");
            if (!Files.isRegularFile(logFile)) {
                return;
            }
            read(logFile, "postgres");
        } catch (IOException | RuntimeException e) {
            LOG.warn("Cannot follow Postgres log: {}", e.getMessage());
        }
    }

    private void read(Path path, String label) throws IOException {
        try {
            long size = Files.size(path);
            if (size < position) {
                // The file was truncated (log rotation) — reset the cursor.
                position = 0;
                skipPartial = false;
            }
            if (size <= position) {
                return;
            }
            boolean initial = position == 0;
            if (initial) {
                position = Math.max(0, size - TAIL_BYTES);
                skipPartial = position > 0;
            }
            try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
                file.seek(position);
                byte[] buffer = new byte[8192];
                int count;
                StringBuilder line = new StringBuilder();
                while ((count = file.read(buffer)) != -1) {
                    for (int i = 0; i < count; i++) {
                        byte b = buffer[i];
                        if (skipPartial) {
                            if (b == '\n') {
                                skipPartial = false;
                            }
                        } else if (b == '\n') {
                            String text = line.toString();
                            if (!text.isEmpty()) {
                                output.accept("[" + label + "] " + text);
                            }
                            line.setLength(0);
                        } else {
                            line.append((char) b);
                        }
                    }
                }
                position = file.getFilePointer();
            }
        } catch (NoSuchFileException e) {
            // The log file was removed.
        }
    }

    /** Tails the last {@code lines} lines of the given log file. */
    static List<String> tail(Path path, int lines) throws IOException {
        if (lines <= 0) {
            return List.of();
        }
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            long start = Math.max(0, file.length() - TAIL_BYTES);
            file.seek(start);
            if (start > 0) {
                file.readLine();
            }
            Deque<String> result = new ArrayDeque<>();
            String line;
            while ((line = file.readLine()) != null) {
                if (result.size() == lines) {
                    result.removeFirst();
                }
                result.addLast(new String(line.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8));
            }
            return new ArrayList<>(result);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}