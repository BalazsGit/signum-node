package application.module.database.utils;

import java.io.IOException;
import java.nio.file.Path;

/**
 * The profile metadata file changed after it was read and before the commit,
 * so the save was refused to protect the external change (redesign plan §5.3:
 * reject stale writes with a visible reload/retry choice).
 * <p>
 * The original file is left intact. The caller should re-read the profile
 * metadata, surface the conflict to the user and let them choose between
 * reloading and retrying the save.
 * </p>
 */
public class ProfileMetadataConflictException extends IOException {

    /** The profile metadata file involved in the conflict (never null). */
    private final Path file;

    /**
     * @param file the profile metadata file that changed between read and commit
     */
    public ProfileMetadataConflictException(Path file) {
        super("The profile metadata file changed after it was read; the save was refused: " + file
                + ". Reload the profile and retry.");
        this.file = file;
    }

    /** @return the profile metadata file involved in the conflict */
    public Path getFile() {
        return file;
    }
}