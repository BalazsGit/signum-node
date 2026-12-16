package application.module.database.profile;

import java.util.List;

/**
 * The read-only observation of one profile's on-disk artifacts.
 * <p>
 * Evidence is a point-in-time snapshot: artifact presence proves what was
 * found at inspection time, nothing about the runtime server. The inspection
 * never starts a process and never creates or modifies a file.
 * </p>
 *
 * @param baseDirectoryPresent      the profile's (binary) base directory exists
 * @param daemonExecutablePresent   the server daemon binary exists
 * @param installExecutablePresent  the instance-initialization binary exists
 * @param configurationFilePresent  the managed configuration file exists
 * @param dataDirectoryPresent      the configured data directory exists
 * @param dataDirectoryPopulated    the data directory holds at least one entry
 * @param archivePresent            a downloaded archive is present in the profile root
 * @param anomalies                 notable observations (never null, never secrets)
 * @see MariaDbStateResolver
 * @see MariaDbArtifactInspector
 */
public record MariaDbArtifactEvidence(
        boolean baseDirectoryPresent,
        boolean daemonExecutablePresent,
        boolean installExecutablePresent,
        boolean configurationFilePresent,
        boolean dataDirectoryPresent,
        boolean dataDirectoryPopulated,
        boolean archivePresent,
        List<String> anomalies) {

    public MariaDbArtifactEvidence {
        anomalies = List.copyOf(anomalies);
    }
}