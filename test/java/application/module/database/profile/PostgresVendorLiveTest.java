package application.module.database.profile;

import application.module.database.api.PostgresWindowsReleases;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class PostgresVendorLiveTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "SIGNUM_POSTGRES_VENDOR_SMOKE", matches = "true")
    void downloadsAndVerifiesVendorArchiveWithoutStartingServer(@TempDir Path root) throws Exception {
        var release = PostgresWindowsReleases.fetch().stream()
                .filter(candidate -> candidate.major().equals("17"))
                .findFirst().orElseThrow();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            PostgresProfile profile = new PostgresProfile("smoke");
            profile.installWindowsRelease(release, (message, progress) -> { });
            PostgresProfile loaded = PostgresProfile.loadExisting("smoke");
            assertTrue(loaded.isStep1Completed());
            assertTrue(Files.isRegularFile(loaded.getBinPath().resolve("postgres.exe")));
            assertTrue(Files.isRegularFile(loaded.getBinPath().resolve("initdb.exe")));
        }
    }
}
