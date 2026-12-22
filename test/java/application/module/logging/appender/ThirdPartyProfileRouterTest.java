package application.module.logging.appender;

import application.utils.config.ModuleIds;
import application.utils.logging.NodeLoggerRegistry;
import application.utils.logging.ProfileLogMdc;
import application.utils.logging.SystemLogger;
import application.utils.logging.event.LogEvent;
import application.utils.logging.event.LogFilter;
import application.utils.logging.event.LogSubscriber;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Commit C: {@link ThirdPartyProfileRouter} — routes a tagged JVM-global 3rd-party
 * DB line to the owning profile's {@code ProfileLogger} (and, via its
 * forward-to-system, to the System Console carrying the tag), while leaving
 * untagged events untouched. Pinned against a real (isolated) Log4j2
 * {@code LoggerContext} with BOTH the {@link SystemConsoleAppender} and the router
 * attached to the root, exactly as
 * {@code GlobalLoggingApplier.attachGlobalConsole} does. Scenarios: (1) tagged +
 * live profile, (2) tagged + dead profile, (3) untagged, (4) idempotent re-attach
 * across a reconfigure.
 */
@DisplayName("Commit C - ThirdPartyProfileRouter (global -> profile routing)")
class ThirdPartyProfileRouterTest {

    private static final String LIVE = "router-live-" + System.nanoTime();
    private static final String DEAD = "router-dead-" + System.nanoTime();

    @TempDir
    Path tempDir;

    private LoggerContext ctx;
    private Logger ctxLogger;
    private SystemLogger systemLogger;
    private Recorder systemRecorder;

    @BeforeEach
    void setUp() throws Exception {
        SystemLogger.resetInstance();
        systemLogger = SystemLogger.getInstance();
        systemRecorder = new Recorder();
        systemLogger.addSubscriber(systemRecorder);

        Path file = tempDir.resolve("router.properties");
        Files.writeString(file, "status = ERROR\nrootLogger.level = INFO\n");
        ctx = new LoggerContext("router-test-" + System.nanoTime(), null, file.toUri());
        if (!ctx.isStarted()) {
            ctx.start();
        }
        ctxLogger = ctx.getLogger("com.zaxxer.hikari.HikariPool");

        // Attach BOTH appenders to the root, exactly as attachGlobalConsole does.
        new SystemConsoleAppender(systemLogger).attach(ctx);
        new ThirdPartyProfileRouter().attach(ctx);
        ctx.updateLoggers();
        ProfileLogMdc.clearProfile();
    }

    @AfterEach
    void tearDown() {
        NodeLoggerRegistry.unregister(ModuleIds.NODE, LIVE);
        NodeLoggerRegistry.unregister(ModuleIds.NODE, DEAD);
        ProfileLogMdc.clearProfile();
        if (ctx != null && ctx.isStarted()) {
            ctx.stop();
        }
        SystemLogger.resetInstance();
    }

    @Test
    @DisplayName("(1) tagged + live profile: profile console AND System (tagged), each exactly once")
    void taggedLiveGoesToProfileAndSystemOnce() {
        Recorder profile = recorderFor(LIVE);
        ProfileLogMdc.runWithProfile(LIVE, () -> ctxLogger.info("hikari-msg"));

        assertEquals(1, profile.events.size(), "the profile console sees the line once");
        LogEvent p = profile.events.get(0);
        assertEquals(ModuleIds.NODE, p.getModule(), "the profile copy carries the module tag");
        assertEquals(LIVE, p.getProfileName(), "the profile copy carries the profile tag");
        assertEquals("hikari-msg", p.getMessage());

        assertEquals(1, systemRecorder.events.size(), "System sees it exactly once (no duplication)");
        assertEquals(ModuleIds.NODE, systemRecorder.events.get(0).getModule(), "the System copy is tagged");
        assertEquals(LIVE, systemRecorder.events.get(0).getProfileName(), "the System copy is tagged");
    }

    @Test
    @DisplayName("(2) tagged but no live profile: System only, untagged, no profile delivery")
    void taggedDeadGoesToSystemUntagged() {
        assertNull(NodeLoggerRegistry.get(ModuleIds.NODE, DEAD), "precondition: the dead profile is not registered");
        ProfileLogMdc.runWithProfile(DEAD, () -> ctxLogger.info("ghost-msg"));

        assertEquals(1, systemRecorder.events.size(), "System sees the line once (router fallback)");
        assertNull(systemRecorder.events.get(0).getProfileName(), "the System copy is untagged (no live profile)");
    }

    @Test
    @DisplayName("(3) untagged event: System only (unchanged), the router is a no-op")
    void untaggedGoesToSystemOnly() {
        Recorder profile = recorderFor(LIVE); // live, but must NOT receive the untagged line
        ctxLogger.info("plain-msg");

        assertEquals(0, profile.events.size(), "the router must not route an untagged line to a profile");
        assertEquals(1, systemRecorder.events.size(), "System sees the untagged line once (unchanged behavior)");
        assertNull(systemRecorder.events.get(0).getProfileName());
    }

    @Test
    @DisplayName("(4) idempotent re-attach across a reconfigure delivers exactly once")
    void idempotentReattachAfterReconfigure() {
        Recorder profile = recorderFor(LIVE);
        ProfileLogMdc.runWithProfile(LIVE, () -> ctxLogger.info("before"));
        assertEquals(1, profile.events.size(), "delivery works before the reconfigure");

        ctx.reconfigure(); // P0 spike contract: detaches the programmatic appender, keeps it started
        new ThirdPartyProfileRouter().attach(ctx); // a fresh instance, as attachGlobalConsole does
        ctx.updateLoggers();
        ProfileLogMdc.runWithProfile(LIVE, () -> ctxLogger.info("after"));

        assertEquals(2, profile.events.size(), "exactly one more delivery after reconfigure + re-attach (no duplicate)");
    }

    private Recorder recorderFor(String profile) {
        Recorder r = new Recorder();
        NodeLoggerRegistry.getOrCreate(ModuleIds.NODE, profile).addSubscriber(r);
        return r;
    }

    /** Minimal event recorder (mirrors the logging package's test recorders). */
    private static final class Recorder implements LogSubscriber {
        final List<LogEvent> events = new CopyOnWriteArrayList<>();

        @Override
        public void onLogEvent(final LogEvent event) {
            events.add(event);
        }

        @Override
        public LogFilter getFilter() {
            return null;
        }
    }
}