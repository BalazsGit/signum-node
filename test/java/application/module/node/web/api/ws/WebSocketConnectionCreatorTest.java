package application.module.node.web.api.ws;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.eclipse.jetty.ee10.websocket.server.JettyServerUpgradeRequest;
import org.eclipse.jetty.ee10.websocket.server.JettyServerUpgradeResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The event websocket caps open connections so a single client cannot drive the per-event fan-out
 * cost unbounded. Below the cap the upgrade is accepted; at/over it the upgrade is refused with
 * HTTP 503. Reaching the cap logs once at WARN until connections are accepted again.
 */
class WebSocketConnectionCreatorTest {

    private final Object socket = new Object();
    private JettyServerUpgradeRequest request;
    private JettyServerUpgradeResponse response;
    private Logger coreLogger;
    private LoggerContext context;
    private CapturingAppender appender;

    @BeforeEach
    void setUp() {
        request = mock(JettyServerUpgradeRequest.class);
        response = mock(JettyServerUpgradeResponse.class);
        context = (LoggerContext) LogManager.getContext(false);
        coreLogger = context.getLogger(WebSocketConnectionCreator.class.getName());
        appender = new CapturingAppender();
        appender.start();
        coreLogger.addAppender(appender);
        coreLogger.setLevel(Level.WARN);
    }

    @AfterEach
    void tearDown() {
        coreLogger.removeAppender(appender);
        appender.stop();
    }

    private long warnCount() {
        return appender.events.stream().filter(e -> e.getLevel().intLevel() >= Level.WARN.intLevel()).count();
    }

    @Test
    void testCreateWebSocket_GivenConnectionsBelowLimit_AcceptsConnection() throws Exception {
        WebSocketConnectionCreator creator = new WebSocketConnectionCreator(500, () -> 499, () -> socket);

        Object created = creator.createWebSocket(request, response);

        assertSame(socket, created);
        verify(response, never()).sendError(anyInt(), anyString());
    }

    @Test
    void testCreateWebSocket_GivenLimitReached_RefusesWithServiceUnavailable() throws Exception {
        WebSocketConnectionCreator creator = new WebSocketConnectionCreator(500, () -> 500, () -> socket);

        Object created = creator.createWebSocket(request, response);

        assertNull(created);
        verify(response).sendError(eq(WebSocketConnectionCreator.SERVICE_UNAVAILABLE), anyString());
    }

    @Test
    void testCreateWebSocket_GivenLimitExceeded_RefusesConnection() throws Exception {
        WebSocketConnectionCreator creator = new WebSocketConnectionCreator(500, () -> 503, () -> socket);

        assertNull(creator.createWebSocket(request, response));
        verify(response).sendError(eq(WebSocketConnectionCreator.SERVICE_UNAVAILABLE), anyString());
    }

    @Test
    void testCreateWebSocket_GivenNoLimit_AcceptsAnyNumberOfConnections() throws Exception {
        WebSocketConnectionCreator creator = new WebSocketConnectionCreator(0, () -> 100_000, () -> socket);

        assertSame(socket, creator.createWebSocket(request, response));
    }

    @Test
    void testCreateWebSocket_GivenNegativeLimit_TreatsItAsNoLimit() throws Exception {
        WebSocketConnectionCreator creator = new WebSocketConnectionCreator(-1, () -> 100_000, () -> socket);

        assertSame(socket, creator.createWebSocket(request, response));
    }

    @Test
    void testCreateWebSocket_GivenRefusedConnection_DoesNotCreateEndpoint() throws Exception {
        WebSocketConnectionCreator creator = new WebSocketConnectionCreator(1, () -> 1, () -> {
            throw new AssertionError("endpoint must not be created for a refused connection");
        });

        assertNull(creator.createWebSocket(request, response));
    }

    @Test
    void testCreateWebSocket_GivenRepeatedRefusals_WarnsOnlyOnce() throws Exception {
        WebSocketConnectionCreator creator = new WebSocketConnectionCreator(1, () -> 1, () -> socket);

        creator.createWebSocket(request, response);
        creator.createWebSocket(request, response);
        creator.createWebSocket(request, response);

        assertEquals(1, warnCount());
    }

    @Test
    void testCreateWebSocket_GivenLimitReachedAgainAfterAccepting_WarnsAgain() throws Exception {
        AtomicInteger open = new AtomicInteger(1);
        WebSocketConnectionCreator creator = new WebSocketConnectionCreator(1, open::get, () -> socket);

        creator.createWebSocket(request, response);
        open.set(0);
        creator.createWebSocket(request, response);
        open.set(1);
        creator.createWebSocket(request, response);

        assertEquals(2, warnCount());
    }

    /** A log4j2 appender that records every event it receives, for asserting WARN counts. */
    private static class CapturingAppender extends AbstractAppender {
        final List<LogEvent> events = new CopyOnWriteArrayList<>();

        CapturingAppender() {
            super("ws-creator-capture", null, null, true);
        }

        @Override
        public void append(LogEvent event) {
            events.add(event);
        }
    }
}