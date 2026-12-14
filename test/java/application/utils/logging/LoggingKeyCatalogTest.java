package application.utils.logging;

import application.utils.config.ModuleIds;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the {@link LoggingKeyCatalog} — the SSOT of the suggested logging keys offered by
 * the logging profile editor's "Add key" dropdown and the per-row info icon.
 */
@DisplayName("LoggingKeyCatalog Tests")
class LoggingKeyCatalogTest {

    private static Set<String> keys(String moduleId) {
        Set<String> keys = new HashSet<>();
        for (LoggingKeyCatalog.KeySuggestion suggestion : LoggingKeyCatalog.suggestionsForModule(moduleId)) {
            keys.add(suggestion.key());
        }
        return keys;
    }

    @Test
    @DisplayName("the system tab offers JVM-global keys, including shared database and browser loggers")
    void systemTabOffersGlobalScopeKeys() {
        Set<String> keys = keys(ModuleIds.SYSTEM);
        assertTrue(keys.contains("level"), "the global root level");
        assertTrue(keys.contains("console.maxLines"), "the system console buffer");
        assertTrue(keys.contains("org.eclipse.jetty.level"), "Jetty");
        assertTrue(keys.contains("com.zaxxer.hikari.level"), "HikariCP");
        assertTrue(keys.contains("org.jooq.level"), "jOOQ");
        assertTrue(keys.contains("org.mariadb.jdbc.level"), "MariaDB JDBC");
        assertTrue(keys.contains("application.module.browser.level"), "browser's static logger");
        for (String staticNodeLogger : List.of(
                "application.module.node.Block.level",
                "application.module.node.Transaction.level",
                "application.module.node.TransactionType.level",
                "application.module.node.Account.level",
                "application.module.node.NodeModule.level",
                "application.module.node.db.sql.DatabaseAvailabilityChecker.level")) {
            assertTrue(keys.contains(staticNodeLogger), staticNodeLogger + " is System-scoped");
        }
        assertFalse(keys.contains("application.module.node.Signum.level"),
                "Signum logs per-node (NodeLoggers.forClass), so it is NOT a System-scope key");
        assertFalse(keys.contains("node.level"), "the node's own root level is a Node-scope key");
        assertFalse(keys.contains("application.module.node.db.store.DerivedTableManager.level"),
                "the derived-table manager uses each node's isolated context");
    }

    @Test
    @DisplayName("the node tab offers the node.* settings and the per-node motor classes")
    void nodeTabOffersNodeScopeKeys() {
        Set<String> keys = keys(ModuleIds.NODE);
        assertTrue(keys.contains("node.level"), "the node's own root level");
        assertTrue(keys.contains("node.fileLog.enable"), "the per-node file log");
        assertTrue(keys.contains("application.module.node.Signum.level"),
                "Signum logs per-node (NodeLoggers.forClass)");
        assertTrue(keys.contains("application.module.node.BlockchainProcessorImpl.level"),
                "the blockchain processor logs per-node");
        assertTrue(keys.contains("application.module.node.db.store.DerivedTableManager.level"),
                "the derived-table manager uses each node's isolated context");
        assertTrue(keys.contains("application.module.node.at.AtController.level"), "automated transactions");
        assertTrue(keys.contains("application.module.node.peer.PeerManager.level"), "peer management");
        assertTrue(keys.contains("application.module.node.web.api.http.ApiServlet.level"), "HTTP API");
        assertTrue(keys.contains("application.module.node.db.sql.SqlBlockDb.level"), "database access");
        assertTrue(keys.contains("application.module.node.services.impl.BlockServiceImpl.level"), "node services");
        assertEquals(59, keys.stream().filter(key -> key.startsWith("application.module.node.")).count(),
                "every node-scoped NodeLoggers.forClass logger is offered");
        assertFalse(keys.contains("application.module.node.Block.level"),
                "Block uses a static global logger, so it is a System-scope key, not Node");
        assertFalse(keys.contains("org.eclipse.jetty.level"), "shared library loggers are System-scope");
        assertFalse(keys.contains("com.zaxxer.hikari.level"), "shared database loggers are System-scope");
    }

