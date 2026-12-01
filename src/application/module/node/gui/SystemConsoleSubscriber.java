package application.module.node.gui;

import java.awt.Color;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import javax.swing.text.StyledDocument;

import application.utils.logging.ConsoleColorScheme;
import application.utils.logging.LogScope;
import application.utils.logging.event.LogEvent;
import application.utils.logging.event.LogFilter;
import application.utils.logging.event.LogLevelColors;
import application.utils.logging.gui.BaseConsoleSubscriber;

/**
 * Aggregating log subscriber that collects events from ALL running profiles
 * and displays them in a single shared console with profile-based color coding.
 * <p>
 * Architecture:
 * <pre>
 *   SystemLogger ─→ SystemConsoleSubscriber ─→ LogEventBatcher ─→ EDT ─→ StyledDocument
 *   ProfileLogger("node.mainnet") ──┐
 *   ProfileLogger("node.testnet")  ──┤──→ (forwardToSystem)
 *   ProfileLogger("database.x")    ──┘
 * </pre>
 * <p>
 * <h3>Key Differences from {@link ProfileConsoleSubscriber}</h3>
 * <ul>
 *   <li><b>Multi-profile:</b> Receives events from all registered profiles, not just one.</li>
 *   <li><b>Profile tag:</b> Each line is prefixed with a colored profile identifier.</li>
 *   <li><b>Dynamic filter:</b> Supports runtime filter changes via {@link BaseConsoleSubscriber#setFilter(LogFilter)}.</li>
 *   <li><b>Color scheme:</b> Uses {@link ConsoleColorScheme} for per-profile color coding.</li>
 * </ul>
 * </p>
 * <p>
 * <h3>Thread Safety</h3>
 * Events arrive from arbitrary threads. All StyledDocument mutations are dispatched
 * to the EDT via {@link application.utils.logging.event.LogEventBatcher} with time/count thresholds.
 * </p>
 * <p>
 * <h3>Lifecycle</h3>
 * Created once for the global SystemConsole panel. When disposed,
 * {@link BaseConsoleSubscriber#dispose()} flushes remaining buffered events and stops the batcher.
 * </p>
 * <p>
 * <h3>Log Format</h3>
 * Uses {@link application.utils.logging.TerminalFormatLogFormatter} to produce terminal-matching output with profile tag:
 * <pre>
 *   [INFO] 2026-07-12 13:52:20 <hdhdh>: application.module.node.Signum - Initializing...
 * </pre>
 * </p>
 *
 * @see ConsoleColorScheme
 * @see ProfileConsoleSubscriber
 * @see BaseConsoleSubscriber
 */
public final class SystemConsoleSubscriber extends BaseConsoleSubscriber {

    /** Default maximum console line count to prevent unbounded memory growth */
    public static final int DEFAULT_MAX_LINES = 1000;

    // ── Color scheme ─────────────────────────────────────────────────────
    // Level colors come from {@link LogLevelColors}; per-profile (message)
    // colors come from the injected {@link ConsoleColorScheme}.

    // ── Fields ───────────────────────────────────────────────────────────

    /** Per-profile color scheme for blended coloring */
    private final ConsoleColorScheme colorScheme;

    /**
     * Qualified {@code module.profile} names seen so far by this subscriber.
     * Used to fire {@link #profileScopeSeenListener} exactly once per new
     * profile, so the owning UI can grow its grouped profile selector without
     * polling.
     */
    private final Set<String> seenQualifiedScopes = ConcurrentHashMap.newKeySet();

    /**
     * Optional callback (invoked on the EDT) fired when a log event arrives
     * from a {@code (module, profile)} scope this subscriber has not seen
     * before. The owning console module uses it to refresh the grouped profile
     * selector with the newly appearing profile.
     */
    private volatile Consumer<LogScope> profileScopeSeenListener;

    // ── Constructors ─────────────────────────────────────────────────────

    /**
     * Creates a subscriber using the default ConsoleColorScheme.
     *
     * @param document the target StyledDocument (never null)
     */
    public SystemConsoleSubscriber(StyledDocument document) {
        this(document, DEFAULT_MAX_LINES, null);
    }

    /**
     * Creates a subscriber with custom settings.
     *
     * @param document the target StyledDocument (never null)
     * @param maxLines maximum line count before trimming oldest lines
     * @param filter   optional initial event filter (null = accept all)
     */
    public SystemConsoleSubscriber(StyledDocument document, int maxLines, LogFilter filter) {
        this(ConsoleColorScheme.getDefault(), document, maxLines, filter);
    }

    /**
     * Creates a subscriber with a custom ConsoleColorScheme.
     *
     * @param colorScheme the color scheme for profile coloring (never null)
     * @param document    the target StyledDocument (never null)
     * @param maxLines    maximum line count before trimming
     * @param filter      optional initial event filter (null = accept all)
     */
    public SystemConsoleSubscriber(ConsoleColorScheme colorScheme, StyledDocument document,
                                   int maxLines, LogFilter filter) {
        super(document, maxLines, filter);

        if (colorScheme == null) {
            throw new NullPointerException("ConsoleColorScheme must not be null");
        }
        this.colorScheme = colorScheme;
    }

    // ── Template Method Hooks ────────────────────────────────────────────

    @Override
    protected String formatLine(LogEvent event) {
        return formatAggregatedLine(event);
    }

