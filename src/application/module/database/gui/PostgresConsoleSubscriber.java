package application.module.database.gui;

import application.utils.logging.event.LogEvent;
import application.utils.logging.event.LogFilter;
import application.utils.logging.event.LogLevelColors;
import application.utils.logging.gui.BaseConsoleSubscriber;

import java.awt.Color;
import javax.swing.text.StyledDocument;

/**
 * Console subscriber that renders PostgreSQL output into the shared
 * {@link application.utils.gui.console.UnifiedConsolePanel} — the PostgreSQL
 * counterpart of {@link MariaDbConsoleSubscriber} (P2a parity).
 * <p>
 * The subscriber is the GUI SINK of the profile's {@code ProfileLogger} bus
 * (node P8/F1 parity — see {@link PostgresConsolePanel}): it renders each
 * line verbatim (no {@code [INFO] timestamp logger - } prefix) and colors it
 * by the event's real level — INFO for normal output, WARN for the daemon's
 * {@code WARNING:} lines, ERROR for failures and {@code ERROR:}/{@code FATAL:}
 * lines. No fabricated metadata: the levels are the ones the sources
 * actually carry (the honest mapping lives in {@link PostgresProfileLogs}).
 * </p>
 * <p>
 * Thread-safety and lifecycle (EDT dispatch, line trimming, disposal) are
 * inherited from {@link BaseConsoleSubscriber}.
 * </p>
 *
 * @see BaseConsoleSubscriber
 * @see PostgresConsolePanel
 */
public final class PostgresConsoleSubscriber extends BaseConsoleSubscriber {

    /** Default maximum number of console lines kept (MariaDB console parity). */
    public static final int DEFAULT_MAX_LINES = 5000;

    /**
     * Creates the subscriber with the default sink limit and no initial filter.
     *
     * @param document the target {@code StyledDocument} (never null)
     */
    public PostgresConsoleSubscriber(StyledDocument document) {
        this(document, DEFAULT_MAX_LINES, null);
    }

    /**
     * Creates the subscriber.
     *
     * @param document the target {@code StyledDocument} (never null)
     * @param maxLines maximum line count before oldest lines are trimmed
     * @param filter   optional initial filter (null = accept all)
     */
    public PostgresConsoleSubscriber(StyledDocument document, int maxLines, LogFilter filter) {
        super(document, maxLines, filter);
    }

    @Override
    protected String formatLine(LogEvent event) {
        // Preserve the raw PostgreSQL line verbatim — no fabricated SLF4J prefix
        // or metadata — and terminate it with a newline so each event is one
        // console line (matching the Node formatter and the line-count trimming
        // / per-line search in the shared console).
        String message = event.getMessage();
        return (message == null ? "" : message) + "\n";
    }

    @Override
    protected Color resolveLineColor(LogEvent event) {
        // Honest severity only: ERROR lines use the shared ERROR color, WARN
        // lines the WARN color, everything else inherits the default INFO
        // foreground (no invented DEBUG colors).
        return LogLevelColors.colorFor(event.getLevel());
    }

    @Override
    public String toString() {
        return "PostgresConsoleSubscriber{maxLines=" + maxLines + ", disposed=" + disposed + '}';
    }
}
