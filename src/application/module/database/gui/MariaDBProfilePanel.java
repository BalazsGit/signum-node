package application.module.database.gui;

import application.module.database.api.MariaDbApiModels.MainVersionInfo;
import application.module.database.api.MariaDbApiModels.SubVersionInfo;
import application.module.database.gui.DatabaseConfigurationPanel.PropertyRow;
import application.module.database.profile.MariadbProfile;
import com.google.gson.JsonObject;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import java.awt.BorderLayout;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * MariaDB per-profile panel with the shared lifecycle toolbar and configuration.
 * <p>
 * Composition (node {@code NodeProfilePanel} pattern, plan §3.3):
 * </p>
 * <ul>
 *   <li><b>header</b> — {@link MariaDBInfoBar} (identity / state / conflict
 *       chips) over the {@link MariaDBToolbar} (Start / Stop / Restart with
 *       the pending spinner),</li>
 *   <li><b>Console tab</b> — {@link MariaDBConsolePanel}: the
 *       {@link MariaDBServerTasks} lifecycle output sink + daemon log tail +
 *       command input,</li>
 *   <li><b>Configuration tab</b> — the section-stacked editor.</li>
 * </ul>
 * <p>
 * The facade keeps the container ({@link MariaDBPanel}) contract — every
 * method the container calls is delegated to the corresponding editor.
 * </p>
 */
public class MariaDBProfilePanel extends JPanel {

    private final String profileName;
    private final MariadbProfile profile;
    private final MariaDBConfigurationPanel configuration;
    private final MariaDBInfoBar infoBar;
    private final MariaDBServerTasks.Listener infoBarStateListener;
    private final MariaDBToolbar toolbar;
    private final MariaDBServerTasks tasks;
    private final MariaDBConsolePanel console;
    private final JTabbedPane tabs;

    /** Tab-icon refresher (NodePanel pattern) — see {@link #setTabIconRefresher(Runnable)}. */
    private Runnable tabIconRefresher;
    /** The tasks-bridge listener behind {@link #tabIconRefresher} (identity for removal). */
    private MariaDBServerTasks.Listener tabIconListener;

    /**
     * Creates the composed per-profile panel.
     *
     * @param mariadbProfileName the database profile this panel manages
     */
    public MariaDBProfilePanel(String mariadbProfileName) {
        this(new MariadbProfile(mariadbProfileName != null && !mariadbProfileName.trim().isEmpty()
                ? mariadbProfileName.trim() : null));
    }

    MariaDBProfilePanel(MariadbProfile profile) {
        super(new BorderLayout());
        this.profile = java.util.Objects.requireNonNull(profile, "profile");
        this.profileName = profile.getProfileName();

        // P1 control surface + non-modal lifecycle bridge.
        this.tasks = new MariaDBServerTasks(profile);
        this.infoBar = new MariaDBInfoBar(profile);
        this.infoBarStateListener = (previous, current) -> infoBar.updateState(current);
        this.tasks.addListener(infoBarStateListener);
        this.infoBar.updateState(tasks.getState());
        this.toolbar = new MariaDBToolbar();
        this.toolbar.attach(tasks);

        // The console includes the MariaDB server's own output.
        this.console = new MariaDBConsolePanel(profile);
        this.console.attach(tasks);
        this.tabs = new JTabbedPane();
        this.tabs.addTab("Console", console);
        this.configuration = new MariaDBConfigurationPanel(profile, tasks);
        this.configuration.setProfileProgressSink(console::appendLine);
        this.tabs.addTab("Configuration", this.configuration);

        JPanel north = new JPanel(new BorderLayout());
        north.add(infoBar, BorderLayout.NORTH);
        north.add(toolbar, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);

        // Derive the initial state from reality (server already running?).
        tasks.refresh();
    }

    // ── composition accessors ───────────────────────────────────────────────

    /** The section-stacked configuration content. */
    public MariaDBConfigurationPanel getConfigurationContent() {
        return configuration;
    }

