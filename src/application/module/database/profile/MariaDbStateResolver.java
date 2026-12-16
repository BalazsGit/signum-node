package application.module.database.profile;

import java.util.ArrayList;
import java.util.List;

/**
 * Derives the lifecycle state and action eligibility of a MariaDB profile
 * from its persisted facts, the observed artifacts and (optionally) a
 * runtime identity probe.
 * <p>
 * Pure and deterministic: no I/O, no Swing, no process management. Absent
 * evidence is reported as such (an {@code UNKNOWN} state or an evidence
 * note), never as a success-shaped default, and absence is never conflated
 * with contradiction.
 * </p>
 *
 * @see MariaDbInstanceFacts
 * @see MariaDbArtifactEvidence
 */
public final class MariaDbStateResolver {

    /** The derived lifecycle states of a MariaDB profile. */
    public enum MariaDbLifecycleState {
        /** The persisted facts are missing or unreadable. */
        UNKNOWN,
        /** No installation record and no observed installation artifacts. */
        NOT_INSTALLED,
        /** The installation is recorded and/or observed, but no successful initialization is recorded. */
        INSTALLED,
        /** A successful initialization is durably recorded and the artifacts agree. */
        INITIALIZED,
        /** The persisted record and the observed artifacts contradict each other. */
        INCONSISTENT
    }

    /**
     * The outcome of a state resolution.
     *
     * @param state                    the derived lifecycle state
     * @param verifiedRunning          whether a runtime probe verified this profile is running
     *                                 (null: not probed or identity unverified)
     * @param evidence                 the sources and reasons behind the outcome (never secrets)
     * @param installationEligible     an explicit fresh install has a safe target
     * @param initializationEligible   an explicit initialization can proceed
     * @param serverActionsEligible    server edits may proceed against a verified instance
     */
    public record MariaDbStateOutcome(
            MariaDbLifecycleState state,
            Boolean verifiedRunning,
            List<String> evidence,
            boolean installationEligible,
            boolean initializationEligible,
            boolean serverActionsEligible) {

        public MariaDbStateOutcome {
            evidence = List.copyOf(evidence);
        }
    }

    private MariaDbStateResolver() {
        // utility class — never instantiated
    }

    /**
     * Resolves the lifecycle state for one profile.
     *
     * @param facts    the persisted facts (null: metadata unavailable)
     * @param artifacts the observed artifacts (null: inspection unavailable)
     * @param runtime  the runtime identity probe result (null: not probed)
     * @return the derived state, the verification outcome and the eligibility
     *         per action (never null)
     */
    public static MariaDbStateOutcome resolve(MariaDbInstanceFacts facts,
            MariaDbArtifactEvidence artifacts,
            MariadbProfile.InstanceStatus runtime) {
        List<String> evidence = new ArrayList<>();
        if (facts == null) {
            evidence.add("profile metadata unavailable");
            addRuntimeEvidence(runtime, evidence);
            return new MariaDbStateOutcome(MariaDbLifecycleState.UNKNOWN, runtimeVerified(runtime),
                    evidence, false, false, false);
        }
        if (artifacts == null) {
            evidence.add("artifact inspection unavailable");
            return outcome(MariaDbLifecycleState.UNKNOWN, runtime, evidence);
        }
        if (facts.instanceInitialized() == null) {
            evidence.add("initialization record unavailable");
            return outcome(MariaDbLifecycleState.UNKNOWN, runtime, evidence);
        }
        return decide(facts, artifacts, runtime, evidence);
    }

    private static MariaDbStateOutcome decide(MariaDbInstanceFacts facts,
            MariaDbArtifactEvidence artifacts,
            MariadbProfile.InstanceStatus runtime,
            List<String> evidence) {
        boolean installRecorded = isNotBlank(facts.installedVersion());
        boolean initRecorded = facts.instanceInitialized();
        boolean observed = artifacts.daemonExecutablePresent();
        if ((installRecorded || initRecorded) && !observed) {
            evidence.add("installation or initialization is recorded but the daemon binary is missing");
            return outcome(MariaDbLifecycleState.INCONSISTENT, runtime, evidence);
        }
        if (!initRecorded && artifacts.dataDirectoryPopulated()) {
            evidence.add("the data directory is populated but successful initialization is not recorded");
            return outcome(MariaDbLifecycleState.INCONSISTENT, runtime, evidence);
        }
        if (!installRecorded && !observed) {
            if (artifacts.archivePresent()) {
                evidence.add("a downloaded archive is present but the installation is absent");
            }
            evidence.add("no installation record and no observed binaries");
            return outcome(MariaDbLifecycleState.NOT_INSTALLED, runtime, evidence);
        }
        if (initRecorded && !artifacts.dataDirectoryPresent()) {
            evidence.add("initialization is recorded but the data directory is missing");
            return outcome(MariaDbLifecycleState.INCONSISTENT, runtime, evidence);
        }
        if (initRecorded) {
            if (!artifacts.dataDirectoryPopulated()) {
                evidence.add("initialization is recorded but the data directory is empty");
                return outcome(MariaDbLifecycleState.INCONSISTENT, runtime, evidence);
            }
            evidence.add("the data directory is present and populated");
            return outcome(MariaDbLifecycleState.INITIALIZED, runtime, evidence);
        }
        if (!installRecorded) {
            evidence.add("installation observed on disk without a persisted record");
        }
        if (!artifacts.installExecutablePresent()) {
            evidence.add("the initialization executable is missing");
        }
        return outcome(MariaDbLifecycleState.INSTALLED, runtime, evidence, artifacts.installExecutablePresent());
    }

    private static MariaDbStateOutcome outcome(MariaDbLifecycleState state,
            MariadbProfile.InstanceStatus runtime,
            List<String> evidence) {
        return outcome(state, runtime, evidence, false);
    }

    private static MariaDbStateOutcome outcome(MariaDbLifecycleState state,
            MariadbProfile.InstanceStatus runtime,
            List<String> evidence,
            boolean initializationEligible) {
        addRuntimeEvidence(runtime, evidence);
        Boolean verified = runtimeVerified(runtime);
        return new MariaDbStateOutcome(state, verified, List.copyOf(evidence),
                state == MariaDbLifecycleState.NOT_INSTALLED,
                initializationEligible,
                state == MariaDbLifecycleState.INITIALIZED && Boolean.TRUE.equals(verified));
    }

    private static void addRuntimeEvidence(MariadbProfile.InstanceStatus runtime, List<String> evidence) {
        if (runtime == null) {
            evidence.add("runtime not probed");
            return;
        }
        switch (runtime) {
            case RUNNING:
                evidence.add("the runtime probe verified this profile is running");
                break;
            case STOPPED:
                evidence.add("the runtime probe found the configured port refusing connections");
                break;
            case PORT_IN_USE:
                evidence.add("the port is held by a different data directory");
                break;
            case UNVERIFIED:
                evidence.add("the runtime identity is unverified");
                break;
        }
    }

    private static Boolean runtimeVerified(MariadbProfile.InstanceStatus runtime) {
        if (runtime == null) {
            return null;
        }
        switch (runtime) {
            case RUNNING:
                return Boolean.TRUE;
            case STOPPED:
                return Boolean.FALSE;
            case PORT_IN_USE:
                return Boolean.FALSE;
            case UNVERIFIED:
                return null;
        }
        return null; // unreachable: the switch above is exhaustive
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }
}