package application.module.system;

import java.util.ArrayList;

import javax.swing.JComponent;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyledDocument;

import application.api.Module;
import application.api.ModuleContext;
import application.module.appearance.AppearanceModule;
import application.module.node.gui.SystemConsoleSubscriber;
import application.utils.gui.console.ConsolePanelConfiguration;
import application.utils.gui.console.UnifiedConsolePanel;
import application.utils.logging.ConsoleColorScheme;
import application.utils.logging.ConsoleLimits;
import application.utils.logging.LogScope;
import application.utils.logging.NodeLoggerRegistry;
import application.utils.logging.SystemLogger;
import application.utils.logging.event.LogFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * System Console module that aggregates ALL log events from every running profile.
 * <p>
 * Architecture:
 * <pre>
 *   ProfileLogRouter.RouterJULHandler.publish(LogRecord)
 *       |
 *       +-- dispatchToGlobalSubscribers() --> SystemConsoleSubscriber -> this UI
 *       |
 *       +-- ProfileLogContext.dispatch() --> ProfileConsoleSubscriber -> Profile UI tab
 * </pre>
 * <p>
 * Uses {@link UnifiedConsolePanel} for all console rendering, filtering, and input.
 * This module is now a thin coordinator that delegates to the unified panel.
 * </p>
 */
public class SystemConsoleModule implements Module {

    private static final Logger LOGGER = LoggerFactory.getLogger(SystemConsoleModule.class);

    private UnifiedConsolePanel unifiedPanel;
    private Runnable appearanceListener;

    @Override
    public String getId() {
        return "system-console";
    }

    @Override
    public String getDisplayName() {
        return "System Console";
    }

    @Override
    public void init(ModuleContext context) {
        // 1. Create unified panel with system console configuration.
        // The console line buffer is read from the system logging profile SSOT
        // (console.maxLines, F4 / decision D5) instead of a hard-coded constant.
        int consoleMaxLines = resolveSystemConsoleMaxLines(context);
        ConsolePanelConfiguration config = ConsolePanelConfiguration.systemConsole()
                .withShowFilterHeader(true)
                .withShowCommandInput(true)
                .withMaxLines(consoleMaxLines)
                .withColorScheme(ConsoleColorScheme.getDefault())
                .withCommandHandler(cmd -> {
                    // v4 (P1.8): the System Console routes through the universal CommandRouter —
                    // addressed commands ("-node.<profile> <cmd>") are dispatched to the matching
                    // Signum instance via the NodeModule registry; global commands (".help")
                    // execute here. Unknown targets produce an explicit error (never a silent
                    // no-op, never a "first node" fallback).
                    CommandRouter.Result result = CommandRouter.route(cmd);
                    if (result.isOk()) {
                        LOGGER.info("[SystemConsole] {}", result.getMessage());
                    } else {
                        LOGGER.warn("[SystemConsole] {}", result.getMessage());
                    }
                });

        this.unifiedPanel = new UnifiedConsolePanel(config, SystemConsoleSubscriber.class);

        // 2. Register subscriber with SystemLogger
        SystemConsoleSubscriber subscriber = (SystemConsoleSubscriber) unifiedPanel.getSubscriber();
        SystemLogger.getInstance().addSubscriber(subscriber);

        // 3. Initialize the grouped profile selector from the registry and keep
        //    it in sync as new (module, profile) scopes start logging.
        if (unifiedPanel.getFilterHeader() != null) {
            SwingUtilities.invokeLater(this::refreshProfileScopes);
            subscriber.setProfileScopeSeenListener(scope -> refreshProfileScopes());
        }

        // 4. Flush bootstrap logs that occurred before GUI initialized
        flushBootstrapLogs();

        // 5. Scroll to bottom after bootstrap logs rendered
        SwingUtilities.invokeLater(() -> unifiedPanel.scrollToBottom());

        // 6. Subscribe to appearance (LAF) changes
        appearanceListener = () -> {
            if (unifiedPanel != null) {
                unifiedPanel.applyAppearanceUpdate();
            }
        };
        AppearanceModule.registerAppearanceListener(appearanceListener);
    }