    /** The profile info bar (header chips). */
    public MariaDBInfoBar getInfoBar() {
        return infoBar;
    }

    /** The Start/Stop/Restart toolbar. */
    public MariaDBToolbar getToolbar() {
        return toolbar;
    }

    /** The non-modal lifecycle bridge. */
    public MariaDBServerTasks getTasks() {
        return tasks;
    }

    /** The console tab. */
    public MariaDBConsolePanel getConsole() {
        return console;
    }

    /** The tab strip (Console / Configuration). */
    public JTabbedPane getTabs() {
        return tabs;
    }

    /** The database profile name this panel manages. */
    public String getMariaDBProfileName() {
        return profileName;
    }

    /** The {@link MariadbProfile} owned by this panel. */
    public MariadbProfile getProfile() {
        return profile;
    }

    // ── host contract (DatabaseEnginePanel) ────────────────────────────────

    /**
     * The host unsaved-changes contract includes all section editor drafts.
     */
    public boolean hasUnsavedChanges() {
        return configuration.hasUnsavedChanges();
    }

    /**
     * The host unsaved-changes report.
     */
    public String getUnsavedChangesReport() {
        return configuration.getUnsavedChangesReport();
    }

    /** @see MariaDBLegacyProfilePanel#getCurrentProfileSettings() */
    public JsonObject getCurrentProfileSettings() {
        return configuration.initializationEditor().getCurrentProfileSettings();
    }

    /** @see MariaDBLegacyProfilePanel#setAppliedProfileSettings(JsonObject) */
    public void setAppliedProfileSettings(JsonObject settings) {
        configuration.initializationEditor().setAppliedProfileSettings(settings);
    }

    /** @see MariaDBLegacyProfilePanel#setOnDirtyStatusChanged(Runnable) */
    public void setOnDirtyStatusChanged(Runnable listener) {
        configuration.setOnDirtyStatusChanged(listener);
    }

    /** @see MariaDBLegacyProfilePanel#getAllPropertyRows() */
    public List<PropertyRow> getAllPropertyRows() {
        return configuration.initializationEditor().getAllPropertyRows();
    }

    /** @see MariaDBLegacyProfilePanel#getPropertyComponents() */
    public Map<String, JComponent> getPropertyComponents() {
        return configuration.initializationEditor().getPropertyComponents();
    }

    /** @see MariaDBLegacyProfilePanel#getValueSuppliers() */
    public Map<String, Supplier<String>> getValueSuppliers() {
        return configuration.initializationEditor().getValueSuppliers();
    }

    /** @see MariaDBLegacyProfilePanel#getHelpTexts() */
    public Map<String, String> getHelpTexts() {
        return configuration.initializationEditor().getHelpTexts();
    }

    /** @see MariaDBLegacyProfilePanel#getDefaultValues() */
    public Map<String, String> getDefaultValues() {
        return configuration.initializationEditor().getDefaultValues();
    }

    /** @see MariaDBLegacyProfilePanel#setPathLabel(JLabel) */
    public void setPathLabel(JLabel label) {
        configuration.installationEditor().setPathLabel(label);
    }

    /** @see MariaDBLegacyProfilePanel#setDownloadDatabaseBtn(JButton) */
    public void setDownloadDatabaseBtn(JButton button) {
        configuration.installationEditor().setDownloadDatabaseBtn(button);
    }

    /** @see MariaDBLegacyProfilePanel#setDownloadStatusLabel(JLabel) */
    public void setDownloadStatusLabel(JLabel label) {
        configuration.installationEditor().setDownloadStatusLabel(label);
    }

    /** @see MariaDBLegacyProfilePanel#setStep1StatusIcon(JLabel) */
    public void setStep1StatusIcon(JLabel label) {
        configuration.installationEditor().setStep1StatusIcon(label);
    }

