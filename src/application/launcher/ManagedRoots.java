package application.launcher;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;

import java.nio.file.Path;
import java.util.List;

/**
 * Resolves the shared managed roots that process ownership must guard for a
 * given deployment (see {@link ProcessOwnership}).
 * <p>
 * The set is derived from the <em>actual</em> runtime layout, not hardcoded
 * twice: the configuration root (everything under {@code conf/}, including
 * the browser settings the JCEF guard writes) plus the database base directory
 * (the MariaDB installation, metadata and data roots), which is resolved
 * against the application root exactly like every other database path.
 * </p>
 *
 * @see ProcessOwnership
 */
public final class ManagedRoots {

    private ManagedRoots() {
        // utility class — never instantiated
    }

    /**
     * @param confRoot the resolved configuration root (never null)
     * @return the managed roots to acquire before mutating shared state: the
     *         configuration root and the database base directory
     */
    public static List<Path> forConfRoot(Path confRoot) {
        return List.of(
                confRoot,
                PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR));
    }
}