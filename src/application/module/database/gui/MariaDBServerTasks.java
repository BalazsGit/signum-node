package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * The single background-task bridge over the {@link MariadbProfile} instance
 * lifecycle (start / stop / restart) — the P1 replacement for the three
 * duplicated modal workers in the former {@code MariaDBProfilePanel} monolith
 * (plan {@code mariadb_profile_panel_redesign_plan.md} §5 P1).
 * <p>
 * Push architecture (the node pattern): the tasks own the instance state
 * ({@link State}) and notify every registered {@link Listener} on each
 * transition, plus progress/log output (the future console sink of the P2
 * {@code MariaDBProfilePanel}). GUI surfaces ({@code MariaDBInfoBar},
 * {@code MariaDBToolbar}, the P3 container tab icons) only subscribe — they
 * never keep their own copy of the state.
 * </p>
 * <p>
 * Unlike the legacy monolith workers, no modal dialog is opened here: the
 * heavy work runs on a background worker thread and the outcome is pushed,
 * which makes the delegation contract unit-testable with a mocked
 * {@link MariadbProfile} (see {@code MariaDBServerTasksTest}).
 * </p>
 * <p>
 * Thread model: {@link #start()}, {@link #stop()}, {@link #restart()} and
 * {@link #refresh()} may be called from the EDT (GUI) or from tests. The
 * data state ({@link #getState()}, {@link #getLastError()},
 * {@link #isBusy()}) is committed on the dedicated worker thread — always
 * correct without EDT availability. Listener callbacks are delivered on the
 * EDT via {@code SwingUtilities.invokeLater} (the P1 listener contract),
 * except the busy-state transition ({@code STARTING/STOPPING/RESTARTING})
 * entered synchronously by the calling thread.
 * </p>
 * <p>
 * Worker isolation: each action runs on its OWN daemon thread, deliberately
 * NOT on {@code SwingWorker} — since Java 9 all SwingWorkers in the JVM
 * share a single pool thread, so one long-running worker (e.g. the legacy
 * monolith's production version-API fetch) would starve these lifecycle
 * actions.
 * </p>
 */
public final class MariaDBServerTasks {

    private static final Logger LOGGER = LoggerFactory.getLogger(MariaDBServerTasks.class);

    /**
     * The instance lifecycle states a profile can be in.
     * <p>
     * {@code READY} (installed + initialized, not running) and {@code STOPPED}
     * are the two resting states; {@code STARTING/STOPPING/RESTARTING} are the
     * busy transitions; {@code RUNNING} is the live state; {@code FAILED} is
     * the error state (see {@link #getLastError()}).
     * </p>
     */
    public enum State {
        STOPPED, READY, STARTING, STOPPING, RESTARTING, RUNNING, PORT_IN_USE, UNVERIFIED, FAILED
    }

    /**
     * Observer of a {@link MariaDBServerTasks} instance. All callbacks happen
     * on the EDT except the first (busy-state) transition of the action that
     * registered the in-flight task.
     */
    public interface Listener {
        /**
         * Called after every state transition.
         *
         * @param previous the state before the transition
         * @param current  the new state
         */
        void onStateChanged(State previous, State current);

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

    /**
     * A lifecycle action on the profile that may throw checked exceptions
     * (the {@code MariadbProfile} lifecycle methods all {@code throws Exception});
     * the method references ({@code ensureInstanceRunning}, {@code stopInstance},
     * {@code restartInstance}) therefore fit this signature while a plain
     * {@code Consumer} would not.
     */
    @FunctionalInterface
    private interface ServerAction {
        void perform(DatabaseConfigurationUtils.ProgressListener listener) throws Exception;
    }

    private final MariadbProfile profile;
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private volatile State state = State.STOPPED;
    private volatile String lastError;
    private long stateGeneration;
    private long refreshGeneration;

    /**
     * @param profile the MariaDB profile whose instance this bridge drives (never null)
     * @throws IllegalArgumentException if {@code profile} is null
     */
    public MariaDBServerTasks(MariadbProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("profile must not be null");
        }
        this.profile = profile;
    }

    public MariadbProfile getProfile() {
        return profile;
    }

    public State getState() {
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

    /**
     * Derives the resting state from the profile's server identity and install state
     * ({@link MariadbProfile#isReady()}). Call this on boot and after any
     * external change; it is a no-op while a task is in flight.
     */
    public void refresh() {
        long observedGeneration;
        long requestGeneration;
        synchronized (this) {
            if (busy.get()) return;
            observedGeneration = stateGeneration;
            requestGeneration = ++refreshGeneration;
        }
        State refreshed = deriveRestingState();
        synchronized (this) {
            if (!busy.get() && stateGeneration == observedGeneration && refreshGeneration == requestGeneration) {
                setState(refreshed);
            }
        }
    }

    /**
     * Starts the MariaDB instance (the {@code MariadbProfile.ensureInstanceRunning}
     * SSOT); on success the state becomes {@link State#RUNNING}.
     */
    public void start() {
        run(State.STARTING, profile::ensureInstanceRunning, () -> State.RUNNING);
    }

    /**
     * Stops the MariaDB instance (the {@code MariadbProfile.stopInstance} SSOT);
     * on success the state re-derives to {@link State#READY} or
     * {@link State#STOPPED}.
     */
    public void stop() {
        run(State.STOPPING, profile::stopInstance, this::deriveRestingState);
    }

    /**
     * Restarts the MariaDB instance (the {@code MariadbProfile.restartInstance}
     * SSOT — stop + start); on success the state becomes {@link State#RUNNING}.
     */
    public void restart() {
        run(State.RESTARTING, profile::restartInstance, () -> State.RUNNING);
    }

    /** The resting state the instance settles into (RUNNING excluded). */
    private State deriveRestingState() {
        try {
            MariadbProfile.InstanceStatus status = profile.inspectInstance();
            return switch (status) {
                case RUNNING -> State.RUNNING;
                case PORT_IN_USE -> State.PORT_IN_USE;
                case UNVERIFIED -> State.UNVERIFIED;
                case STOPPED -> profile.isStartable() ? State.READY : State.STOPPED;
            };
        } catch (IOException e) {
            lastError = e.getMessage();
            LOGGER.warn("Cannot inspect MariaDB profile '{}': {}", profile.getProfileName(), lastError);
            return State.UNVERIFIED;
        }
    }

    private void run(State busyState,
                     ServerAction action,
                     Supplier<State> successState) {
        synchronized (this) {
            if (!busy.compareAndSet(false, true)) {
                LOGGER.info("Ignoring {} — a server task is already running for profile '{}'",
                        busyState, profile.getProfileName());
                return;
            }
            lastError = null;
            setState(busyState);
        }
        // Deliberately NOT a SwingWorker: since Java 9 every SwingWorker in
        // the JVM shares ONE pool thread, so a long-running worker elsewhere
        // (e.g. the legacy monolith's version-API fetch) would queue — and
        // starve — this lifecycle action. A dedicated daemon thread keeps the
        // action independent; the EDT listener contract is preserved by the
        // invokeLater broadcast below.
        Thread worker = new Thread(() -> {
            State next;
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
                LOGGER.error("MariaDB {} failed for profile '{}': {}",
                        busyState, profile.getProfileName(), lastError);
                broadcastLog("MariaDB operation failed: " + lastError);
                next = State.FAILED;
            }
            // Commit the DATA state on this worker thread: getState() /
            // getLastError() / isBusy() are correct without EDT availability.
            synchronized (this) {
                state = next;
                stateGeneration++;
                busy.set(false);
            }
            final State finalNext = next;
            // P1 listener contract: the outcome broadcast is delivered on the
            // EDT (invokeLater when called off-EDT).
            if (SwingUtilities.isEventDispatchThread()) {
                broadcastStateChanged(busyState, finalNext);
            } else {
                SwingUtilities.invokeLater(() -> broadcastStateChanged(busyState, finalNext));
            }
        }, "MariaDBServerTasks-" + profile.getProfileName());
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Delivers a state transition to the listeners (EDT).
     *
     * @param previous the state before the transition
     * @param next     the new state
     */
    private void broadcastStateChanged(State previous, State next) {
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

    private void setState(State next) {
        State previous = state;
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