    @Test
    @DisplayName("database has no separate logging scope")
    void databaseHasNoLoggingScope() {
        assertTrue(keys(ModuleIds.DATABASE).isEmpty());
        assertNull(LoggingKeyCatalog.descriptionFor("database.level"));
        for (String key : List.of("com.zaxxer.hikari.level", "org.jooq.tools.LoggerListener.level",
                "org.mariadb.jdbc.level", "org.sqlite.level", "org.postgresql.Driver.level")) {
            assertTrue(LoggingKeyCatalog.isSharedDatabaseLoggerKey(key), key);
        }
        assertFalse(LoggingKeyCatalog.isSharedDatabaseLoggerKey("org.jooqExtra.level"));
        assertFalse(LoggingKeyCatalog.isSharedDatabaseLoggerKey("application.module.node.db.sql.SqlBlockDb.level"));
    }

    @Test
    @DisplayName("the browser has no separate logging scope; its static loggers belong to System")
    void browserHasNoSeparateLoggingScope() {
        Set<String> keys = keys(ModuleIds.BROWSER);
        assertTrue(keys.isEmpty());
        assertTrue(keys(ModuleIds.SYSTEM).contains("org.cef.level"), "the CEF engine is JVM-global");
    }

    @Test
    @DisplayName("an unknown module id yields an empty suggestion list (a plain text field, no dropdown)")
    void unknownModuleYieldsNoSuggestions() {
        assertTrue(LoggingKeyCatalog.suggestionsForModule("test-mod").isEmpty());
        assertTrue(LoggingKeyCatalog.suggestionsForModule(null).isEmpty());
    }

    @Test
    @DisplayName("every suggested key carries a non-blank key, default and description (in each tab's order)")
    void everySuggestionIsComplete() {
        for (String moduleId : List.of(ModuleIds.SYSTEM, ModuleIds.NODE)) {
            List<LoggingKeyCatalog.KeySuggestion> suggestions = LoggingKeyCatalog.suggestionsForModule(moduleId);
            assertFalse(suggestions.isEmpty(), "module " + moduleId + " has curated keys");
            for (LoggingKeyCatalog.KeySuggestion suggestion : suggestions) {
                assertNotNull(suggestion.key());
                assertFalse(suggestion.key().isBlank(), "key is present for " + suggestion);
                assertFalse(suggestion.defaultValue() == null || suggestion.defaultValue().isBlank(),
                        "default is present for " + suggestion.key());
                assertNotNull(suggestion.description());
                assertFalse(suggestion.description().isBlank(), "description is present for " + suggestion.key());
            }
        }
    }

    @Test
    @DisplayName("each curated key is offered by exactly one runtime scope")
    void scopesDoNotDuplicateSuggestedKeys() {
        Set<String> system = keys(ModuleIds.SYSTEM);
        Set<String> node = keys(ModuleIds.NODE);
        Set<String> database = keys(ModuleIds.DATABASE);

        assertTrue(java.util.Collections.disjoint(system, node));
        assertTrue(java.util.Collections.disjoint(system, database));
        assertTrue(java.util.Collections.disjoint(node, database));
    }

    @Test
    @DisplayName("descriptionFor / defaultValueFor resolve a curated key and return null for an unknown one")
    void lookupHelpers() {
        assertNotNull(LoggingKeyCatalog.descriptionFor("level"));
        assertFalse(LoggingKeyCatalog.descriptionFor("level").isBlank());
        assertEquals("1500", LoggingKeyCatalog.defaultValueFor("console.maxLines"));
        assertTrue(LoggingKeyCatalog.descriptionFor("application.module.node.EconomicClustering.level")
                .contains("fork-protection"));
        assertEquals("OFF", LoggingKeyCatalog.defaultValueFor(
                "application.module.node.db.store.DerivedTableManager.level"));
        assertNull(LoggingKeyCatalog.descriptionFor("com.example.NotACatalogKey"));
        assertNull(LoggingKeyCatalog.defaultValueFor("com.example.NotACatalogKey"));
    }
}