    /**
     * Flushes bootstrap logs that occurred before GUI initialized.
     * <p>
     * All lines are written in a SINGLE EDT dispatch to prevent multiple competing
     * scroll-to-bottom calls. Each line would previously trigger its own invokeLater,
     * causing scrollbar position jumping during panel initialization.
     * </p>
     */
    private void flushBootstrapLogs() {
        JTextPane textPane = unifiedPanel.getTextPane();
        if (textPane == null) {
            return;
        }

        // v4: the legacy Signum.BOOTSTRAP_LOGS static capture list was removed —
        // bootstrap logging is now owned by the per-node ProfileLogger replay
        // buffer (and the SystemLogger for app-level lines). Only the
        // "console ready" marker is appended below (single EDT dispatch).
        final ArrayList<String> linesToAppend = new ArrayList<>();
        linesToAppend.add("--- System Console initialized ---");

        SwingUtilities.invokeLater(() -> {
            try {
                StyledDocument doc = (StyledDocument) textPane.getDocument();
                SimpleAttributeSet attrs = new SimpleAttributeSet();
                for (String line : linesToAppend) {
                    if (line != null && !line.isEmpty()) {
                        int len = doc.getLength();
                        doc.insertString(len, line + "\n", attrs);
                    }
                }
            } catch (BadLocationException e) {
                // Ignore - document may have been disposed
            }
        });
    }

    /**
     * Sets the active filter on this console module.
     */
    public void setActiveFilter(LogFilter filter) {
        if (unifiedPanel != null) {
            unifiedPanel.setActiveFilter(filter);
        }
    }

    /**
     * Re-populates the filter header's grouped profile selector from the current
     * {@link NodeLoggerRegistry} scopes. Must be called on the Swing EDT.
     */
    private void refreshProfileScopes() {
        if (unifiedPanel != null && unifiedPanel.getFilterHeader() != null) {
            unifiedPanel.getFilterHeader().setProfileScopes(NodeLoggerRegistry.scopes());
        }
    }

    /**
     * Updates the profile selector in the filter header with the given scopes.
     *
     * @param scopes the known {@code (module, profile)} scopes (may be empty)
     */
    public void updateProfileList(java.util.Collection<LogScope> scopes) {
        SwingUtilities.invokeLater(() -> {
            if (unifiedPanel != null && unifiedPanel.getFilterHeader() != null) {
                unifiedPanel.getFilterHeader().setProfileScopes(scopes);
            }
        });
    }

    /**
     * Resolves the system console line buffer from the system logging profile SSOT
     * ({@code console.maxLines}, F4 / decision D5). Reads the system L1
     * ({@code conf/system/logging/default.properties}) and falls back to the L0 default
     * ({@link ConsoleLimits#DEFAULT_SYSTEM_MAX_LINES}) when the file or key is absent.
     * Reading a single properties file at bootstrap is bounded and non-fatal.
     */
    private static int resolveSystemConsoleMaxLines(ModuleContext context) {
        try {
            java.nio.file.Path confRoot = context.getConfigDirectory();
            if (confRoot != null) {
                java.nio.file.Path l1 = application.utils.config.LoggingPaths.systemL1File(confRoot.toString());
                if (java.nio.file.Files.exists(l1)) {
                    java.util.Properties props = new java.util.Properties();
                    try (java.io.InputStream in = java.nio.file.Files.newInputStream(l1)) {
                        props.load(in);
                    }
                    return ConsoleLimits.systemMaxLines(props);
                }
            }
        } catch (Exception ignored) {
            // Non-fatal: fall back to the L0 default.
        }
        return ConsoleLimits.DEFAULT_SYSTEM_MAX_LINES;
    }

    @Override
    public void start() {
        // Nothing to start - subscriber auto-processes events
    }

    @Override
    public void stop() {
        // Unregister from SystemLogger
        if (unifiedPanel != null) {
            SystemConsoleSubscriber subscriber = (SystemConsoleSubscriber) unifiedPanel.getSubscriber();
            if (subscriber != null) {
                SystemLogger.getInstance().removeSubscriber(subscriber);
            }
            unifiedPanel.dispose();
            unifiedPanel = null;
        }

        // Unregister appearance listener
        if (appearanceListener != null) {
            AppearanceModule.removeAppearanceListener(appearanceListener);
            appearanceListener = null;
        }
    }

    @Override
    public JComponent getUI() {
        return unifiedPanel;
    }

    /**
     * Returns the active SystemConsoleSubscriber (for external access if needed).
     */
    public SystemConsoleSubscriber getSubscriber() {
        if (unifiedPanel != null && unifiedPanel.getSubscriber() instanceof SystemConsoleSubscriber) {
            return (SystemConsoleSubscriber) unifiedPanel.getSubscriber();
        }
        return null;
    }
}