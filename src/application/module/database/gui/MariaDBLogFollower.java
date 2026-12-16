package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Follows only log files belonging to one profile, without reading them on the EDT. */
final class MariaDBLogFollower implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(MariaDBLogFollower.class);
    private static final int TAIL_BYTES = 1024 * 1024;
    private static final int MAX_LINE_BYTES = 1024 * 1024;
    private volatile MariadbProfile profile;
    private final Consumer<String> output;
    private final Map<Path, Cursor> cursors = new HashMap<>();
    private final ScheduledExecutorService executor;
    private String lastError;

    MariaDBLogFollower(MariadbProfile profile, Consumer<String> output) {
        this.profile = profile;
        this.output = output;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "MariaDB-log-follow-" + profile.getProfileName());
            thread.setDaemon(true);
            return thread;
        });
    }

    void start() {
        output.accept("[log] Following profile log files. Existing lines may be from earlier runs; "
                + "externally started servers must write to a configured log file for their output to appear.");
        executor.scheduleWithFixedDelay(this::poll, 0, 500, TimeUnit.MILLISECONDS);
    }

    void setProfile(MariadbProfile profile) {
        this.profile = profile;
    }

    private void poll() {
        try {
            Map<Path, String> sources = sources();
            cursors.keySet().retainAll(sources.keySet());
            for (Map.Entry<Path, String> source : sources.entrySet()) {
                read(source.getKey(), source.getValue());
            }
            if (lastError != null) {
                output.accept("[log] Log monitoring recovered.");
                lastError = null;
            }
        } catch (IOException | RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (!message.equals(lastError)) {
                LOG.warn("Cannot follow MariaDB log for profile '{}': {}", profile.getProfileName(), message);
                output.accept("[log] Cannot follow server log: " + message);
                lastError = message;
            }
        }
    }

    private Map<Path, String> sources() throws IOException {
        MariadbProfile profile = this.profile;
        Map<Path, String> sources = new LinkedHashMap<>();
        Path data = profile.getDataPath();
        if (data == null) return sources;
        sources.put(data.resolve(MariaDBConsolePanel.DAEMON_LOG_NAME).toAbsolutePath().normalize(), "mariadbd");
        Path config = profile.getConfigPath();
        Path base = profile.getBaseDir();
        if (config != null && base != null && Files.isRegularFile(config)) {
            Map<String, String> values = profile.readConfigFileValues();
            String configuredData = values.get(MariadbProfile.CFG_DATADIR);
            if (configuredData != null && !configuredData.isBlank()) data = base.resolve(configuredData);
            String errorLog = values.get(MariadbProfile.CFG_LOG_ERROR);
            if (errorLog != null && !errorLog.isBlank()) {
                sources.putIfAbsent(data.resolve(errorLog).toAbsolutePath().normalize(), "error log");
            }
        }
        return sources;
    }

    private void read(Path path, String label) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(path, BasicFileAttributes.class);
        } catch (NoSuchFileException e) {
            cursors.remove(path);
            return;
        }
        if (!attributes.isRegularFile()) throw new IOException("Not a regular log file: " + path);
        Cursor cursor = cursors.get(path);
        boolean initial = cursor == null || attributes.size() < cursor.position
                || (cursor.key != null && attributes.fileKey() != null
                    && !cursor.key.equals(attributes.fileKey()));
        if (!initial && cursor.fingerprint.length > 0) {
            try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
                file.seek(cursor.position - cursor.fingerprint.length);
                byte[] current = new byte[cursor.fingerprint.length];
                file.readFully(current);
                initial = !Arrays.equals(cursor.fingerprint, current);
            }
        }
        if (initial) {
            cursor = new Cursor();
            cursor.key = attributes.fileKey();
            cursor.position = Math.max(0, attributes.size() - TAIL_BYTES);
            cursor.skipPartial = cursor.position > 0;
            cursors.put(path, cursor);
        }
        Deque<String> recent = initial ? new ArrayDeque<>() : null;
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            file.seek(cursor.position);
            byte[] buffer = new byte[8192];
            int count;
            while ((count = file.read(buffer)) != -1) {
                for (int i = 0; i < count; i++) {
                    int b = buffer[i] & 0xff;
                    if (cursor.skipPartial) {
                        if (b == '\n') cursor.skipPartial = false;
                    } else if (b == '\n') {
                        String line = cursor.takeLine();
                        if (recent != null) {
                            if (recent.size() == 200) recent.removeFirst();
                            recent.addLast(line);
                        } else {
                            output.accept("[" + label + "] " + line);
                        }
                    } else if (cursor.pending.size() < MAX_LINE_BYTES) {
                        cursor.pending.write(b);
                    } else {
                        cursor.truncated = true;
                    }
                }
            }
            cursor.position = file.getFilePointer();
            int fingerprintLength = (int) Math.min(256, cursor.position);
            cursor.fingerprint = new byte[fingerprintLength];
            file.seek(cursor.position - fingerprintLength);
            file.readFully(cursor.fingerprint);
        }
        if (recent != null && !recent.isEmpty()) {
            output.accept("[log] Recent " + label + " output from " + path);
            for (String line : recent) output.accept("[" + label + "] " + line);
        }
    }

    static List<String> tail(Path path, int lines) throws IOException {
        if (lines <= 0) return List.of();
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            long start = Math.max(0, file.length() - TAIL_BYTES);
            file.seek(start);
            if (start > 0) file.readLine();
            Deque<String> result = new ArrayDeque<>();
            String line;
            while ((line = file.readLine()) != null) {
                if (result.size() == lines) result.removeFirst();
                result.addLast(new String(line.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8));
            }
            return new ArrayList<>(result);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }

    private static final class Cursor {
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
        private Object key;
        private long position;
        private byte[] fingerprint = new byte[0];
        private boolean skipPartial;
        private boolean truncated;

        private String takeLine() {
            String line = pending.toString(StandardCharsets.UTF_8);
            pending.reset();
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            if (truncated) {
                line += " [line truncated]";
                truncated = false;
            }
            return line;
        }
    }
}
