package application.module.database.gui;

import application.module.database.profile.PostgresProfile;

import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import java.awt.BorderLayout;

/**
 * PostgreSQL per-profile panel with the shared lifecycle toolbar and configuration
 * — the PostgreSQL counterpart of {@link MariaDBProfilePanel}.
 * <p>
 * Composition (node {@code NodeProfilePanel} pattern):
 * </p>
 * <ul>
 *   <li><b>header</b> — {@link PostgresInfoBar} (identity / state chips) over the
 *       {@link PostgresToolbar} (Start / Stop / Restart with the pending spinner),</li>
 *   <li><b>Console tab</b> — {@link PostgresConsolePanel}: the lifecycle output
 *       sink + command input,</li>
 *   <li><b>Configuration tab</b> — the section-stacked editor
 *       ({@link PostgreSQLConfigurationPanel}).</li>
 * </ul>
 * <p>
 * Every component is engine-specific (a {@link PostgresProfile} +
 * {@link PostgresState} + {@link PostgresServerTasks}) so the PostgreSQL panel is
 * fully isolated from the MariaDB panel (no shared mutable state), while the
 * appearance is identical (the same shared helpers: colors, icons, fonts, layout).
 * </p>
 *
 * @see PostgresInfoBar
 * @see PostgresToolbar
 * @see PostgresServerTasks
 * @see PostgresConsolePanel
 * @see PostgreSQLConfigurationPanel
 */
public class PostgresProfilePanel extends JPanel {

    private final String profileName;
    private final PostgresProfile profile;
    private final PostgreSQLConfigurationPanel configuration;
    private final PostgresInfoBar infoBar;
    private final PostgresServerTasks.Listener infoBarStateListener;
    private final PostgresToolbar toolbar;
    private final PostgresServerTasks tasks;
    private final PostgresConsolePanel console;
    private final JTabbedPane tabs;

    /** Tab-icon refresher (NodePanel pattern). */
    private Runnable tabIconRefresher;
    /** The tasks-bridge listener behind {@link #tabIconRefresher} (identity for removal). */
    private PostgresServerTasks.Listener tabIconListener;

    /**
     * Creates the composed per-profile panel.
     *
     * @param postgresProfileName the database profile this panel manages
     */
    public PostgresProfilePanel(String postgresProfileName) {
        this(PostgreSQLConfigurationPanel.readProfile(
                java.util.Objects.requireNonNull(postgresProfileName, "postgresProfileName").trim()));
    }

    PostgresProfilePanel(PostgresProfile profile) {
        super(new BorderLayout());
        this.profile = java.util.Objects.requireNonNull(profile, "profile");
        this.profileName = profile.getProfileName();
        this.configuration = PostgreSQLConfigurationPanel.forProfile(profileName);
        this.configuration.bindProfile(profile);

        // P1 control surface + non-modal lifecycle bridge.
        this.tasks = new PostgresServerTasks(profile);
        this.infoBar = new PostgresInfoBar(profile);
        this.infoBarStateListener = (previous, current) -> infoBar.updateState(current);
        this.tasks.addListener(infoBarStateListener);
        this.infoBar.updateState(tasks.getState());
        this.toolbar = new PostgresToolbar();
        this.toolbar.attach(tasks);

        // The console includes the PostgreSQL server's own output.
        this.console = new PostgresConsolePanel(profile);
        this.console.attach(tasks);
        this.tabs = new JTabbedPane();
        this.tabs.addTab("Console", console);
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
    public PostgreSQLConfigurationPanel getConfigurationContent() {
        return configuration;
    }

    /** The profile info bar (header chips). */
    public PostgresInfoBar getInfoBar() {
        return infoBar;
    }

    /** The Start/Stop/Restart toolbar. */
    public PostgresToolbar getToolbar() {
        return toolbar;
    }

    /** The non-modal lifecycle bridge. */
    public PostgresServerTasks getTasks() {
        return tasks;
    }

    /** The console tab. */
    public PostgresConsolePanel getConsole() {
        return console;
    }

    /** The tab strip (Console / Configuration). */
    public JTabbedPane getTabs() {
        return tabs;
    }

    /** The database profile name this panel manages. */
    public String getPostgresProfileName() {
        return profileName;
    }

    /** The {@link PostgresProfile} owned by this panel. */
    public PostgresProfile getProfile() {
        return profile;
    }
    /**
     * Registers the owning profile tab's icon refresher (the
     * {@code NodeProfilePanel#setTabIconRefresher} pattern): it runs whenever
     * the {@link PostgresServerTasks} lifecycle state changes, so the
     * container's tab icon stays in sync without polling.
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
     * Releases this panel: stops the toolbar spinner, detaches the console sink
     * and the tab-icon subscription and disposes the info bar (its cross-profile
     * conflict registry entry). Called by the container when the profile tab is
     * removed.
     */
    public void dispose() {
        toolbar.dispose();
        console.dispose();
        infoBar.dispose();
        tasks.removeListener(infoBarStateListener);
        detachTabIconListener();
    }
}

