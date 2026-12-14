package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Finds possible references in generic MariaDB profile connection records. */
public final class MariaDbConnectionReferences {
    public record Inspection(List<String> profiles, List<String> failures) {
        public Inspection {
            profiles = List.copyOf(profiles);
            failures = List.copyOf(failures);
        }
    }

    private MariaDbConnectionReferences() {}

    public static Inspection inspect(String username) {
        return inspect(PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR).resolve("MariaDB"), username);
    }

    public static Inspection inspect(Path directory, String username) {
        List<String> profiles = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            for (Path entry : entries) {
                if (!Files.isDirectory(entry)) continue;
                Path file = entry.resolve("profile.json");
                if (Files.notExists(file)) continue;
                String name = entry.getFileName().toString();
                try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                    if (containsUsername(root, username)) profiles.add(name);
                } catch (IOException | JsonParseException | IllegalStateException | ClassCastException
                        | UnsupportedOperationException | SecurityException ex) {
                    failures.add("Could not read database profile: " + name);
                }
            }
        } catch (IOException | SecurityException | DirectoryIteratorException ex) {
            failures.add("Could not enumerate database profiles.");
        }
        Collections.sort(profiles);
        Collections.sort(failures);
        return new Inspection(profiles, failures);
    }

    private static boolean containsUsername(JsonObject root, String username) {
        if (!root.has("databases")) return false;
        JsonArray databases = root.getAsJsonArray("databases");
        for (JsonElement element : databases) {
            JsonObject database = element.getAsJsonObject();
            if (!database.has("users")) continue;
            for (JsonElement user : database.getAsJsonArray("users")) {
                JsonObject record = user.getAsJsonObject();
                if (record.has("username") && username.equals(record.get("username").getAsString())) return true;
            }
        }
        return false;
    }
}
