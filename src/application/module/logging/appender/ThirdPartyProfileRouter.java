package application.module.logging.appender;

import application.utils.config.ModuleIds;
import application.utils.logging.NodeLoggerRegistry;
import application.utils.logging.ProfileLogMdc;
import application.utils.logging.ProfileLogger;
import application.utils.logging.SystemLogger;
import org.apache.logging.log4j.core.LogEvent;

/**
 * Global-context &rarr; per-profile bridge for the JVM-global 3rd-party DB lines
 * (HikariCP / jOOQ / JDBC driver). These loggers live in the GLOBAL
 * {@code LoggerContext} (the libraries are JVM-global singletons), so their lines
 * would otherwise all pile into the System Console with no way to tell which node
 * profile produced them.
 * <p>
 * Routing is TAG-based: a node profile's own HikariCP pool threads carry the
 * {@link ProfileLogMdc} tag (set by {@code ProfileAwareThreadFactory}). This appender
 * reads the tag from the (synchronous) event thread; when the tag is present AND the
 * profile is live in {@link NodeLoggerRegistry}, it forwards the line to the owning
 * {@link ProfileLogger}, which relays it to the profile console AND — via its
 * forward-to-system — to the System Console <b>carrying the tag</b>.
 * </p>
 * <p>
 * <b>No duplication, no level change:</b> tagged events are skipped by the
 * {@link SystemConsoleAppender} (see its {@code append}), so a tagged line reaches the
 * System Console exactly once (the tagged copy from the profile forward). A tagged
 * event whose profile is no longer live falls back to the plain System delivery (this
 * appender's {@code target}); an untagged event is left entirely to the
 * {@link SystemConsoleAppender} (zero regression). This appender does NO level
 * filtering and changes no level policy (the 3rd-party levels stay under the System
 * scope).
 * </p>
 *
 * <p>Headless-safe (no Swing).</p>
 *
 * @see ConsoleBusAppender
 * @see SystemConsoleAppender
 * @see ProfileLogMdc
 */
public final class ThirdPartyProfileRouter extends ConsoleBusAppender {

    /** Appender name on the global context's root logger (re-attach dedup key). */
    public static final String NAME = "thirdPartyProfileRouter";

    /**
     * Creates the router bound to the singleton SystemLogger (the destination for the
     * tagged-but-dead-profile fallback).
     */
    public ThirdPartyProfileRouter() {
        super(NAME, SystemLogger.getInstance());
    }

    /**
     * @param systemLogger the fallback System bus for a tagged event whose profile is
     *                     not (any longer) live (tests may inject a dedicated instance)
     */
    public ThirdPartyProfileRouter(final SystemLogger systemLogger) {
        super(NAME, systemLogger);
    }

    @Override
    public void append(final LogEvent event) {
        if (!isStarted() || event == null) {
            return;
        }
        final String profile = ProfileLogMdc.getProfile();
        if (profile == null) {
            return; // untagged: the SystemConsoleAppender owns it (unchanged behavior)
        }
        final ProfileLogger profileLogger = NodeLoggerRegistry.get(ModuleIds.NODE, profile);
        if (profileLogger == null) {
            // tagged but the profile is not (any longer) live: fall back to the plain
            // System delivery so the line is not lost (the SystemConsoleAppender skips
            // tagged events, so this is the only System path for it).
            target.forward(toBusEvent(event));
            return;
        }
        // Live profile: forward a scope-stamped copy to the owning ProfileLogger. It
        // relays to the profile console and (via forward-to-system) to the System
        // Console carrying the (module, profile) tag.
        profileLogger.forward(toBusEvent(event).toBuilder()
                .module(ModuleIds.NODE)
                .profileName(profile)
                .build());
    }
}
