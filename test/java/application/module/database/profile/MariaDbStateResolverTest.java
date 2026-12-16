package application.module.database.profile;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1 — the read-only domain facts and the evidence resolver.
 * <p>
 * Verifies the derivation rules (record vs. observation vs. contradiction),
 * the runtime probe overlay, the eligibility matrix and the read-only
 * guarantee of the artifact inspection.
 * </p>
 */
@DisplayName("MariaDbStateResolver (P1 read-only domain facts)")
class MariaDbStateResolverTest {

    private static final MariaDbStateResolver.MariaDbLifecycleState NOT_INSTALLED
            = MariaDbStateResolver.MariaDbLifecycleState.NOT_INSTALLED;
    private static final MariaDbStateResolver.MariaDbLifecycleState INSTALLED
            = MariaDbStateResolver.MariaDbLifecycleState.INSTALLED;
    private static final MariaDbStateResolver.MariaDbLifecycleState INITIALIZED
            = MariaDbStateResolver.MariaDbLifecycleState.INITIALIZED;
    private static final MariaDbStateResolver.MariaDbLifecycleState INCONSISTENT
            = MariaDbStateResolver.MariaDbLifecycleState.INCONSISTENT;
    private static final MariaDbStateResolver.MariaDbLifecycleState UNKNOWN
            = MariaDbStateResolver.MariaDbLifecycleState.UNKNOWN;

    private static MariaDbInstanceFacts facts(String installedVersion, boolean initialized) {
        return new MariaDbInstanceFacts("test", installedVersion, installedVersion, null, null,
                null, "3306", "./data", initialized, true, 1, 1);
    }

    private static MariaDbArtifactEvidence evidence(boolean daemon, boolean data, boolean populated, boolean archive) {
        return new MariaDbArtifactEvidence(true, daemon, daemon, daemon, data, populated, archive, List.of());
    }

    private static void assertOutcomeContains(MariaDbStateResolver.MariaDbStateOutcome outcome, String fragment) {
        boolean found = outcome.evidence().stream().anyMatch(line -> line.contains(fragment));
        assertTrue(found, "evidence must mention '" + fragment + "' but was: " + outcome.evidence());
    }

