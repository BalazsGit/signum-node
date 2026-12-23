package application.module.node.web.api.ws;

import application.module.node.*;
import application.module.node.props.Props;
import application.module.node.web.api.ws.common.Debouncer;
import application.module.node.web.api.ws.common.SimpleScheduler;
import application.module.node.web.api.ws.emitter.data.ConnectedEventData;
import application.module.node.web.api.ws.emitter.*;
import application.module.node.web.server.WebServerContext;
import org.apache.logging.log4j.Logger;

import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

public class BlockchainEventNotifier {

    private final static int SHUTDOWN_TIMEOUT_SECS = 5;
    private final static int BLOCK_PUSHED_DEBOUNCE_SECS = 1;
    private final static int IO_THREAD_COUNT = 10;
    private static BlockchainEventNotifier instance;
    private final ExecutorService notifyExecutor;
    private final Logger logger;
    private final WebServerContext context;
    private final ConcurrentHashMap<String, WebSocketConnection> connections = new ConcurrentHashMap<>();
    private final Debouncer blockPushedDebouncer;
    private SimpleScheduler heartbeat;

    public static synchronized BlockchainEventNotifier getInstance(WebServerContext context) {
        if (BlockchainEventNotifier.instance == null) {
            BlockchainEventNotifier.instance = new BlockchainEventNotifier(context);
        }
        return BlockchainEventNotifier.instance;
    }

    private BlockchainEventNotifier(WebServerContext context) {
        this.context = context;
        this.logger = context.loggers().forClass(BlockchainEventNotifier.class);
        this.blockPushedDebouncer = new Debouncer(BLOCK_PUSHED_DEBOUNCE_SECS * 1000, context.loggers());
        this.notifyExecutor = Executors.newFixedThreadPool(IO_THREAD_COUNT);
        this.context.getBlockchainProcessor().addListener(this::onBlockPushedEvent,
                BlockchainProcessor.Event.BLOCK_PUSHED);
        this.context.getTransactionProcessor().addListener(this::onPendingTransactionEvent,
                TransactionProcessor.Event.ADDED_UNCONFIRMED_TRANSACTIONS);
        initializeHeartBeat();
    }

    private void withActiveConnectionsOnly(Runnable fn) {
        if (!connections.isEmpty()) {
            fn.run();
        }
    }

    private void withHeartbeatPaused(Runnable fn) {
        heartbeat.pause();
        try {
            fn.run();
        } finally {
            heartbeat.resume();
        }
    }

    private void sendToAll(Consumer<WebSocketConnection> fn) {
        notifyExecutor.submit(() -> connections.values().forEach(fn));
    }

    public void addConnection(WebSocketConnection connection) {
        connections.put(connection.getId(), connection);

        notifyExecutor.submit(() -> {
            ConnectedEventData data = new ConnectedEventData();
            data.version = Signum.VERSION.toString();
            data.networkName = context.getPropertyService().getString(Props.NETWORK_NAME);
            data.globalHeight = context.getBlockchainProcessor().getLastBlockchainFeederHeight();
            data.localHeight = context.getBlockchain().getHeight();
            new ConnectedEventEmitter(connection).emit(data);
        });
        logger.debug("New connection: {} - Having {} connections now", connection.getId(), connections.size());
    }

    private void initializeHeartBeat() {
        int intervalSecs = context.getPropertyService().getInt(Props.API_WEBSOCKET_HEARTBEAT_INTERVAL);
        int blockTimeSecs = context.getPropertyService().getInt(Props.BLOCK_TIME);
        if (intervalSecs <= 0) {
            throw new IllegalStateException("Heartbeat interval must be > 0");
        }
        if (intervalSecs >= blockTimeSecs) {
            intervalSecs = blockTimeSecs / 2;
            logger.warn("Heartbeat interval must be less than block time ({} seconds) - set to {} seconds",
                    blockTimeSecs, intervalSecs);
        }
        heartbeat = new SimpleScheduler(intervalSecs, SHUTDOWN_TIMEOUT_SECS, () -> withActiveConnectionsOnly(
                () -> sendToAll(connection -> new HeartBeatEventEmitter(connection).emit())));
        heartbeat.start();
    }

    /** The number of currently open websocket connections. */
    public int getConnectionCount() {
        return connections.size();
    }

    public void removeConnection(WebSocketConnection connection) {
        connections.remove(connection.getId());
    }

    public void onBlockPushedEvent(Block block) {
        withActiveConnectionsOnly(
                () -> blockPushedDebouncer.debounce(
                        () -> withHeartbeatPaused(
                                () -> sendToAll(
                                        connection -> {
                                            int currentHeight = context.getBlockchainProcessor()
                                                    .getLastBlockchainFeederHeight();
                                            new BlockPushedEventEmitter(connection, currentHeight).emit(block);
                                        }))));
    }

    private void onPendingTransactionEvent(List<? extends Transaction> transactions) {
        withActiveConnectionsOnly(
                () -> withHeartbeatPaused(
                        () -> sendToAll(
                                connection -> new PendingTransactionsAddedEventEmitter(connection)
                                        .emit(transactions))));
    }

    private void shutdownNotifyExecutor() {
        if (!notifyExecutor.isTerminated()) {
            logger.info("Closing {} websocket connection(s)...", connections.size());
            notifyExecutor.submit(() -> connections.values().forEach(WebSocketConnection::close));
            notifyExecutor.shutdown();
            try {
                if (!notifyExecutor.awaitTermination(SHUTDOWN_TIMEOUT_SECS, TimeUnit.SECONDS)) {
                    notifyExecutor.shutdownNow();
                }
            } catch (InterruptedException e) {
                logger.warn("Some threads didn't terminate, forcing shutdown");
                notifyExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    public void shutdown() {
        Throwable firstException = null;
        if (heartbeat != null) {
            try {
                heartbeat.shutdown();
            } catch (Throwable t) {
                logger.error("Error shutting down heartbeat scheduler", t);
                if (firstException == null) {
                    firstException = t;
                }
            }
        }
        try {
            blockPushedDebouncer.shutdown();
        } catch (Throwable t) {
            logger.error("Error shutting down block pushed debouncer", t);
            if (firstException == null) {
                firstException = t;
            }
        }
        try {
            shutdownNotifyExecutor();
        } catch (Throwable t) {
            logger.error("Error shutting down notify executor", t);
            if (firstException == null) {
                firstException = t;
            }
        }
        if (firstException != null) {
            if (firstException instanceof RuntimeException) {
                throw (RuntimeException) firstException;
            }
            throw new RuntimeException("Graceful WebSocket shutdown not successful", firstException);
        }
    }

}
