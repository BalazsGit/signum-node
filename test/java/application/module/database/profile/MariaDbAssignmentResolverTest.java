package application.module.database.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * Unit tests for the pure, read-only {@link MariaDbAssignmentResolver}.
 *
 * <p>Covers the redesign-plan §4 rules: explicit-link vs. saved-URL agreement
 * (confirmed / mismatch / unresolved), unique inference, ambiguity, exclusion of
 * non-MariaDB nodes, URL parsing (default port, IPv6, options, credentials,
 * {@code jdbc:mysql} alias), host compatibility and secret-free output.
 */
@DisplayName("MariaDbAssignmentResolver (read-only, pure)")
class MariaDbAssignmentResolverTest {

    private static MariaDbAssignmentResolver.ProfileRef profile(String name, String host, int port, String... dbs) {
        return new MariaDbAssignmentResolver.ProfileRef(name, host, port, List.of(dbs));
    }

    private static MariaDbAssignmentResolver.NodeLink node(String name, String url, String link) {
        return new MariaDbAssignmentResolver.NodeLink(name, url, link);
    }

    private static MariaDbAssignmentResolver.Resolution single(MariaDbAssignmentResolver resolver) {
        List<MariaDbAssignmentResolver.Resolution> out = resolver.resolve();
        assertEquals(1, out.size(), "expected exactly one resolution: " + out);
        return out.get(0);
    }

