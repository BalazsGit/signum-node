package application.utils.logging;

import application.utils.config.ModuleIds;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The single source of truth (SSOT) for the <b>suggested logging keys</b> offered by the logging
 * profile editor's "Add key" row (the key dropdown) and the per-row info icon. Each candidate key
 * carries its property {@code key}, its {@code defaultValue} (the starting value — also the basis
 * for the editor's auto value-type), and a short user-facing {@code description} (shown by the
 * info icon; no internal layer/architecture jargon).
 * <p>
 * Keys are grouped per logging tab by the <b>runtime scope</b> each actually affects: <b>System</b>
 * = the JVM-global context (global root level, system console buffer, shared libraries and
 * application classes that use static global loggers); <b>Node</b> = this node's own context
 * ({@code node.*} and the Signum motor classes logging via a per-node
 * {@code NodeLoggers.forClass(...)} logger). The catalog is a
 * read-only reference (it never writes to disk nor changes a module's L0 defaults); adding a key
 * stays the user's explicit "Add key" action.
 * </p>
 *
 * @see ModuleLoggingProfile
 */
public final class LoggingKeyCatalog {

    private static final List<String> SHARED_DATABASE_LOGGERS = List.of(
            "com.zaxxer.hikari", "org.jooq", "org.mariadb.jdbc", "org.sqlite", "org.postgresql");

    /** Whether a level belongs to a JVM-global database library logger. */
    public static boolean isSharedDatabaseLoggerKey(String key) {
        if (key == null || !key.endsWith(".level")) {
            return false;
        }
        String logger = key.substring(0, key.length() - ".level".length());
        return SHARED_DATABASE_LOGGERS.stream()
                .anyMatch(prefix -> logger.equals(prefix) || logger.startsWith(prefix + "."));
    }

    /**
     * A suggested logging key.
     *
     * @param key          the {@code Properties} key (e.g. {@code org.eclipse.jetty.level})
     * @param defaultValue the starting value when the key is added (the editor's auto value-type
     *                     and pre-filled value are derived from it)
     * @param description  a short, user-facing explanation of the key (shown by the info icon)
     */
    public record KeySuggestion(String key, String defaultValue, String description) {
    }

    private static final List<KeySuggestion> NODE_CLASS_SUGGESTIONS = List.of(
            nodeLogger("application.module.node.Signum",
                    "Node startup, configuration loading, lifecycle and main orchestration."),
            nodeLogger("application.module.node.BlockchainProcessorImpl",
                    "Block arrival, ordering, validation and application."),
            nodeLogger("application.module.node.TransactionProcessorImpl",
                    "Unconfirmed transaction intake, ordering and validation."),
            nodeLogger("application.module.node.GeneratorImpl",
                    "Block generation and Proof-of-Commitment mining."),
            nodeLogger("application.module.node.OCLPoC",
                    "OpenCL Proof-of-Commitment plot verification."),
            nodeLogger("application.module.node.EconomicClustering",
                    "Transaction fork-protection checks against economic-clustering blocks."),
            nodeLogger("application.module.node.ShutdownManager",
                    "Coordinated node shutdown and cleanup."),
            nodeLogger("application.module.node.DebugTrace",
                    "Optional node diagnostics and debug tracing."),
            nodeLogger("application.module.node.at.AtController",
                    "Automated-transaction execution control."),
            nodeLogger("application.module.node.at.ATServiceImpl",
                    "Automated-transaction service operations."),
            nodeLogger("application.module.node.at.AtMachineProcessor",
                    "Automated-transaction virtual-machine instruction processing."),
            nodeLogger("application.module.node.at.ATProcessorCache",
                    "Automated-transaction processor cache operations."),
            nodeLogger("application.module.node.at.AtApiPlatformImpl",
                    "Platform services exposed to automated transactions."),
            nodeLogger("application.module.node.peer.Peers",
                    "Peer registry and aggregate peer operations."),
            nodeLogger("application.module.node.peer.PeerManager",
                    "Peer discovery, connection management and peer lifecycle."),
            nodeLogger("application.module.node.peer.PeerImpl",
                    "Individual peer connection state and communication."),
            nodeLogger("application.module.node.peer.PeerServlet",
                    "Incoming peer-to-peer request handling."),
            nodeLogger("application.module.node.peer.GetMilestoneBlockIds",
                    "Peer block-synchronization milestone requests."),
            nodeLogger("application.module.node.peer.GetNextBlocks",
                    "Peer requests for the next block batches."),
            nodeLogger("application.module.node.web.server.WebServerImpl",
                    "Node HTTP server lifecycle and configuration."),
            nodeLogger("application.module.node.web.server.AbstractServerConnectorBuilder",
                    "Shared HTTP and WebSocket connector setup."),
            nodeLogger("application.module.node.web.server.ServerConnectorHttpBuilderImpl",
                    "HTTP connector configuration and startup."),
            nodeLogger("application.module.node.web.server.ServerConnectorWebsocketBuilderImpl",
                    "WebSocket connector configuration and startup."),
            nodeLogger("application.module.node.web.api.http.ApiServlet",
                    "REST/HTTP API request dispatch and processing."),
            nodeLogger("application.module.node.web.api.http.LegacyDocsServlet",
                    "Legacy API documentation endpoints."),
            nodeLogger("application.module.node.web.api.http.handler.BroadcastTransaction",
                    "HTTP API transaction broadcast requests."),
            nodeLogger("application.module.node.web.api.http.handler.CreateATProgram",
                    "HTTP API automated-transaction program creation requests."),
            nodeLogger("application.module.node.web.api.http.handler.DecryptFrom",
                    "HTTP API message decryption requests."),
            nodeLogger("application.module.node.web.api.http.handler.GenerateDeeplink",
                    "HTTP API Signum deeplink generation."),
            nodeLogger("application.module.node.web.api.http.handler.GenerateDeeplinkQR",
                    "HTTP API QR generation for Signum deeplinks."),
            nodeLogger("application.module.node.web.api.http.handler.GenerateDeeplinkQRCode",
                    "HTTP API QR-code image generation for Signum deeplinks."),
            nodeLogger("application.module.node.web.api.http.handler.ParseTransaction",
                    "HTTP API transaction parsing requests."),
            nodeLogger("application.module.node.web.api.http.handler.ReadMessage",
                    "HTTP API message-reading requests."),
            nodeLogger("application.module.node.web.api.http.handler.SignTransaction",
                    "HTTP API transaction-signing requests."),
            nodeLogger("application.module.node.web.api.ws.BlockchainEventNotifier",
                    "Blockchain event delivery to WebSocket clients."),
            nodeLogger("application.module.node.web.api.ws.WebSocketConnection",
                    "WebSocket connection lifecycle and message handling."),
            nodeLogger("application.module.node.web.api.ws.WebSocketConnectionAdapter",
                    "Adapting node events and operations to WebSocket connections."),
            nodeLogger("application.module.node.web.api.ws.common.Debouncer",
                    "Debounced delivery of repeated WebSocket/API events."),
            nodeLogger("application.module.node.db.cache.DBCacheManagerImpl",
                    "Node database cache management."),
            nodeLogger("application.module.node.db.sql.DbContext",
                    "Per-node SQL context and database access setup."),
            nodeLogger("application.module.node.db.sql.DerivedSqlTable",
                    "SQL operations for derived tables."),
            nodeLogger("application.module.node.db.sql.SqlAccountStore",
                    "Account data persistence and retrieval."),
            nodeLogger("application.module.node.db.sql.SqlATStore",
                    "Automated-transaction data persistence and retrieval."),
            nodeLogger("application.module.node.db.sql.SqlBlockDb",
                    "Block database persistence and retrieval."),
            nodeLogger("application.module.node.db.sql.SqlBlockchainStore",
                    "Blockchain data persistence and retrieval."),
            nodeLogger("application.module.node.db.sql.VersionedEntitySqlTable",
                    "Versioned SQL entity-table operations."),
            nodeLogger("application.module.node.db.sql.dialects.DatabaseInstanceBaseImpl",
                    "Shared database-instance and connection setup."),
            nodeLogger("application.module.node.db.sql.dialects.DatabaseInstanceSqlite",
                    "SQLite-specific database-instance setup."),
            nodeLogger("application.module.node.db.store.DerivedTableManager",
                    "Derived-table maintenance after automated-transaction execution.", "OFF"),
            nodeLogger("application.module.node.services.impl.BlockServiceImpl",
                    "Block service operations and lookups."),
            nodeLogger("application.module.node.services.impl.IndirectIncomingServiceImpl",
                    "Indirect incoming transaction processing."),
            nodeLogger("application.module.node.services.impl.ParameterServiceImpl",
                    "Node API parameter parsing and validation."),
            nodeLogger("application.module.node.services.impl.SubscriptionServiceImpl",
                    "Subscription service operations."),
            nodeLogger("application.module.node.statistics.StatisticsManagerImpl",
                    "Collection and reporting of node statistics."),
            nodeLogger("application.module.node.transactionduplicates.TransactionDuplicatesCheckerImpl",
                    "Duplicate-transaction detection."),
            nodeLogger("application.module.node.unconfirmedtransactions.ReservedBalanceCache",
                    "Reserved-balance tracking for unconfirmed transactions."),
            nodeLogger("application.module.node.unconfirmedtransactions.UnconfirmedTransactionStoreImpl",
                    "Unconfirmed transaction pool storage and updates."),
            nodeLogger("application.module.node.util.DownloadCacheImpl",
                    "Node download cache operations."),
            nodeLogger("application.module.node.util.ThreadPool",
                    "Node-managed background task execution."));

    /** key &rarr; its suggestion (the central, cross-tab table; one description per key). */
    private static final Map<String, KeySuggestion> CATALOG = buildCatalog();
    /** module id &rarr; the ordered candidate keys offered in that tab's "Add key" dropdown. */
    private static final Map<String, List<String>> MODULE_KEYS = buildModuleKeys();

    private LoggingKeyCatalog() {
        // read-only reference — never instantiated
    }

    /**
     * The suggested keys (with defaults and descriptions) for the given module's logging tab, in
     * the per-module list order. Unknown module ids yield an empty list.
     *
     * @param moduleId the logging module id (see {@link ModuleIds})
     * @return the module's suggested keys (never null; may be empty)
     */
    public static List<KeySuggestion> suggestionsForModule(String moduleId) {
        List<String> keys = MODULE_KEYS.getOrDefault(moduleId, List.of());
        List<KeySuggestion> result = new ArrayList<>(keys.size());
        for (String key : keys) {
            KeySuggestion suggestion = CATALOG.get(key);
            if (suggestion != null) {
                result.add(suggestion);
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * The user-facing description of a logging key, or {@code null} when it is not in the catalog.
     *
     * @param key the logging key
     * @return the key's description, or {@code null}
     */
    public static String descriptionFor(String key) {
        KeySuggestion suggestion = CATALOG.get(key);
        return suggestion == null ? null : suggestion.description();
    }

    /** The catalog's default value for a key, or {@code null} when the key is unknown. */
    public static String defaultValueFor(String key) {
        KeySuggestion suggestion = CATALOG.get(key);
        return suggestion == null ? null : suggestion.defaultValue();
    }

    // ── The central key table (one description per key) ────────────────

    private static Map<String, KeySuggestion> buildCatalog() {
        Map<String, KeySuggestion> catalog = new LinkedHashMap<>();
        add(catalog, "level", "INFO",
                "The root log level of the whole application (the JVM-global logging context). "
                        + "It sets the minimum severity of events that reach the System Console and the "
                        + "terminal window. Lower levels such as TRACE or DEBUG produce much more output.");
        add(catalog, "console.maxLines", "1500",
                "How many lines the System console keeps in its buffer. The console's character cap and "
                        + "the number of startup lines replayed to a console opened later are derived from this value.");
        add(catalog, "org.eclipse.jetty.level", "OFF",
                "The Jetty embedded web server that hosts the REST / HTTP API. OFF by default; INFO adds "
                        + "per-request HTTP noise.");
        add(catalog, "javax.servlet.level", "OFF",
                "Servlet API logging shared by the embedded web server.");
        add(catalog, "com.zaxxer.hikari.level", "WARN",
                "HikariCP database connection pool. WARNING surfaces pool/connection errors while hiding "
                        + "routine connection chatter.");
        add(catalog, "com.zaxxer.hikari.HikariConfig.level", "INFO",
                "HikariCP configuration details. INFO shows pool settings during startup.");
        add(catalog, "com.zaxxer.hikari.pool.PoolBase.level", "ERROR",
                "HikariCP pool internals. ERROR avoids routine connection-pool noise.");
        add(catalog, "sun.rmi.level", "INFO",
                "JVM RMI internals shared by the application.");
        add(catalog, "javax.management.level", "INFO",
                "JVM management (JMX) logging shared by the application.");
        add(catalog, "org.jooq.level", "OFF",
                "jOOQ's shared logging. OFF by default because jOOQ is very verbose at lower levels.");
        add(catalog, "org.jooq.tools.LoggerListener.level", "OFF",
                "jOOQ's SQL statement logging (every query with its bindings). OFF by default; DEBUG prints all SQL.");
        add(catalog, "org.mariadb.jdbc.level", "WARN",
                "The MariaDB JDBC driver. WARN surfaces connection and query errors.");
        add(catalog, "org.sqlite.level", "WARN",
                "The SQLite JDBC driver. WARN surfaces connection and query errors.");
        add(catalog, "org.postgresql.level", "WARN",
                "The PostgreSQL JDBC driver. WARN surfaces connection and query errors.");
        add(catalog, "org.cef.level", "WARN",
                "The CEF/Chromium browser engine (used by the built-in browser). WARN shows engine problems "
                        + "while hiding page-level noise.");
        add(catalog, "application.module.browser.level", "INFO",
                "The built-in browser module (tabs, sessions, downloads and the signum:// pages). "
                        + "Browser loggers are shared across the application.");

        // Signum engine value-objects that log through a static (JVM-global) logger — these reach
        // the System Console, so they are System-scope keys.
        add(catalog, "application.module.node.Block.level", "INFO",
                "Block parsing and validation. These engine value-objects log to the System Console (global context).");
        add(catalog, "application.module.node.Transaction.level", "INFO",
                "Transaction parsing and validation. Logs to the System Console (global context).");
        add(catalog, "application.module.node.TransactionType.level", "INFO",
                "Per-type transaction processing (asset transfers, automated-transaction execution, etc.). "
                        + "Logs to the System Console.");
        add(catalog, "application.module.node.Account.level", "INFO",
                "Account state changes (balances, assets). Logs to the System Console.");
        add(catalog, "application.module.node.NodeModule.level", "INFO",
                "The node module lifecycle (startup, shutdown, peer management).");
        add(catalog, "application.module.node.db.sql.DatabaseAvailabilityChecker.level", "INFO",
                "Database availability probing (connection health checks).");
        // Node (per-node) context: the node.* settings ...
        add(catalog, "node.level", "INFO",
                "The default log level of this node's own logging context (the Node Console). "
                        + "Per-class overrides refine individual loggers beneath it.");
        add(catalog, "node.console.maxLines", "3000",
                "How many lines this node's console keeps in its buffer.");
        add(catalog, "node.gui.consoleLogSize", "100000",
                "This node's console document character cap (derived from the console line buffer).");
        add(catalog, "node.fileLog.enable", "true",
                "Enable the per-node rolling file log (writes the node's logs to a .log file on disk).");
        add(catalog, "node.fileLog.dir", "logs/node",
                "The directory the per-node log files are written to. Relative to the installation, so the "
                        + "log layout survives the installation being moved to another disk.");
        add(catalog, "node.fileLog.level", "INFO",
                "The minimum severity written to the per-node file log (independent of the console level).");
        add(catalog, "node.fileLog.size", "10MB",
                "The size at which the per-node log file rolls over to a new (gzipped) file.");
        add(catalog, "node.fileLog.max", "5",
                "The number of rolled (gzipped) log files to keep before the oldest is deleted.");
        NODE_CLASS_SUGGESTIONS.forEach(suggestion -> catalog.put(suggestion.key(), suggestion));

        return Collections.unmodifiableMap(catalog);
    }

    private static void add(Map<String, KeySuggestion> catalog, String key, String defaultValue, String description) {
        catalog.put(key, new KeySuggestion(key, defaultValue, description));
    }

    private static KeySuggestion nodeLogger(String className, String description) {
        return nodeLogger(className, description, "INFO");
    }

    private static KeySuggestion nodeLogger(String className, String description, String defaultValue) {
        return new KeySuggestion(className + ".level", defaultValue, description);
    }

    // ── Per-tab candidate key lists (the "Add key" dropdown order) ─────

    private static Map<String, List<String>> buildModuleKeys() {
        Map<String, List<String>> moduleKeys = new LinkedHashMap<>();
        moduleKeys.put(ModuleIds.SYSTEM, List.of(
                "level",
                "console.maxLines",
                "org.eclipse.jetty.level",
                "javax.servlet.level",
                "com.zaxxer.hikari.level",
                "com.zaxxer.hikari.HikariConfig.level",
                "com.zaxxer.hikari.pool.PoolBase.level",
                "sun.rmi.level",
                "javax.management.level",
                "org.jooq.level",
                "org.jooq.tools.LoggerListener.level",
                "org.mariadb.jdbc.level",
                "org.sqlite.level",
                "org.postgresql.level",
                "org.cef.level",
                "application.module.browser.level",
                "application.module.node.Block.level",
                "application.module.node.Transaction.level",
                "application.module.node.TransactionType.level",
                "application.module.node.Account.level",
                "application.module.node.NodeModule.level",
                "application.module.node.db.sql.DatabaseAvailabilityChecker.level"));
        List<String> nodeKeys = new ArrayList<>(List.of(
                "node.level",
                "node.console.maxLines",
                "node.gui.consoleLogSize",
                "node.fileLog.enable",
                "node.fileLog.dir",
                "node.fileLog.level",
                "node.fileLog.size",
                "node.fileLog.max"));
        NODE_CLASS_SUGGESTIONS.forEach(suggestion -> nodeKeys.add(suggestion.key()));
        moduleKeys.put(ModuleIds.NODE, nodeKeys);
        Map<String, List<String>> unmodifiable = new LinkedHashMap<>();
        moduleKeys.forEach((moduleId, keys) -> unmodifiable.put(moduleId, List.copyOf(keys)));
        return Collections.unmodifiableMap(unmodifiable);
    }
}
