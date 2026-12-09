package application.module.logging.gui;

import application.api.ModuleContext;
import application.utils.config.ModuleIds;
import application.utils.logging.LoggingModuleRegistry;
import application.utils.logging.ModuleLoggingProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The main panel of the Logging module. Contains an internal {@link JTabbedPane} with one
 * tab per registered profile-scoped logging provider (Node, Database), plus the
 * dedicated JVM-global System tab, added dynamically via
 * {@link LoggingModuleRegistry} listeners.
 * <p>
 * Each module tab is itself a {@link JTabbedPane} with:
 * <ul>
 *   <li>a "Logging Profiles" sub-tab ({@link ModuleLoggingProfilePanel}: profile CRUD);</li>
 *   <li>an "Assignments" sub-tab ({@link AssignmentPanel}: the node-profile → logging-profile
 *       associations for this module).</li>
 * </ul>
 *
 * <h3>EDT-safety</h3>
 * Provider registration may occur on the main thread (during {@code Module.start()}), so all
 * {@link JTabbedPane} mutations are dispatched to the EDT via {@link SwingUtilities#invokeLater}.
 * The panel is constructed on the main thread (during {@code Module.init()}), which is safe
 * because it is not yet attached to a frame at that point.
 *
 * @see ModuleLoggingProfilePanel
 * @see AssignmentPanel
 */
public class LoggingPanel extends JPanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(LoggingPanel.class);

    private final ModuleContext context;
    private final JTabbedPane tabbedPane;

    /** moduleId → the tab component, for idempotent add / removal. */
    private final Map<String, JComponent> moduleTabs = new ConcurrentHashMap<>();

    /** moduleId → the module tab's Assignments panel (disposed with the tab / module). */
    private final Map<String, AssignmentPanel> assignmentPanels = new ConcurrentHashMap<>();

    private final Consumer<ModuleLoggingProvider> addListener;
    private final Consumer<String> removeListener;

    public LoggingPanel(ModuleContext context) {
        super(new BorderLayout());
        this.context = context;
        this.tabbedPane = new JTabbedPane();

        // Wire the registry listeners for dynamic module tabs.
        this.addListener = provider -> addModuleTab(provider);
        this.removeListener = moduleId -> removeModuleTab(moduleId);

        LoggingModuleRegistry registry = LoggingModuleRegistry.getInstance();
        registry.addRegisteredListener(addListener);
        registry.addUnregisteredListener(removeListener);

        // Seed tabs for providers already registered (e.g. if constructed after node/db start).
        for (ModuleLoggingProvider provider : registry.getAllProviders()) {
            addModuleTab(provider);
        }

        add(tabbedPane, BorderLayout.CENTER);
    }

    private void addModuleTab(ModuleLoggingProvider provider) {
        String moduleId = provider.getModuleId();
        if (moduleTabs.containsKey(moduleId)) {
            return; // already added (idempotent)
        }
        JComponent panel = buildModuleTab(provider);
        moduleTabs.put(moduleId, panel);
        SwingUtilities.invokeLater(() -> {
            tabbedPane.addTab(provider.getProfile().getDisplayName(), panel);
            LOGGER.info("Added logging tab for module '{}' ({})", moduleId, provider.getProfile().getDisplayName());
        });
    }

    /**
     * Builds the composite tab content for a module: an inner {@link JTabbedPane} with a
     * "Logging Profiles" sub-tab (profile CRUD) and an "Assignments" sub-tab (the
     * node-profile → logging-profile associations for this module).
     * <p>
     * The profile panels run in the two-state module mode (see
     * {@link ModuleLoggingProfilePanel}): a module logging profile is a definition
     * only — it has no Apply concept, no applied state, and its rows carry only the
     * Unsaved / Saved states (no init <i>state</i>; the "Show values" filter keeps
     * just those two). The row's initialized value is nonetheless surfaced as a
     * visual cue: the row tooltip shows it as "Init value" and the value is bolded
     * while it matches. The node profile logging tab ({@code NodeLoggingPanel}) and
     * the system tab ({@link SystemLoggingPanel}) are separate, full-state panels and
     * keep their own four-state value model (runtime no-restart Apply + check-icon
     * assignment).
     *
     * @param provider the module's logging provider
     * @return the composite tab component
     */
    private JComponent buildModuleTab(ModuleLoggingProvider provider) {
        // The system context is a single context: it has no node-profile →
        // logging-profile associations, so its tab is the dedicated
        // {@link SystemLoggingPanel} — the same four-state value model, runtime
        // (no-restart) Apply and check-icon assignment as the node profile logging
        // tab, but for the single global (system) logging context (no
        // "Assignments" sub-tab).
        if (ModuleIds.SYSTEM.equals(provider.getModuleId())) {
            return new SystemLoggingPanel(provider);
        }
        JTabbedPane inner = new JTabbedPane();
        inner.addTab("Logging Profiles", new ModuleLoggingProfilePanel(context, provider, true));
        AssignmentPanel assignmentsPanel = new AssignmentPanel(context, provider);
        assignmentPanels.put(provider.getModuleId(), assignmentsPanel);
        inner.addTab("Assignments", assignmentsPanel);
        // Re-scan the assignments table when the sub-tab is activated — covers
        // changes made outside the push channel (e.g. another process / CLI).
        // The refresh is skipped while the table has unsaved row edits.
        inner.addChangeListener(e -> {
            if (inner.getSelectedComponent() == assignmentsPanel) {
                assignmentsPanel.refreshIfSafe();
            }
        });
        return inner;
    }

    private void removeModuleTab(String moduleId) {
        JComponent panel = moduleTabs.remove(moduleId);
        if (panel == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            if (tabbedPane.isAncestorOf(panel)) {
                tabbedPane.remove(panel);
            }
            LOGGER.info("Removed logging tab for module '{}'", moduleId);
        });
        AssignmentPanel assignmentsPanel = assignmentPanels.remove(moduleId);
        if (assignmentsPanel != null) {
            assignmentsPanel.dispose();
        }
    }

    /**
     * Removes the registry listeners and disposes every module tab's
     * Assignments panel (push-listener unsubscribe). Call during module
     * shutdown to avoid leaks.
     */
    public void dispose() {
        LoggingModuleRegistry registry = LoggingModuleRegistry.getInstance();
        registry.removeRegisteredListener(addListener);
        registry.removeUnregisteredListener(removeListener);
        for (AssignmentPanel panel : assignmentPanels.values()) {
            panel.dispose();
        }
        assignmentPanels.clear();
    }
}