package application.utils.logging.event;

import java.awt.Color;

/**
 * Canonical, named color constants for log-level based console styling.
 * <p>
 * These are the single source of truth for the color each {@link LogLevel}
 * renders with in the GUI console (the {@code [LEVEL]} identifier) and for the
 * "Show levels" filter checkboxes. Every consumer (the per-profile and the
 * aggregated System console subscribers, and the filter header) resolves its
 * level color through {@link #colorFor(LogLevel)} so the palette stays
 * consistent in one place.
 * </p>
 *
 * <h3>Convention</h3>
 * <ul>
 *   <li>{@link #INFO} is {@code null} on purpose: INFO is the "normal" text
 *       color and therefore inherits the component's default foreground (so it
 *       adapts to light/dark themes automatically).</li>
 *   <li>A {@code null} returned by {@link #colorFor(LogLevel)} always means
 *       "use the default text foreground" and must be treated as such by the
 *       caller (do NOT pass it to a component setter unconditionally).</li>
 *   <li>WARN/ERROR use bright, high-contrast hues; DEBUG/TRACE use a muted
 *       grey so verbose output stays readable but visually recedes.</li>
 * </ul>
 *
 * @see LogLevel
 * @see application.utils.logging.gui.BaseConsoleSubscriber
 */
public final class LogLevelColors {

    /** TRACE level text color – muted grey (same family as DEBUG). */
    public static final Color TRACE = new Color(160, 160, 160);

    /** DEBUG level text color – muted grey. */
    public static final Color DEBUG = new Color(160, 160, 160);

    /**
     * INFO level text color – {@code null} = the component's default
     * foreground (the "normal" text color).
     */
    public static final Color INFO = null;

    /** WARN level text color – amber/orange. */
    public static final Color WARN = new Color(255, 187, 0);

    /** ERROR level text color – bright red. */
    public static final Color ERROR = new Color(244, 86, 93);

    private LogLevelColors() {
        // Utility class – no instances.
    }

    /**
     * Returns the display color for the given log level.
     * <p>
     * ERROR and WARN return their distinctive colors, DEBUG/TRACE return a
     * muted grey, and INFO/OFF return {@code null} (the default text
     * foreground). A {@code null} input is treated as INFO.
     * </p>
     *
     * @param level the log level, may be {@code null}
     * @return the level color, or {@code null} to use the default foreground
     */
    public static Color colorFor(LogLevel level) {
        if (level == null) {
            return INFO;
        }
        return switch (level) {
            case ERROR -> ERROR;
            case WARN -> WARN;
            case DEBUG, TRACE -> DEBUG;
            case INFO, OFF -> INFO;
        };
    }
}