    @Test
    void freshProfileIsNotInstalledAndInstallEligible() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts(null, false), evidence(false, false, false, false), null);
        assertEquals(NOT_INSTALLED, outcome.state());
        assertTrue(outcome.installationEligible());
        assertFalse(outcome.initializationEligible());
        assertFalse(outcome.serverActionsEligible());
        assertNull(outcome.verifiedRunning());
    }

    @Test
    void archivePresentButInstallAbsentStaysNotInstalled() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts(null, false), evidence(false, false, false, true), null);
        assertEquals(NOT_INSTALLED, outcome.state());
        assertTrue(outcome.installationEligible());
        assertOutcomeContains(outcome, "archive");
    }

    @Test
    void recordedInstallWithoutBinariesIsInconsistent() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts("11.4.0", false), evidence(false, false, false, false), null);
        assertEquals(INCONSISTENT, outcome.state());
        assertFalse(outcome.initializationEligible());
        assertOutcomeContains(outcome, "daemon binary is missing");
    }

    @Test
    void observedInstallWithoutRecordIsInstalled() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts(null, false), evidence(true, false, false, false), null);
        assertEquals(INSTALLED, outcome.state());
        assertTrue(outcome.initializationEligible());
        assertFalse(outcome.installationEligible());
        assertOutcomeContains(outcome, "without a persisted record");
    }

    @Test
    void populatedDataDirectoryWithoutInitializationRecordBlocksReinitialization() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts("11.4.0", false), evidence(true, true, true, false), null);
        assertEquals(INCONSISTENT, outcome.state());
        assertFalse(outcome.initializationEligible());
        assertFalse(outcome.serverActionsEligible());
        assertOutcomeContains(outcome, "populated but successful initialization is not recorded");
    }

    @Test
    void unexpectedDataDirectoryBlocksFreshInstallEligibility() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts(null, false), evidence(false, true, true, false), null);
        assertEquals(INCONSISTENT, outcome.state());
        assertFalse(outcome.installationEligible());
        assertFalse(outcome.initializationEligible());
        assertOutcomeContains(outcome, "populated but successful initialization is not recorded");
    }

    @Test
    void missingInitializerBlocksInitialization() {
        MariaDbArtifactEvidence artifacts =
                new MariaDbArtifactEvidence(true, true, false, false, false, false, false, List.of());
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts("11.4.0", false), artifacts, null);
        assertEquals(INSTALLED, outcome.state());
        assertFalse(outcome.initializationEligible());
        assertOutcomeContains(outcome, "initialization executable is missing");
    }

    @Test
    void initializedCompleteIsInitializedButServerActionsNeedVerification() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts("11.4.0", true), evidence(true, true, true, false), null);
        assertEquals(INITIALIZED, outcome.state());
        assertNull(outcome.verifiedRunning());
        assertFalse(outcome.serverActionsEligible());
    }

    @Test
    void verifiedRunningInstanceEnablesServerActions() {
        MariaDbStateResolver.MariaDbStateOutcome outcome = MariaDbStateResolver.resolve(
                facts("11.4.0", true), evidence(true, true, true, false), MariadbProfile.InstanceStatus.RUNNING);
        assertEquals(INITIALIZED, outcome.state());
        assertEquals(Boolean.TRUE, outcome.verifiedRunning());
        assertTrue(outcome.serverActionsEligible());
    }

    @Test
    void initializedWithoutDataDirectoryIsInconsistent() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts("11.4.0", true), evidence(true, false, false, false), null);
        assertEquals(INCONSISTENT, outcome.state());
        assertOutcomeContains(outcome, "data directory is missing");
    }

    @Test
    void missingMetadataIsUnknownWithNoEligibility() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(null, evidence(true, true, true, false), null);
        assertEquals(UNKNOWN, outcome.state());
        assertFalse(outcome.installationEligible());
        assertFalse(outcome.initializationEligible());
        assertFalse(outcome.serverActionsEligible());
    }

    @Test
    void unavailableArtifactsAreUnknownAndCannotEnableActions() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts("11.4.0", true), null, MariadbProfile.InstanceStatus.RUNNING);
        assertEquals(UNKNOWN, outcome.state());
        assertFalse(outcome.installationEligible());
        assertFalse(outcome.initializationEligible());
        assertFalse(outcome.serverActionsEligible());
        assertOutcomeContains(outcome, "artifact inspection unavailable");
    }

    @Test
    void missingInitializationFactIsUnknown() {
        MariaDbInstanceFacts facts = new MariaDbInstanceFacts("test", "11.4.0", null, null, null,
                null, "3306", "./data", null, true, 0, 0);
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts, evidence(true, true, true, false), null);
        assertEquals(UNKNOWN, outcome.state());
        assertFalse(outcome.initializationEligible());
        assertFalse(outcome.serverActionsEligible());
        assertOutcomeContains(outcome, "initialization record unavailable");
    }

    @Test
    void initializationRecordWithoutDaemonIsInconsistentEvenWithoutInstallVersion() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts(null, true), evidence(false, true, true, false), null);
        assertEquals(INCONSISTENT, outcome.state());
        assertFalse(outcome.installationEligible());
    }

    @Test
    void initializedRecordWithEmptyDataDirectoryIsInconsistent() {
        MariaDbStateResolver.MariaDbStateOutcome outcome =
                MariaDbStateResolver.resolve(facts("11.4.0", true), evidence(true, true, false, false), null);
        assertEquals(INCONSISTENT, outcome.state());
        assertFalse(outcome.serverActionsEligible());
    }

    @Test
    void unverifiedIdentityKeepsTheRecordButBlocksServerActions() {
        MariaDbStateResolver.MariaDbStateOutcome outcome = MariaDbStateResolver.resolve(
                facts("11.4.0", true), evidence(true, true, true, false), MariadbProfile.InstanceStatus.UNVERIFIED);
        assertEquals(INITIALIZED, outcome.state());
        assertNull(outcome.verifiedRunning());
        assertFalse(outcome.serverActionsEligible());
        assertOutcomeContains(outcome, "unverified");
    }

    @Test
    void portInUseByAnotherInstanceIsNotThisProfilesServer() {
        MariaDbStateResolver.MariaDbStateOutcome outcome = MariaDbStateResolver.resolve(
                facts("11.4.0", true), evidence(true, true, true, false), MariadbProfile.InstanceStatus.PORT_IN_USE);
        assertEquals(Boolean.FALSE, outcome.verifiedRunning());
        assertFalse(outcome.serverActionsEligible());
        assertOutcomeContains(outcome, "different data directory");
    }

    @Test
    void stoppedInstanceIsVerifiedAsNotRunning() {
        MariaDbStateResolver.MariaDbStateOutcome outcome = MariaDbStateResolver.resolve(
                facts("11.4.0", true), evidence(true, true, true, false), MariadbProfile.InstanceStatus.STOPPED);
        assertEquals(Boolean.FALSE, outcome.verifiedRunning());
        assertFalse(outcome.serverActionsEligible());
    }

    @Test
    void inspectorDetectsArtifactsAndAnomalies(@TempDir Path root) throws IOException {
        Path base = root.resolve("mariadb-11.4.0");
        Path bin = base.resolve("bin");
        Files.createDirectories(bin);
        Files.createDirectories(base.resolve("data").resolve("mysql"));
        Files.writeString(bin.resolve("mariadbd.exe"), "");
        Files.writeString(bin.resolve("mysql_install_db.exe"), "");
        Files.writeString(base.resolve("my.ini"), "[mysqld]\nport=3306\n");

        MariaDbArtifactEvidence evidence = MariaDbArtifactInspector.inspect(new MariaDbArtifactInspector.Targets(
                root, "windows", "mariadb-11.4.0", "./data", "archive.zip"));

        assertTrue(evidence.baseDirectoryPresent());
        assertTrue(evidence.daemonExecutablePresent());
        assertTrue(evidence.installExecutablePresent());
        assertTrue(evidence.configurationFilePresent());
        assertTrue(evidence.dataDirectoryPresent());
        assertTrue(evidence.dataDirectoryPopulated());
        assertFalse(evidence.archivePresent());

        Files.delete(bin.resolve("mysql_install_db.exe"));
        MariaDbArtifactEvidence missingInstaller = MariaDbArtifactInspector.inspect(
                new MariaDbArtifactInspector.Targets(root, "windows", "mariadb-11.4.0", "./data", null));
        assertFalse(missingInstaller.installExecutablePresent());
        assertTrue(missingInstaller.anomalies().stream()
                .anyMatch(line -> line.contains("installer binary is missing")));
    }

    @Test
    void inspectionIsStrictlyReadOnly(@TempDir Path root) throws IOException {
        Path base = root.resolve("mariadb-11.4.0");
        Files.createDirectories(base.resolve("bin"));
        Files.writeString(base.resolve("bin").resolve("mariadbd.exe"), "");

        Set<Path> before = snapshot(root);
        MariaDbArtifactInspector.inspect(
                new MariaDbArtifactInspector.Targets(root, "windows", "mariadb-11.4.0", "./data", null));
        MariaDbArtifactInspector.inspect(
                new MariaDbArtifactInspector.Targets(root.resolve("missing-profile"), "windows", null, null, null));
        assertEquals(before, snapshot(root), "the inspection must not create or modify any file");
    }

    @Test
    void independentProfilesResolveSeparately(@TempDir Path first, @TempDir Path second) throws IOException {
        Path installed = first.resolve("mariadb-11.4.0").resolve("bin");
        Files.createDirectories(installed);
        Files.writeString(installed.resolve("mariadbd.exe"), "");

        MariaDbArtifactEvidence firstEvidence = MariaDbArtifactInspector.inspect(
                new MariaDbArtifactInspector.Targets(first, "windows", "mariadb-11.4.0", null, null));
        MariaDbArtifactEvidence secondEvidence = MariaDbArtifactInspector.inspect(
                new MariaDbArtifactInspector.Targets(second, "windows", "mariadb-11.4.0", null, null));

        assertEquals(INSTALLED,
                MariaDbStateResolver.resolve(facts(null, false), firstEvidence, null).state());
        assertEquals(NOT_INSTALLED,
                MariaDbStateResolver.resolve(facts(null, false), secondEvidence, null).state());
    }

    private static Set<Path> snapshot(Path root) throws IOException {
        if (!Files.exists(root)) {
            return new TreeSet<>();
        }
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.collect(Collectors.toCollection(TreeSet::new));
        }
    }
}