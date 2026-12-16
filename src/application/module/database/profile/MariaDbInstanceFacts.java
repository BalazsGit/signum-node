package application.module.database.profile;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * An immutable snapshot of the persisted MariaDB profile facts.
 * <p>
 * Facts are the durable record of what was installed, downloaded and
 * initialized; they are not proof that the artifacts are still intact (that is
 * {@link MariaDbArtifactEvidence}) and not a runtime status. The snapshot
 * deliberately carries no credentials: {@code adminCredentialsRecorded} only
 * states whether an administrator account is present.
 * </p>
 *
 * @param profileName              the profile name (nullable)
 * @param installedVersion         the recorded installed version (nullable)
 * @param downloadedVersion        the recorded downloaded version (nullable)
 * @param downloadedOs             the recorded download OS (nullable)
 * @param downloadedArch           the recorded download architecture (nullable)
 * @param binaryFolderName         the recorded binary root folder (nullable)
 * @param port                     the configured server port (nullable)
 * @param dataDirectory            the configured data directory (nullable)
 * @param instanceInitialized      the durable initialization record (null if absent)
 * @param adminCredentialsRecorded whether an administrator account is recorded (no secret)
 * @param recordedDatabases        the number of recorded databases
 * @param recordedUsers            the number of recorded users
 * @see MariaDbStateResolver
 * @see MariaDbArtifactEvidence
 */
public record MariaDbInstanceFacts(
        String profileName,
        String installedVersion,
        String downloadedVersion,
        String downloadedOs,
        String downloadedArch,
        String binaryFolderName,
        String port,
        String dataDirectory,
        Boolean instanceInitialized,
        boolean adminCredentialsRecorded,
        int recordedDatabases,
        int recordedUsers) {

    /**
     * Builds a read-only snapshot from a profile without exposing any secret.
     *
     * @param profile the profile to snapshot (must not be null)
     * @return an immutable facts snapshot
     * @throws IllegalArgumentException if {@code profile} is null
     */
    public static MariaDbInstanceFacts from(MariadbProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("profile must not be null");
        }
        String adminUsername = profile.getAdminUsername();
        return new MariaDbInstanceFacts(
                profile.getProfileName(),
                profile.getInstalledVersion(),
                profile.getDownloadedVersion(),
                profile.getDownloadedOs(),
                profile.getDownloadedArch(),
                profile.getBinaryFolderName(),
                profile.getPort(),
                profile.getDataDirectory(),
                profile.isInstanceInitialized(),
                adminUsername != null && !adminUsername.isBlank(),
                profile.getCreatedDatabases().size(),
                profile.getCreatedUsers().size());
    }

    private static String optionalString(JsonObject json, String member) {
        if (!json.has(member) || json.get(member).isJsonNull()) {
            return null;
        }
        JsonElement value = json.get(member);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new MariaDbFactsReadException("Profile metadata field '" + member + "' must be a string");
        }
        return value.getAsString();
    }

    /**
     * Reads the facts from a profile metadata file without creating or
     * rewriting it. Missing files are reported as {@code FileNotFoundException};
     * malformed content is rejected with an explicit exception — never as an
     * empty (success-shaped) profile.
     *
     * @param profileJson the metadata file (must not be null)
     * @return the persisted facts (absent optional fields are null or zero)
     * @throws IllegalArgumentException     if {@code profileJson} is null
     * @throws java.nio.file.NoSuchFileException if the file does not exist
     * @throws MariaDbFactsReadException    if the file is not readable metadata
     * @throws IOException                  if the file cannot be read
     */
    public static MariaDbInstanceFacts read(Path profileJson) throws IOException {
        if (profileJson == null) {
            throw new IllegalArgumentException("profileJson must not be null");
        }
        JsonObject json;
        try (BufferedReader reader = Files.newBufferedReader(profileJson, StandardCharsets.UTF_8)) {
            JsonElement element;
            try {
                element = JsonParser.parseReader(reader);
                json = element.getAsJsonObject();
            } catch (RuntimeException parseError) {
                throw new MariaDbFactsReadException(
                        "Invalid profile metadata in " + profileJson, parseError);
            }
        }
        String adminUsername = optionalString(json, "adminUsername");
        return new MariaDbInstanceFacts(
                optionalString(json, "profileName"),
                optionalString(json, "installedVersion"),
                optionalString(json, "downloadedVersion"),
                optionalString(json, "downloadedOs"),
                optionalString(json, "downloadedArch"),
                optionalString(json, "binaryFolderName"),
                null, // the data directory lives in the managed config, not in the metadata
                null,
                optionalBoolean(json, "instanceInitialized"),
                adminUsername != null && !adminUsername.isBlank(),
                arrayCount(json, "createdDatabases"),
                arrayCount(json, "createdUsers"));
    }

    private static Boolean optionalBoolean(JsonObject json, String member) {
        if (!json.has(member) || json.get(member).isJsonNull()) {
            return null;
        }
        JsonElement value = json.get(member);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new MariaDbFactsReadException("Profile metadata field '" + member + "' must be a boolean");
        }
        return value.getAsBoolean();
    }

    private static int arrayCount(JsonObject json, String member) {
        if (!json.has(member) || json.get(member).isJsonNull()) {
            return 0;
        }
        JsonElement value = json.get(member);
        if (!value.isJsonArray()) {
            throw new MariaDbFactsReadException("Profile metadata field '" + member + "' must be an array");
        }
        return value.getAsJsonArray().size();
    }
}