package application.module.database.profile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Read-only resolver for server database-profile assignments.
 *
 * <p>An assignment identifies the discovered server profile a node profile's
 * saved database connection points at. This resolver receives the node-side links and the discovered-profile
 * catalog as plain records and returns an explicit status per node. It performs
 * no I/O, reads no profiles.json, calls no {@code ProfileConfig.load()} and never
 * mutates anything (redesign plan §4: read-only inspection, not delete/rename
 * authority). The disk-reading is done by the caller and injected here, which is
 * what keeps the decision logic directly unit-testable with in-memory fixtures.
 * </p>
 *
 * <h2>Decision rules (redesign plan §4)</h2>
 * <ul>
 *   <li>The node's {@code DB.Url} and its explicit {@code databaseProfileLink}
 *       (for example {@code "MariaDB:<profile>"} or {@code "PostgreSQL:<profile>"}
 *       in profiles.json) are read
 *       separately.</li>
 *   <li>Host, port, database name or user ALONE is not a unique profile identity.
 *       The URL is matched against a profile by normalized endpoint (host + port)
 *       plus database name; a same-localhost port collision is NOT an identity.</li>
 *   <li>A profile is <b>CONFIRMED</b> only when an explicit, valid link exists AND
 *       it agrees with the saved endpoint + database.</li>
 *   <li>Without a valid link, a unique endpoint + database match is <b>INFERRED</b>.</li>
 *   <li>If the link and the URL disagree, or the URL is unsupported/ambiguous, or
 *       the link names a missing profile, the result is <b>MISMATCH</b> or
 *       <b>UNRESOLVED</b> (never silently "resolved").</li>
 * </ul>
 *
 * <p>No secret (password) is ever read or returned; any embedded URL credentials
 * are stripped before the value is surfaced.</p>
 */
public final class ServerDatabaseAssignmentResolver {

    /** The MariaDB default TCP port applied when a URL or profile omits one. */
    public static final int MARIADB_DEFAULT_PORT = 3306;
    /** The PostgreSQL default TCP port. */
    public static final int POSTGRESQL_DEFAULT_PORT = 5432;

    /** Supported server engines. */
    public enum Engine {
        MARIADB("MariaDB", MARIADB_DEFAULT_PORT),
        POSTGRESQL("PostgreSQL", POSTGRESQL_DEFAULT_PORT);

        private final String displayName;
        private final int defaultPort;

        Engine(String displayName, int defaultPort) {
            this.displayName = displayName;
            this.defaultPort = defaultPort;
        }
    }

    /**
     * A node (module) profile's inputs, read by the caller from
     * the node profile's {@code DB.Url} and the profiles.json
     * {@code databaseProfileLink}.
     *
     * @param nodeProfile  the node profile name (non-null)
     * @param dbUrl        the saved database URL (may be null/blank for a non-DB node)
     * @param explicitLink the raw link value (e.g. {@code "MariaDB:prod"}) or null
     */
    public record NodeLink(String nodeProfile, String dbUrl, String explicitLink) {
    }

    /**
     * A discovered server profile's identity, read by the caller from the
     * profile's configuration (bind address + port) and its created-database
     * names.
     *
     * @param profileName the database profile name (non-null)
     * @param host        the bind address the server listens on (may be null)
     * @param port        the TCP port (a positive value)
     * @param databases   the created database names (never null; may be empty)
     */
    public record ProfileRef(String profileName, String host, int port, List<String> databases) {
    }

    /**
     * The disposition of a node profile's assignment.
     */
    public enum Status {
        /** An explicit valid link exists and the saved endpoint + database agree with it. */
        CONFIRMED,
        /** No valid link, but the endpoint + database uniquely match one profile. */
        INFERRED,
        /** A link exists but the saved URL does not confirm it. */
        MISMATCH,
        /** The URL is unsupported/ambiguous/unmatched, or the link names a missing profile. */
        UNRESOLVED
    }

    /**
     * One resolved assignment for a node profile.
     *
     * @param nodeProfile     the node profile name
     * @param dbUrl           the sanitized saved URL (credentials stripped), or "" when absent
     * @param explicitLink    the raw link value, or null when none
     * @param linkedProfile   the profile name parsed from the link, or null when none
     * @param resolvedProfile the profile the node is assigned to, or null when unresolvable
     * @param status          the disposition (see {@link Status})
     * @param detail          a human-readable explanation of the disposition
     */
    public record Resolution(
            String nodeProfile,
            String dbUrl,
            String explicitLink,
            String linkedProfile,
            String resolvedProfile,
            Status status,
            String detail) {
    }

