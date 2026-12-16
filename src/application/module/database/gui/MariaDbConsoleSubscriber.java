package application.module.database.gui;

import java.awt.Color;
import javax.swing.text.StyledDocument;

import application.utils.logging.event.LogEvent;
import application.utils.logging.event.LogFilter;
import application.utils.logging.event.LogLevelColors;
import application.utils.logging.gui.BaseConsoleSubscriber;

/**
 * Console subscriber that renders MariaDB output into the shared
 * {@link application.utils.gui.console.UnifiedConsolePanel} (redesign plan §3.1.1, P2a).
 * <p>
 * The subscriber is the GUI SINK of the profile's {@code ProfileLogger} bus
 * (node P8/F1 parity — see {@link MariaDBConsolePanel}): it renders each line
 * verbatim (no {@code [INFO] timestamp logger - } prefix) and colors it by the
 * event's real level — INFO for normal output, WARN for the daemon's
 * {@code [Warning]} lines, ERROR for failures and {@code [ERROR]} lines. No
 * fabricated metadata: the levels are the ones the sources actually carry.
 * This feeds the shared console's batch pipeline, retained-history filtering,
 * smart scroll and live search without coupling MariaDB to a Node profile.
 * </p>
 * <p>
 * Thread-safety and lifecycle (EDT dispatch, line trimming, disposal) are inherited
 * from {@link BaseConsoleSubscriber}.
 * </p>
 *
 * @see BaseConsoleSubscriber
 * @see MariaDBConsolePanel
 */
public final class MariaDbConsoleSubscriber extends BaseConsoleSubscriber {

    /** Default maximum number of console lines kept (matches the previous MariaDB console). */
    public static final int DEFAULT_MAX_LINES = 5000;

    /**
     * Creates the subscriber with the default sink limit and no initial filter.
     *
     * @param document the target {@code StyledDocument} (never null)
     */
    public MariaDbConsoleSubscriber(StyledDocument document) {
        this(document, DEFAULT_MAX_LINES, null);
    }

    /**
     * Creates the subscriber.
     *
     * @param document the target {@code StyledDocument} (never null)
     * @param maxLines maximum line count before oldest lines are trimmed
     * @param filter   optional initial filter (null = accept all)
     */
    public MariaDbConsoleSubscriber(StyledDocument document, int maxLines, LogFilter filter) {
        super(document, maxLines, filter);
    }

    @Override
    protected String formatLine(LogEvent event) {
        // Preserve the raw MariaDB line verbatim — no fabricated SLF4J prefix or metadata —
        // and terminate it with a newline so each event is one console line (matching the
        // Node formatter and the line-count trimming / per-line search in the shared console).
        String message = event.getMessage();
        return (message == null ? "" : message) + "\n";
    }

    @Override
    protected Color resolveLineColor(LogEvent event) {
        // Honest severity only: ERROR lines use the shared ERROR color, everything else
        // inherits the default INFO foreground (no invented WARN/DEBUG colors).
        return LogLevelColors.colorFor(event.getLevel());
    }

    @Override
    public String toString() {
        return "MariaDbConsoleSubscriber{maxLines=" + maxLines + ", disposed=" + disposed + '}';
    }
}