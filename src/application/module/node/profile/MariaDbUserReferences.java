package application.module.node.profile;

import application.module.node.props.CaselessProperties;
import application.module.node.props.Props;
import application.utils.io.PathUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Best-effort discovery of saved node configurations using a MariaDB username. */
public final class MariaDbUserReferences {
    public record Inspection(List<String> profiles, List<String> failures) {
        public Inspection {
            profiles = List.copyOf(profiles);
            failures = List.copyOf(failures);
        }
    }

    private MariaDbUserReferences() {}

    public static Inspection inspect(String username) {
        return inspect(PathUtils.resolvePath(NodeProfile.CONF_ROOT)
                .resolve(NodeProfile.MODULE_ID).resolve(NodeProfile.CATEGORY), username);
    }

    public static Inspection inspect(Path directory, String username) {
        List<String> profiles = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.properties")) {
            for (Path file : files) {
                String filename = file.getFileName().toString();
                String name = filename.substring(0, filename.length() - ".properties".length());
                if (NodeProfileRepository.isReservedProfileName(name)) continue;
                try (InputStream input = Files.newInputStream(file)) {
                    CaselessProperties properties = new CaselessProperties();
                    properties.load(input);
                    String configuredUser = properties.getProperty(Props.DB_USERNAME.getName(),
                            Props.DB_USERNAME.getDefaultValue());
                    String url = properties.getProperty(Props.DB_URL.getName(), Props.DB_URL.getDefaultValue())
                            .toLowerCase(Locale.ROOT);
                    if (username.equals(configuredUser)
                            && (url.startsWith("jdbc:mariadb:") || url.startsWith("jdbc:mysql:"))) {
                        profiles.add(name);
                    }
                } catch (IOException | IllegalArgumentException | SecurityException ex) {
                    failures.add("Could not read node profile: " + name);
                }
            }
        } catch (IOException | SecurityException | DirectoryIteratorException ex) {
            failures.add("Could not enumerate saved node profiles.");
        }
        Collections.sort(profiles);
        Collections.sort(failures);
        return new Inspection(profiles, failures);
    }
}
