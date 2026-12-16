package application.module.database.gui;

import application.module.database.profile.MariaDbAssignmentResolver;
import application.module.node.props.Props;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests for {@link MariaDbAssignmentReader}: the strictly read-only node-side
 * reading (each node's saved {@code DB.Url} + its explicit
 * {@code databaseProfileLink}), the profiles.json link map, and a resolver
 * integration over the disk-read links.
 */
@DisplayName("MariaDbAssignmentReader (read-only node-side reading)")
class MariaDbAssignmentReaderTest {

    private static void write(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static MariaDbAssignmentResolver.NodeLink find(
            List<MariaDbAssignmentResolver.NodeLink> links, String name) {
        return links.stream()
                .filter(link -> name.equals(link.nodeProfile()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("node link not found: " + name));
    }

    private static List<String> snapshot(Path root) throws Exception {
        try (Stream<Path> stream = Files.walk(root)) {
            return stream.map(p -> root.relativize(p).toString()).sorted().collect(Collectors.toList());
        }
    }

    @Test
    void nodeLinksReadUrlAndExplicitLinkPerNode(@TempDir Path confRoot) throws Exception {
        write(confRoot.resolve("node/profiles/nodeA.properties"),
                Props.DB_URL.getName() + "=jdbc:mariadb://localhost:3306/signum\n");
        write(confRoot.resolve("node/profiles/nodeB.properties"),
                Props.DB_URL.getName() + "=jdbc:sqlite:signum.sqlite\n");
        write(confRoot.resolve("node/profiles.json"),
                "{\"profiles\":{\"nodeA\":{\"databaseProfileLink\":\"MariaDB:prod\"}}}");

        List<MariaDbAssignmentResolver.NodeLink> links = MariaDbAssignmentReader.readNodeLinks(confRoot.toString());

        MariaDbAssignmentResolver.NodeLink a = find(links, "nodeA");
        assertEquals("jdbc:mariadb://localhost:3306/signum", a.dbUrl());
        assertEquals("MariaDB:prod", a.explicitLink());

        MariaDbAssignmentResolver.NodeLink b = find(links, "nodeB");
        assertEquals("jdbc:sqlite:signum.sqlite", b.dbUrl());
        assertNull(b.explicitLink());
    }

    @Test
    void readingIsStrictlyReadOnly_noFilesCreatedOrModified(@TempDir Path confRoot) throws Exception {
        write(confRoot.resolve("node/profiles/nodeA.properties"),
                Props.DB_URL.getName() + "=jdbc:mariadb://localhost:3306/signum\n");
        write(confRoot.resolve("node/profiles.json"),
                "{\"profiles\":{\"nodeA\":{\"databaseProfileLink\":\"MariaDB:prod\"}}}");

        List<String> before = snapshot(confRoot);
        String beforeJson = Files.readString(confRoot.resolve("node/profiles.json"));

        MariaDbAssignmentReader.readNodeLinks(confRoot.toString());
        MariaDbAssignmentReader.readDatabaseProfileLinks(confRoot.toString());

        assertEquals(before, snapshot(confRoot), "reading must not create or delete files");
        assertEquals(beforeJson, Files.readString(confRoot.resolve("node/profiles.json")),
                "reading must not modify profiles.json");
    }

    @Test
    void malformedProfilesJsonIsReported(@TempDir Path confRoot) throws Exception {
        write(confRoot.resolve("node/profiles.json"), "this is not json {{{");
        assertThrows(java.io.IOException.class,
                () -> MariaDbAssignmentReader.readDatabaseProfileLinks(confRoot.toString()));
    }

    @Test
    void missingProfilesJsonIsReported(@TempDir Path confRoot) {
        assertThrows(java.io.IOException.class,
                () -> MariaDbAssignmentReader.readDatabaseProfileLinks(confRoot.toString()));
    }

    @Test
    void readsCaseInsensitiveUrlAndRuntimeDefault(@TempDir Path confRoot) throws Exception {
        write(confRoot.resolve("node/profiles/a.properties"), "db.url=jdbc:mariadb://localhost/example\n");
        write(confRoot.resolve("node/profiles/b.properties"), "other=value\n");
        write(confRoot.resolve("node/profiles.json"), "{\"profiles\":{}}");
        var links = MariaDbAssignmentReader.readNodeLinks(confRoot.toString());
        assertEquals("jdbc:mariadb://localhost/example", find(links, "a").dbUrl());
        assertEquals(Props.DB_URL.getDefaultValue(), find(links, "b").dbUrl());
    }

    @Test
    void integration_diskReadLinksFeedResolver_confirmMariaDbOmitSqlite(@TempDir Path confRoot) throws Exception {
        write(confRoot.resolve("node/profiles/nodeA.properties"),
                Props.DB_URL.getName() + "=jdbc:mariadb://localhost:3306/signum\n");
        write(confRoot.resolve("node/profiles/nodeB.properties"),
                Props.DB_URL.getName() + "=jdbc:sqlite:signum.sqlite\n");
        write(confRoot.resolve("node/profiles.json"),
                "{\"profiles\":{\"nodeA\":{\"databaseProfileLink\":\"MariaDB:prod\"}}}");

        List<MariaDbAssignmentResolver.NodeLink> links = MariaDbAssignmentReader.readNodeLinks(confRoot.toString());
        List<MariaDbAssignmentResolver.ProfileRef> catalog = List.of(
                new MariaDbAssignmentResolver.ProfileRef("prod", "localhost", 3306, List.of("signum")));

        MariaDbAssignmentResolver resolver = new MariaDbAssignmentResolver(links, catalog);
        Map<String, List<MariaDbAssignmentResolver.Resolution>> byProfile = resolver.byProfile();

        // nodeA is CONFIRMED: a valid link agrees with the saved endpoint + database.
        List<MariaDbAssignmentResolver.Resolution> prod = byProfile.get("prod");
        assertNotNull(prod);
        assertEquals(1, prod.size());
        assertEquals(MariaDbAssignmentResolver.Status.CONFIRMED, prod.get(0).status());
        assertEquals("nodeA", prod.get(0).nodeProfile());

        // nodeB is a SQLite node (no MariaDB URL, no MariaDB link) and is omitted.
        assertEquals("jdbc:sqlite:signum.sqlite", find(links, "nodeB").dbUrl());
        assertTrue(resolver.resolve().stream().noneMatch(r -> "nodeB".equals(r.nodeProfile())));
    }
}