    private final List<NodeLink> nodes;
    private final List<ProfileRef> profiles;
    private final Engine engine;

    /**
     * @param nodes    the node-side links to resolve (non-null)
     * @param profiles the discovered-profile catalog to resolve against (non-null)
     * @param engine   the server engine whose links and URLs are resolved
     */
    public ServerDatabaseAssignmentResolver(List<NodeLink> nodes, List<ProfileRef> profiles, Engine engine) {
        this.nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes"));
        this.profiles = List.copyOf(Objects.requireNonNull(profiles, "profiles"));
        this.engine = Objects.requireNonNull(engine, "engine");
    }

    /**
     * Resolves nodes with a URL or explicit link for the selected engine.
     *
     * @return an immutable list of resolutions, in the given node order
     */
    public List<Resolution> resolve() {
        List<Resolution> out = new ArrayList<>();
        for (NodeLink node : nodes) {
            Resolution resolution = resolveNode(node);
            if (resolution != null) {
                out.add(resolution);
            }
        }
        return List.copyOf(out);
    }

    /**
     * @return the resolutions grouped by their resolved profile name (unresolved
     *         nodes are collected under a null key), in node order
     */
    public LinkedHashMap<String, List<Resolution>> byProfile() {
        LinkedHashMap<String, List<Resolution>> map = new LinkedHashMap<>();
        for (Resolution resolution : resolve()) {
            map.computeIfAbsent(resolution.resolvedProfile(), k -> new ArrayList<>()).add(resolution);
        }
        return map;
    }

