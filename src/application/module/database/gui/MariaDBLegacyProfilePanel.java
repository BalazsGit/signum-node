package application.module.database.gui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import application.module.database.api.MariaDbApiModels.DownloadEntry;
import application.module.database.api.MariaDbApiModels.MainVersionInfo;
import application.module.database.api.MariaDbApiModels.SubVersionInfo;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.gui.DatabaseConfigurationPanel.PropertyRow;
import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.DatabaseConfigurationUtils.ProgressListener;
import application.module.node.Signum;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.CustomDrawingComponent;
import application.utils.gui.CustomDrawings;
import application.utils.gui.FilteredComboBoxModel;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import application.utils.gui.GuiUtils;
import javax.swing.Box;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.NewProfileNameDialog;
import application.utils.gui.ResponsiveToolbarScrollPane;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchNavigator;
import application.utils.gui.SearchMatchPanel;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import net.miginfocom.swing.MigLayout;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.HierarchyEvent;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import application.module.node.NodeModule;

/**
 * MariaDB specific configuration and version management.
 * <p>
 * The original monolithic per-profile panel (4000+ lines): profile buttons +
 * Start/Stop/Restart + collapsible console + Steps 1-3 (download/install/
 * initialize, databases, users) + property rows. Since P2 of the redesign plan
 * ({@code mariadb_profile_panel_redesign_plan.md}) this class is the
 * <b>legacy content</b>: it is renamed, and the name {@code MariaDBProfilePanel}
 * is owned by the new composed panel (decision D3). It is scheduled for
 * removal in P3/P5 once its sections are extracted into dedicated panels.
 * </p>
 * <p>
 * When constructed with {@code controlSurface=false} (headerless mode) the
 * toolbar / console / profile-button row is not added to the layout and the
 * panel renders only its configuration content (steps 1-3 + legend + path),
 * for embedding into the new panel's "Configuration" tab.
 * </p>
 */
public class MariaDBLegacyProfilePanel extends JPanel {
    private static final Logger logger = LoggerFactory.getLogger(MariaDBLegacyProfilePanel.class);
    public static final String API_BASE_URL = DatabaseConfigurationUtils.MARIA_DB_API_BASE_URL;

    /**
     * When false (headerless mode) the north control row (profile buttons,
     * Start/Stop/Restart, console) is built but not added to the layout —
     * the new {@code MariaDBProfilePanel} facade owns the control surface.
     */
    /**
     * The content scope this panel renders.
     * <ul>
     *   <li>{@code FULL} — the complete configuration surface (download + initialize +
     *       databases/users + legend), used by the {@code MariaDBProfilePanel} facade.</li>
     *   <li>{@code DOWNLOAD_ONLY} — only the version/download section, for the wizard's
     *       "Download &amp; Install" step.</li>
     *   <li>{@code INITIALIZE_ONLY} — only the {@code my.ini} initialization section, for the
     *       wizard's "Initialize" step.</li>
     * </ul>
     * All sections are always <i>built</i> (so the shared state and cross-section logic stay
     * intact and null-safe); only the sections relevant to the active mode are <i>added to the
     * layout</i>.
     */
    public enum Mode {
        FULL, DOWNLOAD_ONLY, INITIALIZE_ONLY
    }

    private boolean controlSurface = true;

    /** The content scope; defaults to {@link Mode#FULL} (the full configuration surface). */
    private Mode mode = Mode.FULL;

    private Runnable restartAction;
    private String confFolder;
    private Runnable backAction;

    private GlobalSettings globalSettings = new GlobalSettings(); // Refactored: GlobalSettings POJO
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private MariadbProfile currentProfile; // Refactored: Use MariadbProfile object

    /**
     * The headless Properties-section state SSOT (P5 section extraction):
     * owns the value-supplier registry and the applied-settings snapshot.
     * This panel is the Swing view over it; the public accessors below
     * delegate to it, so the facade/host contract is unchanged.
     */
    private final MariaDBPropertiesModel properties = new MariaDBPropertiesModel();

    private final Map<String, JComponent> propertyComponents = new HashMap<>();
    private final Map<String, String> helpTexts = new HashMap<>();
    private final Map<String, String> defaultValues = new HashMap<>();
    private Path profileRootPath;
    private Path enginePath;
    private final Icon checkIcon = DatabaseActionIcon.VALIDATION_SUCCESS.icon(GuiConstants.getHelpIconSize());
    private final Icon errorIcon = DatabaseActionIcon.VALIDATION_ERROR.icon(GuiConstants.getHelpIconSize());
    private JButton downloadDatabaseBtn; // New: For download button
    private JButton removeDatabaseBtn; // New: For uninstall button
    // private JComboBox<String> profileComboBox;
    private final List<PropertyRow> allPropertyRows = new ArrayList<>();
    private JPanel searchResultsPanel;
    private CardLayout contentCardLayout;
    private JButton downloadBtn;
    private JButton renameProfileBtn;
    private JButton deleteProfileBtn;
    private JButton newProfileBtn;
    private JButton reloadProfileBtn;
    // private JButton refreshProfilesBtn;
    private JPanel contentContainer;
    private JButton startDbBtn;
    private JButton stopDbBtn;
    private JButton restartDbBtn;
    private JTextPane consoleTextPane;
    private JPanel consoleWrapper;
    private CustomDrawingComponent consoleChevron;
    private JLabel consoleTitle;
    private boolean isConsoleExpanded = false;
    private Timer consoleAnimator;
    // private String runningProfileName;
    // private String activeProfileName;
    // private String loadedProfileName;

    private JLabel step3HeaderLabel;
    private JPanel step3ContentPanel;
    private JLabel step2HeaderLabel;
    private JPanel dbControlPanel;
    private JPanel step2ContentPanel;
    private final Map<String, String> initializationSaved = new LinkedHashMap<>();
    private final Map<String, String> initializationInitial = new LinkedHashMap<>();
    private JTextField initializationSearch;
    private SearchMatchPanel initializationSearchPanel;
    private final SearchMatchNavigator initializationSearchNavigator = new SearchMatchNavigator();
    private final List<InitializationSearchMatch> initializationSearchMatches = new ArrayList<>();

    private record InitializationSearchMatch(PropertyRow row, int start, int length) {
    }
    private JCheckBox initializationShowUnsaved;
    private JCheckBox initializationShowSaved;
    private CheckboxGroupPanel initializationStateFilter;
    private boolean externalInitializationFilter;
    private boolean initializationEditorReady;
    private boolean initializationRefreshing;
    private static final Map<String, String> INITIALIZATION_DEFAULTS = Map.of(
            MariadbProfile.CFG_PORT, MariadbProfile.DEFAULT_PORT,
            MariadbProfile.CFG_DATADIR, MariadbProfile.DEFAULT_DATA_DIR_RELATIVE,
            MariadbProfile.CFG_LOG_ERROR, MariadbProfile.DEFAULT_ERROR_LOG,
            MariadbProfile.CFG_PID_FILE, MariadbProfile.DEFAULT_PID_FILE,
            MariadbProfile.CFG_BIND_ADDRESS, MariadbProfile.DEFAULT_BIND_ADDRESS,
            MariadbProfile.CFG_INNODB_FLUSH, MariadbProfile.DEFAULT_INNODB_FLUSH_VAL);
    private static final String[] COMMON_MARIADB_PARAMS = {
            "port", "datadir", "log_error", "pid_file", "bind-address", "innodb_flush_log_at_trx_commit",
            "max_connections", "innodb_buffer_pool_size", "query_cache_size", "max_allowed_packet",
            "character-set-server", "collation-server", "default-storage-engine", "thread_cache_size",
            "wait_timeout", "interactive_timeout", "connect_timeout", "table_open_cache",
            "key_buffer_size", "myisam_sort_buffer_size", "read_buffer_size", "read_rnd_buffer_size",
            "sort_buffer_size", "join_buffer_size", "tmp_table_size", "max_heap_table_size",
            "skip-networking", "slow_query_log", "long_query_time", "innodb_log_file_size",
            "innodb_log_buffer_size", "innodb_file_per_table", "lower_case_table_names",
            "event_scheduler", "performance_schema", "innodb_io_capacity", "innodb_read_io_threads",
            "innodb_write_io_threads", "query_cache_limit", "query_cache_type", "innodb_thread_concurrency",
            "innodb_lock_wait_timeout", "innodb_flush_method", "innodb_force_recovery",
            "log_bin", "expire_logs_days", "max_binlog_size", "binlog_format", "relay_log",
            "server_id", "read_only", "log_slave_updates", "slave_skip_errors"
    };
    private DatabaseEngine currentEngine = DatabaseEngine.MARIADB;
    private boolean isInitialized = false;
    private JLabel step1StatusIcon; // Status icon for download/install step
    private int consoleHeight = 250;
    private JComboBox<String> majorVersionCombo;
    private JComboBox<String> minorVersionCombo;
    private JComboBox<String> patchVersionCombo;
    private JLabel selectedVersionLabel;
    private JLabel versionSelectionLabel;
    private JPanel versionSelectionPanel;
    private boolean versionCatalogRequested;
    private Map<String, MainVersionInfo> allVersionsMap = new HashMap<>(); // Stores all

    // version data for the
    // current engine
    private String currentOsName;
    private JLabel step2StatusIcon; // New: Status icon for setup step
    private JLabel initializationStatusLabel;
    private Boolean renderedInstallationState;
    private Boolean renderedInitializationState;
    private JLabel downloadStatusLabel; // New: For download status
    private JLabel installedVersionLabel;
    private boolean downloadInProgress;
    private JLabel pathLabel;
    private String currentOsArch; // Missing field added
    private JButton initializeDatabaseBtn; // New: For initializing the database
    private JButton updateConfigFileBtn; // New: For updating my.ini
    private JButton openConfigFileBtn; // New: For opening my.ini/my.cnf
    private JLabel step3StatusIcon; // New: Status icon for the new Step 3
    private JPanel dbListPanel;
    private JPanel userListPanel;
    private final Map<String, List<JCheckBox>> permissionCheckboxMaps = new HashMap<>();

    // Constants for permissions
    private static final String[] TYPICAL_HOSTS = { "localhost", "%", "127.0.0.1", "::1" };
    private static final String ALL_PERMISSIONS_KEYWORD = "ALL";
    private static final String[] GRANULAR_PERMISSIONS = {
            "SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "DROP", "ALTER", "GRANT OPTION"
    };
    private JPanel tempGrantsContainer;
    private final List<MariadbProfile.UserGrant> tempGrantsForNewUser = new ArrayList<>();

    // --- DatabaseEnginePanel Interface Implementation ---

    /*
     * @Override
     * public String getEngineName() {
     * return DatabaseEngine.MARIADB.getDisplayName();
     * }
     * 
     * @Override
     * public Path getProfilePath(String profileName) {
     * return PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
     * .resolve(DatabaseEngine.MARIADB.toString()).resolve(profileName);
     * }
     */

    /*
     * @Override
     * public void loadProfile(String profileName, GlobalSettings globalSettings) {
     * this.globalSettings = globalSettings;
     * loadProfile(DatabaseEngine.MARIADB, profileName);
     * }
     */
    /*
     * @Override
     * public void resetToDefaults(GlobalSettings globalSettings) {
     * if (currentProfile != null) {
     * // this.currentProfile = new MariadbProfile();
     * 
     * refreshStep2DynamicContent();
     * 
     * updateUIFromData();
     * 
     * }}
     */

    public String getUnsavedChangesReport() {
        return properties.getUnsavedChangesReport(currentProfile);
    }

    public boolean hasUnsavedChanges() {
        return properties.hasUnsavedChanges(currentProfile);
    }

    public String getMariaDBProfileName() {
        return currentProfile != null ? currentProfile.getProfileName() : null;
    }

    /*
     * @Override
     * public void setLoadedProfileName(String name) {
     * this.loadedProfileName = name;
     * }
     * 
     * @Override
     * public String getLoadedProfileName() {
     * return loadedProfileName;
     * }
     * 
     * @Override
     * public void setRunningProfileName(String name) {
     * this.runningProfileName = name;
     * }
     * 
     * @Override
     * public String getRunningProfileName() {
     * return runningProfileName;
     * }
     * 
     * @Override
     * public void setActiveProfileName(String name) {
     * this.activeProfileName = name;
     * }
     * 
     * @Override
     * public String getActiveProfileName() {
     * return activeProfileName;
     * }
     */

    public JsonObject getCurrentProfileSettings() {
        return currentProfile != null ? currentProfile.toJsonObject() : new JsonObject();
    }

    public void setAppliedProfileSettings(JsonObject settings) {
        properties.setAppliedProfileSettings(settings);
        refreshUIColors();
    }

    public void setOnDirtyStatusChanged(Runnable listener) {
        /* Could be connected to UI listeners */ }

    public List<PropertyRow> getAllPropertyRows() {
        return allPropertyRows;
    }

    public Map<String, JComponent> getPropertyComponents() {
        return propertyComponents;
    }

    public Map<String, Supplier<String>> getValueSuppliers() {
        return properties.valueSuppliers();
    }

    public Map<String, String> getHelpTexts() {
        return helpTexts;
    }

    public Map<String, String> getDefaultValues() {
        return defaultValues;
    }

    public void setPathLabel(JLabel label) {
        this.pathLabel = label;
    }

    public void setDownloadDatabaseBtn(JButton button) {
        this.downloadDatabaseBtn = button;
        if (button != null) {
            // Keep the readiness notification live for injected buttons too
            // (the wizard's primary button mirrors this state).
            button.addPropertyChangeListener("enabled", e -> notifyStateChange());
        }
    }

    /**
     * Starts the download-and-install of the currently selected version for this
     * profile.
     * <p>
     * Exposed so the wizard's primary action button can drive the same install
     * flow as the in-panel "Download & Install" button (SSOT — no duplicated
     * download logic). A no-op while the panel has no selected version or the
     * download is already in progress (the underlying flow guards both).
     * </p>
     */
    public void triggerDownload() {
        downloadAndInstallDatabase();
    }

    /**
     * Starts the remove-and-uninstall flow for this profile (confirmation
     * dialog + binary/data removal), the same flow as the in-panel
     * "Remove &amp; Uninstall" button (SSOT — no duplicated removal logic).
     * A no-op when there is nothing to remove (no downloaded version and not
     * installed) or the profile is unavailable.
     * <p>
     * Exposed so the configuration panel's Engine section can offer the action
     * in its own titled section (the wizard keeps its inline button; the
     * configuration panel embeds the DOWNLOAD_ONLY content, which hides it).
     * </p>
     */
    public void triggerRemoveUninstall() {
        if (currentProfile == null || profileRootPath == null) {
            return;
        }
        boolean hasSomethingToRemove = currentProfile.getDownloadedVersion() != null
                || currentProfile.isInstalled();
        if (!hasSomethingToRemove) {
            return;
        }
        removeAndUninstallDatabase();
    }

    /**
     * Reports whether the download-and-install action is currently possible
     * for the selected version.
     * <p>
     * The panel flips its download button enabled only when the version list
     * has been fetched and the selected version has a portable download for
     * the current OS; this method exposes that same readiness so the wizard's
     * primary "Download &amp; Install" button can mirror it (staying disabled
     * while the versions are still being fetched or no download fits the
     * current OS/architecture).
     * </p>
     *
     * @return {@code true} when {@link #triggerDownload()} would start a download
     */
    public boolean isDownloadReady() {
        return downloadDatabaseBtn != null && downloadDatabaseBtn.isEnabled();
    }

    /**
     * Optional callback fired (on the EDT) when the panel's state relevant to
     * the wizard may have changed: after a profile-data refresh (notably after
     * a download/install completes, when the installed state flips) and when
     * the download readiness flips (version list fetched, a download available
     * for the current OS). The wizard's database-installation step uses it to
     * re-evaluate the primary button ("Download &amp; Install" ↔ "Next",
     * disabled ↔ enabled).
     */
    private Runnable stateChangeCallback = null;

    /**
     * @param callback invoked (on the EDT) whenever the panel's wizard-relevant
     *                 state may have changed (may be null to clear)
     */
    public void setStateChangeCallback(Runnable callback) {
        this.stateChangeCallback = callback;
    }

    /**
     * Fires the registered state-change callback (on the EDT) when one is set —
     * used on profile-data refreshes and on download-readiness flips.
     */
    private void notifyStateChange() {
        if (stateChangeCallback != null) {
            SwingUtilities.invokeLater(stateChangeCallback);
        }
    }

    /**
     * Returns {@code true} if the current profile has the database engine downloaded
     * and installed (step 1 completed). This is a <b>profile-specific</b> check, as
     * opposed to the system-level {@code DatabaseConfigurationUtils.isDatabaseInstalled}
     * which only checks whether the {@code database/<engine>/} directory is non-empty
     * (regardless of profile).
     *
     * @return {@code true} if the engine binaries are installed for this profile
     */
    public boolean isEngineInstalledForProfile() {
        return currentProfile != null && currentProfile.isInstalled();
    }

    /** Starts the initialization action from the wizard's primary button. */
    public void triggerInitialization() {
        initializeDatabaseBtn.doClick();
    }

    /** Whether an initialization parameter differs from the configuration file. */
    public boolean hasUnsavedInitializationValues() {
        if (currentProfile == null) {
            return false;
        }
        for (String key : configurationKeysTracked) {
            if (isInitializationUnsaved(key)) {
                return true;
            }
        }
        return false;
    }

    /** Whether initialization values differ from their saved or initial editor state. */
    public boolean hasEditedInitializationValues() {
        if (currentProfile == null) return false;
        for (String key : configurationKeysTracked) {
            Supplier<String> supplier = properties.valueSuppliers().get(key);
            if (supplier == null) continue;
            Map<String, String> baseline = initializationSaved.containsKey(key)
                    ? initializationSaved : initializationInitial;
            if (!baseline.containsKey(key) || !Objects.equals(supplier.get(), baseline.get(key))) return true;
        }
        return false;
    }

    /** Saves all initialization values before the wizard advances. */
    public boolean saveInitializationValues() {
        return saveInitializationKeys(new ArrayList<>(configurationKeysTracked));
    }

    public void setDownloadStatusLabel(JLabel label) {
        this.downloadStatusLabel = label;
    }

    public void setStep1StatusIcon(JLabel label) {
        this.step1StatusIcon = label;
    }

    public void setStep2StatusIcon(JLabel label) {
        this.step2StatusIcon = label;
    }

    public void setGlobalSettings(GlobalSettings globalSettings) {
        this.globalSettings = globalSettings;
    }

    public void refreshUIColors() {
        for (Map.Entry<String, JComponent> entry : propertyComponents.entrySet()) {
            updateColor(entry.getValue(), entry.getKey());
        }
    }

    private static class MaintenanceTask {
        final boolean shouldDownload;
        final boolean shouldExtract;

        MaintenanceTask(boolean shouldDownload, boolean shouldExtract) {
            this.shouldDownload = shouldDownload;
            this.shouldExtract = shouldExtract;
        }
    }

    private static class ProgressInfo {
        final String message;
        final int progress;

        ProgressInfo(String message, int progress) {
            this.message = message;
            this.progress = progress;
        }
    }

    public static List<MainVersionInfo> fetchMajorReleases(String apiUrl) {
        // Relocated to the SSOT (D6, mariadb_profile_panel_redesign_plan): the
        // panel keeps this thin delegate for existing callers.
        return DatabaseConfigurationUtils.fetchMajorReleases(apiUrl);
    }

