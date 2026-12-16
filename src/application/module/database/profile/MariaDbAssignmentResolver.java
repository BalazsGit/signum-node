package application.module.database.profile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Read-only resolver for MariaDB (server-engine) database-profile assignments.
 *
 * <p>A "assignment" answers: which discovered MariaDB profile does a given node
 * (module) profile's saved database connection point at? This resolver is
 * deliberately PURE: it receives the node-side links and the discovered-profile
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
 *       (the {@code "MariaDB:<profile>"} value stored in profiles.json) are read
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
 *
 * @see MariadbProfile
 */
public final class MariaDbAssignmentResolver {

    /** The MariaDB default TCP port applied when a URL or profile omits one. */
    public static final int MARIADB_DEFAULT_PORT = 3306;

    /**
     * A node (module) profile's MariaDB-relevant inputs, read by the caller from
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
     * A discovered MariaDB profile's identity, read by the caller from the
     * profile's configuration (bind address + port) and its created-database
     * names.
     *
     * @param profileName the MariaDB profile name (non-null)
     * @param host        the bind address the server listens on (may be null)
     * @param port        the TCP port (a positive value)
     * @param databases   the created database names (never null; may be empty)
     */
    public record ProfileRef(String profileName, String host, int port, List<String> databases) {
    }

    /**
     * The disposition of a node profile's MariaDB assignment.
     */
    public enum Status {
        /** An explicit valid link exists and the saved endpoint + database agree with it. */
        CONFIRMED,
        /** No valid link, but the endpoint + database uniquely match one profile. */
        INFERRED,
        /** A link exists but the saved URL does not confirm it (or the URL is not a MariaDB URL). */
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

    /**
     * @param nodes    the node-side links to resolve (non-null)
     * @param profiles the discovered-profile catalog to resolve against (non-null)
     */
    public MariaDbAssignmentResolver(List<NodeLink> nodes, List<ProfileRef> profiles) {
        this.nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes"));
        this.profiles = List.copyOf(Objects.requireNonNull(profiles, "profiles"));
    }

    /**
     * Resolves every node that participates in MariaDB (has a MariaDB URL or an
     * explicit MariaDB link). Nodes with only a SQLite/other URL and no MariaDB
     * link are not MariaDB assignments and are omitted from the result.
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
        ParsedUrl parsed = parseMariaDbUrl(url);
        String linkedProfile = parseExplicitLink(node.explicitLink());
        boolean hasMariaDbUrl = parsed != null;
        boolean hasLink = linkedProfile != null;

        // Not a MariaDB assignment: a pure SQLite/no-DB node with no MariaDB link.
        boolean mariaDbCandidate = url.regionMatches(true, 0, "jdbc:mariadb:", 0, "jdbc:mariadb:".length())
                || url.regionMatches(true, 0, "jdbc:mysql:", 0, "jdbc:mysql:".length());
        if (!hasMariaDbUrl && !hasLink && !mariaDbCandidate) {
            return null;
        }

        List<ProfileRef> matches = hasMariaDbUrl ? matchingProfiles(parsed) : List.of();
        String sanitized = sanitizeUrl(url);

        if (hasLink) {
            return resolveWithLink(node, linkedProfile, sanitized, hasMariaDbUrl, matches);
        }
        return resolveWithoutLink(node, sanitized, hasMariaDbUrl, matches);
    }

    private Resolution resolveWithLink(NodeLink node, String linkedProfile, String sanitized,
            boolean hasMariaDbUrl, List<ProfileRef> matches) {
        boolean linkExists = profiles.stream().anyMatch(p -> p.profileName().equals(linkedProfile));
        if (!linkExists) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), linkedProfile,
                    null, Status.UNRESOLVED,
                    "explicit link references a missing profile: " + linkedProfile);
        }
        if (hasMariaDbUrl && matches.size() == 1 && matches.get(0).profileName().equals(linkedProfile)) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), linkedProfile,
                    linkedProfile, Status.CONFIRMED,
                    "explicit link and saved endpoint + database agree on " + linkedProfile);
        }
        return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), linkedProfile,
                linkedProfile, Status.MISMATCH,
                "explicit link is " + linkedProfile + " but " + describeDisagreement(hasMariaDbUrl, matches));
    }

    private Resolution resolveWithoutLink(NodeLink node, String sanitized,
            boolean hasMariaDbUrl, List<ProfileRef> matches) {
        if (!hasMariaDbUrl) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null, null,
                    Status.UNRESOLVED, "no saved MariaDB URL to resolve against");
        }
        if (matches.size() == 1) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null,
                    matches.get(0).profileName(), Status.INFERRED,
                    "unique endpoint + database match (no explicit link)");
        }
        if (matches.isEmpty()) {
            return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null, null,
                    Status.UNRESOLVED, "saved URL matches no discovered MariaDB profile");
        }
        return new Resolution(node.nodeProfile(), sanitized, node.explicitLink(), null, null,
                Status.UNRESOLVED, "saved URL is ambiguous: matches " + matches.size() + " profiles");
    }

    private String describeDisagreement(boolean hasMariaDbUrl, List<ProfileRef> matches) {
        if (!hasMariaDbUrl) {
            return "the saved URL is not a MariaDB URL";
        }
        if (matches.isEmpty()) {
            return "the saved URL matches no discovered profile";
        }
        if (matches.size() > 1) {
            return "the saved URL is ambiguous (matches " + matches.size() + " profiles)";
        }
        return "the saved URL resolves to " + matches.get(0).profileName();
    }

    /** The parsed host/port/database of a supported MariaDB JDBC URL. */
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
        if (url == null) {
            return null;
        }
        String s = url.trim();
        String scheme = "://";
        int schemeIndex = s.indexOf(scheme);
        boolean mariadb = s.regionMatches(true, 0, "jdbc:mariadb://", 0, "jdbc:mariadb://".length());
        boolean mysql = s.regionMatches(true, 0, "jdbc:mysql://", 0, "jdbc:mysql://".length());
        if (schemeIndex < 0 || (!mariadb && !mysql)) {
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
        int port = MARIADB_DEFAULT_PORT;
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
                port = parsePort(rest.substring(colon + 1));
            } else {
                host = rest;
            }
        }
        if (host.isBlank() || port < 1 || port > 65535) {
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
        if (link == null) {
            return null;
        }
        String t = link.trim();
        String prefix = "MariaDB:";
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
        if (url == null || parseMariaDbUrl(url) == null) {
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
        ParsedUrl parsed = parseMariaDbUrl(url);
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