    private Resolution resolveNode(NodeLink node) {
        String url = node.dbUrl() == null ? "" : node.dbUrl().trim();
        ParsedUrl parsed = parseUrl(url, engine);
        String linkedProfile = parseExplicitLink(node.explicitLink(), engine);
        boolean hasServerUrl = parsed != null;
        boolean hasLink = linkedProfile != null;

        boolean candidate = engine == Engine.MARIADB
                ? url.regionMatches(true, 0, "jdbc:mariadb:", 0, "jdbc:mariadb:".length())
                        || url.regionMatches(true, 0, "jdbc:mysql:", 0, "jdbc:mysql:".length())
                : url.regionMatches(true, 0, "jdbc:postgresql:", 0, "jdbc:postgresql:".length());
        String rawLink = node.explicitLink() == null ? "" : node.explicitLink().trim();
        boolean invalidPostgresLink = engine == Engine.POSTGRESQL && !rawLink.isEmpty() && !hasLink
                && (candidate || rawLink.regionMatches(true, 0, "PostgreSQL:", 0, "PostgreSQL:".length()));
        if (!hasServerUrl && !hasLink && !candidate && !invalidPostgresLink) {
            return null;
        }

        List<ProfileRef> matches = hasServerUrl ? matchingProfiles(parsed) : List.of();
        String sanitized = sanitizeUrl(url, engine);

        if (invalidPostgresLink) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null, null,
                    Status.UNRESOLVED, "the explicit profile link is invalid or belongs to another engine");
        }
        if (hasLink) {
            return resolveWithLink(node, linkedProfile, sanitized, hasServerUrl, matches);
        }
        return resolveWithoutLink(node, sanitized, hasServerUrl, matches);
    }

    private Resolution resolveWithLink(NodeLink node, String linkedProfile, String sanitized,
            boolean hasServerUrl, List<ProfileRef> matches) {
        boolean linkExists = profiles.stream().anyMatch(p -> p.profileName().equals(linkedProfile));
        if (!linkExists) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), linkedProfile,
                    null, Status.UNRESOLVED,
                    "explicit link references a missing profile: " + linkedProfile);
        }
        if (hasServerUrl && matches.size() == 1 && matches.get(0).profileName().equals(linkedProfile)) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), linkedProfile,
                    linkedProfile, Status.CONFIRMED,
                    "explicit link and saved endpoint + database agree on " + linkedProfile);
        }
        return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), linkedProfile,
                linkedProfile, Status.MISMATCH,
                "explicit link is " + linkedProfile + " but " + describeDisagreement(hasServerUrl, matches));
    }

    private Resolution resolveWithoutLink(NodeLink node, String sanitized,
            boolean hasServerUrl, List<ProfileRef> matches) {
        if (!hasServerUrl) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null, null,
                    Status.UNRESOLVED, "no saved " + engine.displayName + " URL to resolve against");
        }
        if (matches.size() == 1) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null,
                    matches.get(0).profileName(), Status.INFERRED,
                    "unique endpoint + database match (no explicit link)");
        }
        if (matches.isEmpty()) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null, null,
                    Status.UNRESOLVED, "saved URL matches no discovered " + engine.displayName + " profile");
        }
        return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null, null,
                Status.UNRESOLVED, "saved URL is ambiguous: matches " + matches.size() + " profiles");
    }

    private String describeDisagreement(boolean hasServerUrl, List<ProfileRef> matches) {
        if (!hasServerUrl) {
            return "the saved URL is not a " + engine.displayName + " URL";
        }
        if (matches.isEmpty()) {
            return "the saved URL matches no discovered profile";
        }
        if (matches.size() > 1) {
            return "the saved URL is ambiguous (matches " + matches.size() + " profiles)";
        }
        return "the saved URL resolves to " + matches.get(0).profileName();
    }

    /** The parsed host/port/database of a supported server JDBC URL. */
    public record ParsedUrl(String host, int port, String database) {
    }

    /**
     * Parses a supported MariaDB JDBC URL into host, port and database. Accepts
     * the {@code jdbc:mariadb://} and {@code jdbc:mysql://} schemes, an optional
     * {@code :port}, an optional trailing database, an optional {@code ?options}
     * query, an embedded {@code user:pass@} userinfo (stripped) and a bracketed
     * IPv6 host.
     *
     * @param url the URL (may be null/blank)
     * @return the parsed parts, or null when the value is not a supported MariaDB URL
     */
    public static ParsedUrl parseMariaDbUrl(String url) {
        return parseUrl(url, Engine.MARIADB);
    }

    /** Parses a supported JDBC URL for the selected engine, or returns null when unsupported. */
    public static ParsedUrl parseUrl(String url, Engine engine) {
        if (url == null) {
            return null;
        }
        String s = url.trim();
        String postgresPrefix = "jdbc:postgresql:";
        if (engine == Engine.POSTGRESQL && s.indexOf('#') >= 0) return null;
        if (engine == Engine.POSTGRESQL && s.regionMatches(true, 0, postgresPrefix, 0, postgresPrefix.length())
                && !s.regionMatches(true, postgresPrefix.length(), "//", 0, 2)) {
            String database = s.substring(postgresPrefix.length()).split("\\?", 2)[0];
            if (database.isBlank() || database.indexOf('/') >= 0 || database.indexOf('#') >= 0) return null;
            try {
                return new ParsedUrl("localhost", POSTGRESQL_DEFAULT_PORT,
                        URLDecoder.decode(database.replace("+", "%2B"), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
        String scheme = "://";
        int schemeIndex = s.indexOf(scheme);
        boolean supported = engine == Engine.MARIADB
                ? s.regionMatches(true, 0, "jdbc:mariadb://", 0, "jdbc:mariadb://".length())
                        || s.regionMatches(true, 0, "jdbc:mysql://", 0, "jdbc:mysql://".length())
                : s.regionMatches(true, 0, "jdbc:postgresql://", 0, "jdbc:postgresql://".length());
        if (schemeIndex < 0 || !supported) {
            return null;
        }
        String rest = s.substring(schemeIndex + scheme.length());
        int query = rest.indexOf('?');
        if (query >= 0) {
            rest = rest.substring(0, query);
        }
        // Drop userinfo only from the authority, not from the database name.
        int authorityEnd = rest.indexOf('/');
        int at = rest.substring(0, authorityEnd < 0 ? rest.length() : authorityEnd).lastIndexOf('@');
        if (engine == Engine.POSTGRESQL && at >= 0) return null;
        if (at >= 0) {
            rest = rest.substring(at + 1);
        }
        // Split off the database (the first path segment after the authority).
        String database = null;
        int slash = rest.indexOf('/');
        if (slash >= 0) {
            database = rest.substring(slash + 1);
            rest = rest.substring(0, slash);
        }
        String host;
        int port = engine.defaultPort;
        if (rest.startsWith("[")) {
            int close = rest.indexOf(']');
            if (close < 0) {
                return null;
            }
            host = rest.substring(1, close);
            if (close + 1 < rest.length() && rest.charAt(close + 1) == ':') {
                port = parsePort(rest.substring(close + 2));
            } else if (close + 1 < rest.length()) {
                return null;
            }
        } else {
            int colon = rest.lastIndexOf(':');
            if (colon >= 0) {
                host = rest.substring(0, colon);
                if (engine == Engine.POSTGRESQL && host.indexOf(':') >= 0) return null;
                port = parsePort(rest.substring(colon + 1));
            } else {
                host = rest;
            }
        }
        if (host.isBlank() || (engine == Engine.POSTGRESQL && host.indexOf(',') >= 0)
                || port < 1 || port > 65535) {
            return null;
        }
        String cleanDb = (database == null) ? null : database.trim();
        if (cleanDb != null) {
            try {
                cleanDb = URLDecoder.decode(cleanDb.replace("+", "%2B"), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        if (cleanDb != null && cleanDb.isEmpty()) {
            cleanDb = null;
        }
        return new ParsedUrl(host, port, cleanDb);
    }

    /**
     * The profile name a link value references. Only a {@code "MariaDB:<name>"}
     * (case-insensitive engine prefix) counts; any other engine or a blank value
     * yields null.
     *
     * @param link the raw link value (may be null)
     * @return the referenced profile name, or null when the link is absent/not MariaDB
     */
    public static String parseExplicitLink(String link) {
        return parseExplicitLink(link, Engine.MARIADB);
    }

    /** Extracts a profile name only from a link for the selected engine. */
    public static String parseExplicitLink(String link, Engine engine) {
        if (link == null) {
            return null;
        }
        String t = link.trim();
        String prefix = engine.displayName + ":";
        if (t.regionMatches(true, 0, prefix, 0, prefix.length())) {
            String name = t.substring(prefix.length()).trim();
            return name.isEmpty() ? null : name;
        }
        return null;
    }

    /**
     * The discovered profiles the given URL points at, by normalized endpoint
     * (host + port) plus database name.
     */
    private List<ProfileRef> matchingProfiles(ParsedUrl url) {
        List<ProfileRef> out = new ArrayList<>();
        if (url.database() == null) {
            return out;
        }
        for (ProfileRef profile : profiles) {
            if (!hostsCompatible(url.host(), profile.host())) {
                continue;
            }
            if (url.port() != profile.port()) {
                continue;
            }
            if (url.database() != null && !profile.databases().contains(url.database())) {
                continue;
            }
            out.add(profile);
        }
        return out;
    }

    /** Match only the same bind address; aliases require evidence this reader does not have. */
    static boolean hostsCompatible(String a, String b) {
        String na = normalizeHost(a);
        String nb = normalizeHost(b);
        return !na.isEmpty() && na.equals(nb);
    }

    private static String normalizeHost(String host) {
        if (host == null) {
            return "";
        }
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[")) {
            int close = h.indexOf(']');
            if (close > 0) {
                h = h.substring(1, close);
            }
        }
        return h;
    }

    /**
     * Strips embedded credentials from a URL for safe display.
     *
     * @param url the URL (may be null/blank)
     * @return the URL without userinfo or query parameters, or "" when invalid
     */
    public static String sanitizeUrl(String url) {
        return sanitizeUrl(url, Engine.MARIADB);
    }

    /** Removes URL credentials and query parameters for the selected engine. */
    public static String sanitizeUrl(String url, Engine engine) {
        if (url == null || parseUrl(url, engine) == null) {
            return "";
        }
        String s = url.trim();
        int query = s.indexOf('?');
        if (query >= 0) {
            s = s.substring(0, query);
        }
        int fragment = s.indexOf('#');
        if (fragment >= 0) {
            s = s.substring(0, fragment);
        }
        String scheme = "://";
        int schemeIndex = s.indexOf(scheme);
        if (schemeIndex < 0) {
            return s;
        }
        String rest = s.substring(schemeIndex + scheme.length());
        int slash = rest.indexOf('/');
        int at = rest.substring(0, slash < 0 ? rest.length() : slash).lastIndexOf('@');
        if (at >= 0) {
            rest = rest.substring(at + 1);
        }
        return s.substring(0, schemeIndex + scheme.length()) + rest;
    }

    /**
     * The database name encoded in a MariaDB/JDBC URL, for display.
     *
     * @param url a MariaDB, JDBC or raw URL (may be {@code null})
     * @return the database name, or {@code null} when absent or the URL is invalid
     */
    public static String databaseFromUrl(String url) {
        return databaseFromUrl(url, Engine.MARIADB);
    }

    /** Extracts the database name from a supported URL. */
    public static String databaseFromUrl(String url, Engine engine) {
        ParsedUrl parsed = parseUrl(url, engine);
        return parsed == null ? null : parsed.database();
    }

    private static int parsePort(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}