    private void initUI() {
        JPanel bodyPanel = new JPanel(new BorderLayout());

        // Initialize status icons to be placed in headers
        step1StatusIcon = new JLabel();
        step1StatusIcon.setVisible(false);
        step2StatusIcon = new JLabel();
        step2StatusIcon.setVisible(false);
        step3StatusIcon = new JLabel();
        step3StatusIcon.setVisible(false);

        // Initialize pathLabel early to avoid NPE when early profile refresh is
        // triggered
        pathLabel = new JLabel("Profile Directory: N/A");
        pathLabel.setForeground(GuiColors.getFaintText());

        // --- Profile Panel ---
        // Each MariaDBLegacyProfilePanel instance is responsible for exactly one logical
        // MariaDB profile.
        // The selected item in this combo box determines which MariadbProfile object is
        // currently
        // loaded into the panel and which profile.json file is being edited/maintained
        // here.
        JPanel profilePanel = new JPanel(new MigLayout("insets 0, gap 5"));
        profilePanel.setBorder(BorderFactory.createEmptyBorder());
        // profilePanel.add(new JLabel("Configuration Profile:"));

        // Profile selector: the panel should always keep this combo box aligned with
        // the one
        // MariadbProfile instance that this panel owns (currentProfile /
        // loadedProfileName).
        /*
         * profileComboBox = new JComboBox<>();
         * profileComboBox.setEditable(false);
         * profileComboBox.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXXXX");
         * ConfigurationUtils.fixComponentSize(profileComboBox);
         * profilePanel.add(profileComboBox);
         * 
         * 
         * profileComboBox.setRenderer(
         * ConfigurationUtils.createProfileComboBoxRenderer(() -> runningProfileName, ()
         * -> activeProfileName));
         * 
         * newProfileBtn = new JButton("New Profile");
         * newProfileBtn.
         * setToolTipText("Create a new profile initialized with application defaults");
         * newProfileBtn.addActionListener(e -> createNewProfile());
         * profilePanel.add(newProfileBtn);
         */
        renameProfileBtn = new JButton("Rename Profile");
        renameProfileBtn.setToolTipText("Rename profile");
        renameProfileBtn.addActionListener(e -> renameProfile());
        profilePanel.add(renameProfileBtn);

        deleteProfileBtn = new JButton("Delete Profile");
        deleteProfileBtn.setToolTipText("Delete selected profile");
        deleteProfileBtn.addActionListener(e -> deleteProfile());
        profilePanel.add(deleteProfileBtn);

        reloadProfileBtn = new JButton("Reload Profile");
        reloadProfileBtn.setToolTipText("Reload settings from the current profile file on disk");
        reloadProfileBtn.addActionListener(e -> reloadProfile());
        profilePanel.add(reloadProfileBtn);

        /*
         * refreshProfilesBtn = new JButton("Refresh Profiles List");
         * refreshProfilesBtn.
         * setToolTipText("Refresh the list of available profiles from the disk");
         * refreshProfilesBtn.addActionListener(e -> refreshProfileList());
         * profilePanel.add(refreshProfilesBtn);
         */
        updateProfileButtonsUI();

        // When the user changes the selected profile in the combo box, the panel must
        // switch
        // its ownership from the old MariadbProfile to the newly selected one.
        /*
         * profileComboBox.addActionListener(e -> {
         * if (!isInitialized) {
         * return;
         * }
         * String selected = (String) profileComboBox.getSelectedItem();
         * // Only reload when the UI selection truly changed; this avoids unnecessary
         * // reinitialization.
         * if (selected != null && !selected.equals(loadedProfileName)) {
         * // loadProfile() is the central entry point that replaces currentProfile and
         * // refreshes UI state.
         * loadProfile(currentEngine, selected);
         * }
         * updateProfileComboBoxColor();
         * updateProfileButtonStates();
         * });
         */

        JButton helpBtn = new HelpButton();
        helpBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        helpBtn.setToolTipText("View detailed information about database profile management");
        helpBtn.addActionListener(e -> showProfileHelp());
        profilePanel.add(helpBtn);

        JScrollPane profileScrollPane = new ResponsiveToolbarScrollPane(profilePanel, GuiConstants.TOOLBAR_INSETS);

        // --- Search Panel ---
        JPanel searchPanel = new JPanel(new MigLayout("insets 5 10 5 5, fillx", "[][grow]", "[]"));
        searchPanel.add(new JLabel("Search Configuration:"));
        JTextField searchField = ConfigurationUtils.createSearchField("Type to filter properties...");
        searchPanel.add(searchField, "growx");

        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                if (isInitialized) {
                    filterProperties(searchField.getText());
                }
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                if (isInitialized) {
                    filterProperties(searchField.getText());
                }
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                if (isInitialized) {
                    filterProperties(searchField.getText());
                }
            }
        });

        // --- Database Control Panel ---
        dbControlPanel = new JPanel(new MigLayout("insets 5 10 0 5, gap 5, fillx", "[grow]", "[]5[]0[]"));
        dbControlPanel.setOpaque(false);

        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        btnRow.setOpaque(false);

        startDbBtn = new JButton("Start Database", DatabaseActionIcon.START.icon(GuiConstants.getHelpIconSize()));
        stopDbBtn = new JButton("Stop Database", DatabaseActionIcon.STOP.icon(GuiConstants.getHelpIconSize()));
        restartDbBtn = new JButton("Restart Database", DatabaseActionIcon.RESTART.icon(GuiConstants.getHelpIconSize()));

        ConfigurationUtils.fixComponentSize(startDbBtn);
        ConfigurationUtils.fixComponentSize(stopDbBtn);
        ConfigurationUtils.fixComponentSize(restartDbBtn);

        startDbBtn.addActionListener(e -> executeStartDatabaseWorker());
        stopDbBtn.addActionListener(e -> executeStopDatabaseWorker());
        restartDbBtn.addActionListener(e -> executeRestartDatabaseWorker());

        btnRow.add(startDbBtn);

        btnRow.add(stopDbBtn);
        btnRow.add(restartDbBtn);
        dbControlPanel.add(btnRow, "wrap");

        // --- Console Section ---
        JPanel consoleHeader = new JPanel(new MigLayout("insets 5 0 0 0, gap 5", "[][grow]", "[]"));
        consoleHeader.setOpaque(false);

        consoleChevron = new CustomDrawingComponent(CustomDrawings.Chevron.DOWN);
        consoleChevron.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        consoleChevron.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                toggleConsole();
            }
        });

        consoleTitle = new JLabel("Console Output");
        consoleTitle.setFont(UIManager.getFont("Label.font").deriveFont(Font.BOLD, 13f));
        consoleTitle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        consoleTitle.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                toggleConsole();
            }
        });

        consoleHeader.add(consoleChevron);
        consoleHeader.add(consoleTitle, "growx");
        dbControlPanel.add(consoleHeader, "growx, wrap");
        dbControlPanel.add(new JSeparator(SwingConstants.HORIZONTAL), "growx, wrap, gaptop 2");

        consoleWrapper = new JPanel(new BorderLayout());
        consoleWrapper.setOpaque(false);
        consoleWrapper.setPreferredSize(new Dimension(10, 0)); // Start collapsed

        consoleTextPane = new JTextPane();
        consoleTextPane.setEditable(false);
        consoleTextPane.setBackground(UIManager.getColor("TextArea.background"));
        consoleTextPane.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        JScrollPane consoleScroll = new JScrollPane(consoleTextPane);
        consoleScroll.setBorder(BorderFactory.createEmptyBorder());
        consoleWrapper.add(consoleScroll, BorderLayout.CENTER);

        JPanel resizer = new JPanel();
        resizer.setPreferredSize(new Dimension(10, 5));
        resizer.setCursor(Cursor.getPredefinedCursor(Cursor.S_RESIZE_CURSOR));
        resizer.setOpaque(false);
        MouseAdapter resizerAdapter = new MouseAdapter() {
            private int startY;
            private int startH;

            @Override
            public void mousePressed(MouseEvent e) {
                startY = e.getYOnScreen();
                startH = consoleWrapper.getHeight();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                int newH = Math.max(100, startH + (e.getYOnScreen() - startY));
                consoleHeight = newH;
                consoleWrapper.setPreferredSize(new Dimension(consoleWrapper.getWidth(), newH));
                dbControlPanel.revalidate();
            }
        };
        resizer.addMouseListener(resizerAdapter);
        resizer.addMouseMotionListener(resizerAdapter);

        // --- Console Input Section ---
        JPanel consoleInputPanel = new JPanel(new BorderLayout(5, 0));
        consoleInputPanel.setOpaque(false);
        consoleInputPanel.setBorder(BorderFactory.createEmptyBorder(5, 0, 5, 0));

        JPanel southContainer = new JPanel(new BorderLayout());
        southContainer.setOpaque(false);
        southContainer.add(consoleInputPanel, BorderLayout.CENTER);
        southContainer.add(resizer, BorderLayout.SOUTH);

        JComponent commandSymbol = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                CustomDrawings.COMMAND_SYMBOL.draw((Graphics2D) g, getWidth(), getHeight(), GuiColors.getButtonIcon());
            }

            @Override
            public Dimension getPreferredSize() {
                int size = Math.round(GuiConstants.getToolBarIconSize());
                return new Dimension(size, size);
            }

            @Override
            public Dimension getMaximumSize() {
                return getPreferredSize();
            }
        };
        commandSymbol.setToolTipText("Command Input");

        JTextField consoleInputField = new JTextField();
        consoleInputField.putClientProperty("JTextField.placeholderText", "Enter database command...");
        ConfigurationUtils.styleInputComponent(consoleInputField);

        JButton sendCommandBtn = new JButton("Send");
        ConfigurationUtils.fixComponentSize(sendCommandBtn);

        ActionListener sendAction = e -> {
            String cmd = consoleInputField.getText().trim();
            if (!cmd.isEmpty()) {
                appendLog("> " + cmd);
                // Run command in a separate thread to avoid blocking the UI
                new Thread(() -> {
                    currentProfile.runClientCommand(cmd, new DatabaseConfigurationUtils.ProgressListener() {
                        @Override
                        public void onProgress(String message, int progress) {
                        }

                        @Override
                        public void onLog(String line) {
                            MariaDBLegacyProfilePanel.this.appendLog(line);
                        }
                    });
                }).start();
                consoleInputField.setText("");
            }
        };
        consoleInputField.addActionListener(sendAction);
        sendCommandBtn.addActionListener(sendAction);

        JButton consoleHelpBtn = new HelpButton();
        consoleHelpBtn.setToolTipText("Command Help");
        consoleHelpBtn.addActionListener(e -> {
            String helpText = "<html><b>Available Commands:</b><br>" +
                    "Enter commands here to interact with the MariaDB instance via this console.</html>";
            JOptionPane.showMessageDialog(this, helpText, "Console Usage", JOptionPane.INFORMATION_MESSAGE);
        });

        JPanel consoleBtnRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        consoleBtnRow.setOpaque(false);
        consoleBtnRow.add(sendCommandBtn);
        consoleBtnRow.add(consoleHelpBtn);

        consoleInputPanel.add(commandSymbol, BorderLayout.WEST);
        consoleInputPanel.add(consoleInputField, BorderLayout.CENTER);
        consoleInputPanel.add(consoleBtnRow, BorderLayout.EAST);

        consoleWrapper.add(southContainer, BorderLayout.SOUTH);

        dbControlPanel.add(consoleWrapper, "growx, h pref!, hidemode 3");

        JPanel northPanel = new JPanel(new BorderLayout());
        JPanel northTopPanel = new JPanel(new BorderLayout());
        northTopPanel.add(dbControlPanel, BorderLayout.NORTH);
        northTopPanel.add(profileScrollPane, BorderLayout.CENTER);
        northPanel.add(northTopPanel, BorderLayout.NORTH);
        northPanel.add(searchPanel, BorderLayout.SOUTH);
        // Headerless mode (new MariaDBProfilePanel facade owns the control
        // surface): the north row is built (fields initialized, logic intact)
        // but not added to the layout.
        if (controlSurface) {
            bodyPanel.add(northPanel, BorderLayout.NORTH);
        }

        // Clear list before rebuilding UI (in case of re-init)
        allPropertyRows.clear();

        JPanel dbSettingsPanel = new JPanel(new MigLayout(
                mode != Mode.FULL ? "fillx, insets 0, gap 5, aligny top" : "fillx, insets 10, gap 10",
                "[][grow]", "")) {
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                return mode == Mode.INITIALIZE_ONLY
                        ? new Dimension(super.getMinimumSize().width, size.height) : size;
            }

            // MigLayout does not fold a spanning child's minimum into the
            // container's minimum, so a long (unbreakable) row could still
            // overflow the wizard's minimum width and be clipped. Anchor the
            // minimum to the widest child's minimum for the embedded (wizard)
            // surface so the dialog surfaces a horizontal scrollbar instead.
            @Override
            public Dimension getMinimumSize() {
                Dimension size = super.getMinimumSize();
                if (mode != Mode.INITIALIZE_ONLY) {
                    return size;
                }
                for (Component child : getComponents()) {
                    if (child.isVisible()) {
                        Dimension min = child.getMinimumSize();
                        size.width = Math.max(size.width, min.width);
                        size.height = Math.max(size.height, min.height);
                    }
                }
                return size;
            }
        };

        // The installer and initializer share status and button state; the
        // legacy provisioning section is needed only by the full editor.
        JPanel step1ContentPanel = new JPanel(new MigLayout(
                mode == Mode.DOWNLOAD_ONLY ? "fillx, insets 0, gap 5" : "fillx, insets 0 25 0 0, gap 5",
                "", ""));
        step1ContentPanel.setOpaque(false);
        populateStep1Content(step1ContentPanel);

        MigLayout step2Layout = new MigLayout(
                // The INITIALIZE_ONLY row table shares the Node panel's exact layout
                // and horizontal inset (the single-place values in ConfigurationUtils),
                // so its band length and row margins match the configuration panel.
                mode == Mode.INITIALIZE_ONLY ? ConfigurationUtils.ROW_TABLE_PANEL_LAYOUT : "fillx, insets 0 25 0 0, gap 5",
                ConfigurationUtils.PROPERTY_PANEL_COLUMNS, "");
        if (mode == Mode.INITIALIZE_ONLY) {
            RowTablePanel table = new RowTablePanel(step2Layout, ConfigurationUtils.ROW_TABLE_HORIZONTAL_INSET_PX, RowTablePanel.RowSeparator.class);
            table.setName("initialization.properties");
            table.trackAncestorViewport();
            this.step2ContentPanel = table;
        } else {
            this.step2ContentPanel = new JPanel(step2Layout);
        }
        this.step2ContentPanel.setOpaque(false);
        populateStep2Content(this.step2ContentPanel);

        if (mode == Mode.FULL) {
            this.step3ContentPanel = new JPanel(new MigLayout("fillx, insets 0 25 0 0, gap 5",
                    ConfigurationUtils.PROPERTY_PANEL_COLUMNS, ""));
            this.step3ContentPanel.setOpaque(false);
            populateStep3Content(this.step3ContentPanel);
        }

        if (mode == Mode.FULL || mode == Mode.DOWNLOAD_ONLY) {
            if (mode == Mode.FULL) {
                addSectionHeader(dbSettingsPanel, "Step 1: Download and Install Database Engine", step1StatusIcon, true);
            }
            // DOWNLOAD_ONLY: the status dot is added inside step1ContentPanel (right after
            // the "No MariaDB version installed" line) by populateStep1Content, so it does
            // not precede the status text.
            dbSettingsPanel.add(step1ContentPanel, "span, growx, wrap");
        }
        if (mode == Mode.FULL || mode == Mode.INITIALIZE_ONLY) {
            if (mode == Mode.FULL) {
                addSectionHeader(dbSettingsPanel, "Step 2: Initialize Database Engine", step2StatusIcon, false);
            }
            JComponent step2Content = mode == Mode.INITIALIZE_ONLY
                    ? ((RowTablePanel) this.step2ContentPanel).createLayer()
                    : this.step2ContentPanel;
            dbSettingsPanel.add(step2Content, "span, growx, wrap, hidemode 3");
        }
        if (mode == Mode.FULL) {
            addSectionHeader(dbSettingsPanel, "Step 3: Configure Database and Users", step3StatusIcon, false);
            dbSettingsPanel.add(this.step3ContentPanel, "span, growx, wrap, hidemode 3");
        }

        // refreshProfileList(); // This will also call updateMainVersionComboBox
        // updateVersionComboBox(); // Redundant call, refreshProfileList already calls
        // updateMainVersionComboBox


        // --- Content Container (CardLayout for Settings vs Search Results) ---
        contentCardLayout = new CardLayout();
        contentContainer = new JPanel(contentCardLayout);

        // The embedded (wizard) surface anchors the pane's minimum to the
        // content's minimum: a plain JScrollPane reports a near-zero minimum,
        // so a narrowed wizard would squeeze the pane below its content and
        // clip the right edge with no scrollbar to recover it. The anchor
        // makes the parent surface a horizontal scrollbar instead (the FULL
        // editor keeps the plain minimum).
        JScrollPane scrollPane = (mode == Mode.INITIALIZE_ONLY)
                ? new JScrollPane(dbSettingsPanel,
                        JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER) {
                    @Override
                    public Dimension getMinimumSize() {
                        Dimension size = super.getMinimumSize();
                        JViewport viewport = getViewport();
                        Component view = (viewport == null) ? null : viewport.getView();
                        if (view != null) {
                            size.width = Math.max(size.width, view.getMinimumSize().width);
                            size.height = Math.max(size.height, view.getMinimumSize().height);
                        }
                        return size;
                    }
                }
                : new application.module.node.gui.wizard.WizardScrollPane(dbSettingsPanel,
                        JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);

        contentContainer.add(scrollPane, "SETTINGS");

        searchResultsPanel = new JPanel(new MigLayout("fillx, insets 10, gap 5",
                ConfigurationUtils.PROPERTY_PANEL_COLUMNS, ""));
        contentContainer.add(GuiUtils.createVerticalScrollPanel(searchResultsPanel), "SEARCH");

        bodyPanel.add(contentContainer, BorderLayout.CENTER);
        // --- Bottom: legend (full surface only) and the profile path (full + download) ---
        boolean showLegend = mode == Mode.FULL;
        boolean showPath = mode == Mode.FULL || mode == Mode.DOWNLOAD_ONLY;
        if (showLegend || showPath) {
            JPanel bottomPanel = new JPanel(new BorderLayout(10, 0));
            bottomPanel.setBorder(mode == Mode.DOWNLOAD_ONLY
                    ? new EmptyBorder(5, 0, 5, 0) : new EmptyBorder(5, 10, 5, 5));
            if (showLegend) {
                bottomPanel.add(createLegendPanel(), BorderLayout.NORTH);
            }
            if (showPath) {
                if (profileRootPath != null) {
                    pathLabel.setText("Profile Directory: " + profileRootPath.toAbsolutePath().toString());
                }
                bottomPanel.add(mode == Mode.DOWNLOAD_ONLY
                        ? GuiUtils.createHorizontalOverflowPanel(pathLabel) : pathLabel, BorderLayout.CENTER);
            }
            // FULL mode keeps the separator line above the legend/path row; the focused
            // wizard modes (DOWNLOAD_ONLY / INITIALIZE_ONLY) drop it so the step has a
            // single bordered surface (the wizard step's own frame), not a second inner one.
            if (mode == Mode.FULL) {
                JPanel bottomContainer = new JPanel(new BorderLayout());
                bottomContainer.add(new JSeparator(SwingConstants.HORIZONTAL), BorderLayout.NORTH);
                bottomContainer.add(bottomPanel, BorderLayout.CENTER);
                bodyPanel.add(bottomContainer, BorderLayout.SOUTH);
            } else {
                bodyPanel.add(bottomPanel, BorderLayout.SOUTH);
            }
        }
        add(bodyPanel, BorderLayout.CENTER);
    }

    private void populateStep1Content(JPanel panel) {
        // Layout (image 2 target — logical order):
        //   0. "Select MariaDB version"  (field label, DOWNLOAD_ONLY mode only)
        //   1. Version:  [major] . [minor] . [patch]
        //   2. Selected version (DOWNLOAD_ONLY mode only)
        //   3. "No MariaDB version installed…"  ✕   (status, below version)
        //   4. Remove & Uninstall   (visible only when there is something to remove)
        //   5. Download & Install   (FULL mode only; in DOWNLOAD_ONLY the wizard's
        //                           primary button in the bottom bar drives it)

        // The wizard's subtitle precedes this ordinary field label.
        if (mode == Mode.DOWNLOAD_ONLY) {
            versionSelectionLabel = new JLabel("Select MariaDB version");
            versionSelectionLabel.setName("engine.versionSelectionLabel");
            GuiFontManager.applyDefaultFont(versionSelectionLabel);
            panel.add(versionSelectionLabel, "span, growx, wrap, gaptop 5, hidemode 3");
        }

        JPanel versionPanel = mode == Mode.DOWNLOAD_ONLY
                ? new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0)) : new JPanel();
        versionSelectionPanel = versionPanel;
        versionSelectionPanel.setName("engine.versionSelection");
        if (mode != Mode.DOWNLOAD_ONLY) {
            versionPanel.setLayout(new javax.swing.BoxLayout(versionPanel, javax.swing.BoxLayout.X_AXIS));
        }
        versionPanel.setOpaque(false);

        majorVersionCombo = new JComboBox<>();
        minorVersionCombo = new JComboBox<>();
        patchVersionCombo = new JComboBox<>();

        ConfigurationUtils.fixComponentSize(majorVersionCombo);
        ConfigurationUtils.fixComponentSize(minorVersionCombo);
        ConfigurationUtils.fixComponentSize(patchVersionCombo);
        if (mode == Mode.DOWNLOAD_ONLY) {
            majorVersionCombo.setPrototypeDisplayValue("0000");
            minorVersionCombo.setPrototypeDisplayValue("0000");
            patchVersionCombo.setPrototypeDisplayValue("0000");
        }

        majorVersionCombo.addActionListener(e -> {
            updateMinorCombo();
            updateSelectedVersionLabel();
        });
        minorVersionCombo.addActionListener(e -> {
            updateSubVersionComboBox();
            updateSelectedVersionLabel();
        });
        patchVersionCombo.addActionListener(e -> {
            checkDownloadAvailability();
            updateSelectedVersionLabel();
        });

        if (mode != Mode.DOWNLOAD_ONLY) {
            JLabel versionLabel = new JLabel("Version:");
            versionLabel.setAlignmentX(0f);
            versionPanel.add(versionLabel);
            versionPanel.add(Box.createHorizontalStrut(5));
        }
        majorVersionCombo.setAlignmentX(0f);
        versionPanel.add(majorVersionCombo);
        versionPanel.add(Box.createHorizontalStrut(3));
        JLabel dot1 = new JLabel(".");
        dot1.setAlignmentX(0f);
        versionPanel.add(dot1);
        versionPanel.add(Box.createHorizontalStrut(3));
        minorVersionCombo.setAlignmentX(0f);
        versionPanel.add(minorVersionCombo);
        versionPanel.add(Box.createHorizontalStrut(3));
        JLabel dot2 = new JLabel(".");
        dot2.setAlignmentX(0f);
        versionPanel.add(dot2);
        versionPanel.add(Box.createHorizontalStrut(3));
        patchVersionCombo.setAlignmentX(0f);
        versionPanel.add(patchVersionCombo);

        panel.add(versionPanel, "growx, height pref!, wrap, gaptop 5, hidemode 3");

        if (mode == Mode.DOWNLOAD_ONLY) {
            selectedVersionLabel = new JLabel();
            selectedVersionLabel.setName("engine.selectedVersion");
            updateSelectedVersionLabel();
            panel.add(selectedVersionLabel, "wrap, hidemode 3");
        }

        // The "No MariaDB version installed…" status label (with the status icon in
        // DOWNLOAD_ONLY mode) sits BELOW the version selector — it conveys the current
        // install state (the logical second piece of information after the version choice).
        installedVersionLabel = new JLabel("No MariaDB version installed in this profile.");
        installedVersionLabel.setForeground(GuiColors.getFaintText());
        JPanel statusRow = new JPanel();
        statusRow.setLayout(new javax.swing.BoxLayout(statusRow, javax.swing.BoxLayout.X_AXIS));
        statusRow.setOpaque(false);
        installedVersionLabel.setAlignmentX(0f);
        statusRow.add(installedVersionLabel);
        if (mode == Mode.DOWNLOAD_ONLY && step1StatusIcon != null) {
            step1StatusIcon.setVisible(false);
            step1StatusIcon.setAlignmentX(0f);
            statusRow.add(Box.createHorizontalStrut(4));
            statusRow.add(step1StatusIcon);
        }
        panel.add(statusRow, "gaptop 3, wrap");

        downloadDatabaseBtn = new JButton("Download & Install");
        downloadDatabaseBtn
                .setToolTipText("Download and install selected portable database version into the current profile.");
        downloadDatabaseBtn.addActionListener(e -> downloadAndInstallDatabase());
        ConfigurationUtils.fixComponentSize(downloadDatabaseBtn);
        // The wizard's primary "Download & Install" button mirrors this button's
        // readiness — notify the wizard whenever the enabled state flips, so
        // the primary button re-enables as soon as the version list is fetched
        // and a download for the current OS becomes available.
        downloadDatabaseBtn.addPropertyChangeListener("enabled", e -> notifyStateChange());

        removeDatabaseBtn = new JButton("Remove & Uninstall");
        removeDatabaseBtn.setName("engine.removeAction");
        removeDatabaseBtn.setToolTipText(
                "Remove all database binaries and data files from this profile, resetting it to a clean state.");
        removeDatabaseBtn.addActionListener(e -> removeAndUninstallDatabase());
        ConfigurationUtils.fixComponentSize(removeDatabaseBtn);

        if (mode == Mode.DOWNLOAD_ONLY) {
            // Wizard context: the bottom-right primary button is "Download & Install"
            // while no engine is installed, so the inline copy is redundant.
            // The "Remove & Uninstall" button is initially hidden; it becomes visible
            // only when there is something to remove (managed by updateProfileButtonStates).
            removeDatabaseBtn.setVisible(false);
            panel.add(removeDatabaseBtn, "gaptop 5");
        } else {
            // Full configuration surface (outside the wizard): both buttons inline.
            // Node parity: the action row carries a "?" info button explaining the
            // action (the Engine section is the only one without one).
            JButton engineHelp = new HelpButton();
            engineHelp.setToolTipText("Engine & Installation information");
            engineHelp.addActionListener(e -> {
                JPanel helpContent = HelpDialog.profileContent("Engine & Installation",
                        "Downloads a portable MariaDB server and installs it into this profile. "
                        + "The binaries stay profile-local — no system-wide service is created.");
                HelpDialog.addSubsection(helpContent, "Version");
                helpContent.add(HelpDialog.paragraph(
                        "Pick the major, minor and patch release to install. "
                        + "Only releases with a download for the current OS are listed."));
                HelpDialog.addSubsection(helpContent, "Remove & Uninstall");
                helpContent.add(HelpDialog.paragraph(
                        "Removes all database binaries and data files from this profile, "
                        + "resetting it to a clean state."));
                HelpDialog.show(engineHelp, "Engine & Installation", helpContent);
            });
            panel.add(downloadDatabaseBtn, "gapleft 5, gaptop 5");
            panel.add(engineHelp, "gapleft 2, wrap");
            panel.add(removeDatabaseBtn, "wrap");
        }

        downloadStatusLabel = new JLabel("");
        downloadStatusLabel.setForeground(GuiColors.getFaintText());
        if (mode == Mode.DOWNLOAD_ONLY) {
            downloadStatusLabel.setVisible(false); // Hidden until it carries a status message
        }
        panel.add(downloadStatusLabel, "span, wrap");

        updateVersionSelectionVisibility();
    }

    private void updateVersionSelectionVisibility() {
        boolean show = currentProfile == null || !currentProfile.isInstalled();
        if (versionSelectionLabel != null) {
            versionSelectionLabel.setVisible(show);
        }
        versionSelectionPanel.setVisible(show);
        if (selectedVersionLabel != null) {
            selectedVersionLabel.setVisible(show);
        }
        if (show && !versionCatalogRequested) {
            versionCatalogRequested = true;
            updateMainVersionComboBox();
        }
        versionSelectionPanel.getParent().revalidate();
        versionSelectionPanel.getParent().repaint();
    }

    private void updateSelectedVersionLabel() {
        if (selectedVersionLabel == null) {
            return;
        }
        String major = (String) majorVersionCombo.getSelectedItem();
        String minor = (String) minorVersionCombo.getSelectedItem();
        String patch = (String) patchVersionCombo.getSelectedItem();
        String version = "not selected";
        if (major != null && minor != null) {
            String main = major + "." + minor;
            if ("Loading...".equals(patch)) {
                version = main + " (loading...)";
            } else if (patch == null || patch.isEmpty() || "N/A".equals(patch)) {
                version = main + " (unavailable)";
            } else {
                version = main + "." + patch;
            }
        }
        selectedVersionLabel.setText("Selected version: " + version);
    }

    // Renamed and modified from original populateStep2Content
    private void populateStep2Content(JPanel panel) {
        refreshStep2DynamicContent();
    }

    private void refreshStep2DynamicContent() {
        if (step2ContentPanel == null || currentProfile == null)
            return;

        step2ContentPanel.removeAll();

        // Rebuild property list for this section
        allPropertyRows.removeIf(row -> row.originalParent == step2ContentPanel);
        configurationKeysTracked.forEach(key -> {
            propertyComponents.remove(key);
            properties.valueSuppliers().remove(key);
        });
        configurationKeysTracked.clear();

        if (mode == Mode.INITIALIZE_ONLY) {
            addInitializationControls(step2ContentPanel);
        }
        for (String key : currentProfile.getVisibleProperties()) {
            configurationKeysTracked.add(key);
            if (key.equals("innodb_flush_log_at_trx_commit")) {
                String[] innodbFlushOptions = { "0", "1", "2" };
                addProperty(step2ContentPanel, key, key, innodbFlushOptions, false);
            } else {
                addProperty(step2ContentPanel, key, key);
            }
        }

        addQuickAddSection(step2ContentPanel);
        addStep2Buttons(step2ContentPanel);

        if (mode == Mode.INITIALIZE_ONLY) {
            applyInitializationFilter();
        }
        step2ContentPanel.revalidate();
        step2ContentPanel.repaint();
    }

    private final List<String> configurationKeysTracked = new ArrayList<>();

    private void addInitializationControls(JPanel panel) {
        JPanel controls = new JPanel(new MigLayout("fillx, insets 0, wrap", "[grow]", ""));
        controls.setOpaque(false);
        RowTablePanel.markSectionHeader(controls);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        actions.setOpaque(false);
        JButton resetDefault = new JButton();
        JButton resetSaved = new JButton();
        JButton save = new JButton();
        resetDefault.setName("initialization.resetDefaults");
        resetSaved.setName("initialization.resetSaved");
        save.setName("initialization.saveDisplayed");
        ConfigurationUtils.configureProfileToolbar(null, save, null, null, null, null, null,
                resetDefault, null, null);
        ConfigurationUtils.styleProfileIconButton(resetSaved, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        resetDefault.setToolTipText("Reset displayed parameters with known defaults (does not save)");
        resetSaved.setToolTipText("Reset displayed parameters to my.ini; remove displayed newly added parameters");
        save.setToolTipText("Save displayed parameters to my.ini");
        resetDefault.addActionListener(e -> resetDisplayedInitializationValues(false));
        resetSaved.addActionListener(e -> resetDisplayedInitializationValues(true));
        save.addActionListener(e -> saveInitializationKeys(displayedInitializationKeys()));
        save.setEnabled(currentProfile.getConfigPath() != null);
        actions.add(resetDefault);
        actions.add(resetSaved);
        actions.add(save);
        JButton openConfig = new JButton();
        openConfig.setName("initialization.openConfig");
        ConfigurationUtils.styleProfileIconButton(openConfig, FontAwesome.FOLDER_OPEN, GuiColors.getButtonIcon(),
                GuiConstants.getToolBarIconSize());
        openConfig.setToolTipText("Open my.ini");
        openConfig.addActionListener(e -> openConfigFile());
        openConfig.setEnabled(currentProfile.getConfigPath() != null);
        actions.add(openConfig);
        JButton help = new HelpButton();
        help.setToolTipText("Initialization editor help");
        help.addActionListener(e -> HelpDialog.show(help, "MariaDB initialization",
                HelpDialog.profileContent("Configuration",
                        "Unsaved values differ from my.ini; Saved values match it. Search matches parameter "
                                + "names, not values; Show values "
                                + "filter the displayed rows. The icon actions affect only displayed rows: "
                                + "reset known defaults, reset to my.ini, save to my.ini, or open it. "
                                + "Reset to saved restores opening values where my.ini has no entry and removes "
                                + "newly added parameters. Resetting does not save. Save & Next saves all "
                                + "unsaved rows, including hidden rows. "
                                + "Italic marks a known default; bold marks the value present when this editor opened. "
                                + "Save writes to the current my.ini path even before initialization; initialization "
                                + "writes all settings and is required before continuing.")));
        actions.add(help);
        controls.add(actions, "growx");

        if (initializationSearch == null) {
            initializationSearchPanel = new SearchMatchPanel("Filter MariaDB parameter names; values are not searched.");
            initializationSearch = initializationSearchPanel.getSearchField();
            initializationSearch.setName("initialization.search");
            // The search box keeps the configuration panel's FIXED width (the
            // shared 16-column field): it must not stretch to the row width and
            // it must not be compressed below it — below the row's minimum the
            // wizard shows a horizontal scrollbar instead of clipping controls.
            initializationSearchPanel.setMinimumSize(initializationSearchPanel.getPreferredSize());
            initializationSearchPanel.setSearchTextListener(text -> applyInitializationFilter());
            initializationSearchPanel.setSearchNavigationListener(this::navigateInitializationSearch);
            initializationSearchPanel.setEnterListener(() -> navigateInitializationSearch(true));
        }
        CheckboxGroupPanel statuses = new CheckboxGroupPanel("Show values");
        initializationStateFilter = statuses;
        statuses.setVisible(!externalInitializationFilter);
        if (initializationShowUnsaved == null) {
            initializationShowUnsaved = statuses.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
            initializationShowSaved = statuses.addCheckbox("Saved", GuiColors.getSaved(), true);
            initializationShowUnsaved.addActionListener(e -> applyInitializationFilter());
            initializationShowSaved.addActionListener(e -> applyInitializationFilter());
        } else {
            statuses.add(initializationShowUnsaved);
            statuses.add(initializationShowSaved);
        }
        JButton valuesHelp = new HelpButton();
        valuesHelp.setName("initialization.valuesHelp");
        valuesHelp.setToolTipText("Show values information");
        valuesHelp.addActionListener(e -> HelpDialog.showValues(valuesHelp,
                "Choose which values to show. Status compares the current editor value with the "
                        + "entry in my.ini; a missing entry is unsaved. Bold marks the value present "
                        + "when this editor opened, and italic marks a known built-in default. "
                        + "Both styles can apply together.",
                List.of(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "The entry is missing from my.ini or differs from the editor; the label has an asterisk."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "The editor value matches the entry in my.ini."))));
        statuses.add(valuesHelp);
        JPanel filters = ConfigurationUtils.compactSearchFilterRow(statuses, initializationSearchPanel);
        controls.add(filters, "growx");
        panel.add(controls, "span, growx, wrap");
    }

    private boolean isInitializationUnsaved(String key) {
        Supplier<String> supplier = properties.valueSuppliers().get(key);
        return supplier != null && (!initializationSaved.containsKey(key)
                || !Objects.equals(supplier.get(), initializationSaved.get(key)));
    }

    /** Applies the hosting configuration panel's initialization value filter. */
    public void setExternalInitializationStateFilter(boolean showUnsaved, boolean showSaved) {
        externalInitializationFilter = true;
        initializationStateFilter.setVisible(false);
        initializationShowUnsaved.setSelected(showUnsaved);
        initializationShowSaved.setSelected(showSaved);
        applyInitializationFilter();
    }

    private List<String> displayedInitializationKeys() {
        return allPropertyRows.stream()
                .filter(row -> row.originalParent == step2ContentPanel && row.propertyKey != null
                        && row.input != null && row.input.isVisible())
                .map(row -> row.propertyKey).collect(Collectors.toList());
    }

    private void applyInitializationFilter() {
        if (mode != Mode.INITIALIZE_ONLY || initializationSearch == null || initializationShowSaved == null) {
            return;
        }
        String query = initializationSearch.getText().trim().toLowerCase(java.util.Locale.ROOT);
        initializationSearchMatches.clear();
        for (PropertyRow row : allPropertyRows) {
            if (row.originalParent != step2ContentPanel || row.propertyKey == null || row.input == null) {
                continue;
            }
            if (row.label instanceof SearchMatchLabel matchLabel) {
                matchLabel.clearHighlightBands();
            }
            boolean visible = row.propertyKey.toLowerCase(java.util.Locale.ROOT).contains(query)
                    && (isInitializationUnsaved(row.propertyKey)
                            ? initializationShowUnsaved.isSelected() : initializationShowSaved.isSelected());
            if (row.label != null) row.label.setVisible(visible);
            row.input.setVisible(visible);
            if (row.extra != null) row.extra.setVisible(visible);
            if (row.help != null) row.help.setVisible(visible);
            if (row.separator != null) row.separator.setVisible(visible);
            if (visible && !query.isEmpty() && row.label instanceof SearchMatchLabel) {
                collectInitializationMatches(row, query);
            }
        }
        initializationSearchNavigator.setMatchCount(initializationSearchMatches.size());
        paintInitializationSearchMatches();
        step2ContentPanel.revalidate();
        step2ContentPanel.repaint();
    }

    private void collectInitializationMatches(PropertyRow row, String query) {
        String text = row.propertyKey;
        for (int offset = 0; offset <= text.length() - query.length(); ) {
            if (text.regionMatches(true, offset, query, 0, query.length())) {
                initializationSearchMatches.add(new InitializationSearchMatch(row, offset, query.length()));
                offset += query.length();
            } else {
                offset++;
            }
        }
    }

    private void navigateInitializationSearch(boolean next) {
        initializationSearchNavigator.navigate(next);
        paintInitializationSearchMatches();
        showActiveInitializationSearchMatch();
    }

    private void paintInitializationSearchMatches() {
        Map<PropertyRow, List<SearchMatchLabel.HighlightBand>> bandsByRow = new LinkedHashMap<>();
        for (int i = 0; i < initializationSearchMatches.size(); i++) {
            InitializationSearchMatch match = initializationSearchMatches.get(i);
            Color color = i == initializationSearchNavigator.activeIndex()
                    ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch();
            bandsByRow.computeIfAbsent(match.row(), ignored -> new ArrayList<>())
                    .add(new SearchMatchLabel.HighlightBand(match.start(), match.length(), color));
        }
        for (PropertyRow row : allPropertyRows) {
            if (row.originalParent != step2ContentPanel || !(row.label instanceof SearchMatchLabel matchLabel)) {
                continue;
            }
            List<SearchMatchLabel.HighlightBand> bands = bandsByRow.get(row);
            if (bands != null) {
                matchLabel.setHighlightBands(bands);
            } else {
                matchLabel.clearHighlightBands();
            }
        }
        if (initializationSearchPanel != null) {
            initializationSearchPanel.setMatchIndicatorText(initializationSearchNavigator.indicator());
            initializationSearchPanel.setChevronsVisible(initializationSearchNavigator.hasMatches());
            initializationSearchPanel.setMinimumSize(initializationSearchPanel.getPreferredSize());
        }
    }

    private void showActiveInitializationSearchMatch() {
        if (!initializationSearchNavigator.hasMatches()) {
            return;
        }
        PropertyRow row = initializationSearchMatches.get(initializationSearchNavigator.activeIndex()).row();
        if (row.label != null) {
            row.label.scrollRectToVisible(new Rectangle(0, 0, row.label.getWidth(), row.label.getHeight()));
        }
    }

    private void setInitializationEditorValue(String key, String value) {
        JComponent component = propertyComponents.get(key);
        if (component instanceof JComboBox<?> combo) {
            combo.setSelectedItem(value);
        } else if (component instanceof javax.swing.text.JTextComponent text) {
            text.setText(value);
        }
    }

    private void resetDisplayedInitializationValues(boolean saved) {
        for (String key : displayedInitializationKeys()) {
            if (!propertyComponents.get(key).isEnabled()) continue;
            Map<String, String> source = saved ? initializationSaved : INITIALIZATION_DEFAULTS;
            if (source.containsKey(key)) {
                setInitializationEditorValue(key, source.get(key));
            } else if (saved && initializationInitial.containsKey(key)) {
                setInitializationEditorValue(key, initializationInitial.get(key));
            } else if (saved) {
                currentProfile.removeProperty(key);
            }
        }
        updateUIFromData();
    }

    private void addQuickAddSection(JPanel panel) {
        JPanel quickAddPanel = new JPanel(new MigLayout(
                mode == Mode.INITIALIZE_ONLY ? "fillx, insets 0, gap 5" : "insets 0, gap 5",
                mode == Mode.INITIALIZE_ONLY ? "[grow][grow][][]" : "[][][grow][][]", ""));
        quickAddPanel.setOpaque(false);

        quickAddPanel.add(new JLabel("Add Parameter:"),
                mode == Mode.INITIALIZE_ONLY ? "span, wrap" : "align label");
        List<String> allAvailableParams = new ArrayList<>();
        Set<String> visible = currentProfile != null ? currentProfile.getVisibleProperties()
                : Collections.<String>emptySet();
        for (String p : COMMON_MARIADB_PARAMS) {
            if (!visible.contains(p))
                allAvailableParams.add(p);
        }
        FilteredComboBoxModel<String> paramModel = new FilteredComboBoxModel<>(allAvailableParams);
        JComboBox<String> paramCombo = new JComboBox<>(paramModel);
        if (mode == Mode.INITIALIZE_ONLY) paramCombo.setName("initialization.addName");
        paramCombo.setEditable(true);
        paramCombo.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXXXX");
        paramCombo.setMaximumRowCount(10);
        ConfigurationUtils.styleInputComponent(paramCombo);
        ConfigurationUtils.fixComponentSize(paramCombo);
        quickAddPanel.add(paramCombo, mode == Mode.INITIALIZE_ONLY ? "w 40::, growx" : "");

        // Direct access after combo creation - no invokeLater needed
        javax.swing.ComboBoxEditor comboBoxEditor = paramCombo.getEditor();
        Component editorComponent = comboBoxEditor.getEditorComponent();
        if (editorComponent instanceof JTextField editorField) {
            paramCombo.addActionListener(e -> {
                Object selected = paramCombo.getSelectedItem();
                if (selected != null && !editorField.getText().equals(selected.toString())) {
                    editorField.setText(selected.toString());
                    if (paramCombo.isPopupVisible()) {
                        paramCombo.hidePopup();
                    }
                }
            });
            java.util.function.Consumer<String> filterParameters = text -> {
                String filter = text.trim();
                paramModel.setItems(allAvailableParams.stream()
                        .filter(parameter -> !parameter.equalsIgnoreCase(filter)).toList());
                paramModel.setFilter(filter);
            };
            java.util.function.Predicate<String> isExactParameter = text -> allAvailableParams.stream()
                    .anyMatch(parameter -> parameter.equalsIgnoreCase(text.trim()));
            paramCombo.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
                @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                    if (isExactParameter.test(editorField.getText())) {
                        filterParameters.accept(editorField.getText());
                        paramModel.resetFilter();
                        paramCombo.setMaximumRowCount(Math.min(10, Math.max(1, paramModel.getSize())));
                    }
                }
                @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
                @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
            });
            editorField.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    filterParameters.accept(editorField.getText());
                    if (isExactParameter.test(editorField.getText())) {
                        paramModel.resetFilter();
                    }
                    if (paramModel.getSize() > 0) {
                        paramCombo.showPopup();
                    } else if (paramCombo.isPopupVisible()) {
                        paramCombo.hidePopup();
                    }
                }
            });

            editorField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                private void filterAndShow() {
                    SwingUtilities.invokeLater(() -> {
                        if (!editorField.isFocusOwner()) {
                            return;
                        }

                        String currentText = editorField.getText();
                        if (currentText == null) {
                            return;
                        }

                        String filterText = currentText.trim();

                        // Keep the typed text aligned with the combo selection so the
                        // edited item remains the active filter criterion.
                        paramCombo.setSelectedItem(filterText);
                        paramModel.setSelectedItem(filterText);
                        filterParameters.accept(filterText);

                        int maxRows = Math.min(10, Math.max(1, paramModel.getSize()));
                        paramCombo.setMaximumRowCount(maxRows);

                        if (!filterText.isEmpty() && !isExactParameter.test(filterText) && paramModel.getSize() > 0) {
                            paramCombo.showPopup();
                        } else if (paramCombo.isPopupVisible()) {
                            paramCombo.hidePopup();
                        }
                    });
                }

                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    filterAndShow();
                }

                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    filterAndShow();
                }

                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    filterAndShow();
                }
            });
        }

        JTextField paramValueField = createStyledTextField("");
        if (mode == Mode.INITIALIZE_ONLY) paramValueField.setName("initialization.addValue");
        paramValueField.putClientProperty("JTextField.placeholderText", "Value");
        ConfigurationUtils.fixComponentSize(paramValueField);
        quickAddPanel.add(paramValueField, mode == Mode.INITIALIZE_ONLY ? "w 40::, growx" : "growx");

        JButton addParamBtn = new JButton(mode == Mode.INITIALIZE_ONLY ? "" : "Add");
        if (mode == Mode.INITIALIZE_ONLY) {
            addParamBtn.setName("initialization.add");
            ConfigurationUtils.styleNewProfileButton(addParamBtn);
        } else {
            ConfigurationUtils.fixComponentSize(addParamBtn);
        }
        addParamBtn.setToolTipText("Add selected parameter to the custom configuration area.");
        if (mode == Mode.INITIALIZE_ONLY) {
            addParamBtn.getAccessibleContext().setAccessibleName("Add parameter");
        }
        addParamBtn.addActionListener(e -> {
            String key = (String) paramCombo.getSelectedItem();
            String value = paramValueField.getText();
            if (key != null && !key.trim().isEmpty() && currentProfile != null) {
                if (mode == Mode.INITIALIZE_ONLY && currentProfile.getVisibleProperties().contains(key.trim())) {
                    JOptionPane.showMessageDialog(this, "That parameter is already present.", "Add Parameter",
                            JOptionPane.WARNING_MESSAGE);
                    return;
                }
                currentProfile.addVisibleProperty(key.trim(), value.trim());
                paramValueField.setText(""); // Clear value field
                if (mode != Mode.INITIALIZE_ONLY) {
                    refreshStep2DynamicContent();
                }
                updateUIFromData();
            }
        });
        quickAddPanel.add(addParamBtn);

        JButton addParamHelp = new HelpButton();
        addParamHelp.setToolTipText(
                "Select or type a MariaDB parameter name and provide a value to add it to the configuration.");
        addParamHelp.addActionListener(e -> HelpDialog.show(addParamHelp, "MariaDB Parameter Information",
                HelpDialog.profileContent("Add Parameter",
                        "Select or type a MariaDB server parameter, enter its value, and click Add. "
                                + "The parameter is written to the MariaDB configuration file during initialization "
                                + "or when the configuration file is updated. Consult the MariaDB documentation "
                                + "for supported parameters and values.")));
        quickAddPanel.add(addParamHelp, "wrap");

        panel.add(quickAddPanel, "span, growx, wrap, gaptop 10");
    }

    private void addStep2Buttons(JPanel panel) {
        JPanel configActionsPanel = new JPanel(new MigLayout(
                mode == Mode.INITIALIZE_ONLY ? "wrap 2, insets 0, gap 5, hidemode 3" : "insets 0, gap 5", "", ""));
        configActionsPanel.setOpaque(false);

        initializeDatabaseBtn = new JButton("Initialize Database");
        ConfigurationUtils.fixComponentSize(initializeDatabaseBtn);
        initializeDatabaseBtn.setToolTipText("Initializes the MariaDB instance in the profile folder.");
        initializeDatabaseBtn.addActionListener(e -> initializeDatabase());
        initializeDatabaseBtn.setVisible(mode != Mode.INITIALIZE_ONLY);
        configActionsPanel.add(initializeDatabaseBtn);

        updateConfigFileBtn = new JButton("Save All to my.ini"); // Renamed as per request
        ConfigurationUtils.fixComponentSize(updateConfigFileBtn);
        updateConfigFileBtn.setToolTipText("Save all current configuration changes to the my.ini/my.cnf file.");
        updateConfigFileBtn.addActionListener(e -> updateConfigFile());
        updateConfigFileBtn.setVisible(mode != Mode.INITIALIZE_ONLY);
        configActionsPanel.add(updateConfigFileBtn);

        if (mode == Mode.INITIALIZE_ONLY) {
            if (initializationStatusLabel == null) {
                initializationStatusLabel = new JLabel();
                initializationStatusLabel.setForeground(GuiColors.getFaintText());
            }
            JPanel status = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            status.setOpaque(false);
            status.add(initializationStatusLabel);
            status.add(Box.createHorizontalStrut(4));
            status.add(step2StatusIcon);
            configActionsPanel.add(status, "span 2, wrap");
        }

        openConfigFileBtn = new JButton("Open my.ini");
        ConfigurationUtils.fixComponentSize(openConfigFileBtn);
        openConfigFileBtn.setToolTipText("Open the my.ini/my.cnf file in your default text editor.");
        openConfigFileBtn.addActionListener(e -> openConfigFile());
        configActionsPanel.add(openConfigFileBtn, "wrap");

        panel.add(configActionsPanel, "span, growx, wrap, gaptop 5");
    }

    // New method for the content that was originally in Step 2
    private void populateStep3Content(JPanel panel) {
        // Section: Admin Credentials (Requirement 1)
        addSectionHeader(panel, "Admin Credentials (Root Access)", null, false);
        addProperty(panel, "adminUsername", "Admin Username"); // This is for the MariaDB root user
        addPasswordProperty(panel, "adminPassword", "Admin Password"); // This is for the MariaDB root password

        // Section: Databases (Requirement 3)
        addSectionHeader(panel, "Created Databases", null, false);
        dbListPanel = new JPanel(new MigLayout("fillx, insets 0", "[grow]", ""));
        dbListPanel.setOpaque(false);
        panel.add(dbListPanel, "span, growx, wrap, gaptop 10");

        JPanel addDbInnerPanel = new JPanel(new MigLayout("insets 0, gap 5",
                "[]" + GuiConstants.KEY_VALUE_GAP + "[grow][]", ""));
        addDbInnerPanel.setOpaque(false);
        JTextField newDbNameField = createStyledTextField("signum");
        newDbNameField.putClientProperty("JTextField.placeholderText", "Database name...");
        JButton addBtn = new JButton("ADD");
        addBtn.addActionListener(e -> executeCreateDatabaseWorker(newDbNameField.getText().trim()));

        addDbInnerPanel.add(new JLabel("Add Database:"));
        addDbInnerPanel.add(newDbNameField, "growx");
        addDbInnerPanel.add(addBtn);
        addDbInnerPanel.add(new HelpButton(), "wrap");
        panel.add(addDbInnerPanel, "span, growx, wrap, gapbottom 10");

        // Section: Database User Credentials (Requirement 1 & 2)
        addSectionHeader(panel, "Database Users", null, false); // Changed title as per request
        userListPanel = new JPanel(new MigLayout("fillx, insets 0", "[grow]", ""));
        userListPanel.setOpaque(false);
        panel.add(userListPanel, "span, growx, wrap, gaptop 5");

        // Add New Database User section (Requirement 1, 2, 5)
        addSectionHeader(panel, "Add New Database User", null, false);
        JPanel addUserInnerPanel = new JPanel(
                new MigLayout("insets 0, gap 5, fillx",
                        "[pref!]" + GuiConstants.KEY_VALUE_GAP + "[grow][pref!]"
                                + GuiConstants.KEY_VALUE_GAP + "[grow]", ""));
        addUserInnerPanel.setOpaque(false);

        // User input fields
        addUserInnerPanel.add(new JLabel("User:"), "align right");
        JTextField newUserNameField = createStyledTextField("");
        newUserNameField.putClientProperty("JTextField.placeholderText", "Username...");
        addUserInnerPanel.add(newUserNameField, "growx");

        addUserInnerPanel.add(new JLabel("Host:"), "align right");
        JComboBox<String> newUserHostCombo = new JComboBox<>(TYPICAL_HOSTS);
        newUserHostCombo.setEditable(true);
        newUserHostCombo.setSelectedItem("localhost");
        ConfigurationUtils.styleInputComponent(newUserHostCombo);
        ConfigurationUtils.fixComponentSize(newUserHostCombo);
        addUserInnerPanel.add(newUserHostCombo, "growx, wrap");

        addUserInnerPanel.add(new JLabel("Password:"), "align right"); // Password row starts on a new line
        // The FlatLaf reveal button on the field itself provides show/hide.
        JPasswordField newUserPassField = new JPasswordField();
        ConfigurationUtils.styleInputComponent(newUserPassField);
        addUserInnerPanel.add(newUserPassField, "growx, span, wrap, gapbottom 10");

        // Temporary grants section for new user
        tempGrantsContainer = new JPanel( // (Requirement 1)
                new MigLayout("insets 0 0 0 0, fillx, gap 5", "[align right][grow][grow][pref]", ""));
        tempGrantsContainer.setOpaque(false);
        addUserInnerPanel.add(tempGrantsContainer, "span, growx, wrap");

        JButton addUserBtn = new JButton("ADD USER");
        addUserBtn.addActionListener(e -> {
            String name = newUserNameField.getText().trim();
            String pass = new String(newUserPassField.getPassword());
            String host = newUserHostCombo.getSelectedItem() != null ? newUserHostCombo.getSelectedItem().toString()
                    : "localhost";
            if (!name.isEmpty()) {
                try { // Pass host to addCreatedUser
                    currentProfile.addCreatedUser(name, pass, host, new ArrayList<>(tempGrantsForNewUser));
                    tempGrantsForNewUser.clear();
                    updateUIFromData();
                    newUserNameField.setText("");
                    newUserPassField.setText("");
                } catch (IOException ex) {
                    logger.error("Failed to add user", ex);
                }
            }
        });
        addUserInnerPanel.add(addUserBtn, "span, align left, wrap, gaptop 5");
        panel.add(addUserInnerPanel, "span, growx, wrap, gapbottom 10");
    }

    private void showUpdateDatabaseDialog(MariadbProfile.DatabaseInfo dbToUpdate, String currentNameFromUI) {
        JTextField newNameField = new JTextField(currentNameFromUI);
        JTextField newUserField = new JTextField(dbToUpdate.user);
        JTextField newPermissionsField = new JTextField(dbToUpdate.permissions);

        String dialogPermsKey = dbToUpdate.id + "_permissions_dialog"; // Unique key for dialog checkboxes
        List<JCheckBox> dialogPermissionCheckboxes = new ArrayList<>();
        JComponent permissionSelectionPanel = createPermissionCheckboxesPanel(dialogPermsKey, dbToUpdate.permissions, // Already
                                                                                                                      // JComponent,
                                                                                                                      // no
                                                                                                                      // change
                                                                                                                      // needed
                                                                                                                      // here
                true);

        JPanel panel = new JPanel(new MigLayout("wrap 2, insets 10", "[][grow]"));
        panel.add(new JLabel("Database ID:"));
        panel.add(new JLabel(dbToUpdate.id), "growx");
        panel.add(new JSeparator(), "span, growx, gaptop 5, gapbottom 5");
        panel.add(new JLabel("New Database Name:"));
        panel.add(newNameField, "growx");
        panel.add(new JLabel("New User:"));
        panel.add(newUserField, "growx");
        panel.add(new JLabel("New Permissions:"), "align label");
        panel.add(permissionSelectionPanel, "growx"); // Add the checkbox panel here

        int result = JOptionPane.showConfirmDialog(this, panel, "Update Database Details",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);

        if (result == JOptionPane.OK_OPTION) {
            String oldName = dbToUpdate.name; // Keep old name for logging/comparison
            String newName = newNameField.getText().trim();
            String newUser = newUserField.getText().trim();
            String newPerms = getPermissionsString(dialogPermsKey); // Get from checkboxes

            if (newName.isEmpty()) {
                JOptionPane.showMessageDialog(this, "Database name cannot be empty.", "Error",
                        JOptionPane.ERROR_MESSAGE);
                return;
            }

            if (!newName.equals(oldName) || !newUser.equals(dbToUpdate.user)
                    || !newPerms.equals(dbToUpdate.permissions)) {
                executeUpdateDatabaseWorker(dbToUpdate.id, oldName, newName, newUser, newPerms);
            }
            permissionCheckboxMaps.remove(dialogPermsKey); // Clean up
        }
    }

    private void executeCreateDatabaseWorker(String newDbName) {
        if (newDbName == null || newDbName.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "Database name cannot be empty.", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        if (!isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- Creating Database: " + newDbName + " ---");

        String appUser = properties.valueSuppliers().containsKey("appUsername") ? properties.valueSuppliers().get("appUsername").get() : "";
        String permissions = properties.valueSuppliers().containsKey("appUserPermissions")
                ? properties.valueSuppliers().get("appUserPermissions").get()
                : "ALL";

        if (properties.valueSuppliers().containsKey("adminUsername"))
            currentProfile.setAdminUsername(properties.valueSuppliers().get("adminUsername").get());
        if (properties.valueSuppliers().containsKey("adminPassword"))
            currentProfile.setAdminPassword(properties.valueSuppliers().get("adminPassword").get());

        final JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        final JLabel statusLabel = new JLabel("Connecting...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel progressPanel = new JPanel(new MigLayout("fillx, insets 20", "[grow]", "[]10[]"));
        progressPanel.add(statusLabel, "wrap");
        progressPanel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                "Creating Database", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(progressPanel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        new SwingWorker<Boolean, ProgressInfo>() {
            @Override
            protected Boolean doInBackground() throws Exception {
                return currentProfile.createDatabase(newDbName, appUser, permissions,
                        new DatabaseConfigurationUtils.ProgressListener() {
                            @Override
                            public void onProgress(String message, int progress) {
                                publish(new ProgressInfo(message, progress));
                            }

                            @Override
                            public void onLog(String line) {
                                appendLog(line);
                            }
                        });
            }

            @Override
            protected void process(List<ProgressInfo> chunks) {
                ProgressInfo info = chunks.get(chunks.size() - 1);
                statusLabel.setText(info.message);
                progressBar.setValue(info.progress);
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                try {
                    boolean created = get();
                    updateUIFromData();
                    if (created) {
                        JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                                "Database '" + newDbName + "' created successfully.");
                    } else {
                        JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                                "Database '" + newDbName + "' already exists.", "Info",
                                JOptionPane.INFORMATION_MESSAGE);
                    }
                } catch (Exception e) {
                    logger.error("Failed to create database", e);
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Failed: " + e.getCause().getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progressDialog.setVisible(true);
    }

    private void executeUpdateDatabaseWorker(String dbId, String oldDbName, String newDbName, String newUser,
            String newPermissions) {
        if (newDbName == null || newDbName.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "New database name cannot be empty.", "Error",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (newUser == null || newUser.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "New user name cannot be empty.", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (newPermissions == null || newPermissions.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "New permissions cannot be empty.", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        currentProfile.setAdminUsername(properties.valueSuppliers().get("adminUsername").get());
        currentProfile.setAdminPassword(properties.valueSuppliers().get("adminPassword").get());

        final JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        final JLabel statusLabel = new JLabel("Updating database...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel progressPanel = new JPanel(new MigLayout("fillx, insets 20", "[grow]", "[]10[]"));
        progressPanel.add(statusLabel, "wrap");
        progressPanel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                "Updating Database", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(progressPanel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        new SwingWorker<Void, ProgressInfo>() {
            @Override
            protected Void doInBackground() throws Exception {
                currentProfile.updateDatabase(dbId, oldDbName, newDbName, newUser, newPermissions);
                publish(new ProgressInfo("Database updated successfully.", 100));
                return null;
            }

            @Override
            protected void process(List<ProgressInfo> chunks) {
                ProgressInfo info = chunks.get(chunks.size() - 1);
                statusLabel.setText(info.message);
                progressBar.setValue(info.progress);
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                try {
                    get();
                    updateUIFromData();
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Database '" + oldDbName + "' updated to '" + newDbName + "' successfully.");
                } catch (Exception e) {
                    logger.error("Failed to update database", e);
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Failed: " + e.getCause().getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progressDialog.setVisible(true);
    }

    private void executeRemoveDatabaseWorker(String dbId, String dbName) {
        int confirm = JOptionPane.showConfirmDialog(this,
                "Are you sure you want to remove database '" + dbName + "' (ID: " + dbId + ") from this profile?",
                "Confirm Removal", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);

        if (confirm != JOptionPane.YES_OPTION) {
            return;
        }

        final JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        final JLabel statusLabel = new JLabel("Removing database...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel progressPanel = new JPanel(new MigLayout("fillx, insets 20", "[grow]", "[]10[]"));
        progressPanel.add(statusLabel, "wrap");
        progressPanel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                "Removing Database", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(progressPanel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        new SwingWorker<Void, ProgressInfo>() {
            @Override
            protected Void doInBackground() throws Exception {
                currentProfile.removeDatabase(dbId);
                publish(new ProgressInfo("Database removed successfully.", 100));
                return null;
            }

            @Override
            protected void process(List<ProgressInfo> chunks) {
                ProgressInfo info = chunks.get(chunks.size() - 1);
                statusLabel.setText(info.message);
                progressBar.setValue(info.progress);
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                try {
                    get();
                    updateUIFromData();
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Database '" + dbName + "' removed successfully.");
                } catch (Exception e) {
                    logger.error("Failed to remove database", e);
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Failed: " + e.getCause().getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progressDialog.setVisible(true);
    }

    private void updateConfigFile() {
        updateConfigFile(true);
    }

    private Map<String, String> readInitializationFile() throws IOException {
        if (currentProfile.getConfigPath() == null) return new LinkedHashMap<>();
        return currentProfile.readConfigFileValues();
    }

    private void refreshInitializationBaseline() {
        try {
            Map<String, String> disk = readInitializationFile();
            initializationSaved.clear();
            initializationSaved.putAll(disk);
        } catch (IOException e) {
            logger.error("Failed to read MariaDB configuration", e);
            JOptionPane.showMessageDialog(this, "Failed to read my.ini: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private boolean saveInitializationKeys(List<String> keys) {
        if (keys.isEmpty()) return true;
        if (currentProfile == null) {
            JOptionPane.showMessageDialog(this, "A database profile is required to save my.ini.",
                    "Error", JOptionPane.ERROR_MESSAGE);
            return false;
        }
        Map<String, String> previous = new LinkedHashMap<>(currentProfile.getConfiguration());
        boolean written = false;
        try {
            Map<String, String> toWrite = new LinkedHashMap<>();
            Map<String, String> expected = new LinkedHashMap<>();
            for (String key : keys) {
                Supplier<String> supplier = properties.valueSuppliers().get(key);
                if (supplier != null) {
                    toWrite.put(key, supplier.get());
                    expected.put(key, initializationSaved.get(key));
                }
            }
            if (currentProfile.getConfigPath() == null) throw new IOException("Configuration path is unavailable");
            currentProfile.updateConfigFileValues(toWrite, expected);
            written = true;
            Map<String, String> persisted = readInitializationFile();
            for (String key : keys) {
                if (persisted.containsKey(key)) {
                    initializationSaved.put(key, persisted.get(key));
                    previous.put(key, persisted.get(key));
                    setInitializationEditorValue(key, persisted.get(key));
                } else {
                    initializationSaved.remove(key);
                }
            }
            Map<String, Object> updates = new HashMap<>();
            updates.put("configFilePath", currentProfile.getConfigFilePath());
            currentProfile.saveToProfileJson(updates);
            return true;
        } catch (IOException e) {
            logger.error("Failed to save MariaDB configuration", e);
            String message = written ? "my.ini was saved, but the follow-up update failed: "
                    : "Failed to save my.ini: ";
            JOptionPane.showMessageDialog(this, message + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
            return false;
        } finally {
            currentProfile.getConfiguration().clear();
            currentProfile.getConfiguration().putAll(previous);
            if (written) updateUIFromData();
        }
    }

    private boolean updateConfigFile(boolean showSuccess) {
        if (currentProfile == null || !currentProfile.isInstanceInitialized()) {
            JOptionPane.showMessageDialog(this,
                    "Database instance must be initialized (Step 2 completed) to update the config file.", "Error",
                    JOptionPane.ERROR_MESSAGE);
            return false;
        }

        Map<String, String> previousConfiguration = new LinkedHashMap<>(currentProfile.getConfiguration());
        // Collect current UI values for all visible config properties and update the
        // profile object
        for (String key : currentProfile.getVisibleProperties()) {
            Supplier<String> supplier = properties.valueSuppliers().get(key);
            if (supplier != null) {
                currentProfile.getConfiguration().put(key, supplier.get());
            }
        }

        boolean configWritten = false;
        try {
            currentProfile.writeConfigFile(); // New method in MariadbProfile
            configWritten = true;

            Map<String, Object> updates = new HashMap<>();
            updates.put("configFilePath", currentProfile.getConfigFilePath());
            currentProfile.saveToProfileJson(updates);

            updateUIFromData(); // Refresh UI colors
            if (showSuccess) {
                JOptionPane.showMessageDialog(this, "Configuration file updated successfully.", "Success",
                        JOptionPane.INFORMATION_MESSAGE);
            }
            return true;
        } catch (IOException e) {
            if (!configWritten) {
                currentProfile.getConfiguration().clear();
                currentProfile.getConfiguration().putAll(previousConfiguration);
            } else {
                updateUIFromData();
            }
            logger.error("Failed to update config file: {}", e.getMessage(), e);
            JOptionPane.showMessageDialog(this, "Failed to update config file: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    private void openConfigFile() {
        if (currentProfile == null || currentProfile.getConfigFilePath() == null
                || currentProfile.getConfigFilePath().isEmpty()) {
            JOptionPane.showMessageDialog(this,
                    "Configuration file path is not available. Please initialize the database first.", "Error",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        try {
            File configFile = new File(currentProfile.getConfigFilePath());
            if (configFile.exists()) {
                Desktop.getDesktop().open(configFile);
            } else {
                JOptionPane.showMessageDialog(this,
                        "Configuration file not found at: " + currentProfile.getConfigFilePath(), "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        } catch (IOException e) {
            logger.error("Failed to open config file: {}", e.getMessage(), e);
            JOptionPane.showMessageDialog(this, "Failed to open config file: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void setStepStatus(JLabel label, Boolean success) {
        if (success == null) {
            label.setVisible(false);
            return;
        }
        label.setIcon(success ? checkIcon : errorIcon);
        label.setVisible(true);
    }

    @Override
    public void updateUI() {
        super.updateUI();
        // Re-style and re-size input fields
        if (allPropertyRows != null) {
            for (PropertyRow row : allPropertyRows) {
                if (row.propertyKey == null && row.label != null) { // Section header
                    row.label.setFont(UIManager.getFont("Label.font").deriveFont(Font.BOLD, 14f));
                }
                if (row.input != null) {
                    ConfigurationUtils.styleInputComponent(row.input);
                    ConfigurationUtils.fixComponentSize(row.input);
                }
            }
        }
        if (consoleTitle != null) {
            consoleTitle.setFont(UIManager.getFont("Label.font").deriveFont(Font.BOLD, 13f));
        }
        updateProfileButtonsUI();
        if (startDbBtn != null) {
            startDbBtn.setIcon(DatabaseActionIcon.START.icon(GuiConstants.getHelpIconSize()));
            stopDbBtn.setIcon(DatabaseActionIcon.STOP.icon(GuiConstants.getHelpIconSize()));
            restartDbBtn.setIcon(DatabaseActionIcon.RESTART.icon(GuiConstants.getHelpIconSize()));
        }
    }

    private void updateProfileButtonsUI() {
        // if (profileComboBox != null)
        // ConfigurationUtils.fixComponentSize(profileComboBox);
        ConfigurationUtils.configureProfileToolbar(null, null, null, renameProfileBtn, // saveProfileBtn is now
                                                                                       // null
                deleteProfileBtn, reloadProfileBtn, null, null, null, null);
    }

    public void updateUIFromData() {
        Map<String, String> initializationEdits = new LinkedHashMap<>();
        if (mode == Mode.INITIALIZE_ONLY && initializationEditorReady) {
            for (String key : configurationKeysTracked) {
                Supplier<String> supplier = properties.valueSuppliers().get(key);
                if (supplier != null && currentProfile.getVisibleProperties().contains(key)) {
                    initializationEdits.put(key, supplier.get());
                }
            }
        }
        initializationRefreshing = true;
        // Refresh Step 2 dynamic content to update visibility of sync/delete icons
        // based on state (Requirements 1 & 2)
        if (currentProfile != null) {
            refreshStep2DynamicContent();
        }

        for (Map.Entry<String, JComponent> entry : propertyComponents.entrySet()) {
            String key = entry.getKey();
            JComponent comp = entry.getValue();
            String val = mode == Mode.INITIALIZE_ONLY && !initializationEditorReady
                    && configurationKeysTracked.contains(key) && initializationInitial.containsKey(key)
                            ? initializationInitial.get(key) : properties.getProfileValue(currentProfile, key);

            if (val == null)
                val = "";

            if (comp instanceof JComboBox) {
                ((JComboBox<?>) comp).setSelectedItem(val);
            } else if (comp instanceof javax.swing.text.JTextComponent) {
                ((javax.swing.text.JTextComponent) comp).setText(val);
            }
            updateColor(comp, key);
        }
        for (Map.Entry<String, String> entry : initializationEdits.entrySet()) {
            setInitializationEditorValue(entry.getKey(), entry.getValue());
        }
        initializationRefreshing = false;
        if (mode == Mode.INITIALIZE_ONLY) {
            initializationEditorReady = true;
            for (String key : configurationKeysTracked) {
                updateColor(propertyComponents.get(key), key);
            }
            applyInitializationFilter();
        }

        // Update the installed version label
        if (installedVersionLabel != null) {
            if (currentProfile.getProfileName() == null) {
                installedVersionLabel.setText("Select or create a profile to manage MariaDB installation.");
                installedVersionLabel.setForeground(GuiColors.getFaintText());
            } else {
                String installedVer = currentProfile.getInstalledVersion();
                String installedOs = currentProfile.getDownloadedOs();
                String installedArch = currentProfile.getDownloadedArch();

                if (currentProfile.isInstalled() && installedVer != null && !installedVer.isEmpty()) {
                    installedVersionLabel.setText(
                            "Downloaded MariaDB version: " + installedVer + " " + installedOs + " " + installedArch);
                    installedVersionLabel.setForeground(GuiColors.getSaved());
                } else if (currentProfile.isInstalled()) { // Version string is missing despite installation
                    installedVersionLabel.setText("MariaDB binaries installed (version unknown).");
                    installedVersionLabel.setForeground(GuiColors.getSaved());
                } else {
                    installedVersionLabel.setText("No MariaDB version installed for this profile.");
                    installedVersionLabel.setForeground(GuiColors.getFaintText());
                }
                // Update version comboboxes based on loaded profile
                String ver = currentProfile.getInstalledVersion() != null
                        ? currentProfile.getInstalledVersion()
                        : currentProfile.getDownloadedVersion();
                setVersionComboBoxes(ver);
            }
            if (profileRootPath != null) {
                pathLabel.setText("Profile Directory: " + profileRootPath.toAbsolutePath().toString());
            }
        }

        // Update the appUserPermissions panel if it exists
        if (propertyComponents.containsKey("appUserPermissions")) {
            updatePermissionPanelState("appUserPermissions", currentProfile.getAppUserPermissions(), true);
        }

        boolean step1Finished = currentProfile != null && currentProfile.isInstalled();
        boolean step2Finished = step1Finished && currentProfile.isInstanceInitialized();
        boolean step3Finished = step2Finished && currentProfile.hasProvisioningRecords();
        renderedInstallationState = step1Finished;
        renderedInitializationState = step2Finished;

        if (initializationStatusLabel != null) {
            initializationStatusLabel.setText(!step1Finished ? "Install MariaDB before initialization."
                    : step2Finished ? "MariaDB instance initialized." : "MariaDB instance not initialized.");
        }
        if (step1StatusIcon != null)
            setStepStatus(step1StatusIcon, step1Finished);
        if (step2StatusIcon != null)
            setStepStatus(step2StatusIcon, step2Finished);
        if (step3StatusIcon != null)
            setStepStatus(step3StatusIcon, step3Finished);

        if (step2HeaderLabel != null)
            step2HeaderLabel.setVisible(step1Finished);
        if (step2StatusIcon != null)
            step2StatusIcon.setVisible(step1Finished || mode == Mode.INITIALIZE_ONLY);
        if (step2ContentPanel != null)
            step2ContentPanel.setVisible(step1Finished || mode == Mode.INITIALIZE_ONLY);

        if (step3HeaderLabel != null)
            step3HeaderLabel.setVisible(step2Finished);
        if (step3StatusIcon != null)
            step3StatusIcon.setVisible(step2Finished);
        if (step3ContentPanel != null)
            step3ContentPanel.setVisible(step2Finished);

        if (step2HeaderLabel != null && currentProfile != null) {
            String configName = currentOsName.equalsIgnoreCase("windows") ? "my.ini" : "my.cnf";
            step2HeaderLabel.setText("Step 2: Initialize Database Instance (" + configName + ")");
        }

        updateDatabaseListUI();
        updateUserListUI();
        updateTempGrantsUI();
        updateProfileButtonStates();

        // Notify the wizard (database-installation step) that the installed state
        // may have changed, so it can re-evaluate the primary button label
        // ("Download & Install" → "Next" once the engine is installed).
        notifyStateChange();
    }

    /** Refreshes a shared initialization profile without discarding edited configuration values. */
    public void refreshInitializationState() {
        if (mode != Mode.INITIALIZE_ONLY || currentProfile == null) {
            return;
        }
        boolean installed = currentProfile.isInstalled();
        boolean initialized = installed && currentProfile.isInstanceInitialized();
        if (Boolean.valueOf(installed).equals(renderedInstallationState)
                && Boolean.valueOf(initialized).equals(renderedInitializationState)) {
            return;
        }
        refreshInitializationBaseline();
        Map<String, String> edits = new LinkedHashMap<>();
        for (String key : configurationKeysTracked) {
            Supplier<String> supplier = properties.valueSuppliers().get(key);
            if (supplier != null) {
                edits.put(key, supplier.get());
            }
        }
        updateUIFromData();
        for (Map.Entry<String, String> entry : edits.entrySet()) {
            JComponent component = propertyComponents.get(entry.getKey());
            if (component instanceof JComboBox<?> combo) {
                combo.setSelectedItem(entry.getValue());
            } else if (component instanceof javax.swing.text.JTextComponent text) {
                text.setText(entry.getValue());
            }
        }
    }

    // Profile value mapping (get/set by key) lives in MariaDBPropertiesModel
    // (P5 section extraction: the headless Properties SSOT).

    private void filterProperties(String text) {
        boolean isSearch = text != null && !text.trim().isEmpty();

        if (isSearch) {
            searchResultsPanel.removeAll();
            String lowerText = text.toLowerCase();

            for (PropertyRow row : allPropertyRows) {
                if (row.propertyKey != null && (row.propertyKey.toLowerCase().contains(lowerText) ||
                        row.labelText.toLowerCase().contains(lowerText))) {

                    if (row.label != null) {
                        searchResultsPanel.add(row.label, "align label");
                    }
                    if (row.input != null) {
                        // Use specific constraints for large areas, default for others
                        String constraints = "customConfigEntries".equals(row.propertyKey) ? row.inputConstraints
                                : "split 2, growx, height pref!";
                        searchResultsPanel.add(row.input, constraints);
                    }
                    if (row.extra != null) {
                        searchResultsPanel.add(row.extra, row.extraConstraints);
                    }
                    if (row.help != null) {
                        searchResultsPanel.add(row.help, "wrap");
                    }
                    if (row.separator != null) {
                        searchResultsPanel.add(row.separator, "span, growx, wrap, gaptop 2, gapbottom 2");
                    }
                }
            }
            contentCardLayout.show(contentContainer, "SEARCH");
        } else {
            // Clearing the search text should restore the normal settings view without
            // rebuilding
            // the layout from scratch. The search results panel is independent, so we only
            // need to
            // switch back to the original settings card and clear any stale search content.
            searchResultsPanel.removeAll();
            contentCardLayout.show(contentContainer, "SETTINGS");
        }
        revalidate();
        repaint();
    }

    // Helper to set the version comboboxes programmatically
    private void setVersionComboBoxes(String version) {
        if (version == null || version.isEmpty()) {
            return;
        }
        String[] parts = version.split("\\.");
        if (parts.length >= 2) {
            majorVersionCombo.setSelectedItem(parts[0]);
            minorVersionCombo.setSelectedItem(parts[1]);
            // Patch selection is deferred to fetchMariaDbPointReleases.done()
        }
    }

    private void updateMinorCombo() {
        minorVersionCombo.removeAllItems();
        String selectedMajor = (String) majorVersionCombo.getSelectedItem();
        if (selectedMajor != null) {
            allVersionsMap.keySet().stream()
                    .filter(v -> v.startsWith(selectedMajor + "."))
                    .map(v -> {
                        String[] parts = v.split("\\.");
                        return parts.length > 1 ? parts[1] : "";
                    })
                    .filter(v -> !v.isEmpty())
                    .distinct()
                    .sorted((a, b) -> {
                        try {
                            return Integer.compare(Integer.parseInt(b), Integer.parseInt(a));
                        } catch (NumberFormatException e) {
                            return b.compareTo(a);
                        }
                    })
                    .forEach(minorVersionCombo::addItem);
        }
        if (minorVersionCombo.getItemCount() > 0) {
            String ver = currentProfile.getInstalledVersion() != null
                    ? currentProfile.getInstalledVersion()
                    : currentProfile.getDownloadedVersion();

            // If no saved version is present, subversion 11 is selected by default
            // (targeting 10.11)
            if (ver == null && "10".equals(selectedMajor)) {
                boolean found11 = false;
                for (int i = 0; i < minorVersionCombo.getItemCount(); i++) {
                    if ("11".equals(minorVersionCombo.getItemAt(i))) {
                        minorVersionCombo.setSelectedIndex(i);
                        found11 = true;
                        break;
                    }
                }
                if (!found11)
                    minorVersionCombo.setSelectedIndex(0);
            } else {
                minorVersionCombo.setSelectedIndex(0);
            }
            updateSubVersionComboBox();
        }
    }

    private void updateSubVersionComboBox() {
        patchVersionCombo.removeAllItems();
        downloadDatabaseBtn.setEnabled(false);

        String major = (String) majorVersionCombo.getSelectedItem();
        String minor = (String) minorVersionCombo.getSelectedItem();
        if (major == null || minor == null)
            return;

        String selectedMainVersionName = major + "." + minor;

        MainVersionInfo selectedMainVersion = allVersionsMap.get(selectedMainVersionName);
        if (selectedMainVersion != null && selectedMainVersion.subVersions != null
                && !selectedMainVersion.subVersions.isEmpty()) {
            for (SubVersionInfo sv : selectedMainVersion.subVersions) {
                String[] parts = sv.name.split("\\.");
                if (parts.length >= 3) {
                    patchVersionCombo.addItem(parts[2]);
                } else {
                    patchVersionCombo.addItem(sv.name);
                }
            }
            if (patchVersionCombo.getItemCount() > 0) {
                patchVersionCombo.setSelectedIndex(0);
            }
            checkDownloadAvailability();
        } else {
            if (currentEngine == DatabaseEngine.MARIADB) {
                patchVersionCombo.addItem("Loading...");
                fetchMariaDbPointReleases(selectedMainVersionName);
            } else {
                patchVersionCombo.addItem("N/A");
            }
        }
    }

    /**
     * Sets the panel's download/status message and toggles its visibility so the
     * panel stays clean (no empty status row) when there is nothing to report.
     * The download/install progress itself is shown only in the modal progress
     * dialog; this label is reserved for availability/initialization status.
     *
     * @param text the status message (null or blank hides the label)
     */
    private void setDownloadStatus(String text) {
        downloadStatusLabel.setText(text == null ? "" : text);
        if (mode == Mode.DOWNLOAD_ONLY) {
            // Wizard step: hide the label when empty to keep the layout clean.
            downloadStatusLabel.setVisible(text != null && !text.isEmpty());
        }
        // FULL mode: keep the label visible (even when empty) to preserve the legacy layout.
    }

    private void checkDownloadAvailability() {
        downloadDatabaseBtn.setEnabled(false);
        initializeDatabaseBtn.setEnabled(false); // Disable initialize button by default
        setDownloadStatus(""); // Reset explanation text
        downloadStatusLabel.setForeground(GuiColors.getFaintText()); // Reset to default color

        if (currentProfile == null) {
            return;
        }

        if (currentProfile.isInstalled()) {
            initializeDatabaseBtn.setEnabled(!currentProfile.isInstanceInitialized());
            return;
        }

        String major = (String) majorVersionCombo.getSelectedItem();
        String minor = (String) minorVersionCombo.getSelectedItem();
        String patch = (String) patchVersionCombo.getSelectedItem();

        if (major == null || minor == null || patch == null || patch.isEmpty() || patch.equals("Loading...")
                || patch.equals("N/A")) {
            return;
        }

        String selectedMainVersionName = major + "." + minor;
        String selectedSubVersionName = selectedMainVersionName + "." + patch;

        MainVersionInfo mainVersion = allVersionsMap.get(selectedMainVersionName);
        if (mainVersion != null) {
            boolean versionFound = false;
            String downloadUrl = null;
            for (SubVersionInfo subVersion : mainVersion.subVersions) {
                if (subVersion.name.equals(selectedSubVersionName)) { // Check for exact match
                    versionFound = true;
                    downloadUrl = MariaDBLegacyProfilePanel.getDownloadUrlForCurrentOs(subVersion, currentOsName,
                            currentOsArch, globalSettings);
                    break;
                }
            }

            if (versionFound) {
                if (downloadUrl != null) {
                    downloadDatabaseBtn.setEnabled(true);
                } else {
                    downloadStatusLabel.setForeground(GuiColors.getContrastRed());
                    setDownloadStatus("Portable package not available for version " + selectedSubVersionName
                            + " on " + currentOsName + " " + currentOsArch + ". Please select another version.");
                }
            }
        }
    }

    private void updateMainVersionComboBox() {
        allVersionsMap.clear();
        majorVersionCombo.removeAllItems();
        minorVersionCombo.removeAllItems();
        patchVersionCombo.removeAllItems();
        downloadDatabaseBtn.setEnabled(false);

        String versionInfoUrl = globalSettings.getSettingsForEngine(currentEngine.getSettingsKey()).getVersionInfoUrl();

        if (versionInfoUrl.isEmpty()) {
            if (currentEngine == DatabaseEngine.MARIADB) {
                versionInfoUrl = API_BASE_URL;
            } else {
                return;
            }
        }

        final String finalUrl = versionInfoUrl; // Use finalUrl for lambda

        new SwingWorker<List<MainVersionInfo>, Void>() {
            // Changed Void to String for publish, but not used in this worker
            @Override
            protected List<MainVersionInfo> doInBackground() throws Exception {
                List<MainVersionInfo> versions = new ArrayList<>();
                // This panel is dedicated to MariaDB
                versions = DatabaseConfigurationUtils.fetchMajorReleases(finalUrl);
                // Fallback logic if the configured URL fails for MariaDB
                if (versions.isEmpty() && !finalUrl.equals(API_BASE_URL)) {
                    versions = DatabaseConfigurationUtils.fetchMajorReleases(API_BASE_URL);
                }
                return versions;
            }

            @Override
            protected void done() {
                try {
                    List<MainVersionInfo> mainVersions = get();
                    allVersionsMap.clear();
                    if (mainVersions != null && !mainVersions.isEmpty()) {
                        mainVersions.forEach(mv -> allVersionsMap.put(mv.name, mv));

                        allVersionsMap.keySet().stream()
                                .map(v -> v.split("\\.")[0])
                                .distinct()
                                .sorted((a, b) -> Integer.compare(Integer.parseInt(b), Integer.parseInt(a)))
                                .forEach(majorVersionCombo::addItem);

                        if (majorVersionCombo.getItemCount() > 0) {
                            String ver = currentProfile.getInstalledVersion() != null
                                    ? currentProfile.getInstalledVersion()
                                    : currentProfile.getDownloadedVersion();
                            if (ver != null) {
                                setVersionComboBoxes(ver);
                            } else {
                                // If no version is present, default to major version 10, prioritizing 10.11 if
                                // available
                                if (allVersionsMap.containsKey("10.11")) {
                                    majorVersionCombo.setSelectedItem("10");
                                } else {
                                    majorVersionCombo.setSelectedIndex(0);
                                }
                            }
                        }
                    } else {
                        logger.info("No MariaDB major versions found from API: {}", finalUrl);
                    }
                    setDownloadStatus("");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    logger.warn("Interrupted while loading MariaDB versions", e);
                    setDownloadStatus("MariaDB version loading was interrupted.");
                } catch (java.util.concurrent.ExecutionException e) {
                    logger.warn("Cannot load MariaDB versions", e.getCause());
                    setDownloadStatus("Cannot load MariaDB versions. Check the connection and reopen this screen.");
                }
            }
        }.execute();
    }

    private void fetchMariaDbPointReleases(String majorVersion) {
        new SwingWorker<List<SubVersionInfo>, String>() { // Changed Void to String for
                                                          // publish
            @Override
            protected List<SubVersionInfo> doInBackground() throws Exception {
                List<SubVersionInfo> subVersions = new ArrayList<>();
                // Base URL for the MariaDB API
                String apiUrl = globalSettings.getSettingsForEngine(currentEngine.getSettingsKey()).getVersionInfoUrl();
                if (apiUrl.isEmpty()) {
                    apiUrl = API_BASE_URL;
                }

                subVersions = MariaDBLegacyProfilePanel.fetchPointReleases(majorVersion, apiUrl);
                return subVersions;
            }

            @Override
            protected void done() {
                try {
                    List<SubVersionInfo> results = get();
                    MainVersionInfo mv = allVersionsMap.get(majorVersion); // Get the major
                                                                           // version
                    // info
                    if (mv != null) {
                        mv.subVersions = results;
                        String currentSelectedMain = majorVersionCombo.getSelectedItem() + "."
                                + minorVersionCombo.getSelectedItem();
                        if (majorVersion.equals(currentSelectedMain)) {
                            patchVersionCombo.removeAllItems();
                            for (SubVersionInfo sv : results) {
                                String[] parts = sv.name.split("\\.");
                                if (parts.length >= 3) {
                                    patchVersionCombo.addItem(parts[2]);
                                } else {
                                    patchVersionCombo.addItem(sv.name);
                                }
                            }

                            String ver = currentProfile.getInstalledVersion() != null
                                    ? currentProfile.getInstalledVersion()
                                    : currentProfile.getDownloadedVersion();
                            if (ver != null && ver.startsWith(majorVersion + ".")) {
                                String[] vParts = ver.split("\\.");
                                if (vParts.length >= 3) {
                                    patchVersionCombo.setSelectedItem(vParts[2]);
                                }
                            } else if (patchVersionCombo.getItemCount() > 0) {
                                // Default choice: the latest version with available downloads (primarily for
                                // 10.11)
                                int bestIdx = 0;
                                if ("10.11".equals(majorVersion)) {
                                    for (int i = 0; i < results.size(); i++) {
                                        String url = MariaDBLegacyProfilePanel.getDownloadUrlForCurrentOs(
                                                results.get(i), currentOsName, currentOsArch, globalSettings);
                                        if (url != null) {
                                            bestIdx = i;
                                            break;
                                        }
                                    }
                                }
                                patchVersionCombo.setSelectedIndex(bestIdx);
                            }
                            checkDownloadAvailability();
                        }
                    }
                } catch (Exception e) {
                    logger.error("Error fetching MariaDB point releases for {}: {}", majorVersion, e.getMessage());
                    setDownloadStatus("Error loading point releases.");
                    patchVersionCombo.removeAllItems();
                }
            }

            @Override
            protected void process(List<String> chunks) { // Update status label during fetching
                if (!chunks.isEmpty()) {
                    setDownloadStatus(chunks.get(chunks.size() - 1));
                }
            }
        }.execute();
    }

    private JTextField createStyledTextField(String text) {
        JTextField textField = new JTextField(text);
        ConfigurationUtils.styleInputComponent(textField);
        ConfigurationUtils.fixComponentSize(textField);
        return textField;
    }

    private static final String EDITOR_FIELD_PROPERTY = "initialization.editorField";

    /** Editable combo whose editor is the row's text field; survives look-and-feel changes. */
    private static final class InitializationValueCombo extends JComboBox<String> {
        private javax.swing.ComboBoxEditor retainedEditor;
        private boolean rebuilding;

        @Override
        public void updateUI() {
            boolean was = rebuilding;
            rebuilding = true;
            try {
                super.updateUI();
                if (retainedEditor != null) {
                    ((JComponent) retainedEditor.getEditorComponent()).setBorder(null);
                    setEditor(retainedEditor);
                    ConfigurationUtils.styleComboEditor(this);
                }
            } finally {
                rebuilding = was;
            }
        }
    }

    /**
     * Wraps a row's text field in an editable dropdown offering the current, my.ini (saved),
     * initial and default values, like the Configuration panel's value selects.
     */
    private JComboBox<String> createInitializationValueCombo(String propertyKey, JTextField field) {
        InitializationValueCombo combo = new InitializationValueCombo();
        combo.setEditable(true);
        combo.putClientProperty(EDITOR_FIELD_PROPERTY, field);
        javax.swing.ComboBoxEditor editor = new javax.swing.ComboBoxEditor() {
            @Override public Component getEditorComponent() { return field; }
            @Override public void setItem(Object item) {
                String text = item == null ? "" : item.toString();
                if (!combo.rebuilding && !field.getText().equals(text)) {
                    field.setText(text);
                }
            }
            @Override public Object getItem() { return field.getText(); }
            @Override public void selectAll() { field.selectAll(); }
            @Override public void addActionListener(ActionListener l) { field.addActionListener(l); }
            @Override public void removeActionListener(ActionListener l) { field.removeActionListener(l); }
        };
        combo.retainedEditor = editor;
        // Installed borderless so the L&F adds the same field margin as the Configuration panel.
        field.setBorder(null);
        combo.rebuilding = true;
        try {
            combo.setEditor(editor);
            ConfigurationUtils.styleComboEditor(combo);
        } finally {
            combo.rebuilding = false;
        }
        combo.setMinimumSize(new Dimension(80, combo.getMinimumSize().height));
        combo.setRenderer(ConfigurationUtils.stateAwareDropdownRenderer(
                field::getText,
                () -> initializationSaved.get(propertyKey),
                () -> INITIALIZATION_DEFAULTS.get(propertyKey),
                () -> initializationInitial.get(propertyKey)));
        combo.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                Set<String> choices = new java.util.LinkedHashSet<>();
                choices.add(field.getText());
                choices.add(initializationSaved.get(propertyKey));
                choices.add(initializationInitial.get(propertyKey));
                choices.add(INITIALIZATION_DEFAULTS.get(propertyKey));
                String current = field.getText();
                combo.rebuilding = true;
                try {
                    combo.removeAllItems();
                    for (String choice : choices) {
                        if (choice != null && !choice.isEmpty()) combo.addItem(choice);
                    }
                    combo.setSelectedIndex(-1);
                    combo.getEditor().setItem(current);
                } finally {
                    combo.rebuilding = false;
                }
            }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        return combo;
    }

    // Refreshes the visible profile list from disk and keeps the combo box
    // selection consistent.
    // This is important because the panel is designed to own exactly one
    // MariadbProfile at a time,
    // so the combo box must always reflect what is actually available on disk.
    /*
     * private void refreshProfileList() {
     * try {
     * String currentSelection = (String) profileComboBox.getSelectedItem();
     * profileComboBox.removeAllItems();
     * 
     * // Fetch profiles for the currently selected engine.
     * // The engine-specific folder is the source of truth for the available
     * MariaDB
     * // profiles.
     * Path enginePath =
     * PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
     * .resolve(currentEngine.toString());
     * 
     * Set<String> profileNames = new HashSet<>();
     * if (Files.exists(enginePath)) {
     * fetchFolderProfiles(enginePath).forEach(profileNames::add);
     * }
     * 
     * // Preserve the currently active/loaded names even if they are not yet
     * visible
     * // in the folder list.
     * // This prevents the panel from losing track of the profile it is currently
     * // responsible for.
     * if (activeProfileName != null && !activeProfileName.trim().isEmpty()) {
     * profileNames.add(activeProfileName);
     * }
     * if (loadedProfileName != null && !loadedProfileName.trim().isEmpty()) {
     * profileNames.add(loadedProfileName);
     * }
     * 
     * List<String> sortedProfiles = new ArrayList<>(profileNames);
     * Collections.sort(sortedProfiles);
     * sortedProfiles.forEach(profileComboBox::addItem);
     * 
     * if (profileComboBox.getItemCount() == 0) {
     * // No profile exists yet: clear the panel ownership state so the UI does not
     * // point at a stale profile.
     * profileComboBox.setSelectedItem(null);
     * this.loadedProfileName = null;
     * this.activeProfileName = null;
     * this.runningProfileName = null;
     * this.profileRootPath = null;
     * } else if (currentSelection != null &&
     * profileNames.contains(currentSelection)) {
     * profileComboBox.setSelectedItem(currentSelection);
     * } else if (activeProfileName != null &&
     * profileNames.contains(activeProfileName)) {
     * profileComboBox.setSelectedItem(activeProfileName);
     * } else if (loadedProfileName != null &&
     * profileNames.contains(loadedProfileName)) {
     * profileComboBox.setSelectedItem(loadedProfileName);
     * } else {
     * profileComboBox.setSelectedIndex(0);
     * }
     * } catch (Exception e) {
     * logger.error("Error refreshing profile list: {}", e.getMessage());
     * }
     * updateProfileButtonStates();
     * }
     */

    // Enumerates directories that represent MariaDB profiles by checking for
    // profile.json.
    // This keeps the selection list aligned with the actual persisted state on
    // disk.
    private List<String> fetchFolderProfiles(Path engineFolder) {
        List<String> profiles = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(engineFolder)) {
            for (Path path : stream) {
                if (Files.isDirectory(path)) {
                    // Only treat folders with a profile.json file as valid profile containers.
                    if (Files.exists(path.resolve("profile.json"))) {
                        profiles.add(path.getFileName().toString());
                    }
                }
            }
        } catch (IOException e) {
            logger.error("Error fetching folder profiles: {}", e.getMessage());
        }
        return profiles;
    }

    private void downloadAndInstallDatabase() {
        if (downloadInProgress) {
            return;
        }
        String major = (String) majorVersionCombo.getSelectedItem();
        String minor = (String) minorVersionCombo.getSelectedItem();
        String patch = (String) patchVersionCombo.getSelectedItem();

        if (major == null || minor == null || patch == null) {
            return;
        }

        String selectedSubVersionName = String.format("%s.%s.%s", major, minor, patch);
        String profileName = ensureProfileForDownload(major, minor, patch);
        if (profileName == null)
            return;

        SubVersionInfo subVersionInfo = findSubVersionInfo(major + "." + minor, selectedSubVersionName);
        if (subVersionInfo == null)
            return;

        String downloadUrl = MariaDBLegacyProfilePanel.getDownloadUrlForCurrentOs(subVersionInfo, currentOsName,
                currentOsArch, globalSettings);
        if (downloadUrl == null) {
            JOptionPane.showMessageDialog(this, "No download available for " + currentOsName + " " + currentOsArch
                    + " for the selected version.", "Download Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        Path targetProfileFolder = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve(currentEngine.toString())
                .resolve(profileName);

        Path archiveFile = resolveArchiveFile(downloadUrl, targetProfileFolder);
        if (archiveFile == null)
            return;

        MaintenanceTask task = determineMaintenanceTask(selectedSubVersionName, archiveFile);
        if (task == null)
            return;

        if ((currentProfile.isInstalled() || Files.exists(archiveFile))
                && !confirmMaintenance(selectedSubVersionName, downloadUrl, targetProfileFolder, task))
            return;

        executeDownloadAndInstallWorker(profileName, selectedSubVersionName, downloadUrl, targetProfileFolder,
                archiveFile, task);
    }

    private String ensureProfileForDownload(String major, String minor, String patch) {
        String currentProfileName = currentProfile.getProfileName();
        if (currentProfileName == null || currentProfileName.trim().isEmpty()) {
            String osLabel = currentOsName.equalsIgnoreCase("windows") ? "win" : currentOsName;
            String suggestedProfileName = String.format("Mariadb-%s.%s.%s-%s%s",
                    major, minor, patch, osLabel, currentOsArch);

            if (!createNewProfile(suggestedProfileName)) {
                return null;
            }
            // currentProfileName = currentProfile.getProfileName();
        }
        return (currentProfileName != null && !currentProfileName.trim().isEmpty()) ? currentProfileName : null;
    }

    private SubVersionInfo findSubVersionInfo(String mainVersionName, String subVersionName) {
        MainVersionInfo mainVersionInfo = allVersionsMap.get(mainVersionName);
        if (mainVersionInfo == null)
            return null;

        SubVersionInfo selectedSubVersionInfo = mainVersionInfo.subVersions.stream()
                .filter(sv -> sv.name.equals(subVersionName))
                .findFirst().orElse(null);

        if (selectedSubVersionInfo == null) {
            JOptionPane.showMessageDialog(this, "Could not find details for the selected sub-version.",
                    "Download Error", JOptionPane.ERROR_MESSAGE);
        }
        return selectedSubVersionInfo;
    }

    private Path resolveArchiveFile(String downloadUrl, Path targetProfileFolder) {
        try {
            String filename = Paths.get(new URL(downloadUrl).getPath()).getFileName().toString();
            return targetProfileFolder.resolve(filename);
        } catch (java.net.MalformedURLException e) {
            logger.error("Invalid download URL: {}", downloadUrl, e);
            JOptionPane.showMessageDialog(this, "Invalid download URL: " + downloadUrl, "Download Error",
                    JOptionPane.ERROR_MESSAGE);
            return null;
        }
    }

    private MaintenanceTask determineMaintenanceTask(String selectedSubVersionName, Path archiveFile) {
        boolean shouldDownload = true;
        if (currentProfile.getDownloadedVersion() != null &&
                currentProfile.getDownloadedVersion().equals(selectedSubVersionName) &&
                Files.exists(archiveFile)) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "Version " + selectedSubVersionName + " is already downloaded.\n" +
                            "Do you want to download it again and overwrite the existing file?",
                    "Confirm Redownload", JOptionPane.YES_NO_CANCEL_OPTION);
            if (choice == JOptionPane.NO_OPTION) {
                shouldDownload = false;
            } else if (choice != JOptionPane.YES_OPTION) {
                return null;
            }
        }

        boolean shouldExtract = true;
        if (currentProfile.getInstalledVersion() != null &&
                currentProfile.getInstalledVersion().equals(selectedSubVersionName)) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "Version " + selectedSubVersionName + " is already installed.\n" +
                            "Do you want to reinstall (extract) it again?",
                    "Confirm Reinstall", JOptionPane.YES_NO_CANCEL_OPTION);
            if (choice == JOptionPane.NO_OPTION) {
                shouldExtract = false;
            } else if (choice != JOptionPane.YES_OPTION) {
                return null;
            }
        }

        if (!shouldDownload && shouldExtract && !Files.exists(archiveFile)) {
            JOptionPane.showMessageDialog(this,
                    "Installation archive missing on disk. Redownload is required to proceed.",
                    "Download Required", JOptionPane.WARNING_MESSAGE);
            shouldDownload = true;
        }

        if (!shouldDownload && !shouldExtract) {
            JOptionPane.showMessageDialog(this, "Selected version is already up to date.", "Info",
                    JOptionPane.INFORMATION_MESSAGE);
            return null;
        }
        return new MaintenanceTask(shouldDownload, shouldExtract);
    }

    private boolean confirmMaintenance(String selectedSubVersionName, String downloadUrl, Path targetProfileFolder,
            MaintenanceTask task) {
        StringBuilder confirmMsg = new StringBuilder("Process for version " + selectedSubVersionName + "\n");
        if (task.shouldDownload)
            confirmMsg.append("- Download from: ").append(downloadUrl).append("\n");
        if (task.shouldExtract)
            confirmMsg.append("- Extract into: ").append(targetProfileFolder.toAbsolutePath()).append("\n");
        confirmMsg.append("\nDo you want to proceed?");

        int confirm = JOptionPane.showConfirmDialog(this, confirmMsg.toString(),
                "Confirm Download & Install", JOptionPane.YES_NO_OPTION);

        return confirm == JOptionPane.YES_OPTION;
    }

    private void executeDownloadAndInstallWorker(String profileName, String selectedSubVersionName, String downloadUrl,
            Path targetProfileFolder, Path archiveFile, MaintenanceTask task) {

        // Progress Dialog setup
        final JProgressBar progressBar = DatabaseInstallationProgress.createBar();
        final JLabel statusLabel = new JLabel("Preparing installation...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel panel = new JPanel(new MigLayout("fillx, insets 20", "[420:420:520,grow]", "[]10[]"));
        panel.add(statusLabel, "growx, wmin 0, wrap");
        panel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                "Installation Progress", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(panel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        downloadInProgress = true;
        downloadDatabaseBtn.setEnabled(false);

        if (!isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- Downloading and Installing MariaDB (" + selectedSubVersionName + ") ---");

        // Cooperative cancellation: closing the progress dialog flips the token,
        // which aborts the download/extract loop on the next iteration.
        final DatabaseConfigurationUtils.CancelToken cancelToken = new DatabaseConfigurationUtils.CancelToken();

        SwingWorker<Void, ProgressInfo> worker = new SwingWorker<>() {
            @Override
            protected Void doInBackground() throws Exception {
                currentProfile.install(downloadUrl, selectedSubVersionName, currentOsArch,
                        new DatabaseConfigurationUtils.ProgressListener() {
                            @Override
                            public void onProgress(String message, int progress) {
                                reportProfileProgress(message, progress);
                                publish(new ProgressInfo(message, progress));
                            }

                            @Override
                            public void onLog(String line) {
                                appendLog(line);
                            }
                        }, cancelToken);
                return null;
            }

            @Override
            protected void process(List<ProgressInfo> chunks) {
                if (!chunks.isEmpty()) {
                    ProgressInfo info = chunks.get(chunks.size() - 1);
                    statusLabel.setText(info.message);
                    progressBar.setValue(info.progress);
                    if (mode != Mode.DOWNLOAD_ONLY) {
                        // FULL mode: also reflect the progress on the panel's status label.
                        downloadStatusLabel.setText(info.message);
                    }
                }
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                downloadInProgress = false;
                downloadDatabaseBtn.setEnabled(true);
                try {
                    get();
                    updateUIFromData();
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Installation successful.", "Success", JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception e) {
                    updateUIFromData();
                    if (cancelToken.isCancelled()) {
                        JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                                "Download suspended. Any cleanup failures are recorded in the log.",
                                "Download Suspended", JOptionPane.INFORMATION_MESSAGE);
                        return;
                    }
                    String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Operation failed: " + msg,
                            "Operation Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        };

        // Closing the progress dialog cancels the worker and the underlying download/extract.
        progressDialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                cancelToken.cancel();
                progressDialog.dispose();
            }
        });

        worker.execute();
        // Use invokeLater to ensure the worker starts and the dialog shows up correctly
        SwingUtilities.invokeLater(() -> {
            if (!worker.isDone())
                progressDialog.setVisible(true);
        });
    }

    private void initializeDatabase() {
        if (currentProfile.isInstanceInitialized()) {
            JOptionPane.showMessageDialog(this, "This MariaDB instance is already initialized.",
                    "Initialization Unavailable", JOptionPane.WARNING_MESSAGE);
            return;
        }
        logger.info("DATABASE STEP 2: Starting MariaDB instance initialization for profile '{}'...",
                currentProfile.getProfileName());
        // Transfer GUI data to profile for Step 2
        for (String key : currentProfile.getVisibleProperties()) {
            Supplier<String> supplier = properties.valueSuppliers().get(key);
            if (supplier != null) {
                currentProfile.getConfiguration().put(key, supplier.get());
            }
        }

        if (!validateInitializationPrerequisites())
            return;
        executeInitializationWorker(profileRootPath, currentProfile.getPort());
    }

    private boolean validateInitializationPrerequisites() {
        if (!currentProfile.isInstalled()) {
            JOptionPane.showMessageDialog(this, "Please complete Step 1 (Download & Install) first.",
                    "Prerequisite Missing", JOptionPane.WARNING_MESSAGE);
            return false;
        }
        String port = currentProfile.getPort();
        if (port == null || port.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "Port cannot be empty.", "Input Error", JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (profileRootPath == null || !Files.exists(profileRootPath)) {
            JOptionPane.showMessageDialog(this, "Profile directory not found.", "Error", JOptionPane.ERROR_MESSAGE);
            return false;
        }
        return true;
    }

    private void executeInitializationWorker(Path profileRoot, String port) {

        // Progress Dialog setup
        final JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        final JLabel statusLabel = new JLabel("Preparing initialization...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel panel = new JPanel(new MigLayout("fillx, insets 20", "[grow]", "[]10[]"));
        panel.add(statusLabel, "wrap");
        panel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                "Database Initialization Progress", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(panel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        initializeDatabaseBtn.setEnabled(false);
        setDownloadStatus("Initializing database..."); // Reuse downloadStatusLabel for general status

        if (!isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- Initializing MariaDB Instance ---");

        SwingWorker<Void, ProgressInfo> worker = new SwingWorker<>() {
            @Override
            protected Void doInBackground() throws Exception {
                DatabaseConfigurationUtils.ProgressListener listener = new DatabaseConfigurationUtils.ProgressListener() {
                    @Override
                    public void onProgress(String message, int progress) {
                        reportProfileProgress(message, progress);
                        publish(new ProgressInfo(message, progress));
                    }

                    @Override
                    public void onLog(String line) {
                        appendLog(line);
                    }
                };
                if (mode == Mode.INITIALIZE_ONLY) {
                    currentProfile.initializeInstancePreservingConfig(listener);
                } else {
                    currentProfile.initializeInstance(listener);
                }
                return null;
            }

            @Override
            protected void process(List<ProgressInfo> chunks) {
                if (!chunks.isEmpty()) {
                    ProgressInfo info = chunks.get(chunks.size() - 1);
                    setDownloadStatus(info.message);
                    statusLabel.setText(info.message);
                    progressBar.setValue(info.progress);
                }
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                initializeDatabaseBtn.setEnabled(!currentProfile.isInstanceInitialized());
                try {
                    get(); // Check for exceptions from doInBackground
                    if (mode == Mode.INITIALIZE_ONLY) {
                        refreshInitializationBaseline();
                        for (String key : configurationKeysTracked) {
                            if (initializationSaved.containsKey(key)) {
                                setInitializationEditorValue(key, initializationSaved.get(key));
                            }
                        }
                    }
                    updateUIFromData();
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "MariaDB instance initialized successfully for profile '" + currentProfile.getProfileName()
                                    + "'.",
                            "Operation Complete", JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception e) {
                    if (mode == Mode.INITIALIZE_ONLY) {
                        refreshInitializationBaseline();
                        updateUIFromData();
                        Throwable cause = e.getCause() != null ? e.getCause() : e;
                        logger.error("MariaDB initialization failed", cause);
                        JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                                "Database initialization failed: " + cause.getMessage(),
                                "Operation Error", JOptionPane.ERROR_MESSAGE);
                        return;
                    }
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Database initialization failed: " + e.getCause().getMessage(),
                            "Operation Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        };

        worker.execute();
        SwingUtilities.invokeLater(() -> {
            if (!worker.isDone())
                progressDialog.setVisible(true);
        });
    }

    /*
     * private void updateProfileComboBoxColor() {
     * ConfigurationUtils.updateProfileComboBoxColor(profileComboBox,
     * runningProfileName, loadedProfileName);
     * }
     */

    // The save/apply payload builder (all supplier values -> JsonObject) lives
    // in MariaDBPropertiesModel#dataFromSuppliers (P5 section extraction).

    // Loads the persisted profile.json for the currently selected profile folder.
    // This method is responsible for producing the exact MariadbProfile object that
    // the panel will edit.
    private void loadProfileData() {
        Path jsonFile = profileRootPath != null ? profileRootPath.resolve("profile.json") : null;
        if (jsonFile != null && Files.exists(jsonFile)) {
            try (BufferedReader reader = Files.newBufferedReader(jsonFile, StandardCharsets.UTF_8)) {
                JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                String profileName = currentProfile != null && currentProfile.getProfileName() != null
                        ? currentProfile.getProfileName()
                        : profileRootPath.getFileName().toString();
                this.currentProfile = new MariadbProfile(profileName);
                setVersionComboBoxes(currentProfile.getDownloadedVersion());
            } catch (Exception e) {
                logger.error("Error loading profile.json: {}", e.getMessage());
            }
        } else {
            logger.warn("profile.json not found for profile '{}'",
                    currentProfile != null ? currentProfile.getProfileName() : null);
        }
    }

    // Central profile switch point.
    // This method ensures that exactly one MariadbProfile is kept in memory for the
    // panel,
    // and that all UI elements (combo box, path label, version controls, step
    // state) are synchronized.
    /*
     * private void loadProfile(DatabaseEngine engine, String profileName) {
     * 
     * Runnable loadAction = () -> {
     * tempGrantsForNewUser.clear();
     * this.loadedProfileName = profileName
     * this.currentEngine = engine;
     * 
     * if (profileName == null || profileName.trim().isEmpty()) {
     * // No profile selected: the panel should not pretend to own any profile data.
     * this.profileRootPath = null;
     * this.currentProfile = new MariadbProfile(null);
     * } else {
     * Path targetFolder =
     * PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
     * .resolve(engine.toString())
     * .resolve(profileName);
     * this.profileRootPath = targetFolder;
     * 
     * if (!Files.exists(targetFolder)) {
     * // The folder does not exist yet, but the panel still needs a valid in-memory
     * // model.
     * this.currentProfile = new MariadbProfile(profileName);
     * } else {
     * try {
     * loadProfileData();
     * } catch (Exception e) {
     * logger.error("Error loading profile data: {}", e.getMessage());
     * this.currentProfile = new MariadbProfile(profileName);
     * }
     * }
     * }
     * refreshStep2DynamicContent();
     * updateUIFromData();
     * // updateProfileComboBoxColor();
     * pathLabel.setText("Profile Directory: "
     * + (profileRootPath != null ? profileRootPath.toAbsolutePath().toString()
     * : "N/A"));
     * 
     * // Keep the combo box selection in sync with the profile object this panel
     * now
     * // owns.
     * /*
     * if (profileComboBox != null &&
     * !objectsEqual(profileComboBox.getSelectedItem(), profileName)) {
     * profileComboBox.setSelectedItem(profileName);
     * }
     * 
     * };loadAction.run();}
     */

    public void loadAppliedProperties() {
        // Load properties from the currently applied profile file
        String lastProfile = ConfigurationUtils
                .loadAppliedProfile(ConfigurationUtils.getProfileMetadataPath(confFolder, Signum.DATABASE_SUBFOLDER));
        String appliedEngineName = DatabaseEngine.MARIADB.getDisplayName();
        String appliedProfileName = null;

        if (lastProfile != null && !lastProfile.trim().isEmpty() && lastProfile.contains(":")) {
            String[] parts = lastProfile.split(":");
            appliedEngineName = parts[0];
            appliedProfileName = parts[1];
        }

        DatabaseEngine appliedEngine = DatabaseEngine.fromDisplayName(appliedEngineName);
        if (appliedEngine == null)
            appliedEngine = DatabaseEngine.MARIADB;

        if (appliedProfileName != null) { // Only try to load if an applied profile name exists
            Path appliedProfileFolder = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                    .resolve(appliedEngine.toString())
                    .resolve(appliedProfileName);
            Path jsonFile = appliedProfileFolder.resolve("profile.json");
            if (Files.exists(jsonFile)) {
                try (BufferedReader reader = Files.newBufferedReader(jsonFile, StandardCharsets.UTF_8)) {
                    properties.setAppliedProfileSettings(JsonParser.parseReader(reader).getAsJsonObject());
                } catch (Exception e) {
                    logger.warn("Could not load applied database profile settings: {}", e.getMessage());
                    properties.setAppliedProfileSettings(new JsonObject());
                }
            }
        } else {
            properties.setAppliedProfileSettings(new JsonObject());
        }
        refreshUIColors();
    }

    private void updateDatabaseListUI() {
        if (dbListPanel == null)
            return;
        dbListPanel.removeAll();
        // Improved layout to remove gaps and allow the field to grow (Requirement 3)
        dbListPanel.setLayout(new MigLayout("fillx, insets 0, gap 5",
                "[]" + GuiConstants.KEY_VALUE_GAP + "[grow][][]", ""));

        allPropertyRows.removeIf(row -> row.originalParent == dbListPanel);
        // Clean up old property components and checkbox maps for dynamic lists
        propertyComponents.keySet().removeIf(k -> k.startsWith("db_name_"));
        permissionCheckboxMaps.keySet().removeIf(k -> k.startsWith("db_name_"));
        propertyComponents.keySet().removeIf(k -> k.endsWith("_permissions_dialog")); // For dialogs
        properties.valueSuppliers().keySet().removeIf(key -> key.startsWith("db_name_"));

        if (currentProfile != null && !currentProfile.getCreatedDatabases().isEmpty()) {
            for (MariadbProfile.DatabaseInfo db : currentProfile.getCreatedDatabases()) {
                String propKey = "db_name_" + db.id;
                String labelText = "Database (ID: " + db.id + ")";
                PropertyRow row = new PropertyRow(propKey, labelText, dbListPanel);

                JLabel label = new JLabel(labelText);
                row.label = label;
                row.labelConstraints = "";
                dbListPanel.add(label, row.labelConstraints);

                JTextField nameField = createStyledTextField(db.name);
                propertyComponents.put(propKey, nameField);
                properties.valueSuppliers().put(propKey, nameField::getText);

                nameField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                    private void update() {
                        SwingUtilities.invokeLater(() -> updateColor(nameField, propKey));
                    }

                    public void insertUpdate(javax.swing.event.DocumentEvent e) {
                        update();
                    }

                    public void removeUpdate(javax.swing.event.DocumentEvent e) {
                        update();
                    }

                    public void changedUpdate(javax.swing.event.DocumentEvent e) {
                        update();
                    }
                });

                row.input = nameField;
                row.inputConstraints = "growx, height pref!";
                dbListPanel.add(nameField, row.inputConstraints);

                // Requirements 1: Management icons only if Step 2 is completed
                if (currentProfile != null && currentProfile.isInstanceInitialized()) {
                    JPanel actionPanel = new JPanel(new MigLayout("insets 0, gap 2"));
                    actionPanel.setOpaque(false);

                    JButton updateBtn = new JButton(IconFontSwing.buildIcon(FontAwesome.REFRESH,
                            GuiConstants.getHelpIconSize(), GuiColors.getApplied()));
                    updateBtn.setContentAreaFilled(false);
                    updateBtn.setBorderPainted(false);
                    updateBtn.setFocusPainted(false);
                    updateBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    updateBtn.setToolTipText("Update database name and details");
                    updateBtn.addActionListener(e -> showUpdateDatabaseDialog(db, nameField.getText().trim()));
                    actionPanel.add(updateBtn);

                    JButton removeBtn = new JButton(IconFontSwing.buildIcon(FontAwesome.TRASH,
                            GuiConstants.getHelpIconSize(), GuiColors.getContrastRed()));
                    removeBtn.setContentAreaFilled(false);
                    removeBtn.setBorderPainted(false);
                    removeBtn.setFocusPainted(false);
                    removeBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    removeBtn.setToolTipText("Remove this database");
                    removeBtn.addActionListener(e -> executeRemoveDatabaseWorker(db.id, db.name));
                    actionPanel.add(removeBtn);

                    row.extra = actionPanel;
                    row.extraConstraints = "gapleft 2";
                    dbListPanel.add(actionPanel, row.extraConstraints);
                } else {
                    dbListPanel.add(new JLabel(), "gapleft 2");
                }

                JButton infoBtn = new HelpButton();
                infoBtn.setToolTipText(String.format("User: %s, Permissions: %s", db.user, db.permissions));
                row.help = infoBtn;
                row.helpConstraints = "wrap";
                dbListPanel.add(infoBtn, row.helpConstraints);

                row.separator = new JSeparator();
                row.separatorConstraints = "span, growx, wrap, gaptop 2, gapbottom 2";
                dbListPanel.add(row.separator, row.separatorConstraints);

                allPropertyRows.add(row);
                updateColor(nameField, propKey);
            }
        }
        dbListPanel.revalidate();
        dbListPanel.repaint();
    }

    private void updateUserListUI() {
        if (userListPanel == null || currentProfile == null)
            return;
        userListPanel.removeAll();
        userListPanel.setLayout(new MigLayout("fillx, insets 0, gap 5", "[grow]", ""));

        boolean step2Completed = currentProfile.isInstanceInitialized();

        for (MariadbProfile.UserInfo user : currentProfile.getCreatedUsers()) {
            JPanel userContainer = new JPanel(new MigLayout("fillx, insets 10, gap 5",
                    "[align right]" + GuiConstants.KEY_VALUE_GAP + "[grow][align right]"
                            + GuiConstants.KEY_VALUE_GAP + "[grow][pref!][pref!][pref!]", ""));
            userContainer.setBorder(BorderFactory.createTitledBorder("User Management: " + user.username));
            userContainer.setOpaque(false);

            // 1. Username row (Requirement 1 & 3)
            userContainer.add(new JLabel("User:"), "align right");
            JTextField userField = createStyledTextField(user.username);
            userField.setEditable(false);
            userContainer.add(userField, "growx");

            userContainer.add(new JLabel("Host:"), "align right");
            JTextField hostField = createStyledTextField(user.host);
            hostField.setEditable(false);
            userContainer.add(hostField, "growx");

            JButton syncUserBtn = new JButton(IconFontSwing.buildIcon(FontAwesome.REFRESH,
                    GuiConstants.getHelpIconSize(), GuiColors.getApplied()));
            syncUserBtn.setContentAreaFilled(false);
            syncUserBtn.setBorderPainted(false);
            syncUserBtn.setFocusPainted(false);
            syncUserBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            syncUserBtn.setToolTipText("Synchronize user and all grants to database");
            syncUserBtn.setEnabled(step2Completed);
            syncUserBtn.addActionListener(e -> runDatabaseSetup());
            userContainer.add(syncUserBtn, "gapleft 2");
            JButton delUserBtn = new JButton(IconFontSwing.buildIcon(FontAwesome.TRASH, GuiConstants.getHelpIconSize(),
                    GuiColors.getContrastRed()));
            delUserBtn.setContentAreaFilled(false);
            delUserBtn.setBorderPainted(false);
            delUserBtn.setFocusPainted(false);
            delUserBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            delUserBtn.setToolTipText("Delete user from profile and database");
            delUserBtn.setEnabled(step2Completed);
            delUserBtn.addActionListener(e -> {
                int confirm = JOptionPane.showConfirmDialog(this,
                        "Are you sure you want to delete user '" + user.username + "'?", "Confirm Removal",
                        JOptionPane.YES_NO_OPTION);
                if (confirm == JOptionPane.YES_OPTION) {
                    try {
                        currentProfile.removeUser(user.id);
                        updateUIFromData();
                    } catch (IOException ex) {
                        logger.error("Fail", ex);
                    }
                }
            });
            userContainer.add(delUserBtn, "gapleft 2");

            JButton userHelpBtn = new HelpButton();
            userHelpBtn.setToolTipText("Manage this database user and its permissions.");
            userContainer.add(userHelpBtn, "gapleft 2, wrap");

            // 2. Password row (Requirement 1 & 3)
            userContainer.add(new JLabel("Password:"));
            JPasswordField passField = new JPasswordField(user.password);
            ConfigurationUtils.styleInputComponent(passField);
            userContainer.add(passField, "growx, span 4");

            JButton syncPassBtn = new JButton( // Sync button for password
                    IconFontSwing.buildIcon(FontAwesome.REFRESH, GuiConstants.getHelpIconSize(),
                            GuiColors.getApplied()));
            syncPassBtn.setContentAreaFilled(false);
            syncPassBtn.setBorderPainted(false);
            syncPassBtn.setFocusPainted(false);
            syncPassBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            syncPassBtn.setToolTipText("Update user password in database");
            syncPassBtn.setEnabled(step2Completed);
            syncPassBtn.addActionListener(e -> {
                try {
                    currentProfile.updateUserPassword(user.id, new String(passField.getPassword()));
                    updateUIFromData();
                    JOptionPane.showMessageDialog(this, "Password updated successfully.");
                } catch (IOException ex) {
                    logger.error("Failed to update password", ex);
                }
            });
            userContainer.add(syncPassBtn, "gapleft 2");

            JButton passHelpBtn = new HelpButton();
            passHelpBtn.setToolTipText("Update password for the selected user.");
            userContainer.add(passHelpBtn, "gapleft 2, wrap");

            // Add headers for grants section
            userContainer.add(new JSeparator(), "span, growx, wrap, gaptop 10, gapbottom 5"); // Separator before
                                                                                              // headers
            addPermissionHeaderRow(userContainer, false); // Adds "Table", "Permissions" headers
            for (MariadbProfile.UserGrant grant : user.grants) {
                String dbDisplay = grant.databaseId.equals("global") ? "GLOBAL (*.*)"
                        : currentProfile.getCreatedDatabases().stream().filter(d -> d.id.equals(grant.databaseId))
                                .map(d -> d.name + " (" + d.id + ")").findFirst().orElse("Unknown DB");

                // Replace JComboBox with checkboxes (Requirement 1)
                String grantPermsKey = user.id + "_" + grant.databaseId + "_permissions"; // Unique key for this grant's
                                                                                          // checkboxes
                JComponent permissionPanel = createPermissionCheckboxesPanel(grantPermsKey, grant.permissions,
                        step2Completed);
                userContainer.add(new JLabel("Account permissions:"), "align right");

                JTextField dbField = createStyledTextField(dbDisplay);
                dbField.setEditable(false);
                userContainer.add(dbField, "growx");

                userContainer.add(permissionPanel, "growx, height pref!, span 2");

                JButton syncGrantBtn = new JButton(
                        IconFontSwing.buildIcon(FontAwesome.REFRESH, GuiConstants.getHelpIconSize(),
                                GuiColors.getApplied()));
                syncGrantBtn.setContentAreaFilled(false);
                syncGrantBtn.setBorderPainted(false);
                syncGrantBtn.setFocusPainted(false);
                syncGrantBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                syncGrantBtn.setToolTipText("Update permissions for this database");
                syncGrantBtn.setEnabled(step2Completed);
                syncGrantBtn.addActionListener(e -> {
                    try { // (Requirement 3)
                        String newPermissions = getPermissionsString(grantPermsKey);
                        currentProfile.addUserGrant(user.id, grant.databaseId, newPermissions);
                        updateUIFromData();
                    } catch (IOException ex) { // (Requirement 3)
                        logger.error("Fail", ex);
                    }
                });
                userContainer.add(syncGrantBtn, "gapleft 2");

                JButton delGrantBtn = new JButton(
                        IconFontSwing.buildIcon(FontAwesome.TRASH, GuiConstants.getHelpIconSize(),
                                GuiColors.getContrastRed()));
                delGrantBtn.setContentAreaFilled(false);
                delGrantBtn.setBorderPainted(false);
                delGrantBtn.setFocusPainted(false);
                delGrantBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                delGrantBtn.setToolTipText("Revoke access to this database");
                delGrantBtn.setEnabled(step2Completed);
                delGrantBtn.addActionListener(e -> {
                    try {
                        currentProfile.removeUserGrant(user.id, grant.databaseId); // (Requirement 3)
                        updateUIFromData();
                    } catch (IOException ex) {
                        logger.error("Fail", ex);
                    }
                });
                userContainer.add(delGrantBtn, "gapleft 2");

                JButton grantHelpBtn = new HelpButton();
                grantHelpBtn.setToolTipText("Modify specific privileges for this database and host.");
                userContainer.add(grantHelpBtn, "gapleft 2, wrap");
            }

            userContainer.add(new JSeparator(), "span, growx, wrap, gaptop 10, gapbottom 5");

            String newGrantPermsKey = user.id + "_new_permissions"; // Unique key for new grant checkboxes
            JComponent newPermissionPanel = createPermissionCheckboxesPanel(newGrantPermsKey, "", step2Completed); // Empty

            addPermissionHeaderRow(userContainer, false); // Headers for adding new grant

            userContainer.add(new JLabel("Add Permissions:"), "align right");
            JComboBox<String> dbSelect = new JComboBox<>();
            Set<String> existingGrantDbIds = user.grants.stream().map(g -> g.databaseId).collect(Collectors.toSet());
            if (!existingGrantDbIds.contains("global")) {
                dbSelect.addItem("GLOBAL");
            }
            currentProfile.getCreatedDatabases().stream()
                    .filter(db -> !existingGrantDbIds.contains(db.id))
                    .forEach(db -> dbSelect.addItem(db.name + " (" + db.id + ")"));
            ConfigurationUtils.styleInputComponent(dbSelect);
            ConfigurationUtils.fixComponentSize(dbSelect);
            userContainer.add(dbSelect, "growx");

            userContainer.add(newPermissionPanel, "growx, height pref!, span 2"); // Add the checkbox panel here

            JButton addGrantBtn = new JButton("Add");
            addGrantBtn.setEnabled(step2Completed);
            ConfigurationUtils.styleInputComponent(addGrantBtn);
            ConfigurationUtils.fixComponentSize(addGrantBtn);
            addGrantBtn.addActionListener(e -> {
                String sel = (String) dbSelect.getSelectedItem();
                String dbId = sel.equals("GLOBAL") ? "global"
                        : sel.substring(sel.lastIndexOf('(') + 1, sel.length() - 1);
                String p = getPermissionsString(newGrantPermsKey);
                try {
                    currentProfile.addUserGrant(user.id, dbId, p);
                    updateUIFromData();
                } catch (IOException ex) {
                    logger.error("Fail", ex);
                }
            });
            userContainer.add(addGrantBtn, "right, span 2");
            JButton addGrantHelp = new HelpButton();
            addGrantHelp.setToolTipText("Add the selected database and host permissions to this user's profile.");
            userContainer.add(addGrantHelp, "gapleft 2, wrap");
            userListPanel.add(userContainer, "growx, wrap");
        }
        userListPanel.revalidate();
        userListPanel.repaint();
    }

    private void updateTempGrantsUI() {
        if (tempGrantsContainer == null || currentProfile == null)
            return;
        tempGrantsContainer.removeAll();
        // Apply consistent column setup for alignment with user management
        tempGrantsContainer.setLayout(new MigLayout("fillx, insets 0, gap 5",
                "[right]" + GuiConstants.KEY_VALUE_GAP + "[grow][grow][pref!][pref!]",
                ""));

        if (!tempGrantsForNewUser.isEmpty()) {
            tempGrantsContainer.add(new JLabel("Assigned Permissions:"),
                    "span, wrap, gaptop 5, gapbottom 5, gapleft 10");
            tempGrantsContainer.add(new JSeparator(), "span, growx, wrap, gapbottom 5");
            addPermissionHeaderRow(tempGrantsContainer, false);
            for (MariadbProfile.UserGrant grant : tempGrantsForNewUser) {
                String dbDisplay = grant.databaseId.equals("global") ? "GLOBAL (*.*)"
                        : currentProfile.getCreatedDatabases().stream().filter(d -> d.id.equals(grant.databaseId))
                                .map(d -> d.name + " (" + d.id + ")").findFirst().orElse("Unknown DB");

                // Replace JComboBox with checkboxes (Requirement 1)
                String tempGrantPermsKey = "temp_" + grant.databaseId + "_permissions"; // Unique key for temp grant
                                                                                        // checkboxes
                JComponent permissionPanel = createPermissionCheckboxesPanel(tempGrantPermsKey, grant.permissions,
                        true);

                tempGrantsContainer.add(new JLabel("Account permissions:"), "align right");

                JTextField dbField = createStyledTextField(dbDisplay);
                dbField.setEditable(false);
                tempGrantsContainer.add(dbField, "growx");

                tempGrantsContainer.add(permissionPanel, "growx, height pref!, span 2"); // Add the checkbox panel here

                JButton delBtn = new JButton(
                        IconFontSwing.buildIcon(FontAwesome.TRASH, GuiConstants.getHelpIconSize(),
                                GuiColors.getContrastRed()));
                delBtn.setContentAreaFilled(false);
                delBtn.setBorderPainted(false);
                delBtn.setFocusPainted(false);
                delBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                delBtn.setToolTipText("Remove this permission from list");
                delBtn.addActionListener(e -> {
                    tempGrantsForNewUser.remove(grant);
                    updateTempGrantsUI();
                });
                tempGrantsContainer.add(delBtn, "gapleft 2, wrap");
            }
        }

        tempGrantsContainer.add(new JSeparator(), "span, growx, wrap, gaptop 10, gapbottom 5");

        addPermissionHeaderRow(tempGrantsContainer, false);

        String addTempGrantPermsKey = "temp_new_permissions";
        JComponent addPermissionPanel = createPermissionCheckboxesPanel(addTempGrantPermsKey, "", true);
        tempGrantsContainer.add(new JLabel("Add Permissions:"), "align right");

        JComboBox<String> dbSelect = new JComboBox<>();
        Set<String> assignedDbIds = tempGrantsForNewUser.stream().map(g -> g.databaseId).collect(Collectors.toSet());
        if (!assignedDbIds.contains("global")) {
            dbSelect.addItem("GLOBAL");
        }
        currentProfile.getCreatedDatabases().stream().filter(db -> !assignedDbIds.contains(db.id))
                .forEach(db -> dbSelect.addItem(db.name + " (" + db.id + ")"));
        ConfigurationUtils.styleInputComponent(dbSelect);
        ConfigurationUtils.fixComponentSize(dbSelect);
        tempGrantsContainer.add(dbSelect, "growx");

        tempGrantsContainer.add(addPermissionPanel, "growx");

        // Add button for new temporary grant
        JButton addBtn = new JButton("Add");
        ConfigurationUtils.styleInputComponent(addBtn);
        ConfigurationUtils.fixComponentSize(addBtn);
        addBtn.addActionListener(e -> {
            String sel = (String) dbSelect.getSelectedItem();
            if (sel == null)
                return;
            String dbId = sel.equals("GLOBAL") ? "global" : sel.substring(sel.lastIndexOf('(') + 1, sel.length() - 1);
            tempGrantsForNewUser.add(new MariadbProfile.UserGrant(dbId, getPermissionsString(addTempGrantPermsKey)));
            updateTempGrantsUI();
        });
        tempGrantsContainer.add(addBtn);
        JButton addTempGrantHelp = new HelpButton();
        addTempGrantHelp.setToolTipText("Add the specified permissions to the list for the new user.");
        tempGrantsContainer.add(addTempGrantHelp, "wrap");

        tempGrantsContainer.revalidate();
        tempGrantsContainer.repaint();
    }

    /**
     * Adds header labels for "Table", "Permissions", and "Host" to a given panel,
     * aligning them with the corresponding input fields in the permission rows.
     *
     * @param panel The JPanel to which the headers should be added.
     */
    private void addPermissionHeaderRow(JPanel panel, boolean includeHost) {
        panel.add(new JLabel(""), "align right"); // Empty label for the first column
        JLabel tableHeader = new JLabel("Database");
        tableHeader.setFont(tableHeader.getFont().deriveFont(Font.BOLD));
        panel.add(tableHeader, "growx, align center");
        JLabel permissionHeader = new JLabel("Permissions");
        permissionHeader.setFont(permissionHeader.getFont().deriveFont(Font.BOLD));
        panel.add(permissionHeader, "growx, align center" + (includeHost ? "" : ", span 2, wrap"));
        if (!includeHost)
            return;
        JLabel hostHeader = new JLabel("Host");
        hostHeader.setFont(hostHeader.getFont().deriveFont(Font.BOLD));
        panel.add(hostHeader, "growx, align center, wrap");
    }

    private void runDatabaseSetup() {
        logger.info("DATABASE STEP 3: Starting Setup for profile '{}'...", currentProfile.getProfileName());

        if (!currentProfile.isInstanceInitialized()) { // Use MariadbProfile object
            JOptionPane.showMessageDialog(this, "Please complete Step 2 (Initialize Database Instance) first.",
                    "Prerequisite Missing", JOptionPane.WARNING_MESSAGE);
            return;
        }

        if (!isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- Running Database User and Grant Setup ---");

        // 2. Start worker (UI trigger)
        final JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        final JLabel statusLabel = new JLabel("Running setup...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel panel = new JPanel(new MigLayout("fillx, insets 20", "[grow]", "[]10[]"));
        panel.add(statusLabel, "wrap");
        panel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this), "Setup Progress",
                Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(panel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        new SwingWorker<Void, ProgressInfo>() {
            @Override
            protected Void doInBackground() throws Exception {
                currentProfile.setupDatabase(new DatabaseConfigurationUtils.ProgressListener() {
                    @Override
                    public void onProgress(String message, int progress) {
                        reportProfileProgress(message, progress);
                        publish(new ProgressInfo(message, progress));
                    }

                    @Override
                    public void onLog(String line) {
                        appendLog(line);
                    }
                });
                return null;
            }

            @Override
            protected void process(List<ProgressInfo> chunks) {
                ProgressInfo info = chunks.get(chunks.size() - 1);
                progressBar.setValue(info.progress);
                statusLabel.setText(info.message);
                appendLog(info.message);
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                try {
                    get();
                    updateUIFromData();
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Database setup completed successfully.");
                } catch (Exception e) {
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Setup failed: " + e.getCause().getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progressDialog.setVisible(true);
    }

    private void removeAndUninstallDatabase() {
        if (currentProfile == null || profileRootPath == null)
            return;

        int confirm = JOptionPane.showConfirmDialog(this,
                "Uninstall binaries and wipe data directory?", "Confirm", JOptionPane.YES_NO_OPTION);

        if (confirm != JOptionPane.YES_OPTION)
            return;

        try {
            currentProfile.uninstall();
            updateUIFromData();

            JOptionPane.showMessageDialog(this,
                    "Database binaries and data have been removed.\n"
                            + "The profile is now in a clean state.",
                    "Uninstall Successful", JOptionPane.INFORMATION_MESSAGE);

            logger.info("Uninstall complete for profile '{}'.", currentProfile.getProfileName());

        } catch (IOException e) {
            logger.error("Error during uninstallation for profile '{}': {}", currentProfile.getProfileName(),
                    e.getMessage(), e);
            JOptionPane.showMessageDialog(this,
                    "An error occurred during uninstallation: " + e.getMessage(),
                    "Uninstall Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void updateProfileButtonStates() {
        if (currentProfile == null) {
            if (renameProfileBtn != null) {
                renameProfileBtn.setEnabled(false);
            }
            if (deleteProfileBtn != null) {
                deleteProfileBtn.setEnabled(false);
            }
            if (updateConfigFileBtn != null) {
                updateConfigFileBtn.setEnabled(false);
            }
            if (openConfigFileBtn != null) {
                openConfigFileBtn.setEnabled(false);
                openConfigFileBtn.setVisible(false);
            }
            if (startDbBtn != null) {
                startDbBtn.setEnabled(false);
            }
            if (stopDbBtn != null) {
                stopDbBtn.setEnabled(false);
            }
            if (restartDbBtn != null) {
                restartDbBtn.setEnabled(false);
            }
            return;
        }

        String profileName = currentProfile.getProfileName();
        boolean isNoProfileSelected = (profileName == null || profileName.trim().isEmpty());
        boolean step1Completed = currentProfile.isInstalled();
        boolean step2Completed = currentProfile.isInstanceInitialized();
        updateVersionSelectionVisibility();

        // Update download and initialize buttons based on availability and step status
        checkDownloadAvailability();

        // Remove button logic: visible and active only when something is downloaded/installed.
        // In DOWNLOAD_ONLY mode the button is hidden when there is nothing to remove;
        // in FULL mode it is always visible (disabled when not applicable).
        if (removeDatabaseBtn != null) {
            boolean hasSomethingToRemove = currentProfile != null &&
                    (currentProfile.getDownloadedVersion() != null || currentProfile.isInstalled());
            removeDatabaseBtn.setEnabled(hasSomethingToRemove);
            if (mode == Mode.DOWNLOAD_ONLY) {
                removeDatabaseBtn.setVisible(hasSomethingToRemove);
            }
        }

        if (startDbBtn != null) {
            startDbBtn.setEnabled(step1Completed && step2Completed);
        }
        if (stopDbBtn != null) {
            stopDbBtn.setEnabled(step1Completed && step2Completed);
        }
        if (restartDbBtn != null) {
            restartDbBtn.setEnabled(step1Completed && step2Completed);
        }

        renameProfileBtn.setEnabled(!isNoProfileSelected);
        deleteProfileBtn.setEnabled(!isNoProfileSelected);

        // Data Folder should not be modifiable after successful database initialization
        // (Step 2)
        for (String key : configurationKeysTracked) {
            JComponent comp = propertyComponents.get(key);
            if (comp != null) {
                boolean canEdit = !isNoProfileSelected;
                if (key.equals(MariadbProfile.CFG_DATADIR)) {
                    canEdit = canEdit && !step2Completed;
                }
                comp.setEnabled(canEdit);
            }
        }

        if (updateConfigFileBtn != null)
            updateConfigFileBtn.setEnabled(!isNoProfileSelected && step2Completed);
        if (openConfigFileBtn != null) {
            String configPath = currentProfile.getConfigFilePath();
            boolean configExists = configPath != null && !configPath.isEmpty() && new File(configPath).isFile();
            openConfigFileBtn.setVisible(configExists);
            openConfigFileBtn.setEnabled(configExists && !isNoProfileSelected);
        }
    }

    private void addPermissionProperty(JPanel panel, String propertyKey, String labelText, String initialPermissions,
            boolean isEditable) {
        PropertyRow row = new PropertyRow(propertyKey, labelText, panel);
        JLabel label = new JLabel(labelText);
        row.label = label;
        row.labelConstraints = "align label";
        panel.add(label, row.labelConstraints);

        DatabaseConfigurationUtils.CheckSelectionComboBox permissionPanel = (DatabaseConfigurationUtils.CheckSelectionComboBox) createPermissionCheckboxesPanel(
                propertyKey, initialPermissions,
                isEditable);
        row.input = permissionPanel;
        row.inputConstraints = "growx, height pref!";
        panel.add(permissionPanel, row.inputConstraints);
        // propertyComponents and valueSuppliers are now set within PermissionsComboBox
        // constructor
        // propertyComponents.put(propertyKey, permissionPanel);
        // properties.valueSuppliers().put(propertyKey, () -> getPermissionsString(propertyKey));

        // Add help button
        JButton helpBtn = new HelpButton();
        row.help = helpBtn;
        row.helpConstraints = "wrap";
        panel.add(helpBtn, row.helpConstraints);

        row.separator = new JSeparator();
        row.separatorConstraints = "span, growx, wrap, gaptop 2, gapbottom 2";
        panel.add(row.separator, row.separatorConstraints);
        allPropertyRows.add(row);
    }

    private void showMariaDbParameterHelp(Component owner, String propertyKey) {
        String description = switch (propertyKey) {
            case MariadbProfile.CFG_PORT -> "The TCP port on which the MariaDB server listens for connections. "
                    + "The default is " + MariadbProfile.DEFAULT_PORT + ".";
            case MariadbProfile.CFG_DATADIR -> "The directory where MariaDB stores its database files. "
                    + "A relative path is resolved from the MariaDB installation directory. "
                    + "The data directory cannot be changed here after initialization.";
            case MariadbProfile.CFG_LOG_ERROR -> "The path to the MariaDB error log.";
            case MariadbProfile.CFG_PID_FILE -> "The path to the MariaDB server process ID file.";
            case MariadbProfile.CFG_BIND_ADDRESS -> "The network address on which MariaDB accepts connections.";
            case MariadbProfile.CFG_INNODB_FLUSH -> "Controls InnoDB transaction log flushing. "
                    + "Values 0, 1 and 2 trade durability for performance; consult the MariaDB documentation.";
            default -> "This is a MariaDB server configuration parameter. "
                    + "Consult the MariaDB documentation for its meaning, supported values, and version compatibility.";
        };
        String safeKey = propertyKey.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        HelpDialog.show(owner, "MariaDB Parameter Information", HelpDialog.profileContent(safeKey, description));
    }

    private void addProperty(JPanel panel, String propertyKey, String labelText, JTextField existingTextField) {
        addPropertyInternal(panel, propertyKey, labelText, null, false, existingTextField, null);
    }

    private void addProperty(JPanel panel, String propertyKey, String labelText) {
        addPropertyInternal(panel, propertyKey, labelText, null, false, null, null);
    }

    private void addProperty(JPanel panel, String propertyKey, String labelText, boolean editable) {
        addPropertyInternal(panel, propertyKey, labelText, null, editable, null, null); // This was the problematic
                                                                                        // line, now fixed by adding the
                                                                                        // correct overload
    }

    private void addProperty(JPanel panel, String propertyKey, String labelText, String[] options, boolean editable) {
        addPropertyInternal(panel, propertyKey, labelText, options, editable, null, null);
    }

    private void addProperty(JPanel panel, String propertyKey, String labelText, JComboBox<String> existingComboBox,
            boolean editable) {
        addPropertyInternal(panel, propertyKey, labelText, null, editable, null, existingComboBox);
    }

    private void addPropertyInternal(JPanel panel, String propertyKey, String labelText, String[] options,
            boolean editable, JTextField existingTextField, JComboBox<String> existingComboBox) {
        PropertyRow row = new PropertyRow(propertyKey, labelText, panel);
        JLabel label = (mode == Mode.INITIALIZE_ONLY && panel == step2ContentPanel)
                ? new SearchMatchLabel(labelText) : new JLabel(labelText);
        row.label = label;
        row.labelConstraints = "align label";
        panel.add(label, row.labelConstraints);

        JComponent inputComponent;
        if (options != null || existingComboBox != null) {
            final JComboBox<String> combo = (existingComboBox != null) ? existingComboBox : new JComboBox<>(options);
            combo.setEditable(editable);
            ConfigurationUtils.styleInputComponent(combo);
            ConfigurationUtils.fixComponentSize(combo);
            inputComponent = combo;
            properties.valueSuppliers().put(propertyKey, () -> {
                Object selectedItem = combo.getSelectedItem();
                return selectedItem != null ? selectedItem.toString() : "";
            });
            if (mode == Mode.INITIALIZE_ONLY && panel == step2ContentPanel) {
                combo.setRenderer(ConfigurationUtils.stateAwareDropdownRenderer(
                        () -> String.valueOf(combo.getSelectedItem()),
                        () -> initializationSaved.get(propertyKey),
                        () -> INITIALIZATION_DEFAULTS.get(propertyKey),
                        () -> initializationInitial.get(propertyKey)));
            }
            combo.addActionListener(e -> {
                updateColor(combo, propertyKey);
            });
        } else {
            final JTextField textField = (existingTextField != null) ? existingTextField : createStyledTextField("");
            inputComponent = mode == Mode.INITIALIZE_ONLY && panel == step2ContentPanel && existingTextField == null
                    ? createInitializationValueCombo(propertyKey, textField) : textField;
            properties.valueSuppliers().put(propertyKey, () -> {
                String text = textField.getText();
                return text != null ? text : "";
            });
            textField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                private void update() {
                    SwingUtilities.invokeLater(() -> {
                        updateColor(textField, propertyKey);
                    });
                }

                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    update();
                }

                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    update();
                }

                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    update();
                }
            });
        }

        row.input = inputComponent;

        // Check if this is a my.ini configuration property (typically Step 2)
        boolean isMyIni = mode != Mode.INITIALIZE_ONLY && currentProfile != null && propertyKey != null
                && currentProfile.isMyIniProperty(propertyKey);
        boolean step2Completed = currentProfile != null && currentProfile.isInstanceInitialized();

        // Removal/Refresh icons only visible after Step 2 completion (Requirement 1)
        // and only for appropriate properties. Datadir becomes non-editable after
        // initialization (Requirement 2).
        boolean isRemovable = !MariadbProfile.CFG_PORT.equals(propertyKey)
                && !MariadbProfile.CFG_DATADIR.equals(propertyKey)
                && (mode == Mode.INITIALIZE_ONLY || step2Completed && isMyIni);

        boolean isFieldEditable = !MariadbProfile.CFG_DATADIR.equals(propertyKey) || !step2Completed;
        boolean isRefreshable = step2Completed && isMyIni && isFieldEditable;

        int splitCount = 2 + (isRemovable ? 1 : 0) + (isRefreshable ? 1 : 0);
        row.inputConstraints = "split " + splitCount + ", growx, height pref!";
        panel.add(inputComponent, row.inputConstraints);
        propertyComponents.put(propertyKey, inputComponent);

        if (isRefreshable || isRemovable) {
            JPanel actionPanel = new JPanel(new MigLayout("insets 0, gap 2"));
            actionPanel.setOpaque(false);

            if (isRefreshable) {
                JButton refreshBtn = new JButton(
                        IconFontSwing.buildIcon(FontAwesome.REFRESH, GuiConstants.getHelpIconSize(),
                                GuiColors.getApplied()));
                refreshBtn.setContentAreaFilled(false);
                refreshBtn.setBorderPainted(false);
                refreshBtn.setFocusPainted(false);
                refreshBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                refreshBtn.setToolTipText("Sync this property to my.ini immediately");
                refreshBtn.addActionListener(e -> {
                    try {
                        currentProfile.getConfiguration().put(propertyKey, properties.valueSuppliers().get(propertyKey).get());
                        currentProfile.writeConfigFile();
                        updateUIFromData();
                    } catch (IOException ex) {
                        logger.error("Failed to sync property '{}' to my.ini: {}", propertyKey, ex.getMessage());
                        JOptionPane.showMessageDialog(this, "Failed to update config file: " + ex.getMessage(), "Error",
                                JOptionPane.ERROR_MESSAGE);
                    }
                });
                actionPanel.add(refreshBtn);
            }

            if (isRemovable) {
                JButton deleteBtn = new JButton(
                        IconFontSwing.buildIcon(FontAwesome.TRASH, GuiConstants.getHelpIconSize(),
                                GuiColors.getContrastRed()));
                if (mode == Mode.INITIALIZE_ONLY) {
                    deleteBtn.setName("initialization.remove." + propertyKey);
                }
                deleteBtn.setContentAreaFilled(false);
                deleteBtn.setBorderPainted(false);
                deleteBtn.setFocusPainted(false);
                deleteBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                deleteBtn.setToolTipText(mode == Mode.INITIALIZE_ONLY
                        ? "Remove this parameter from the profile and my.ini"
                        : "Remove this property from configuration and my.ini immediately");
                deleteBtn.addActionListener(e -> {
                    try {
                        if (mode == Mode.INITIALIZE_ONLY) {
                            currentProfile.removeConfigFileValue(propertyKey, initializationSaved.get(propertyKey));
                            currentProfile.removeProperty(propertyKey);
                            initializationSaved.remove(propertyKey);
                            initializationInitial.remove(propertyKey);
                            updateUIFromData();
                            return;
                        }
                        currentProfile.removeProperty(propertyKey);
                        currentProfile.writeConfigFile();
                        refreshStep2DynamicContent();
                        updateUIFromData();
                    } catch (IOException ex) {
                        logger.error("Failed to delete property '{}': {}", propertyKey, ex.getMessage());
                        JOptionPane.showMessageDialog(this,
                                "Failed to remove parameter from my.ini: " + ex.getMessage(), "Error",
                                JOptionPane.ERROR_MESSAGE);
                    }
                });
                actionPanel.add(deleteBtn);
            }

            row.extra = actionPanel;
            row.extraConstraints = "gapleft 2";
            panel.add(actionPanel, row.extraConstraints);
        }

        JButton helpBtn = new HelpButton();
        if (panel == step2ContentPanel) {
            helpBtn.setToolTipText("Information about " + propertyKey);
            helpBtn.addActionListener(e -> showMariaDbParameterHelp(helpBtn, propertyKey));
        }
        row.help = helpBtn;
        row.helpConstraints = "wrap";
        panel.add(helpBtn, row.helpConstraints);

        row.separator = mode == Mode.INITIALIZE_ONLY && panel == step2ContentPanel
                ? new RowTablePanel.RowSeparator() : new JSeparator();
        row.separatorConstraints = "span, growx, wrap, gaptop 2, gapbottom 2";
        panel.add(row.separator, row.separatorConstraints);
        allPropertyRows.add(row);
    }

    private void addPasswordProperty(JPanel panel, String propertyKey, String labelText) {
        PropertyRow row = new PropertyRow(propertyKey, labelText, panel);
        JLabel label = new JLabel(labelText);
        row.label = label;
        row.labelConstraints = "align label";
        panel.add(label, row.labelConstraints);

        JPasswordField passwordField = new JPasswordField();
        ConfigurationUtils.styleInputComponent(passwordField);
        ConfigurationUtils.fixComponentSize(passwordField);
        row.input = passwordField;
        row.inputConstraints = "split 2, growx, height pref!";
        panel.add(passwordField, row.inputConstraints);

        propertyComponents.put(propertyKey, passwordField);
        properties.valueSuppliers().put(propertyKey, () -> {
            char[] password = passwordField.getPassword();
            return password != null ? new String(password) : "";
        });

        passwordField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void update() {
                SwingUtilities.invokeLater(() -> {
                    updateColor(passwordField, propertyKey);
                });
            }

            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                update();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                update();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                update();
            }
        });

        updateColor(passwordField, propertyKey);

        JButton helpBtn = new HelpButton();
        row.help = helpBtn;
        row.helpConstraints = "wrap";
        panel.add(helpBtn, row.helpConstraints);

        row.separator = new JSeparator();
        row.separatorConstraints = "span, growx, wrap, gaptop 2, gapbottom 2";
        panel.add(row.separator, row.separatorConstraints);
        allPropertyRows.add(row);
    }

    private void addSectionHeader(JPanel panel, String title, JLabel statusIcon, boolean isFirst) {
        PropertyRow row = new PropertyRow(null, title, panel);
        JLabel label = new JLabel(title);
        label.setFont(UIManager.getFont("Label.font").deriveFont(Font.BOLD, 14f));
        label.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, GuiColors.getSeparator()));
        row.label = label;

        if (title.contains("Step 2")) {
            step2HeaderLabel = label;
        }
        if (title.contains("Step 3")) {
            step3HeaderLabel = label;
        }

        String commonGap = (isFirst ? "" : "gaptop 15, ") + "gapbottom 5, hidemode 3";
        if (statusIcon != null) {
            row.labelConstraints = commonGap + ", split 2, growx";
            row.extra = statusIcon; // Store icon in extra to prevent loss during filtering
            row.extraConstraints = commonGap + ", wrap";
            panel.add(label, row.labelConstraints);
            panel.add(statusIcon, row.extraConstraints);
        } else {
            row.labelConstraints = commonGap + ", span, growx, wrap";
            panel.add(label, row.labelConstraints);
        }
        allPropertyRows.add(row);
    }

    private void updateColor(JComponent comp, String propKey) {
        if (mode == Mode.INITIALIZE_ONLY && configurationKeysTracked.contains(propKey)) {
            if (comp == null) return;
            JComponent target = comp.getClientProperty(EDITOR_FIELD_PROPERTY) instanceof JTextField editorField
                    ? editorField : comp;
            Supplier<String> supplier = properties.valueSuppliers().get(propKey);
            String value = supplier == null ? "" : supplier.get();
            boolean unsaved = isInitializationUnsaved(propKey);
            target.setForeground(unsaved ? GuiColors.getUnsaved() : GuiColors.getSaved());
            target.setToolTipText("Status: " + (unsaved ? "Unsaved" : "Saved")
                    + (initializationInitial.containsKey(propKey)
                            ? "; initial value: " + initializationInitial.get(propKey) : "")
                    + (INITIALIZATION_DEFAULTS.containsKey(propKey)
                            ? "; default: " + INITIALIZATION_DEFAULTS.get(propKey) : ""));
            Font base = UIManager.getFont(target instanceof JComboBox ? "ComboBox.font" : "TextField.font");
            if (base != null) {
                target.setFont(base.deriveFont(ConfigurationUtils.valueStateStyle(
                        initializationInitial.containsKey(propKey)
                                && Objects.equals(value, initializationInitial.get(propKey)),
                        INITIALIZATION_DEFAULTS.containsKey(propKey)
                                && Objects.equals(value, INITIALIZATION_DEFAULTS.get(propKey)))));
            }
            allPropertyRows.stream().filter(r -> propKey.equals(r.propertyKey) && r.originalParent == step2ContentPanel)
                    .findFirst().ifPresent(row -> {
                        row.label.setText(row.labelText + (unsaved ? " *" : ""));
                        row.label.setForeground(unsaved ? GuiColors.getUnsaved() : GuiColors.getSaved());
                    });
            if (!initializationRefreshing) {
                applyInitializationFilter();
                notifyStateChange();
            }
            return;
        }
        // The value-state decision (unsaved / applied / saved + modified) is
        // the model's contract; this panel only applies the Swing result.
        MariaDBPropertiesModel.ValueState state = properties.valueState(currentProfile, propKey);
        comp.setForeground(state.getColor());

        PropertyRow row = allPropertyRows.stream().filter(r -> propKey.equals(r.propertyKey)).findFirst().orElse(null);
        if (row != null && row.label != null) {
            row.label.setText(state.isModified() ? row.labelText + " *" : row.labelText);
            row.label.setForeground(state.getColor());
        }
        if (mode == Mode.INITIALIZE_ONLY && configurationKeysTracked.contains(propKey)) {
            notifyStateChange();
        }
    }

    private JComponent createPermissionCheckboxesPanel(String propertyKey, String initialPermissions,
            boolean isEditable) {
        DatabaseConfigurationUtils.CheckSelectionComboBox comboBox = new DatabaseConfigurationUtils.CheckSelectionComboBox(
                initialPermissions, GRANULAR_PERMISSIONS, ALL_PERMISSIONS_KEYWORD,
                newVal -> updateColor(propertyComponents.get(propertyKey), propertyKey));
        comboBox.setEnabled(isEditable);
        ConfigurationUtils.styleInputComponent(comboBox);
        ConfigurationUtils.fixComponentSize(comboBox);

        propertyComponents.put(propertyKey, comboBox);
        properties.valueSuppliers().put(propertyKey, comboBox::getSelectedItemsString);

        return comboBox;
    }

    private String getPermissionsString(String propertyKey) {
        JComponent comp = propertyComponents.get(propertyKey);
        if (comp instanceof DatabaseConfigurationUtils.CheckSelectionComboBox) {
            return ((DatabaseConfigurationUtils.CheckSelectionComboBox) comp).getSelectedItemsString();
        }
        return "";
    }

    private void updatePermissionPanelState(String propertyKey, String newPermissions, boolean isEditable) {
        JComponent comp = propertyComponents.get(propertyKey);
        if (comp instanceof DatabaseConfigurationUtils.CheckSelectionComboBox) {
            ((DatabaseConfigurationUtils.CheckSelectionComboBox) comp).updateState(newPermissions);
            comp.setEnabled(isEditable);
        }
    }

    private JPanel createLegendPanel() {
        return ConfigurationUtils.createLegendPanel(this);
    }

    private void showProfileHelp() {
        JPanel content = HelpDialog.profileContent("MariaDB Profiles",
                "Each MariaDB profile stores the connection settings for one database configuration.");
        HelpDialog.addToolbarActions(content,
                new HelpDialog.ActionItem(renameProfileBtn.getIcon(), "Rename Profile",
                        "Renames the current database profile."),
                new HelpDialog.ActionItem(deleteProfileBtn.getIcon(), "Delete Profile",
                        "Deletes the current database profile."),
                new HelpDialog.ActionItem(reloadProfileBtn.getIcon(), "Reload Profile",
                        "Reloads the profile settings from disk."));
        HelpDialog.addGap(content, 12);
        content.add(HelpDialog.paragraph(
                "Each profile is stored in its own folder with a <b>profile.json</b> file."));
        HelpDialog.show(this, "Database Profile Help", content);
    }

    // Reloads the profile from disk for the same single profile that this panel
    // currently owns.
    // Used when the user wants to discard transient UI edits and restore the
    // persisted state.
    private void reloadProfile() {
        // loadProfile(currentEngine, loadedProfileName);
        /* This method should be redefined */
    }

    private void saveProfile() {
        String profileName = currentProfile.getProfileName();
        if (profileName == null)
            return;
        ConfigurationUtils.updateAppliedProfile(
                ConfigurationUtils.getProfileMetadataPath(confFolder, Signum.DATABASE_SUBFOLDER),
                currentEngine.toString() + ":" + profileName);
        // this.runningProfileName = selected;
        // this.activeProfileName = selected;
        // updateProfileComboBoxColor();
    }

    private boolean createNewProfile() {
        return createNewProfile("New-DB-Profile");
    }

    private boolean createNewProfile(String suggestedName) {
        String name = promptForNewProfileName(suggestedName);
        if (name != null && !name.trim().isEmpty()) {

            if (!DatabaseConfigurationUtils.isValidProfileName(name)) {
                JOptionPane.showMessageDialog(this,
                        "Invalid profile name. Use only alphanumeric characters, underscores, and hyphens.",
                        "Invalid Name",
                        JOptionPane.WARNING_MESSAGE);
                return false;
            }

            try {
                Path targetFolder = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                        .resolve(currentEngine.toString())
                        .resolve(name);

                Files.createDirectories(targetFolder);

                MariadbProfile newProfile = new MariadbProfile(name);
                newProfile.saveToProfileJson(new HashMap<>());

                // refreshProfileList();
                // profileComboBox.setSelectedItem(name);
                return true;
            } catch (Exception e) {
                logger.error("Error creating new profile '{}': {}", name, e.getMessage());
                JOptionPane.showMessageDialog(this, "Error creating new profile: " + e.getMessage(), "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
        return false;
    }

    private String promptForNewProfileName(String suggestedName) {
        String input = NewProfileNameDialog.show(this, suggestedName != null ? suggestedName : "");
        if (input != null) {
            String enteredName = input.trim();
            if (enteredName.isEmpty()) {
                JOptionPane.showMessageDialog(this, "Profile name cannot be empty.", "Error",
                        JOptionPane.ERROR_MESSAGE);
                return promptForNewProfileName(suggestedName); // Re-prompt
            }

            if (Files.exists(enginePath.resolve(enteredName))) {
                int overwriteChoice = JOptionPane.showConfirmDialog(this,
                        "Profile '" + enteredName + "' already exists. Use this profile?",
                        "Profile Exists", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
                if (overwriteChoice == JOptionPane.NO_OPTION) {
                    return promptForNewProfileName(suggestedName); // Re-prompt
                }
            }
            return enteredName;
        }
        return null;
    }

    private void renameProfile() {
        String oldName = currentProfile.getProfileName();
        if (oldName == null || oldName.equalsIgnoreCase("default")) {
            return;
        }

        String newName = (String) JOptionPane.showInputDialog(this, "Enter new name for profile '" + oldName + "':",
                "Rename Profile", JOptionPane.PLAIN_MESSAGE, null, null, oldName);
        if (newName == null || newName.trim().isEmpty() || newName.equals(oldName))
            return;

        try {

            Path oldPath = enginePath.resolve(oldName);
            Path newPath = enginePath.resolve(newName);

            if (Files.exists(newPath)) {
                JOptionPane.showMessageDialog(this, "Profile '" + newName + "' already exists.", "Error",
                        JOptionPane.ERROR_MESSAGE);
                return;
            }

            // Check if the profile is currently running
            boolean isRunning = currentProfile != null
                    && currentProfile.isInstanceRunning();

            if (isRunning) {
                int choice = JOptionPane.showConfirmDialog(this,
                        "The profile '" + oldName + "' is currently in use.\n" +
                                "Renaming it will cause the Node and Database to shut down and restart automatically.\n\n"
                                +
                                "Do you want to proceed?",
                        "Confirm Node Restart",
                        JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                if (choice != JOptionPane.YES_OPTION)
                    return;
            }

            executeRenameProfileWorker(oldName, newName, oldPath, newPath, isRunning);
        } catch (Exception e) {
            logger.error("Error determining paths for rename: {}", e.getMessage());
        }
    }

    private void executeRenameProfileWorker(String oldName, String newName, Path oldPath, Path newPath,
            boolean isRunning) {
        final JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        final JLabel statusLabel = new JLabel("Preparing...");

        JPanel progressPanel = new JPanel(new MigLayout("fillx, insets 20", "[420:420:520,grow]", "[]10[]"));
        progressPanel.add(statusLabel, "growx, wmin 0, wrap");
        progressPanel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                "Renaming Profile", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(progressPanel);
        progressDialog.pack();
        progressDialog.setLocationRelativeTo(this);

        if (!isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- Renaming MariaDB profile: " + oldName + " -> " + newName + " ---");

        new SwingWorker<Void, ProgressInfo>() {
            @Override
            protected Void doInBackground() throws Exception {
                if (isRunning) {
                    publish(new ProgressInfo("Stopping node lifecycle...", 10));
                    NodeModule.getInstance().stopAll();
                    Thread.sleep(2000);

                    if (currentProfile != null && currentProfile.isInstanceRunning()) {
                        publish(new ProgressInfo("Stopping MariaDB instance...", 30));
                        currentProfile.stopInstance((msg, p) -> publish(new ProgressInfo(msg, 30 + (p / 5))));
                    }
                }

                publish(new ProgressInfo("Moving profile folder...", 60));
                Files.move(oldPath, newPath);

                publish(new ProgressInfo("Updating metadata...", 70));
                ConfigurationUtils.updateAppliedProfile(
                        ConfigurationUtils.getProfileMetadataPath(confFolder, Signum.DATABASE_SUBFOLDER),
                        DatabaseEngine.MARIADB.getDisplayName() + ":" + newName);

                /*
                 * if (oldName.equals(loadedProfileName)) {
                 * loadedProfileName = newName;
                 * profileRootPath = newPath;
                 * if (currentProfile != null)
                 * currentProfile.setProfileName(newName);
                 * }
                 * if (oldName.equals(runningProfileName)) {
                 * runningProfileName = newName;
                 * activeProfileName = newName;
                 * }
                 */

                if (isRunning) {
                    publish(new ProgressInfo("Restarting MariaDB instance...", 80));
                    if (currentProfile != null) {
                        currentProfile.ensureInstanceRunning((msg, p) -> publish(new ProgressInfo(msg, 80 + (p / 10))));
                    }

                    publish(new ProgressInfo("Restarting node lifecycle...", 95));
                    NodeModule manager = NodeModule.getInstance();
                    
                    Signum s = manager.get(currentProfile.getProfileName()); if (s != null) s.start();
                }

                return null;
            }

            @Override
            protected void process(List<ProgressInfo> chunks) {
                ProgressInfo info = chunks.get(chunks.size() - 1);
                statusLabel.setText(info.message);
                progressBar.setValue(info.progress);
                appendLog(info.message);
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                try {
                    get();
                    currentProfile.setProfileName(newName);
                    // P3: retitle the owning profile tab (the container owns the tab
                    // strip now — walk up to the facade, then to its JTabbedPane).
                    retitledOwnerTab(newName);
                    // refreshProfileList();
                    // profileComboBox.setSelectedItem(newName);
                    updateUIFromData();
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this, "Profile renamed successfully.");
                } catch (Exception e) {
                    logger.error("Rename operation failed", e);
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Error: " + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()), "Error",
                            JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progressDialog.setVisible(true);
    }

    private void deleteProfile() {
        String name = currentProfile.getProfileName();
        if (name == null || name.trim().isEmpty())
            return;

        int confirm = JOptionPane.showConfirmDialog(this,
                "Are you sure you want to delete profile '" + name
                        + "'?\nThis will delete all database files in that folder!",
                "Confirm Delete", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);

        if (confirm != JOptionPane.YES_OPTION)
            return;

        try {
            Path profilePath = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                    .resolve(currentEngine.toString()).resolve(name);

            if (!Files.exists(profilePath)) {
                logger.info("Profile directory already deleted: {}", profilePath);
            } else {
                DatabaseConfigurationUtils.deleteDirectoryRecursively(profilePath);

                // Verify deletion actually succeeded
                if (Files.exists(profilePath)) {
                    throw new IOException(
                            "Directory still exists after deletion attempt - files may be locked by a running process");
                }
            }

            // P3: the container removes the profile tab (the directory is already
            // deleted above — removeProfileTab tolerates that); find it by walking
            // up the parent chain (standalone legacy → no-op).
            Component owner = this;
            while (owner != null && !(owner instanceof MariaDBProfilePanel)) {
                owner = owner.getParent();
            }
            if (owner != null) {
                Component up = owner;
                while (up != null && !(up instanceof MariaDBPanel)) {
                    up = up.getParent();
                }
                if (up instanceof MariaDBPanel container) {
                    SwingUtilities.invokeLater(() -> container.removeProfileTab(name));
                }
            }
            updateUIFromData();

            JOptionPane.showMessageDialog(this, "Profile deleted successfully.", "Success",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException e) {
            logger.error("Error deleting profile: {}", e.getMessage());
            JOptionPane.showMessageDialog(this, "Error deleting folder: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * P3: re-titles the owning profile tab after a rename (the container owns
     * the tab strip now). Walks up to the facade, then to the first
     * {@link JTabbedPane} above it — that is the container's profile strip.
     * No-op when this panel is standalone (no owning container).
     *
     * @param newName the new profile name
     */
    private void retitledOwnerTab(String newName) {
        Component owner = this;
        while (owner != null && !(owner instanceof MariaDBProfilePanel)) {
            owner = owner.getParent();
        }
        if (owner == null) {
            return; // standalone legacy panel — nothing to re-title
        }
        Component up = owner;
        while (up != null && !(up instanceof JTabbedPane)) {
            up = up.getParent();
        }
        if (up instanceof JTabbedPane tabs) {
            int idx = tabs.getSelectedIndex();
            if (idx >= 0) {
                tabs.setTitleAt(idx, newName);
            }
        }
    }

    public static List<SubVersionInfo> fetchPointReleases(String majorVersion, String apiUrl) {
        List<SubVersionInfo> subVersions = new ArrayList<>();
        String fullUrl = apiUrl + majorVersion + "/";
        try {
            URL url = new URL(fullUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);

            if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    logger.debug("MariaDB API point releases response received for version {}.", majorVersion);
                    JsonObject response = JsonParser.parseReader(reader).getAsJsonObject();
                    if (response.has("releases")) {
                        JsonObject releasesObj = response.getAsJsonObject("releases");
                        for (Map.Entry<String, com.google.gson.JsonElement> entry : releasesObj.entrySet()) {
                            if (entry.getValue() == null || entry.getValue().isJsonNull())
                                continue;
                            JsonObject rel = entry.getValue().getAsJsonObject();
                            SubVersionInfo sv = new SubVersionInfo();
                            sv.name = entry.getKey(); // The key is the version name, e.g., "10.5.12"

                            if (rel.has("files") && !rel.get("files").isJsonNull()) {
                                rel.getAsJsonArray("files").forEach(f -> {
                                    JsonObject fileObj = f.getAsJsonObject();
                                    if (fileObj.get("package_type") == null || fileObj.get("package_type").isJsonNull())
                                        return;
                                    String pkgType = fileObj.get("package_type").getAsString().toLowerCase();
                                    String fileName = fileObj.has("file_name") && !fileObj.get("file_name").isJsonNull()
                                            ? fileObj.get("file_name").getAsString().toLowerCase()
                                            : "";

                                    if (pkgType.contains("debug") || pkgType.contains("source")
                                            || fileName.contains("debug") || fileName.contains("src")) {
                                        return;
                                    }

                                    String fileOs = fileObj.get("os").isJsonNull() ? ""
                                            : fileObj.get("os").getAsString();
                                    String fileCpu = fileObj.get("cpu").isJsonNull() ? ""
                                            : fileObj.get("cpu").getAsString();
                                    String fileUrl = fileObj.get("file_download_url").isJsonNull() ? ""
                                            : fileObj.get("file_download_url").getAsString();

                                    // Binary packages (e.g., "Binary zip") are also accepted.
                                    if (pkgType.contains("zip") || pkgType.contains("tar.gz")) {
                                        // Safely retrieve fields, handling potential JsonNull values
                                        DownloadEntry de = new DownloadEntry();
                                        de.os = fileOs;
                                        de.arch = fileCpu;
                                        de.file = fileUrl;
                                        sv.downloads.add(de);
                                    }
                                });
                            }
                            subVersions.add(sv);
                        }
                    }
                }
            }

            // Semantic version sorting (descending)
            subVersions.sort((a, b) -> {
                String[] partsA = a.name.split("\\.");
                String[] partsB = b.name.split("\\.");
                int length = Math.max(partsA.length, partsB.length);
                for (int i = 0; i < length; i++) {
                    int vA = i < partsA.length ? Integer.parseInt(partsA[i].replaceAll("\\D", "")) : 0;
                    int vB = i < partsB.length ? Integer.parseInt(partsB[i].replaceAll("\\D", "")) : 0;
                    if (vA != vB)
                        return Integer.compare(vB, vA);
                }
                return b.name.compareTo(a.name);
            });

            String fetchedVersions = subVersions.stream().map(sv -> sv.name)
                    .collect(java.util.stream.Collectors.joining(", "));
            logger.debug("Successfully fetched {} MariaDB point releases for {}: [{}]", subVersions.size(),
                    majorVersion, fetchedVersions);
        } catch (Exception e) {
            logger.error("Error fetching MariaDB point releases for {}: {}", majorVersion, e.getMessage());
        }
        return subVersions;
    }

    public static String getDownloadUrlForCurrentOs(SubVersionInfo subVersion, String os, String arch,
            GlobalSettings globalSettings) {
        logger.debug("Evaluating downloads for version {}. Target OS: '{}', Target Arch: '{}'", subVersion.name, os,
                arch);
        for (DownloadEntry entry : subVersion.downloads) {
            logger.debug("  Checking download entry: entryOS='{}', entryArch='{}'", entry.os, entry.arch);
            if (entry.os.equalsIgnoreCase(os)) {
                boolean archMatch = entry.arch.equalsIgnoreCase(arch);
                if (!archMatch) {
                    // Architecture aliases mapping for MariaDB API compatibility (e.g., node "x64"
                    // vs API "x86_64")
                    if (arch.equalsIgnoreCase("x64") &&
                            (entry.arch.equalsIgnoreCase("x86_64") || entry.arch.equalsIgnoreCase("amd64"))) {
                        archMatch = true;
                    } else if (arch.equalsIgnoreCase("arm64") && entry.arch.equalsIgnoreCase("aarch64")) {
                        archMatch = true;
                    }
                }

                if (archMatch) {
                    String resolvedUrl = entry.file;

                    if (resolvedUrl.contains("downloads.mariadb.org")) {
                        String filename = resolvedUrl.substring(resolvedUrl.lastIndexOf('/') + 1); // Extract filename
                                                                                                   // from URL
                        String version = subVersion.name; // Get the version from subVersion
                        String platformFolder = ""; // Determine platform-specific folder structure
                        if (os.equalsIgnoreCase("windows")) {
                            platformFolder = "winx64-packages/";
                        } else if (os.equalsIgnoreCase("linux")) {
                            platformFolder = (arch.equalsIgnoreCase("x64")) ? "bintar-linux-x86_64/"
                                    : "bintar-linux-aarch64/";
                        }

                        resolvedUrl = "https://archive.mariadb.org/mariadb-" + version + "/" + platformFolder
                                + filename;
                    } else if (!resolvedUrl.toLowerCase().startsWith("http")) {
                        // Use the GlobalSettings POJO to get the downloadBaseUrl
                        resolvedUrl = globalSettings.getMariaDb().getDownloadBaseUrl() + resolvedUrl;
                    }

                    return resolvedUrl;
                }
            }
        }
        return null;
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension size = super.getPreferredSize();
        // The wizard's viewport, not the embedded content, determines the width.
        return mode != Mode.FULL ? new Dimension(0, size.height) : size;
    }

    // Constructor contract:
    // The panel is created for a specific MariaDB profile name and should keep
    // managing exactly that profile.
    // The selected profile name is used as the initial ownership target, but the
    // real load happens later.
    public MariaDBLegacyProfilePanel(String mariadbProfileName) {
        this(mariadbProfileName, true);
    }

    /**
     * Package-private headerless constructor used by the new
     * {@code MariaDBProfilePanel} facade: the control surface (toolbar /
     * console / profile buttons) is not added to the layout, and the full
     * configuration surface ({@link Mode#FULL}) is rendered.
     *
     * @param mariadbProfileName the profile this panel manages
     * @param controlSurface     false to render only the configuration content
     */
    MariaDBLegacyProfilePanel(String mariadbProfileName, boolean controlSurface) {
        this(mariadbProfileName, controlSurface, Mode.FULL);
    }

    /**
     * Full constructor with an explicit content {@link Mode}.
     *
     * @param mariadbProfileName the profile this panel manages
     * @param controlSurface     false to render only the configuration content (headerless)
     * @param mode               the content scope to render ({@link Mode#FULL},
     *                           {@link Mode#DOWNLOAD_ONLY} or {@link Mode#INITIALIZE_ONLY})
     */
    MariaDBLegacyProfilePanel(String mariadbProfileName, boolean controlSurface, Mode mode) {
        this(new MariadbProfile(mariadbProfileName != null && !mariadbProfileName.trim().isEmpty()
                ? mariadbProfileName.trim() : null), controlSurface, mode, true);
    }

    private MariaDBLegacyProfilePanel(MariadbProfile profile, boolean controlSurface, Mode mode, boolean reload) {
        super(new BorderLayout());
        // add(new JLabel("MariaDB Configuration")); // This line is not needed, initUI
        // will build the panel

        this.mode = mode;
        this.controlSurface = controlSurface;

        // P3: the host singleton is gone — the owning container's tab strip is
        // resolved at the point of use (see retitledOwnerTab).

        this.currentProfile = java.util.Objects.requireNonNull(profile, "profile");
        String requestedProfileName = profile.getProfileName();

        this.profileRootPath = currentProfile.getProfileRootPath();
        this.enginePath = currentProfile.getEnginePath();

        this.confFolder = Signum.CONF_FOLDER;
        this.currentOsName = DatabaseConfigurationUtils.getOsName();
        this.currentOsArch = DatabaseConfigurationUtils.getOsArch();

        JsonObject settingsJson = DatabaseConfigurationUtils.loadGlobalSettings();
        this.globalSettings = GSON.fromJson(settingsJson, GlobalSettings.class);
        DatabaseConfigurationUtils.ensureDirectoryStructure();

        this.currentEngine = DatabaseEngine.MARIADB;
        this.profileRootPath = requestedProfileName != null
                ? PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                        .resolve(this.currentEngine.toString())
                        .resolve(requestedProfileName)
                : null;

        // Set to false initially to prevent listeners from firing during UI build
        this.isInitialized = false;
        initUI();
        this.isInitialized = true;

        if (this.currentProfile != null && this.profileRootPath != null) {
            if (reload) {
                loadProfileData();
            }
            if (mode == Mode.INITIALIZE_ONLY) {
                refreshInitializationBaseline();
                for (Map.Entry<String, String> entry : initializationSaved.entrySet()) {
                    if (!currentProfile.getVisibleProperties().contains(entry.getKey())) {
                        currentProfile.addVisibleProperty(entry.getKey(),
                                currentProfile.getConfiguration().getOrDefault(entry.getKey(), entry.getValue()));
                    }
                }
                initializationInitial.clear();
                initializationInitial.putAll(currentProfile.getConfiguration());
                initializationInitial.putAll(initializationSaved);
                initializationEditorReady = false;
            }
            updateUIFromData();
        }
    }

    /**
     * The {@link MariadbProfile} owned by this panel (never null — created in the
     * constructor). The new {@code MariaDBProfilePanel} facade uses it to build
     * the {@code MariaDBServerTasks} bridge and the {@code MariaDBInfoBar}.
     *
     * @return the profile instance
     */
    public MariadbProfile getProfile() {
        return currentProfile;
    }

    /**
     * Builds the standalone (headerless) configuration content for the given
     * profile — the same content the {@link MariaDBProfilePanel} facade shows in
     * its Configuration tab (steps 1-3: version selection + Download / Install /
     * Initialize, databases &amp; users, property rows), without the per-profile
     * toolbar / console.
     * <p>
     * Exposed so the wizard's installation step can embed the installer UI (SSOT —
     * no duplicated installer, no "create profile" CTA) bound to the profile being
     * created: its folder ({@code ./database/MariaDB/<name>/}) is the
     * download/install target.
     * </p>
     *
     * @param profileName the profile whose folder is the download/install target
     *                    (may be null — the download flow then offers a new name)
     * @return the headerless configuration content panel
     */
    public static MariaDBLegacyProfilePanel configurationContent(String profileName) {
        return new MariaDBLegacyProfilePanel(profileName, false, Mode.FULL);
    }

    /**
     * Builds the headerless <b>download/install</b> content — version selection +
     * Download &amp; Install + status + profile path — for the given profile
     * ({@link Mode#DOWNLOAD_ONLY}).
     * <p>
     * Exposed for the wizard's "Download &amp; Install" step, bound to the profile being
     * created: its folder ({@code ./database/MariaDB/<name>/}) is the download/install
     * target.
     * </p>
     *
     * @param profileName the profile whose folder is the download/install target
     *                    (may be null — the download flow then offers a new name)
     * @return the headerless download content panel
     */
    public static MariaDBLegacyProfilePanel downloadContent(String profileName) {
        String name = profileName != null && !profileName.trim().isEmpty() ? profileName.trim() : null;
        return new MariaDBLegacyProfilePanel(MariadbProfile.forInstallation(name), false, Mode.DOWNLOAD_ONLY, false);
    }

    /** Builds download content bound to an existing profile instance. */
    public static MariaDBLegacyProfilePanel downloadContentForProfile(MariadbProfile profile) {
        return new MariaDBLegacyProfilePanel(profile, false, Mode.DOWNLOAD_ONLY, false);
    }

    /**
     * Builds the headerless <b>initialization</b> content — the {@code my.ini} property
     * editor + Initialize / Save / Open — for the given profile
     * ({@link Mode#INITIALIZE_ONLY}).
     * <p>
     * Exposed for the wizard's "Initialize" step (the step after download).
     * </p>
     *
     * @param profileName the profile to initialize
     * @return the headerless initialization content panel
     */
    public static MariaDBLegacyProfilePanel initializeContent(String profileName) {
        return new MariaDBLegacyProfilePanel(profileName, false, Mode.INITIALIZE_ONLY);
    }

    /** Builds initialization content bound to the installer's profile instance. */
    public static MariaDBLegacyProfilePanel initializeContentForProfile(MariadbProfile profile) {
        return new MariaDBLegacyProfilePanel(profile, false, Mode.INITIALIZE_ONLY, false);
    }

    private boolean objectsEqual(Object a, Object b) {
        return (a == b) || (a != null && a.equals(b));
    }

    private void toggleConsole() {
        if (consoleAnimator != null && consoleAnimator.isRunning())
            return;

        isConsoleExpanded = !isConsoleExpanded;
        consoleChevron.setDrawing(isConsoleExpanded ? CustomDrawings.Chevron.UP : CustomDrawings.Chevron.DOWN);

        final int targetHeight = isConsoleExpanded ? consoleHeight : 0;
        final int startHeight = consoleWrapper.getHeight();

        consoleAnimator = new Timer(10, new ActionListener() {
            final long startTime = System.currentTimeMillis();
            final int duration = 250;

            @Override
            public void actionPerformed(ActionEvent e) {
                long elapsed = System.currentTimeMillis() - startTime;
                float progress = Math.min(1.0f, (float) elapsed / duration);
                progress = 1.0f - (float) Math.pow(1.0f - progress, 3); // Cubic Ease Out

                int h = (int) (startHeight + (targetHeight - startHeight) * progress);
                consoleWrapper.setPreferredSize(
                        new Dimension(consoleWrapper.getWidth() > 0 ? consoleWrapper.getWidth() : 100, h));
                dbControlPanel.revalidate();

                if (progress >= 1.0f) {
                    ((Timer) e.getSource()).stop();
                    consoleWrapper.setPreferredSize(new Dimension(consoleWrapper.getWidth(), targetHeight));
                    dbControlPanel.revalidate();
                }
            }
        });
        consoleAnimator.start();
    }

    private void appendLog(String line) {
        SwingUtilities.invokeLater(() -> {
            try {
                javax.swing.text.Document doc = consoleTextPane.getDocument();
                doc.insertString(doc.getLength(), line + "\n", null);
                consoleTextPane.setCaretPosition(doc.getLength());
            } catch (Exception e) {
                // ignore
            }

        });
    }

    private volatile java.util.function.Consumer<String> profileProgressSink;

    void setProfileProgressSink(java.util.function.Consumer<String> sink) {
        profileProgressSink = sink;
    }

    private void reportProfileProgress(String message, int progress) {
        java.util.function.Consumer<String> sink = profileProgressSink;
        if (sink != null) {
            sink.accept(message + (progress >= 0 ? " (" + progress + "%)" : ""));
        }
    }

    private void executeStartDatabaseWorker() {
        executeDbControlWorker("Starting", currentProfile::ensureInstanceRunning, "Database started successfully.");
    }

    private void executeStopDatabaseWorker() {
        executeDbControlWorker("Stopping", currentProfile::stopInstance, "Database stopped successfully.");
    }

    private void executeRestartDatabaseWorker() {
        executeDbControlWorker("Restarting", currentProfile::restartInstance, "Database restarted successfully.");
    }

    private interface DbControlAction {
        void execute(DatabaseConfigurationUtils.ProgressListener listener) throws Exception;
    }

    private void executeDbControlWorker(String actionName, DbControlAction action, String successMsg) {
        if (currentProfile == null)
            return;

        if (!isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- " + actionName + " MariaDB Operation ---");

        final JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        final JLabel statusLabel = new JLabel("Preparing...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel progressPanel = new JPanel(new MigLayout("fillx, insets 20", "[420:420:520,grow]", "[]10[]"));
        progressPanel.add(statusLabel, "growx, wmin 0, wrap");
        progressPanel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                actionName + " MariaDB", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(progressPanel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        new SwingWorker<Void, ProgressInfo>() {
            @Override
            protected Void doInBackground() throws Exception {
                action.execute(new DatabaseConfigurationUtils.ProgressListener() {
                    @Override
                    public void onProgress(String msg, int p) {
                        publish(new ProgressInfo(msg, p));
                    }

                    @Override
                    public void onLog(String line) {
                        MariaDBLegacyProfilePanel.this.appendLog(line);
                    }
                });
                return null;
            }

            @Override
            protected void process(List<ProgressInfo> chunks) {
                ProgressInfo info = chunks.get(chunks.size() - 1);
                progressBar.setValue(info.progress);
                statusLabel.setText(info.message);
                appendLog(info.message);
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                try {
                    get();
                    updateUIFromData();
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this, successMsg, "Success",
                            JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception e) {
                    logger.error("Database operation failed", e);
                    JOptionPane.showMessageDialog(MariaDBLegacyProfilePanel.this,
                            "Operation failed: " + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()),
                            "Operation Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progressDialog.setVisible(true);
    }

    // The fetchReleasesButton was part of the original constructor, but it's now
    // handled by initUI and updateMainVersionComboBox
    // JButton fetchReleasesButton = new JButton("Fetch Major Releases");
    // fetchReleasesButton.addActionListener(e -> {
    // List<MainVersionInfo> releases = fetchMajorReleases(API_BASE_URL);
    // if (releases != null) {
    // JOptionPane.showMessageDialog(this, "Fetched " + releases.size() + " major
    // releases.");
    // } else {
    // JOptionPane.showMessageDialog(this, "Failed to fetch releases.", "Error",
    // JOptionPane.ERROR_MESSAGE);
    // }
    // });
    //
}
