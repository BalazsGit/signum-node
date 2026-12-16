package application.port;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the configured-port index (follow-up plan §C): snapshot assembly,
 * the "other profiles" exclusion, the incomplete-source contract (a read error
 * is never an empty state), the MariaDB {@code my.ini} port parsing and the
 * owner labels.
 */
@DisplayName("ConfiguredPorts (configured-port index)")
class ConfiguredPortsTest {

    private static PortClaim nodeClaim(String profile, String listener, int port) {
        return new PortClaim(PortClaim.Module.NODE, profile, listener, port,
                "127.0.0.1", PortClaim.Protocol.TCP, true, PortClaim.State.CONFIGURED);
    }

    private static PortClaim mariadb(String profile, int port) {
        return new PortClaim(PortClaim.Module.MARIADB, profile, "Instance", port,
                null, PortClaim.Protocol.TCP, true, PortClaim.State.CONFIGURED);
    }

    @Test
    void ownersAreGroupedByPortAcrossModules() {
        Map<String, List<PortClaim>> node = new LinkedHashMap<>();
        node.put("alpha", List.of(nodeClaim("alpha", "API.Port", 8125), nodeClaim("alpha", "P2P.Port", 10101)));
        node.put("beta", List.of(nodeClaim("beta", "API.Port", 8125)));
        Map<String, List<PortClaim>> db = new LinkedHashMap<>();
        db.put("main", List.of(mariadb("main", 3306)));

        ConfiguredPorts.Snapshot snapshot = ConfiguredPorts.fromSources(node, db);
        assertFalse(snapshot.isIncomplete());
        // Port 8125 is claimed by alpha (API) and beta (API); 10101 by alpha (P2P).
        assertEquals(2, snapshot.ownersOf(8125, null).size());
        assertEquals(1, snapshot.ownersOf(10101, null).size());
        assertEquals(1, snapshot.ownersOf(3306, null).size());
        assertTrue(snapshot.ownersOf(9999, null).isEmpty());
    }

    @Test
    void ownersOfExcludesOnlyTheProfileBeingEdited() {
        Map<String, List<PortClaim>> node = new LinkedHashMap<>();
        node.put("alpha", List.of(nodeClaim("alpha", "API.Port", 8125)));
        node.put("beta", List.of(nodeClaim("beta", "API.Port", 8125)));
        node.put("gamma", List.of(nodeClaim("gamma", "P2P.Port", 10101)));
        ConfiguredPorts.Snapshot snapshot = ConfiguredPorts.fromSources(node, Map.of());

        List<ConfiguredPorts.Owner> others = snapshot.ownersOf(8125, "alpha");
        assertEquals(1, others.size());
        assertEquals("beta", others.get(0).profile());
        // The exclusion is per-profile: the other owner stays visible.
        assertEquals(2, snapshot.ownersOf(8125, null).size());
        // Trimming + case-insensitive comparison.
        assertEquals(1, snapshot.ownersOf(8125, "  ALPHA  ").size());
    }

    @Test
    void disabledListenerIsStillRecordedButMarkedDisabled() {
        Map<String, List<PortClaim>> node = new LinkedHashMap<>();
        node.put("alpha", List.of(new PortClaim(PortClaim.Module.NODE, "alpha", "API.WebSocketPort",
                8126, "127.0.0.1", PortClaim.Protocol.TCP, false, PortClaim.State.CONFIGURED)));
        ConfiguredPorts.Snapshot snapshot = ConfiguredPorts.fromSources(node, Map.of());
        ConfiguredPorts.Owner owner = snapshot.ownersOf(8126, null).get(0);
        assertFalse(owner.enabled());
        assertEquals("Node profile 'alpha' (api.websocketport)", owner.label());
    }

    @Test
    void aMissingSourceMarksTheSnapshotIncomplete_neverEmpty() {
        ConfiguredPorts.Snapshot snapshot = ConfiguredPorts.fromSources(Map.of(), null);
        assertTrue(snapshot.isIncomplete());
        assertTrue(snapshot.ownersOf(8125, null).isEmpty());
    }

    @Test
    void anOutOfRangePortIsSkippedAndMarkedIncomplete() {
        Map<String, List<PortClaim>> node = new LinkedHashMap<>();
        node.put("alpha", List.of(nodeClaim("alpha", "API.Port", -1)));
        ConfiguredPorts.Snapshot snapshot = ConfiguredPorts.fromSources(node, Map.of());
        assertTrue(snapshot.isIncomplete());
        assertTrue(snapshot.ownersOf(8125, null).isEmpty());
    }

    @Test
    void snapshotIsDefensivelyCopied() {
        Map<String, List<PortClaim>> node = new LinkedHashMap<>();
        node.put("alpha", List.of(nodeClaim("alpha", "API.Port", 8125)));
        ConfiguredPorts.Snapshot snapshot = ConfiguredPorts.fromSources(node, Map.of());
        // The per-port owner lists are immutable views: mutating them must fail.
        try {
            snapshot.ownersOf(8125, null).clear();
            throw new AssertionError("expected UnsupportedOperationException");
        } catch (UnsupportedOperationException expected) {
            // contract holds
        }
        assertEquals(1, snapshot.ownersOf(8125, null).size());
    }

    @Test
    void ownerLabelNamesModuleAndProfile() {
        assertEquals("Node profile 'alpha' (api.port)",
                new ConfiguredPorts.Owner(PortClaim.Module.NODE, "alpha", "API.Port", 8125, true, "127.0.0.1").label());
        assertEquals("MariaDB profile 'main' (instance port)",
                new ConfiguredPorts.Owner(PortClaim.Module.MARIADB, "main", "Instance", 3306, true, null).label());
    }

    // ── MariaDB my.ini parsing ────────────────────────────────────────────────

    @Test
    void mariadbInstancePortReadsTheMysqldPortKey(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("my.ini"), String.join("\n",
                "[client]",
                "port = 3300",
                "[mysqld]",
                "# comment",
                "Port = 3307",
                "datadir = /tmp/data",
                ""));
        assertEquals(3307, ConfiguredPorts.mariadbInstancePort(dir));
    }

    @Test
    void mariadbInstancePortIgnoresOtherSectionsAndComments(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("my.ini"), String.join("\n",
                "[mysqldump]",
                "port = 9999",
                "[mysqld]",
                ";port = 8888",
                "sql_mode = ONLY_FULL_GROUP_BY",
                ""));
        assertNull(ConfiguredPorts.mariadbInstancePort(dir));
    }

    @Test
    void mariadbInstancePortHandlesMissingFileAndInvalidValues(@TempDir Path dir) throws Exception {
        assertNull(ConfiguredPorts.mariadbInstancePort(dir));
        Files.writeString(dir.resolve("my.ini"), "[mysqld]\nport = abc\n");
        assertNull(ConfiguredPorts.mariadbInstancePort(dir));
        Files.writeString(dir.resolve("my.ini"), "[mysqld]\nport=\n");
        assertNull(ConfiguredPorts.mariadbInstancePort(dir));
    }
}