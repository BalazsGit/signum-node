package application.module.database.gui;

import application.module.database.profile.ServerDatabaseAssignmentResolver;
import application.module.database.profile.ServerDatabaseAssignmentResolver.Engine;
import application.module.database.profile.ServerDatabaseAssignmentResolver.NodeLink;
import application.module.database.profile.ServerDatabaseAssignmentResolver.ProfileRef;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class PostgresAssignmentsPanelTest {
    @Test
    void serverTabsMatchAndRefreshAssignmentsWhenSelected() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel profiles = new JPanel();
            JPanel assignments = new JPanel();
            AtomicInteger refreshes = new AtomicInteger();
            var tabs = DatabaseConfigurationPanel.serverEngineTabs(profiles, assignments, refreshes::incrementAndGet);
            assertEquals(2, tabs.getTabCount());
            assertEquals("Profiles", tabs.getTitleAt(0));
            assertEquals("Assignments", tabs.getTitleAt(1));
            assertSame(profiles, tabs.getSelectedComponent());
            tabs.setSelectedIndex(1);
            assertSame(assignments, tabs.getSelectedComponent());
            assertEquals(1, refreshes.get());
            tabs.setSelectedIndex(0);
            tabs.setSelectedIndex(1);
            assertEquals(2, refreshes.get());
        });
    }

    @Test
    void showsPostgresAssignmentsUnassignedAndUnresolvedWithoutSecrets() {
        List<ProfileRef> profiles = List.of(
                new ProfileRef("prod", "localhost", 5432, List.of("ledger")),
                new ProfileRef("unused", "localhost", 5440, List.of("other")));
        List<NodeLink> links = List.of(
                new NodeLink("linked", "jdbc:postgresql://localhost/ledger?user=a&password=secret", "PostgreSQL:prod"),
                new NodeLink("inferred", "jdbc:postgresql:ledger", null),
                new NodeLink("drift", "jdbc:postgresql://remote/ledger", "PostgreSQL:prod"),
                new NodeLink("missing", "jdbc:postgresql://localhost/ledger", "PostgreSQL:gone"),
                new NodeLink("unknown", "jdbc:postgresql://localhost/missing", null),
                new NodeLink("multi", "jdbc:postgresql://localhost,other/ledger", null),
                new NodeLink("maria", "jdbc:mariadb://localhost/ledger", null));

        var rows = ServerDatabaseAssignmentsPanel.rowsFor(links, profiles, Engine.POSTGRESQL);

        assertEquals(7, rows.size());
        assertEquals(List.of("confirmed", "inferred", "mismatch", "unassigned",
                "unresolved", "unresolved", "unresolved"), rows.stream().map(row -> row.status()).toList());
        assertEquals(List.of("Node/linked", "Node/inferred", "Node/drift"), rows.subList(0, 3).stream()
                .map(row -> row.moduleProfile()).toList());
        assertEquals("ledger", rows.get(0).database());
        assertEquals("(none)", rows.get(3).moduleProfile());
        assertEquals("gone", rows.get(4).profile());
        assertFalse(rows.toString().contains("secret"));
        assertTrue(rows.stream().noneMatch(row -> row.moduleProfile().equals("Node/maria")));
    }

    @Test
    void postgresUrlParsingIsConservativeAndDoesNotExposeCredentials() {
        var parsed = ServerDatabaseAssignmentResolver.parseUrl("jdbc:postgresql://[::1]/db%2Bname", Engine.POSTGRESQL);
        assertEquals("::1", parsed.host());
        assertEquals(5432, parsed.port());
        assertEquals("db+name", parsed.database());
        assertEquals("jdbc:postgresql:db", ServerDatabaseAssignmentResolver.sanitizeUrl(
                "jdbc:postgresql:db?password=secret", Engine.POSTGRESQL));
        assertNull(ServerDatabaseAssignmentResolver.parseUrl(
                "jdbc:postgresql://localhost:5432,other:5432/db", Engine.POSTGRESQL));
        assertNull(ServerDatabaseAssignmentResolver.parseUrl(
                "jdbc:postgresql://user:secret@localhost/db", Engine.POSTGRESQL));
        assertNull(ServerDatabaseAssignmentResolver.parseUrl(
                "jdbc:postgresql://::1:5432/db", Engine.POSTGRESQL));
        assertNull(ServerDatabaseAssignmentResolver.parseUrl(
                "jdbc:postgresql://localhost/db#fragment", Engine.POSTGRESQL));
    }

    @Test
    void malformedOrForeignExplicitLinksAreNotInferred() {
        List<ProfileRef> profiles = List.of(new ProfileRef("prod", "localhost", 5432, List.of("ledger")));
        List<NodeLink> links = List.of(
                new NodeLink("missing-name", "jdbc:postgresql://localhost/ledger", "PostgreSQL:"),
                new NodeLink("wrong-engine", "jdbc:postgresql://localhost/ledger", "MariaDB:prod"),
                new NodeLink("no-url", "", "PostgreSQL:"),
                new NodeLink("no-link", "jdbc:postgresql://localhost/ledger", null));

        var resolutions = new ServerDatabaseAssignmentResolver(links, profiles, Engine.POSTGRESQL).resolve();

        assertEquals(List.of(ServerDatabaseAssignmentResolver.Status.UNRESOLVED,
                        ServerDatabaseAssignmentResolver.Status.UNRESOLVED,
                        ServerDatabaseAssignmentResolver.Status.UNRESOLVED,
                        ServerDatabaseAssignmentResolver.Status.INFERRED),
                resolutions.stream().map(resolution -> resolution.status()).toList());
    }

    @Test
    void readsPostgresCatalogAndConfigWithoutWriting(@TempDir Path root) throws Exception {
        Path profile = root.resolve("PostgreSQL").resolve("prod");
        Files.createDirectories(profile.resolve("data"));
        Path metadata = profile.resolve("profile.json");
        Path config = profile.resolve("data").resolve("postgresql.conf");
        String metadataText = "{\"createdDatabases\":[{\"id\":\"d1\",\"name\":\"ledger\"}]}";
        String configText = "port = 5442\nlisten_addresses = 'localhost'\n";
        Files.writeString(metadata, metadataText);
        Files.writeString(config, configText);
        try (var paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            var catalog = PostgresAssignmentReader.readProfiles();
            assertEquals(List.of(new ProfileRef("prod", "localhost", 5442, List.of("ledger"))), catalog);
            assertEquals(metadataText, Files.readString(metadata));
            assertEquals(configText, Files.readString(config));
        }
    }

    @Test
    void invalidOrUnreadablePostgresConfigurationIsReported(@TempDir Path root) throws Exception {
        Path profile = root.resolve("PostgreSQL").resolve("prod");
        Files.createDirectories(profile.resolve("data"));
        Files.writeString(profile.resolve("profile.json"), "{}");
        Path config = profile.resolve("data").resolve("postgresql.conf");
        try (var paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)).thenReturn(root);
            Files.writeString(config, "port = 70000\n");
            assertThrows(IOException.class, PostgresAssignmentReader::readProfiles);
            Files.delete(config);
            Files.createDirectory(config);
            assertThrows(IOException.class, PostgresAssignmentReader::readProfiles);
        }
    }
}
