package application.module.database.gui;

import application.module.database.profile.PostgresProfile;
import application.module.database.profile.PostgresState;
import application.module.database.utils.DatabaseConfigurationUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.SwingUtilities;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * The single background-task bridge over the {@link PostgresProfile} instance
 * lifecycle (start / stop / restart) — the PostgreSQL counterpart of
 * {@link MariaDBServerTasks}. Push architecture: the tasks own the instance
 * state ({@link PostgresState}) and notify every registered {@link Listener} on
 * each transition, plus progress/log output. GUI surfaces only subscribe. The
 * state machine is engine-specific (a separate {@link PostgresState} type) and
 * the profile a {@link PostgresProfile}, so the two engines' lifecycle bridges
 * are fully isolated (no shared mutable state). The heavy work runs on a
 * dedicated daemon worker thread and the outcome is pushed, making the
 * delegation contract unit-testable with a mocked {@link PostgresProfile}.
 */
public final class PostgresServerTasks {

    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresServerTasks.class);

    /** Observer of a {@link PostgresServerTasks} instance (callbacks on the EDT). */
    public interface Listener {
        /** Called after every state transition. */
        void onStateChanged(PostgresState previous, PostgresState current);

        /** Progress output of the in-flight task (message + percent). */
        default void onProgress(String message, int percent) {
        }

        /** Log line emitted by the in-flight task (console sink). */
        default void onLog(String line) {
        }

        /** Output captured from the server daemon itself. */
        default void onDaemonLog(String line) {
            onLog(line);
        }
    }

    /** A lifecycle action that may throw checked exceptions. */
    @FunctionalInterface
    private interface ServerAction {
        void perform(DatabaseConfigurationUtils.ProgressListener listener) throws Exception;
    }

    private final PostgresProfile profile;
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private volatile PostgresState state = PostgresState.STOPPED;
    private volatile String lastError;
    private long stateGeneration;
    private long refreshGeneration;

    /**
     * @param profile the PostgreSQL profile whose instance this bridge drives (never null)
     * @throws IllegalArgumentException if {@code profile} is null
     */
    public PostgresServerTasks(PostgresProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("profile must not be null");
        }
        this.profile = profile;
    }

    public PostgresProfile getProfile() {
        return profile;
    }

    public PostgresState getState() {
        return state;
    }

    /** The error message of the last failed operation (null while none). */
    public String getLastError() {
        return lastError;
    }

    /** True while a start/stop/restart worker is in flight. */
    public boolean isBusy() {
        return busy.get();
    }

    public void addListener(Listener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /** Derives the resting state from the profile (no-op while a task is in flight). */
    public void refresh() {
        long observedGeneration;
        long requestGeneration;
        synchronized (this) {
            if (busy.get()) return;
            observedGeneration = stateGeneration;
            requestGeneration = ++refreshGeneration;
        }
        PostgresState refreshed = deriveRestingState();
        synchronized (this) {
            if (!busy.get() && stateGeneration == observedGeneration && refreshGeneration == requestGeneration) {
                setState(refreshed);
            }
        }
    }

    /** Starts the instance (the {@code ensureInstanceRunning} SSOT) → {@link PostgresState#RUNNING}. */
    public void start() {
        run(PostgresState.STARTING, profile::ensureInstanceRunning, () -> PostgresState.RUNNING);
    }

    /** Stops the instance (the {@code stopInstance} SSOT) → re-derives the resting state. */
    public void stop() {
        run(PostgresState.STOPPING, profile::stopInstance, this::deriveRestingState);
    }

    /** Restarts the instance (the {@code restartInstance} SSOT) → {@link PostgresState#RUNNING}. */
    public void restart() {
        run(PostgresState.RESTARTING, profile::restartInstance, () -> PostgresState.RUNNING);
    }

    /** The resting state the instance settles into (RUNNING excluded). */
    private PostgresState deriveRestingState() {
        try {
            if (profile.isInstanceRunning()) {
                return PostgresState.RUNNING;
            }
            return profile.isReady() ? PostgresState.READY : PostgresState.STOPPED;
        } catch (Exception e) {
            lastError = e.getMessage() != null ? e.getMessage() : "Unverified";
            LOGGER.warn("Cannot inspect Postgres profile '{}': {}", profile.getProfileName(), lastError);
            return PostgresState.UNVERIFIED;
        }
    }
    private void run(PostgresState busyState, ServerAction action, Supplier<PostgresState> successState) {
        synchronized (this) {
            if (!busy.compareAndSet(false, true)) {
                LOGGER.info("Ignoring {} — a server task is already running for profile '{}'",
                        busyState, profile.getProfileName());
                return;
            }
            lastError = null;
            setState(busyState);
        }
        // Deliberately NOT a SwingWorker (Java 9+ shares one pool thread); a
        // dedicated daemon thread keeps the lifecycle action independent, and
        // the EDT listener contract is preserved by the invokeLater broadcast.
        Thread worker = new Thread(() -> {
            PostgresState next;
            try {
                action.perform(new DatabaseConfigurationUtils.ProgressListener() {
                    @Override
                    public void onProgress(String message, int percent) {
                        broadcastProgress(message, percent);
                    }

                    @Override
                    public void onLog(String line) {
                        broadcastLog(line);
                    }

                    @Override
                    public void onDaemonLog(String line) {
                        broadcastDaemonLog(line);
                    }
                });
                next = successState.get();
            } catch (Exception e) {
                lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                LOGGER.error("Postgres {} failed for profile '{}': {}",
                        busyState, profile.getProfileName(), lastError);
                broadcastLog("Postgres operation failed: " + lastError);
                next = PostgresState.FAILED;
            }
            synchronized (this) {
                state = next;
                stateGeneration++;
                busy.set(false);
            }
            final PostgresState finalNext = next;
            if (SwingUtilities.isEventDispatchThread()) {
                broadcastStateChanged(busyState, finalNext);
            } else {
                SwingUtilities.invokeLater(() -> broadcastStateChanged(busyState, finalNext));
            }
        }, "PostgresServerTasks-" + profile.getProfileName());
        worker.setDaemon(true);
        worker.start();
    }

    private void broadcastStateChanged(PostgresState previous, PostgresState next) {
        if (previous == next) {
            return;
        }
        for (Listener listener : listeners) {
            try {
                listener.onStateChanged(previous, next);
            } catch (Exception e) {
                LOGGER.warn("State listener failed: {}", e.getMessage());
            }
        }
    }

    private void broadcastProgress(String message, int percent) {
        for (Listener listener : listeners) {
            try {
                listener.onProgress(message, percent);
            } catch (Exception e) {
                LOGGER.warn("Progress listener failed: {}", e.getMessage());
            }
        }
    }

    private void broadcastLog(String line) {
        for (Listener listener : listeners) {
            try {
                listener.onLog(line);
            } catch (Exception e) {
                LOGGER.warn("Log listener failed: {}", e.getMessage());
            }
        }
    }

    private void broadcastDaemonLog(String line) {
        for (Listener listener : listeners) {
            try {
                listener.onDaemonLog(line);
            } catch (Exception e) {
                LOGGER.warn("Daemon log listener failed: {}", e.getMessage());
            }
        }
    }

    private void setState(PostgresState next) {
        PostgresState previous = state;
        if (previous == next) {
            return;
        }
        state = next;
        stateGeneration++;
        for (Listener listener : listeners) {
            try {
                listener.onStateChanged(previous, next);
            } catch (Exception e) {
                LOGGER.warn("State listener failed: {}", e.getMessage());
            }
        }
    }
}

