package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Read-only inspection of one MariaDB profile's on-disk artifacts.
 * <p>
 * Only existence checks are performed: the inspector never starts or stops a
 * process, never creates a missing directory, and never rewrites a file. All
 * inputs are nullable — a missing target simply produces absent evidence.
 * </p>
 *
 * @see MariaDbArtifactEvidence
 */
public final class MariaDbArtifactInspector {

    /**
     * The inspection targets of one profile.
     *
     * @param profileRoot      the profile root directory (nullable)
     * @param osName           the OS name used for platform-specific file names (nullable:
     *                         the application default is used)
     * @param binaryFolderName the recorded binary root folder (nullable)
     * @param dataDirectory    the configured data directory (nullable)
     * @param archiveFileName  a downloaded archive to check for (nullable)
     */
    public record Targets(Path profileRoot, String osName, String binaryFolderName,
            String dataDirectory, String archiveFileName) {
    }

    private MariaDbArtifactInspector() {
        // utility class — never instantiated
    }

    /**
     * Builds the evidence for the given targets using read-only checks.
     *
     * @param targets the profile's artifact locations (may be null)
     * @return the observed evidence (never null; anomalies explain the gaps)
     */
    public static MariaDbArtifactEvidence inspect(Targets targets) {
        List<String> anomalies = new ArrayList<>();
        Path root = targets != null ? targets.profileRoot() : null;
        if (root == null) {
            anomalies.add("profile root is unavailable");
            return new MariaDbArtifactEvidence(false, false, false, false, false, false, false, anomalies);
        }
        String os = targets.osName() != null ? targets.osName() : DatabaseConfigurationUtils.getOsName();
        Path base = isNotBlank(targets.binaryFolderName()) ? root.resolve(targets.binaryFolderName()) : root;
        boolean windows = os.equalsIgnoreCase("windows");
        Path bin = base.resolve(MariadbProfile.BIN_DIR);
        boolean daemon = Files.isRegularFile(bin.resolve(windows ? MariadbProfile.WIN_DAEMON_EXE
                : MariadbProfile.LIN_DAEMON_EXE));
        boolean installer = Files.isRegularFile(bin.resolve(windows ? MariadbProfile.WIN_INSTALL_EXE
                : MariadbProfile.LIN_INSTALL_EXE));
        boolean config = Files.isRegularFile(base.resolve(windows ? MariadbProfile.WIN_CONFIG
                : MariadbProfile.LIN_CONFIG));
        Path data = isNotBlank(targets.dataDirectory()) ? base.resolve(targets.dataDirectory()) : null;
        boolean dataPresent = data != null && Files.isDirectory(data);
        boolean dataPopulated = dataPresent && directoryHasEntry(data);
        boolean archive = isNotBlank(targets.archiveFileName())
                && Files.isRegularFile(root.resolve(targets.archiveFileName()));
        if (daemon && !installer) {
            anomalies.add("daemon binary present but the installer binary is missing");
        }
        if (!Files.isDirectory(base)) {
            anomalies.add("profile base directory is missing");
        }
        return new MariaDbArtifactEvidence(Files.isDirectory(base), daemon, installer, config,
                dataPresent, dataPopulated, archive, anomalies);
    }

    /**
     * Inspects the artifacts of a profile through its own path resolvers.
     *
     * @param profile the profile to inspect (must not be null)
     * @return the observed evidence
     * @throws IllegalArgumentException if {@code profile} is null
     */
    public static MariaDbArtifactEvidence inspect(MariadbProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("profile must not be null");
        }
        return inspect(new Targets(
                profile.getProfileRootPath(),
                null,
                profile.getBinaryFolderName(),
                profile.getDataDirectory(),
                null));
    }

    private static boolean directoryHasEntry(Path directory) {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            return stream.iterator().hasNext();
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }
}