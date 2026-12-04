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
    @DisplayName("the system tab offers the JVM-global keys (root level, console, libraries, global engine value-objects)")
    void systemTabOffersGlobalScopeKeys() {
        Set<String> keys = keys(ModuleIds.SYSTEM);
        assertTrue(keys.contains("level"), "the global root level");
        assertTrue(keys.contains("console.maxLines"), "the system console buffer");
        assertTrue(keys.contains("org.eclipse.jetty.level"), "Jetty");
        assertTrue(keys.contains("com.zaxxer.hikari.level"), "HikariCP");
        assertTrue(keys.contains("application.module.node.Block.level"),
                "Block logs to the System Console (static global logger)");
        assertFalse(keys.contains("application.module.node.Signum.level"),
                "Signum logs per-node (NodeLoggers.forClass), so it is NOT a System-scope key");
        assertFalse(keys.contains("node.level"), "the node's own root level is a Node-scope key");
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
        assertFalse(keys.contains("application.module.node.Block.level"),
                "Block uses a static global logger, so it is a System-scope key, not Node");
    }

    @Test
    @DisplayName("the database tab offers the database-connectivity loggers")
    void databaseTabOffersDatabaseKeys() {
        Set<String> keys = keys(ModuleIds.DATABASE);
        assertTrue(keys.contains("com.zaxxer.hikari.level"), "HikariCP");
        assertTrue(keys.contains("org.jooq.Constants.level"), "jOOQ");
        assertTrue(keys.contains("org.postgresql.level"), "PostgreSQL driver");
    }

    @Test
    @DisplayName("the browser tab offers the browser module and the CEF engine")
    void browserTabOffersBrowserKeys() {
        Set<String> keys = keys(ModuleIds.BROWSER);
        assertTrue(keys.contains("application.module.browser.level"), "the browser module");
        assertTrue(keys.contains("org.cef.level"), "the CEF engine");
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
        for (String moduleId : List.of(ModuleIds.SYSTEM, ModuleIds.NODE, ModuleIds.DATABASE, ModuleIds.BROWSER)) {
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
    @DisplayName("descriptionFor / defaultValueFor resolve a curated key and return null for an unknown one")
    void lookupHelpers() {
        assertNotNull(LoggingKeyCatalog.descriptionFor("level"));
        assertFalse(LoggingKeyCatalog.descriptionFor("level").isBlank());
        assertEquals("1500", LoggingKeyCatalog.defaultValueFor("console.maxLines"));
        assertNull(LoggingKeyCatalog.descriptionFor("com.example.NotACatalogKey"));
        assertNull(LoggingKeyCatalog.defaultValueFor("com.example.NotACatalogKey"));
    }
}
