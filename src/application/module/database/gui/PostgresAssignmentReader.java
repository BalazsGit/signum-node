package application.module.database.gui;

import application.module.database.profile.PostgresProfile;
import application.module.database.profile.ServerDatabaseAssignmentResolver.ProfileRef;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Reads the PostgreSQL profile catalog without creating or changing profiles. */
final class PostgresAssignmentReader {
    private PostgresAssignmentReader() { }

    static List<ProfileRef> readProfiles() throws IOException {
        Path root = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR).resolve("PostgreSQL");
        if (Files.notExists(root)) return List.of();
        List<Path> directories;
        try (var entries = Files.list(root)) {
            directories = entries.filter(Files::isDirectory).sorted(Comparator.comparing(path ->
                    path.getFileName().toString())).toList();
        }
        List<ProfileRef> profiles = new ArrayList<>();
        for (Path directory : directories) {
            String name = directory.getFileName().toString();
            Path config = directory.resolve(PostgresProfile.DATA_DIR).resolve(PostgresProfile.CONFIG_FILE);
            PostgresProfile profile = PostgresProfile.loadExisting(name);
            if (!Files.notExists(config) && !profile.hasLoadedConfiguration()) {
                throw new IOException("Cannot read PostgreSQL configuration for profile: " + name);
            }
            int port;
            try {
                port = Integer.parseInt(profile.getPort().trim());
                if (port < 1 || port > 65535) throw new NumberFormatException("out of range");
            } catch (NumberFormatException ex) {
                throw new IOException("Invalid port in PostgreSQL profile: " + name, ex);
            }
            String host = profile.getConfiguration().getOrDefault("listen_addresses", "localhost");
            List<String> databases = profile.getCreatedDatabases().stream()
                    .map(database -> database.name)
                    .filter(database -> database != null && !database.isBlank())
                    .toList();
            profiles.add(new ProfileRef(name, host, port, databases));
        }
        return profiles;
    }
}