    @Override
    protected List<Segment> resolveSegments(LogEvent event) {
        String full = formatLine(event);
        if (full == null || full.isEmpty()) {
            return List.of();
        }
        // Render the leading "[LEVEL] " identifier in its level color and the
        // remaining body (timestamp, profile tag, logger name, message) in the
        // per-profile/module color, so the level and the source profile are both
        // distinguishable at a glance (INFO keeps the default text color).
        String prefix = "[" + event.getLevel().getDisplayName() + "] ";
        if (!full.startsWith(prefix)) {
            // Unexpected format: fall back to a single composite-colored line.
            return List.of(new Segment(full, resolveLineColor(event)));
        }
        Color levelColor = LogLevelColors.colorFor(event.getLevel());
        Color profileColor = resolveProfileColor(event);
        return List.of(
                new Segment(prefix, levelColor),
                new Segment(full.substring(prefix.length()), profileColor));
    }

    @Override
    protected Color resolveLineColor(LogEvent event) {
        // Composite (whole-line) color: the profile color blended with the level
        // color. Retained as the fallback for unexpected formats and for
        // diagnostics; the multi-segment renderer in
        // {@link #resolveSegments(LogEvent)} is the primary rendering path.
        return blendColors(resolveProfileColor(event), LogLevelColors.colorFor(event.getLevel()));
    }

    /**
     * Resolves the per-profile (message) color for an event, keying by the
     * qualified {@code module.profile} name and falling back to the bare profile
     * name for legacy custom colors keyed by the bare name.
     *
     * @param event the log event to resolve a color for (never null)
     * @return the profile color (never null)
     */
    private Color resolveProfileColor(LogEvent event) {
        String profile = event.getProfileName();
        String module = event.getModule();
        String qualified = (module != null && profile != null && !profile.isEmpty())
                ? module + "." + profile
                : profile;
        return colorScheme.resolveEventColor(qualified, profile);
    }

    // ── Log Line Formatting (Aggregated View) ───────────────────────────

    /**
     * Formats a log event for the aggregated system console.
     * Uses {@link application.utils.logging.TerminalFormatLogFormatter} with profile tag to match terminal output:
     * <pre>
     *   [LEVEL] yyyy-MM-dd HH:mm:ss <profile>: loggerName - message
     * </pre>
     * For events without a profile, uses "<system>" as the tag.
     */
    private String formatAggregatedLine(LogEvent event) {
        String profile = event.getProfileName();
        String module = event.getModule();
        // Prefer the qualified (module.profile) tag; fall back to the bare profile
        // name, then to "system" for unscoped/bootstrap events.
        String profileTag;
        if (module != null && profile != null && !profile.isEmpty()) {
            profileTag = module + "." + profile;
        } else if (profile != null && !profile.isEmpty()) {
            profileTag = profile;
        } else {
            profileTag = "system";
        }
        return formatter.formatWithProfile(event, profileTag);
    }

    // ── Dynamic profile discovery ─────────────────────────────────────────

    /**
     * Forwards the event to the base subscriber and, the first time a new
     * {@code (module, profile)} scope is observed, fires
     * {@link #profileScopeSeenListener} (on the EDT) so the owning UI can add
     * it to the grouped profile selector.
     *
     * @param event the incoming log event (never null)
     */
    @Override
    public void onLogEvent(LogEvent event) {
        super.onLogEvent(event);
        maybeNotifyNewScope(event);
    }

    /**
     * Registers a callback fired (on the EDT) the first time a log event
     * arrives from each distinct {@code (module, profile)} scope.
     *
     * @param listener the callback, or {@code null} to clear
     */
    public void setProfileScopeSeenListener(Consumer<LogScope> listener) {
        this.profileScopeSeenListener = listener;
    }

    /**
     * Fires {@link #profileScopeSeenListener} the first time the given scope is
     * seen. May be called from any thread; the callback is dispatched to the EDT.
     */
    private void maybeNotifyNewScope(LogEvent event) {
        LogScope scope = event.getScope();
        if (scope == null) {
            return;
        }
        if (seenQualifiedScopes.add(scope.qualifiedName())) {
            Consumer<LogScope> listener = profileScopeSeenListener;
            if (listener != null) {
                SwingUtilities.invokeLater(() -> listener.accept(scope));
            }
        }
    }

    // ── Color Blending ───────────────────────────────────────────────────

    /**
     * Blends a profile color with a level color.
     * If levelColor is null (INFO/default), returns the profile color unchanged.
     * Otherwise, averages the RGB components for a composite hint.
     */
    private static Color blendColors(Color profileColor, Color levelColor) {
        if (levelColor == null) {
            return profileColor;
        }
        if (profileColor == null) {
            return levelColor;
        }

        int r = (profileColor.getRed() + levelColor.getRed()) >> 1;
        int g = (profileColor.getGreen() + levelColor.getGreen()) >> 1;
        int b = (profileColor.getBlue() + levelColor.getBlue()) >> 1;
        return new Color(r, g, b);
    }

    // ── Convenience Methods ─────────────────────────────────────────────

    /** @return the ConsoleColorScheme used by this subscriber */
    public ConsoleColorScheme getColorScheme() {
        return colorScheme;
    }

    @Override
    public String toString() {
        return "SystemConsoleSubscriber{disposed=" + disposed + ", filter=" + filter + '}';
    }
}