    /** @see MariaDBLegacyProfilePanel#setStep2StatusIcon(JLabel) */
    public void setStep2StatusIcon(JLabel label) {
        configuration.initializationEditor().setStep2StatusIcon(label);
    }

    /** @see MariaDBLegacyProfilePanel#setGlobalSettings(GlobalSettings) */
    public void setGlobalSettings(GlobalSettings globalSettings) {
        configuration.setGlobalSettings(globalSettings);
    }

    /** @see MariaDBLegacyProfilePanel#updateUIFromData() */
    public void updateUIFromData() {
        configuration.updateUIFromData();
    }

    /**
     * Refreshes all UI colors (appearance change) — the header, the tabs and
     * the embedded editors.
     */
    public void refreshUIColors() {
        configuration.refreshUIColors();
    }

    // ── version API (delegated statics, SSOT moves in P3) ────────────────────

    /**
     * Fetches the major MariaDB releases (delegates to the legacy static; the
     * SSOT is {@link DatabaseConfigurationUtils#fetchMajorReleases(String)}).
     *
     * @see MariaDBLegacyProfilePanel#fetchMajorReleases(String)
     */
    public static List<MainVersionInfo> fetchMajorReleases(String apiUrl) {
        return MariaDBLegacyProfilePanel.fetchMajorReleases(apiUrl);
    }

    /**
     * Fetches the point releases of a major version (delegates to the legacy).
     *
     * @see MariaDBLegacyProfilePanel#fetchPointReleases(String, String)
     */
    public static List<SubVersionInfo> fetchPointReleases(String majorVersion, String apiUrl) {
        return MariaDBLegacyProfilePanel.fetchPointReleases(majorVersion, apiUrl);
    }

    /**
     * Resolves the download URL for the current OS (delegates to the legacy).
     *
     * @see MariaDBLegacyProfilePanel#getDownloadUrlForCurrentOs(SubVersionInfo, String, String, GlobalSettings)
     */
    public static String getDownloadUrlForCurrentOs(SubVersionInfo subVersion, String os, String arch,
            GlobalSettings globalSettings) {
        return MariaDBLegacyProfilePanel.getDownloadUrlForCurrentOs(subVersion, os, arch, globalSettings);
    }

    /**
     * Registers the owning profile tab's icon refresher (the
     * {@code NodeProfilePanel#setTabIconRefresher} pattern): it runs whenever
     * the {@link MariaDBServerTasks} lifecycle state changes, so the
     * container's tab icon stays in sync without polling. The refresher runs
     * once immediately for the initial state.
     * <p>
     * Idempotent: setting a new refresher replaces the previous subscription.
     * The subscription is detached on {@link #dispose()}.
     * </p>
     *
     * @param refresher the tab-icon refresher to invoke on state changes (may be null to clear)
     */
    public void setTabIconRefresher(Runnable refresher) {
        this.tabIconRefresher = refresher;
        detachTabIconListener();
        if (refresher != null) {
            this.tabIconListener = (previous, current) -> javax.swing.SwingUtilities.invokeLater(() -> {
                if (tabIconRefresher != null) tabIconRefresher.run();
            });
            tasks.addListener(tabIconListener);
            javax.swing.SwingUtilities.invokeLater(() -> {
                if (tabIconRefresher == refresher) refresher.run();
            });
        }
    }

    /** Detaches the {@link #tabIconRefresher} subscription (idempotent). */
    private void detachTabIconListener() {
        if (tabIconListener != null) {
            tasks.removeListener(tabIconListener);
            tabIconListener = null;
        }
    }

    /**
     * Releases this panel: stops the toolbar spinner, detaches the console
     * sink and the tab-icon subscription and disposes the info bar (its
     * cross-profile conflict registry entry). Called by the container when
     * the profile tab is removed.
     */
    public void dispose() {
        configuration.dispose();
        toolbar.dispose();
        console.dispose();
        infoBar.dispose();
        tasks.removeListener(infoBarStateListener);
        detachTabIconListener();
    }
}