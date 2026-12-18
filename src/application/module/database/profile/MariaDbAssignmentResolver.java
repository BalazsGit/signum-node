package application.module.database.profile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** MariaDB-specific API for the shared read-only server assignment resolver. */
public final class MariaDbAssignmentResolver {
    public static final int MARIADB_DEFAULT_PORT = ServerDatabaseAssignmentResolver.MARIADB_DEFAULT_PORT;

    public record NodeLink(String nodeProfile, String dbUrl, String explicitLink) { }
    public record ProfileRef(String profileName, String host, int port, List<String> databases) { }
    public enum Status { CONFIRMED, INFERRED, MISMATCH, UNRESOLVED }
    public record Resolution(String nodeProfile, String dbUrl, String explicitLink, String linkedProfile,
            String resolvedProfile, Status status, String detail) { }
    public record ParsedUrl(String host, int port, String database) { }

    private final ServerDatabaseAssignmentResolver delegate;

    public MariaDbAssignmentResolver(List<NodeLink> nodes, List<ProfileRef> profiles) {
        List<ServerDatabaseAssignmentResolver.NodeLink> genericNodes = Objects.requireNonNull(nodes, "nodes")
                .stream().map(node -> new ServerDatabaseAssignmentResolver.NodeLink(
                        node.nodeProfile(), node.dbUrl(), node.explicitLink())).toList();
        List<ServerDatabaseAssignmentResolver.ProfileRef> genericProfiles = Objects.requireNonNull(profiles, "profiles")
                .stream().map(profile -> new ServerDatabaseAssignmentResolver.ProfileRef(
                        profile.profileName(), profile.host(), profile.port(), profile.databases())).toList();
        delegate = new ServerDatabaseAssignmentResolver(genericNodes, genericProfiles,
                ServerDatabaseAssignmentResolver.Engine.MARIADB);
    }

    public List<Resolution> resolve() {
        return delegate.resolve().stream().map(result -> new Resolution(result.nodeProfile(), result.dbUrl(),
                result.explicitLink(), result.linkedProfile(), result.resolvedProfile(),
                Status.valueOf(result.status().name()), result.detail())).toList();
    }

    public LinkedHashMap<String, List<Resolution>> byProfile() {
        LinkedHashMap<String, List<Resolution>> map = new LinkedHashMap<>();
        for (Resolution result : resolve()) {
            map.computeIfAbsent(result.resolvedProfile(), key -> new ArrayList<>()).add(result);
        }
        return map;
    }

    public static ParsedUrl parseMariaDbUrl(String url) {
        ServerDatabaseAssignmentResolver.ParsedUrl parsed = ServerDatabaseAssignmentResolver.parseMariaDbUrl(url);
        return parsed == null ? null : new ParsedUrl(parsed.host(), parsed.port(), parsed.database());
    }

    public static String parseExplicitLink(String link) {
        return ServerDatabaseAssignmentResolver.parseExplicitLink(link);
    }

    static boolean hostsCompatible(String a, String b) {
        return ServerDatabaseAssignmentResolver.hostsCompatible(a, b);
    }

    public static String sanitizeUrl(String url) {
        return ServerDatabaseAssignmentResolver.sanitizeUrl(url);
    }

    public static String databaseFromUrl(String url) {
        return ServerDatabaseAssignmentResolver.databaseFromUrl(url);
    }
}