    @Test
    void confirmedWhenExplicitLinkAndSavedUrlAgree() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", "MariaDB:prod")),
                List.of(profile("prod", "localhost", 3306, "signum")));
        MariaDbAssignmentResolver.Resolution r = single(resolver);
        assertEquals(MariaDbAssignmentResolver.Status.CONFIRMED, r.status());
        assertEquals("prod", r.resolvedProfile());
    }

    @Test
    void mismatchWhenLinkAndUrlPointToDifferentProfiles() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3307/signum", "MariaDB:prod")),
                List.of(profile("prod", "localhost", 3306, "signum"),
                        profile("other", "localhost", 3307, "signum")));
        MariaDbAssignmentResolver.Resolution r = single(resolver);
        assertEquals(MariaDbAssignmentResolver.Status.MISMATCH, r.status());
        assertEquals("prod", r.resolvedProfile(), "the linked profile is the intended one");
    }

    @Test
    void mismatchWhenSavedUrlIsUnmatched() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://remotehost:3306/signum", "MariaDB:prod")),
                List.of(profile("prod", "localhost", 3306, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.MISMATCH, single(resolver).status());
    }

    @Test
    void mismatchWhenLinkPresentButUrlIsAmbiguous() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", "MariaDB:a")),
                List.of(profile("a", "localhost", 3306, "signum"),
                        profile("b", "localhost", 3306, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.MISMATCH, single(resolver).status());
    }

    @Test
    void mismatchWhenLinkPresentButSavedUrlIsNotMariaDb() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:sqlite:file:./database/SQLite/x/x.db", "MariaDB:prod")),
                List.of(profile("prod", "localhost", 3306, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.MISMATCH, single(resolver).status());
    }

    @Test
    void unresolvedWhenLinkReferencesMissingProfile() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", "MariaDB:ghost")),
                List.of(profile("prod", "localhost", 3306, "signum")));
        MariaDbAssignmentResolver.Resolution r = single(resolver);
        assertEquals(MariaDbAssignmentResolver.Status.UNRESOLVED, r.status());
        assertNull(r.resolvedProfile());
    }

    @Test
    void inferredWhenNoLinkAndEndpointPlusDatabaseUniquelyMatch() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", null)),
                List.of(profile("prod", "localhost", 3306, "signum")));
        MariaDbAssignmentResolver.Resolution r = single(resolver);
        assertEquals(MariaDbAssignmentResolver.Status.INFERRED, r.status());
        assertEquals("prod", r.resolvedProfile());
    }

    @Test
    void unresolvedWhenNoLinkAndNoProfileMatches() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://otherhost:3306/signum", null)),
                List.of(profile("prod", "localhost", 3306, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.UNRESOLVED, single(resolver).status());
    }

    @Test
    void unresolvedWhenNoLinkAndUrlIsAmbiguous() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", null)),
                List.of(profile("a", "localhost", 3306, "signum"),
                        profile("b", "localhost", 3306, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.UNRESOLVED, single(resolver).status());
    }

    @Test
    void sqliteNodeWithoutMariaDbLinkIsExcluded() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:sqlite:file:./database/SQLite/x/x.db", null)),
                List.of(profile("prod", "localhost", 3306, "signum")));
        assertTrue(resolver.resolve().isEmpty(),
                "a SQLite node with no MariaDB link is not a MariaDB assignment");
    }

    @Test
    void defaultPortAppliesWhenUrlOmitsIt() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost/signum", null)),
                List.of(profile("prod", "localhost", 3306, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.INFERRED, single(resolver).status());
    }

    @Test
    void explicitPortMustMatchTheProfilePort() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost/signum", null)),
                List.of(profile("prod", "localhost", 3307, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.UNRESOLVED, single(resolver).status());
    }

    @Test
    void localhostAndLoopbackAddressAreNotAssumedEquivalent() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", null)),
                List.of(profile("prod", "127.0.0.1", 3306, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.UNRESOLVED, single(resolver).status());
    }

    @Test
    void differentRemoteHostsAreNotCompatible() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", null)),
                List.of(profile("prod", "db.example.com", 3306, "signum")));
        assertEquals(MariaDbAssignmentResolver.Status.UNRESOLVED, single(resolver).status());
    }

    @Test
    void oneServerWithMultipleDatabasesIsAssignedToBothDatabases() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", null),
                        node("n2", "jdbc:mariadb://localhost:3306/otherdb", null)),
                List.of(profile("prod", "localhost", 3306, "signum", "otherdb")));
        List<MariaDbAssignmentResolver.Resolution> out = resolver.resolve();
        assertEquals(2, out.size());
        assertEquals("prod", out.get(0).resolvedProfile());
        assertEquals("prod", out.get(1).resolvedProfile());
    }

    @Test
    void byProfileGroupsConfirmedAndInferredByResolvedProfile() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://localhost:3306/signum", "MariaDB:prod"),
                        node("n2", "jdbc:mariadb://localhost:3306/signum", null),
                        node("n3", "jdbc:mariadb://unmatched:3306/signum", null)),
                List.of(profile("prod", "localhost", 3306, "signum")));
        LinkedHashMap<String, List<MariaDbAssignmentResolver.Resolution>> map = resolver.byProfile();
        assertEquals(2, map.get("prod").size());
        assertEquals(1, map.get(null).size());
    }

    @Test
    void parsingHandlesIpv6DefaultPortOptionsAndAlias() {
        MariaDbAssignmentResolver.ParsedUrl ipv6 =
                MariaDbAssignmentResolver.parseMariaDbUrl("jdbc:mariadb://[::1]:3307/signum");
        assertEquals("::1", ipv6.host());
        assertEquals(3307, ipv6.port());
        assertEquals("signum", ipv6.database());

        MariaDbAssignmentResolver.ParsedUrl options = MariaDbAssignmentResolver.parseMariaDbUrl(
                "jdbc:mariadb://localhost/signum?useSSL=false&rewriteBatchedStatements=true");
        assertEquals("localhost", options.host());
        assertEquals(3306, options.port());
        assertEquals("signum", options.database());

        MariaDbAssignmentResolver.ParsedUrl alias =
                MariaDbAssignmentResolver.parseMariaDbUrl("jdbc:mysql://localhost:3306/signum");
        assertEquals("localhost", alias.host());
    }

    @Test
    void parsingStripsCredentialsAndRejectsUnsupportedSchemes() {
        MariaDbAssignmentResolver.ParsedUrl parsed =
                MariaDbAssignmentResolver.parseMariaDbUrl("jdbc:mariadb://user:secret@localhost:3306/signum");
        assertEquals("localhost", parsed.host());
        assertEquals("signum", parsed.database());

        assertNull(MariaDbAssignmentResolver.parseMariaDbUrl("jdbc:sqlite:file:./x.db"));
        assertNull(MariaDbAssignmentResolver.parseMariaDbUrl("http://localhost:3306/signum"));
        assertNull(MariaDbAssignmentResolver.parseMariaDbUrl(""));
        assertNull(MariaDbAssignmentResolver.parseMariaDbUrl(null));
    }

    @Test
    void sanitizeUrlRemovesEmbeddedCredentials() {
        assertEquals("jdbc:mariadb://localhost:3306/signum",
                MariaDbAssignmentResolver.sanitizeUrl("jdbc:mariadb://user:secret@localhost:3306/signum"));
        assertEquals("jdbc:mariadb://localhost:3306/signum",
                MariaDbAssignmentResolver.sanitizeUrl("jdbc:mariadb://localhost:3306/signum"));
        assertEquals("", MariaDbAssignmentResolver.sanitizeUrl(null));
    }

    @Test
    void parseExplicitLinkOnlyRecognisesMariaDbLinks() {
        assertEquals("prod", MariaDbAssignmentResolver.parseExplicitLink("MariaDB:prod"));
        assertEquals("prod", MariaDbAssignmentResolver.parseExplicitLink("mariadb:prod"));
        assertEquals("prod", MariaDbAssignmentResolver.parseExplicitLink("MariaDB:  prod  "));
        assertNull(MariaDbAssignmentResolver.parseExplicitLink("PostgreSQL:prod"));
        assertNull(MariaDbAssignmentResolver.parseExplicitLink("MariaDB:"));
        assertNull(MariaDbAssignmentResolver.parseExplicitLink(null));
    }

    @Test
    void resolutionNeverSurfacesSecrets() {
        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(
                List.of(node("n1", "jdbc:mariadb://user:topsecret@localhost:3306/signum", "MariaDB:prod")),
                List.of(profile("prod", "localhost", 3306, "signum")));
        String surfaced = single(resolver).dbUrl();
        assertFalse(surfaced.contains("topsecret"), "no secret in the surfaced URL: " + surfaced);
        assertTrue(surfaced.contains("localhost"));
    }

    @Test
    void queryCredentialsAndMalformedUrlsAreNotExposed() {
        String secret = "topsecret";
        assertEquals("jdbc:mariadb://localhost:3306/signum",
                MariaDbAssignmentResolver.sanitizeUrl(
                        "jdbc:mariadb://user:pass@localhost:3306/signum?password=" + secret));
        assertEquals("", MariaDbAssignmentResolver.sanitizeUrl("jdbc:mariadb:user:" + secret));
    }

    @Test
    void invalidPortAndMissingDatabaseAreNotInferred() {
        var profiles = List.of(profile("prod", "localhost", 3306, "signum"));
        for (String url : List.of("jdbc:mariadb://localhost:notaport/signum",
                "jdbc:mariadb://localhost:99999/signum", "jdbc:mariadb://localhost")) {
            assertEquals(MariaDbAssignmentResolver.Status.UNRESOLVED,
                    single(new MariaDbAssignmentResolver(List.of(node("n1", url, null)), profiles)).status());
        }
    }

    @Test
    void escapedDatabaseNameMatchesWithoutChangingPlus() {
        var profiles = List.of(profile("prod", "localhost", 3306, "my db+name"));
        assertEquals(MariaDbAssignmentResolver.Status.INFERRED,
                single(new MariaDbAssignmentResolver(
                        List.of(node("n1", "jdbc:mariadb://localhost/my%20db+name", null)), profiles)).status());
    }
}