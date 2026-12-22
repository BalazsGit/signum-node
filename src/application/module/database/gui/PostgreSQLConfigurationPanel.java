package application.module.database.gui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import application.module.database.api.PostgresApiModels;
import application.module.database.api.PostgresWindowsReleases;
import application.module.database.api.PostgresApiModels.MainVersionInfo;
import application.module.database.api.PostgresApiModels.SubVersionInfo;
import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.gui.DatabaseConfigurationPanel.PropertyRow;
import application.module.database.profile.DatabaseProvisioningException;
import application.module.database.profile.PostgresProfile;
import application.module.database.profile.PostgresSqlIdentifiers;
import application.module.database.profile.PostgresProvisioningService;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.DatabaseConfigurationUtils.ProgressListener;
import application.module.database.utils.DatabaseConfigException;
import application.module.database.utils.DatabaseReleaseConfig;
import application.module.node.Signum;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.steps.PostgresDatabasesStep;
import application.module.node.gui.wizard.steps.PostgresUsersStep;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.CustomDrawingComponent;
import application.utils.gui.CustomDrawings;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiUtils;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.NewProfileNameDialog;
import application.utils.gui.ResponsiveToolbarScrollPane;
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
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.DirectoryStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.Comparator;
import java.util.UUID;
import java.util.Optional;
import java.util.stream.Collectors;
import application.module.node.NodeModule;

/**
 * PostgreSQL specific configuration and portable installation panel.
 */
public class PostgreSQLConfigurationPanel extends JPanel implements DatabaseEnginePanel {
    private static final Logger logger = LoggerFactory.getLogger(PostgreSQLConfigurationPanel.class);
    /** Historical defaults recognized when reading existing settings. */
    private static final String GITHUB_RELEASES_API = "https://api.github.com/repos/zonkyio/embedded-postgres-binaries/releases?per_page=100";
    private static final String LEGACY_PLACEHOLDER_RELEASES_URL = "https://example.com/api/postgresql/versions.json";

    private Runnable restartAction;
    private String confFolder;
    private Runnable backAction;

    private GlobalSettings globalSettings = new GlobalSettings(); // Refactored: GlobalSettings POJO
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private PostgresProfile currentProfile; // Use PostgresProfile object
    private JsonObject appliedProfileSettings = new JsonObject();

    private final Map<String, Supplier<String>> valueSuppliers = new HashMap<>();
    private final Map<String, JComponent> propertyComponents = new HashMap<>();
    private final List<PropertyRow> allPropertyRows = new ArrayList<>();
    private final Icon checkIcon = DatabaseActionIcon.VALIDATION_SUCCESS.icon(GuiConstants.getHelpIconSize());
    private final Icon errorIcon = DatabaseActionIcon.VALIDATION_ERROR.icon(GuiConstants.getHelpIconSize());

    private JButton downloadDatabaseBtn, removeDatabaseBtn;
    private JButton renameProfileBtn, deleteProfileBtn;
    private JButton newProfileBtn, reloadProfileBtn, refreshProfilesBtn;
    private JButton initializeDatabaseBtn, updateConfigFileBtn, openConfigFileBtn;
    private JButton resetInstanceBtn;
    /** Profile toolbar: reset the instance editor to the engine's built-in defaults (unsaved). */
    private JButton profileResetDefaultsBtn;
    /** Profile toolbar: discard unsaved changes, restore the editor to the saved (on-disk) state. */
    private JButton profileResetSavedBtn;
    /** The host-level profile lifecycle (New / Delete) — set once the tab container builds this panel. */
    private DatabaseProfileHost profileHost;
    private JComboBox<String> profileComboBox;
    private JButton startDbBtn, stopDbBtn, restartDbBtn;
    private JTextPane consoleTextPane;
    private JPanel consoleWrapper;
    private CustomDrawingComponent consoleChevron;
    private JLabel consoleTitle;
    private boolean isConsoleExpanded = false;
    private Timer consoleAnimator;
    private int consoleHeight = 250;
    private JPanel searchResultsPanel;
    private CardLayout contentCardLayout;
    private JPanel contentContainer;

    private String loadedProfileName;
    private String runningProfileName = "";
    private String activeProfileName = "";
    /** The initialized (launch) profile name — the BOLD cue in the profile menu. */
    private String initialProfileName;
    private JComboBox<String> majorVersionCombo;
    private JComboBox<String> minorVersionCombo;
    private JComboBox<String> patchVersionCombo;
    /** Cached version list from GitHub releases API */
    private List<MainVersionInfo> allMainVersions;
    private List<PostgresWindowsReleases.Release> windowsReleases = List.of();
    private boolean windowsVendorSource;
    private int versionRequestGeneration;
    private String currentOsName;
    private String currentOsArch;
    private JLabel step1StatusIcon, step2StatusIcon, step3StatusIcon, step2HeaderLabel, step3HeaderLabel;
    private JLabel downloadStatusLabel, installedVersionLabel, pathLabel;
    private JPanel step2ContentPanel, step3ContentPanel, dbListPanel, userListPanel;
    private boolean isInitialized = false; // Initialize to false

    private static final String[] COMMON_POSTGRES_PARAMS = {
            "port", "max_connections", "shared_buffers", "effective_cache_size", "maintenance_work_mem",
            "checkpoint_completion_target", "wal_buffers", "default_statistics_target", "random_page_cost",
            "effective_io_capacity", "work_mem", "huge_pages", "min_wal_size", "max_wal_size"
    };
    private final Set<String> configurationKeysTracked = new LinkedHashSet<>();
    private JButton resetDefaultsBtn;

    /** PostgreSQL's documented built-in defaults for the parameters offered in the editor (SSOT: {@link PostgresProfile#KNOWN_DEFAULTS}). */
    private static final Map<String, String> INSTANCE_DEFAULTS = PostgresProfile.KNOWN_DEFAULTS;
    private JPanel dbControlPanel;

    // Permission Constants
    private static final String[] TYPICAL_HOSTS = { "localhost", "%", "127.0.0.1", "::1" };
    private static final String ALL_PERMISSIONS_KEYWORD = "ALL";
    private static final String[] GRANULAR_PERMISSIONS = { "CONNECT", "CREATE", "TEMPORARY" };
    private final Map<String, List<JCheckBox>> permissionCheckboxMaps = new HashMap<>();
    private JPanel tempGrantsContainer;
    private final List<PostgresProfile.UserGrant> tempGrantsForNewUser = new ArrayList<>();
    private boolean downloadOnly;
    private boolean profileView;
    private JLabel selectedVersionLabel;
    private JLabel profileVersionLabel;
    private JPanel profileVersionPanel;
    private Runnable stateChangeCallback;
    private Runnable dirtyStatusCallback;
    private JPanel profileInstanceSection, profileDatabaseSection, profileUsersSection;
    private JPanel step4ContentPanel;
    private JCheckBox showUnsavedValues, showSavedValues;

    @Override
    public String getEngineName() {
        return DatabaseEngine.POSTGRESQL.getDisplayName();
    }

    @Override
    public Path getProfilePath(String profileName) {
        return PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve(DatabaseEngine.POSTGRESQL.toString()).resolve(profileName);
    }

    public void loadProfile(String profileName, GlobalSettings globalSettings) {
        this.globalSettings = globalSettings;
        loadProfileInternal(profileName);
    }

    public void resetToDefaults(GlobalSettings gs) {
        if (currentProfile != null) {
            this.globalSettings = gs;
            this.currentProfile = new PostgresProfile(loadedProfileName);
            refreshStep2();
            updateUIFromData();
        }
    }

    @Override
    public String getUnsavedChangesReport() {
        return hasUnsavedChanges() ? "PostgreSQL changes not saved." : null;
    }

    @Override
    public boolean hasUnsavedChanges() {
        if (currentProfile == null)
            return false;
        if ((embeddedDatabasesStep != null && embeddedDatabasesStep.hasUnsavedChanges())
                || (embeddedUsersStep != null && embeddedUsersStep.hasUnsavedChanges())) {
            return true;
        }
        for (String key : currentProfile.getVisibleProperties()) {
            String currentVal = valueSuppliers.get(key) != null ? valueSuppliers.get(key).get() : "";
            String savedVal = currentProfile.getConfiguration().getOrDefault(key, "");
            if (!currentVal.equals(savedVal))
                return true;
        }
        for (String key : List.of("adminUsername", "adminPassword")) {
            Supplier<String> supplier = valueSuppliers.get(key);
            if (supplier != null && !supplier.get().equals(getProfileValue(key))) {
                return true;
            }
        }
        return false;
    }

    public void setLoadedProfileName(String n) {
        this.loadedProfileName = n;
    }

    public String getLoadedProfileName() {
        return loadedProfileName;
    }

    public void setRunningProfileName(String n) {
        this.runningProfileName = n;
    }

    public String getRunningProfileName() {
        return runningProfileName;
    }

    public void setActiveProfileName(String n) {
        this.activeProfileName = n;
    }

    public String getActiveProfileName() {
        return activeProfileName;
    }

    @Override
    public JsonObject getCurrentProfileSettings() {
        return currentProfile != null ? currentProfile.toJsonObject() : new JsonObject();
    }

    @Override
    public void setAppliedProfileSettings(JsonObject s) {
        this.appliedProfileSettings = s;
    }

    @Override
    public void setOnDirtyStatusChanged(Runnable l) {
        dirtyStatusCallback = l;
    }

    @Override
    public List<PropertyRow> getAllPropertyRows() {
        return allPropertyRows;
    }

    @Override
    public Map<String, JComponent> getPropertyComponents() {
        return propertyComponents;
    }

    @Override
    public Map<String, Supplier<String>> getValueSuppliers() {
        return valueSuppliers;
    }

    @Override
    public Map<String, String> getHelpTexts() {
        return new HashMap<>();
    }

    @Override
    public Map<String, String> getDefaultValues() {
        return new HashMap<>();
    }

    @Override
    public void setPathLabel(JLabel l) {
        this.pathLabel = l;
    }

    @Override
    public void setDownloadDatabaseBtn(JButton b) {
        this.downloadDatabaseBtn = b;
    }

    @Override
    public void setDownloadStatusLabel(JLabel l) {
        this.downloadStatusLabel = l;
    }

    @Override
    public void setStep1StatusIcon(JLabel l) {
        this.step1StatusIcon = l;
    }

    @Override
    public void setStep2StatusIcon(JLabel l) {
        this.step2StatusIcon = l;
    }

    @Override
    public void setGlobalSettings(GlobalSettings gs) {
        this.globalSettings = gs;
        updateMajorVersions();
    }

    @Override
    public void refreshUIColors() {
        for (Map.Entry<String, JComponent> entry : propertyComponents.entrySet()) {
            updateColor(entry.getValue(), entry.getKey());
        }
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension size = super.getPreferredSize();
        // The wizard's viewport, not the embedded content, determines the width.
        return downloadOnly ? new Dimension(0, size.height) : size;
    }

    public PostgreSQLConfigurationPanel() {
        this(null, false, false);
    }

    private PostgreSQLConfigurationPanel(String profileName, boolean downloadOnly, boolean profileView) {
        super(new BorderLayout());

        this.downloadOnly = downloadOnly;
        this.profileView = profileView;
        this.confFolder = Signum.CONF_FOLDER;

        this.currentOsName = DatabaseConfigurationUtils.getOsName();
        this.currentOsArch = DatabaseConfigurationUtils.getOsArch();

        JsonObject settingsJson = DatabaseConfigurationUtils.loadGlobalSettings();
        this.globalSettings = GSON.fromJson(settingsJson, GlobalSettings.class);
        DatabaseConfigurationUtils.ensureDirectoryStructure();

        if (downloadOnly) {
            if (profileName == null || !DatabaseConfigurationUtils.isValidProfileName(profileName)) {
                throw new IllegalArgumentException("Invalid PostgreSQL profile name: " + profileName);
            }
            this.currentProfile = readProfile(profileName);
            this.loadedProfileName = profileName;
            initDownloadContent();
            return;
        }

        String lastProfile = ConfigurationUtils
                .loadAppliedProfile(ConfigurationUtils.getProfileMetadataPath(confFolder, Signum.DATABASE_SUBFOLDER));
        String lastProfileName = null;

        if (lastProfile != null && !lastProfile.trim().isEmpty() && lastProfile.contains(":")) {
            String[] parts = lastProfile.split(":");
            if (parts[0].equals(DatabaseEngine.POSTGRESQL.getDisplayName())) {
                lastProfileName = parts[1];
            }
        }

        this.runningProfileName = lastProfileName;
        this.activeProfileName = lastProfileName;
        if (initialProfileName == null) {
            initialProfileName = lastProfileName;
        }

        this.currentProfile = new PostgresProfile(null);

        initUI();
        this.isInitialized = true;
        if (profileView) {
            bindProfile(readProfile(profileName));
        } else {
            loadProfileInternal(lastProfileName);
        }
    }

    /** Creates the profile-bound installer used by the profile wizard. */
    public static PostgreSQLConfigurationPanel downloadContent(String profileName) {
        return new PostgreSQLConfigurationPanel(profileName, true, false);
    }

    static PostgreSQLConfigurationPanel forProfile(String profileName) {
        return new PostgreSQLConfigurationPanel(profileName, false, true);
    }

    static PostgresProfile readProfile(String profileName) {
        Path metadata = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve(DatabaseEngine.POSTGRESQL.toString()).resolve(profileName).resolve("profile.json");
        try {
            if (Files.exists(metadata)) {
                try (var reader = Files.newBufferedReader(metadata)) {
                    return new PostgresProfile(profileName, JsonParser.parseReader(reader).getAsJsonObject());
                }
            }
            return new PostgresProfile(profileName);
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException("Cannot load PostgreSQL profile " + profileName, ex);
        }
    }

    PostgresProfile profile() {
        return currentProfile;
    }

    void bindProfile(PostgresProfile profile) {
        this.currentProfile = java.util.Objects.requireNonNull(profile, "profile");
        this.loadedProfileName = profile.getProfileName();
        this.activeProfileName = loadedProfileName;
        updateUIFromData();
    }

    private void initDownloadContent() {
        setOpaque(false);
        JPanel content = new JPanel(new MigLayout("fillx, insets 0, gap 0 5, wrap", "[grow]", ""));
        content.setOpaque(false);
        JLabel heading = new JLabel("Select PostgreSQL version");
        heading.setName("engine.versionSelectionLabel");
        content.add(heading, "growx, gaptop 5, hidemode 3");
        profileVersionLabel = heading;
        JPanel versions = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        profileVersionPanel = versions;
        versions.setOpaque(false);
        versions.setName("engine.versionSelection");
        majorVersionCombo = new JComboBox<>();
        minorVersionCombo = new JComboBox<>();
        patchVersionCombo = new JComboBox<>();
        for (JComboBox<String> combo : List.of(majorVersionCombo, minorVersionCombo, patchVersionCombo)) {
            combo.setPrototypeDisplayValue("0000");
            ConfigurationUtils.fixComponentSize(combo);
        }
        majorVersionCombo.addActionListener(e -> { updateMinorVersions(); updateDownloadSelection(); });
        minorVersionCombo.addActionListener(e -> { updatePatchVersions(); updateDownloadSelection(); });
        patchVersionCombo.addActionListener(e -> updateDownloadSelection());
        versions.add(majorVersionCombo);
        versions.add(new JLabel(" . "));
        versions.add(minorVersionCombo);
        versions.add(new JLabel(" . "));
        versions.add(patchVersionCombo);
        content.add(versions, "growx, hidemode 3");
        selectedVersionLabel = new JLabel();
        selectedVersionLabel.setName("engine.selectedVersion");
        content.add(selectedVersionLabel, "hidemode 3");
        installedVersionLabel = new JLabel();
        installedVersionLabel.setForeground(GuiColors.getFaintText());
        step1StatusIcon = new JLabel();
        JPanel status = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        status.setOpaque(false);
        status.add(installedVersionLabel);
        status.add(step1StatusIcon);
        content.add(status, "gaptop 3");
        removeDatabaseBtn = new JButton("Remove & Uninstall");
        removeDatabaseBtn.setName("engine.removeAction");
        removeDatabaseBtn.setToolTipText(
                "Remove all database binaries and data files from this profile, resetting it to a clean state.");
        removeDatabaseBtn.addActionListener(e -> removeAndUninstallDatabase());
        ConfigurationUtils.fixComponentSize(removeDatabaseBtn);
        removeDatabaseBtn.setVisible(false);
        content.add(removeDatabaseBtn, "gaptop 5");
        downloadStatusLabel = new JLabel();
        content.add(downloadStatusLabel);
        pathLabel = new JLabel("Profile Directory: " + getProfilePath(loadedProfileName).toAbsolutePath());
        pathLabel.setForeground(GuiColors.getFaintText());
        consoleTextPane = new JTextPane();
        add(content, BorderLayout.NORTH);
        JPanel pathPanel = GuiUtils.createHorizontalOverflowPanel(pathLabel);
        pathPanel.setBorder(new EmptyBorder(5, 0, 5, 0));
        add(pathPanel, BorderLayout.SOUTH);
        updateUIFromData();
        updateDownloadSelection();
        updateMajorVersions();
    }

    public void setStateChangeCallback(Runnable callback) {
        stateChangeCallback = callback;
    }

    private void notifyDownloadStateChanged() {
        if (stateChangeCallback != null) {
            stateChangeCallback.run();
        }
    }

    public boolean isEngineInstalledForProfile() {
        return currentProfile != null && currentProfile.isStep1Completed()
                && currentProfile.getInitExecutablePath() != null
                && Files.isRegularFile(currentProfile.getInitExecutablePath());
    }

    public boolean isDownloadReady() {
        return majorVersionCombo.getSelectedItem() != null && minorVersionCombo.getSelectedItem() != null
                && patchVersionCombo.getSelectedItem() != null;
    }

    public void triggerDownload() {
        if (isDownloadReady()) {
            downloadAndInstall();
        }
    }

    private void updateDownloadSelection() {
        if (selectedVersionLabel == null) {
            return;
        }
        if (!isDownloadReady()) {
            selectedVersionLabel.setText("Select a version.");
        } else if (windowsVendorSource) {
            selectedVersionLabel.setText("Selected version: " + majorVersionCombo.getSelectedItem() + "."
                    + minorVersionCombo.getSelectedItem() + " (installer revision "
                    + patchVersionCombo.getSelectedItem() + ")");
        } else {
            selectedVersionLabel.setText("Selected version: " + majorVersionCombo.getSelectedItem() + "."
                    + minorVersionCombo.getSelectedItem() + "." + patchVersionCombo.getSelectedItem());
        }
        notifyDownloadStateChanged();
    }

    private void initUI() {
        JPanel body = new JPanel(new BorderLayout());
        step1StatusIcon = new JLabel();
        step2StatusIcon = new JLabel();
        step3StatusIcon = new JLabel();
        pathLabel = new JLabel("Profile Directory: N/A");
        pathLabel.setForeground(GuiColors.getFaintText());
        isConsoleExpanded = false;

        // --- Profile Panel ---
        JPanel profilePanel = new JPanel(new MigLayout("insets 0, gap 5"));
        profilePanel.setBorder(BorderFactory.createEmptyBorder());
        profilePanel.add(new JLabel("Profile:"));
        profileComboBox = new JComboBox<>();
        profileComboBox.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXXXX");
        profilePanel.add(profileComboBox);

        newProfileBtn = new JButton("New Profile");
        newProfileBtn.setName("profileToolbar.newProfile");
        newProfileBtn.addActionListener(e -> openNewProfile());
        profilePanel.add(newProfileBtn);

        profileResetDefaultsBtn = new JButton("Reset to Defaults");
        profileResetDefaultsBtn.setName("profileToolbar.resetDefaults");
        profileResetDefaultsBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Defaults<br><br>Copies the PostgreSQL engine's built-in default instance values "
                        + "into the current editor (unsaved). Does not write the configuration file."));
        profileResetDefaultsBtn.addActionListener(e -> resetProfileToDefaults());
        profilePanel.add(profileResetDefaultsBtn);

        profileResetSavedBtn = new JButton("Reset to Saved");
        profileResetSavedBtn.setName("profileToolbar.resetSaved");
        profileResetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Discards unsaved changes, restoring the editor to the profile's "
                        + "saved (on-disk) content. Does not save."));
        profileResetSavedBtn.addActionListener(e -> resetProfileToSaved());
        profilePanel.add(profileResetSavedBtn);

        renameProfileBtn = new JButton("Rename Profile");
        renameProfileBtn.addActionListener(e -> renameProfile((String) profileComboBox.getSelectedItem()));
        profilePanel.add(renameProfileBtn);

        deleteProfileBtn = new JButton("Delete Profile");
        deleteProfileBtn.setName("profileToolbar.delete");
        deleteProfileBtn.addActionListener(e -> deleteCurrentProfile());
        profilePanel.add(deleteProfileBtn);

        reloadProfileBtn = new JButton("Reload Profile");
        reloadProfileBtn.addActionListener(e -> reloadProfile());
        profilePanel.add(reloadProfileBtn);

        refreshProfilesBtn = new JButton("Refresh Profiles List");
        refreshProfilesBtn.addActionListener(e -> refreshProfileList());
        profilePanel.add(refreshProfilesBtn);

        updateProfileButtonsUI();

        JButton helpBtn = new HelpButton();
        helpBtn.setToolTipText("Help with PostgreSQL profiles");
        helpBtn.addActionListener(e -> showProfileHelp());
        profilePanel.add(helpBtn);

        updateProfileButtonsUI();

        profileComboBox.setRenderer(
                ConfigurationUtils.createProfileComboBoxRenderer(() -> runningProfileName, () -> activeProfileName,
                        null, () -> initialProfileName, profileComboBox));
        profileComboBox.addActionListener(e -> {
            if (isInitialized)
                loadProfileInternal((String) profileComboBox.getSelectedItem());
        });

        JScrollPane profileScrollPane = new ResponsiveToolbarScrollPane(profilePanel, GuiConstants.TOOLBAR_INSETS);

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

        startDbBtn.addActionListener(
                e -> executeDbControlWorker("Starting", currentProfile::ensureInstanceRunning,
                        "Database started successfully."));
        stopDbBtn.addActionListener(
                e -> executeDbControlWorker("Stopping", currentProfile::stopInstance, "Database stopped successfully."));
        restartDbBtn.addActionListener(
                e -> executeDbControlWorker("Restarting", currentProfile::restartInstance,
                        "Database restarted successfully."));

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
        consoleWrapper.setPreferredSize(new Dimension(10, 0));

        consoleTextPane = new JTextPane();
        consoleTextPane.setEditable(false);
        consoleTextPane.setBackground(UIManager.getColor("TextArea.background"));
        consoleTextPane.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        JScrollPane consoleScroll = new JScrollPane(consoleTextPane);
        consoleScroll.setBorder(BorderFactory.createEmptyBorder());
        consoleWrapper.add(consoleScroll, BorderLayout.CENTER);

        // --- Console Input Section ---
        JPanel consoleInputPanel = new JPanel(new BorderLayout(5, 0));
        consoleInputPanel.setOpaque(false);
        consoleInputPanel.setBorder(BorderFactory.createEmptyBorder(5, 0, 5, 0));

        JPanel southContainer = new JPanel(new BorderLayout());
        southContainer.setOpaque(false);
        southContainer.add(consoleInputPanel, BorderLayout.CENTER);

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
        consoleInputField.putClientProperty("JTextField.placeholderText", "Enter SQL command for 'postgres' db...");
        ConfigurationUtils.styleInputComponent(consoleInputField);

        JButton sendCommandBtn = new JButton("Send");
        ConfigurationUtils.fixComponentSize(sendCommandBtn);

        ActionListener sendAction = e -> {
            String cmd = consoleInputField.getText().trim();
            if (!cmd.isEmpty()) {
                appendLog("> " + cmd);
                new Thread(
                        () -> currentProfile.runClientCommand(cmd, new DatabaseConfigurationUtils.ProgressListener() {
                            @Override
                            public void onProgress(String message, int progress) {
                            }

                            @Override
                            public void onLog(String line) {
                                appendLog(line);
                            }
                        })).start();
                consoleInputField.setText("");
            }
        };
        consoleInputField.addActionListener(sendAction);
        sendCommandBtn.addActionListener(sendAction);

        JPanel consoleBtnRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        consoleBtnRow.setOpaque(false);
        consoleBtnRow.add(sendCommandBtn);
        consoleBtnRow.add(new HelpButton());

        consoleInputPanel.add(commandSymbol, BorderLayout.WEST);
        consoleInputPanel.add(consoleInputField, BorderLayout.CENTER);
        consoleInputPanel.add(consoleBtnRow, BorderLayout.EAST);

        JPanel resizer = new JPanel();
        resizer.setPreferredSize(new Dimension(10, 5));
        resizer.setCursor(Cursor.getPredefinedCursor(Cursor.S_RESIZE_CURSOR));
        resizer.setOpaque(false);
        MouseAdapter resizerAdapter = new MouseAdapter() {
            private int startY, startH;

            @Override
            public void mousePressed(MouseEvent e) {
                startY = e.getYOnScreen();
                startH = consoleWrapper.getHeight();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                int newH = Math.max(50, startH + (e.getYOnScreen() - startY));
                consoleHeight = newH;
                consoleWrapper.setPreferredSize(new Dimension(consoleWrapper.getWidth(), newH));
                dbControlPanel.revalidate();
            }
        };
        resizer.addMouseListener(resizerAdapter);
        resizer.addMouseMotionListener(resizerAdapter);

        southContainer.add(resizer, BorderLayout.SOUTH);
        consoleWrapper.add(southContainer, BorderLayout.SOUTH);
        dbControlPanel.add(consoleWrapper, "growx, h pref!, hidemode 3");

        // --- Search Panel ---
        JPanel searchPanel = new JPanel(new MigLayout("insets 5 10 5 5, fillx", "[][grow]", "[]"));
        searchPanel.add(new JLabel("Search:"));
        JTextField searchField = ConfigurationUtils.createSearchField("Type to filter properties...");
        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                if (isInitialized)
                    filterProperties(searchField.getText());
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                if (isInitialized)
                    filterProperties(searchField.getText());
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                if (isInitialized)
                    filterProperties(searchField.getText());
            }
        });
        searchPanel.add(searchField, "growx");

        // North panel structure matching MariaDBProfilePanel exactly:
        // northTopPanel contains dbControlPanel (NORTH) + profileScrollPane (CENTER)
        // northPanel contains northTopPanel (NORTH) + searchPanel (SOUTH)
        JPanel northTopPanel = new JPanel(new BorderLayout());
        northTopPanel.add(dbControlPanel, BorderLayout.NORTH);
        northTopPanel.add(profileScrollPane, BorderLayout.CENTER);

        JPanel northPanel = new JPanel(new BorderLayout());
        northPanel.add(northTopPanel, BorderLayout.NORTH);
        northPanel.add(searchPanel, BorderLayout.SOUTH);
        if (profileView) {
            // Per-profile (tab) action toolbar — the node/profile/configuration
            // pattern. Only the ACTION buttons are shown here (the profile
            // SELECTOR is deliberately omitted: each tab shows one profile and
            // the tab container drives switching).
            body.add(buildProfileViewNorth(), BorderLayout.NORTH);
        } else {
            body.add(northPanel, BorderLayout.NORTH);
        }

        // --- Settings Panel ---
        allPropertyRows.clear();
        JPanel dbSettingsPanel = new JPanel(new MigLayout(
                profileView ? "fillx, insets 0, gap 10" : "fillx, insets 10, gap 10", "[][grow]", ""));
        dbSettingsPanel.setOpaque(false);

        // Step 1: Download
        if (!profileView) {
            addSectionHeader(dbSettingsPanel, "Step 1: Download and Install Database Engine", step1StatusIcon, true);
        }
        JPanel step1ContentPanel = new JPanel(new MigLayout(
                profileView ? "fillx, insets 10, gap 5, hidemode 3" : "fillx, insets 0 25 0 0, gap 5",
                "[][grow]", ""));
        step1ContentPanel.setOpaque(false);
        populateStep1Content(step1ContentPanel);
        if (profileView) {
            dbSettingsPanel.add(profileSection("Engine & Installation", step1ContentPanel), "span, growx, wrap");
        } else {
            dbSettingsPanel.add(step1ContentPanel, "span, growx, wrap");
        }

        // Step 2: Initialize
        if (!profileView) {
            addSectionHeader(dbSettingsPanel, "Step 2: Initialize Database Engine", step2StatusIcon, false);
        }
        step2ContentPanel = new JPanel(new MigLayout(
                profileView ? "fillx, insets 10, gap 5, hidemode 3" : "fillx, insets 0 25 0 0, gap 5, hidemode 3",
                ConfigurationUtils.PROPERTY_PANEL_COLUMNS));
        step2ContentPanel.setOpaque(false);
        if (profileView) {
            profileInstanceSection = profileSection("Instance", step2ContentPanel);
            dbSettingsPanel.add(profileInstanceSection, "span, growx, wrap");
        } else {
            dbSettingsPanel.add(step2ContentPanel, "span, growx, wrap, hidemode 3");
        }

        // Step 3: Users/DBs
        if (!profileView) {
            addSectionHeader(dbSettingsPanel, "Step 3: Configure Database and Users", step3StatusIcon, false);
        }
        step3ContentPanel = new JPanel(new MigLayout(
                profileView ? "fillx, insets 10, gap 5, hidemode 3" : "fillx, insets 0 25 0 0, gap 5, hidemode 3",
                ConfigurationUtils.PROPERTY_PANEL_COLUMNS));
        step3ContentPanel.setOpaque(false);
        if (profileView) {
            profileDatabaseSection = profileSection("Databases", step3ContentPanel);
            dbSettingsPanel.add(profileDatabaseSection, "span, growx, wrap");
            step4ContentPanel = new JPanel(new MigLayout("fillx, insets 10, gap 5, hidemode 3",
                    ConfigurationUtils.PROPERTY_PANEL_COLUMNS));
            step4ContentPanel.setOpaque(false);
            profileUsersSection = profileSection("Users & Grants", step4ContentPanel);
            dbSettingsPanel.add(profileUsersSection, "span, growx, wrap");
        } else {
            dbSettingsPanel.add(step3ContentPanel, "span, growx, wrap, hidemode 3");
        }

        // --- Content Container (CardLayout) ---
        contentCardLayout = new CardLayout();
        contentContainer = new JPanel(contentCardLayout);

        contentContainer.add(GuiUtils.createVerticalScrollPanel(dbSettingsPanel), "SETTINGS");

        searchResultsPanel = new JPanel(new MigLayout("fillx, insets 10, gap 5",
                ConfigurationUtils.PROPERTY_PANEL_COLUMNS));
        contentContainer.add(GuiUtils.createVerticalScrollPanel(searchResultsPanel), "SEARCH");

        body.add(contentContainer, BorderLayout.CENTER);

        // Bottom
        JPanel bottom = new JPanel(new BorderLayout(10, 0));
        bottom.setBorder(new EmptyBorder(5, 10, 5, 5));
        bottom.add(ConfigurationUtils.createLegendPanel(this), BorderLayout.NORTH);
        bottom.add(pathLabel, BorderLayout.CENTER);
        if (profileView) {
            step1ContentPanel.add(pathLabel, "span, growx, wrap");
        } else {
            body.add(bottom, BorderLayout.SOUTH);
        }

        add(body, BorderLayout.CENTER);

        refreshProfileList();
    }

    private JLabel instanceStatusLabel;
    private HelpButton instanceHelp;

    private JPanel profileSection(String title, JPanel content) {
        JPanel section = new JPanel(new BorderLayout());
        section.setOpaque(false);
        section.setName("configuration." + title);
        section.setBorder(new javax.swing.border.TitledBorder(
                BorderFactory.createLineBorder(GuiColors.getSeparator()), title,
                javax.swing.border.TitledBorder.LEFT, javax.swing.border.TitledBorder.TOP,
                new Font(Font.SANS_SERIF, Font.BOLD, 12), GuiColors.getButtonIcon()));
        section.add(content, BorderLayout.CENTER);
        HelpButton help = new HelpButton();
        help.setToolTipText(title + " information");
        help.addActionListener(event -> {
            String description = switch (title) {
                case "Engine & Installation" -> "Install or remove the portable PostgreSQL server for this profile.";
                case "Instance" -> "Configure the PostgreSQL instance and initialize its data directory.";
                case "Databases" -> "Manage the databases associated with this profile.";
                case "Users & Grants" -> "Manage profile users and their database-level privileges.";
                default -> throw new IllegalArgumentException("Unknown section: " + title);
            };
            JPanel details = HelpDialog.profileContent(title, description);
            if ("Engine & Installation".equals(title)) {
                HelpDialog.addSubsection(details, "Remove & Uninstall");
                details.add(HelpDialog.paragraph("Removes the server binaries and data directory after confirmation."));
            } else if ("Instance".equals(title)) {
                HelpDialog.addSubsection(details, "Initialize Database");
                details.add(HelpDialog.paragraph(
                        "Creates a new data directory using the displayed port and administrator credentials."));
            } else if ("Users & Grants".equals(title)) {
                HelpDialog.addSubsection(details, "Privileges");
                details.add(HelpDialog.paragraph(
                        "CONNECT, CREATE and TEMPORARY are database privileges, not table-level permissions."));
            }
            HelpDialog.show(help, title, details);
        });
        if ("Instance".equals(title)) {
            instanceHelp = help;
            return section;
        }
        JPanel helpRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        helpRow.setOpaque(false);
        helpRow.add(help);
        section.add(helpRow, BorderLayout.SOUTH);
        return section;
    }

    private JComponent createProfileSearch() {
        SearchMatchPanel search = new SearchMatchPanel("Search visible property names and values. Passwords are never searched.");
        profileSearchPanel = search;
        search.setSearchNavigationListener(this::navigateProfileSearch);
        search.setEnterListener(() -> navigateProfileSearch(true));
        search.setSearchTextListener(text -> {
            if (isInitialized) {
                applyProfileSearch(true);
                applyEmbeddedFilter();
            }
        });
        CheckboxGroupPanel filter = new CheckboxGroupPanel("Show values");
        showUnsavedValues = filter.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        showSavedValues = filter.addCheckbox("Saved", GuiColors.getSaved(), true);
        filter.setChangeListener(button -> applyProfileValueFilter());
        HelpButton help = new HelpButton();
        help.setToolTipText("Show values information");
        help.addActionListener(e -> HelpDialog.showValues(help, "Choose which configuration values to show.",
                List.of(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved", "The value has pending changes."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved", "The value matches its saved state."))));
        filter.add(help);
        JPanel row = ConfigurationUtils.compactSearchFilterRow(filter, search);
        JScrollPane scroll = new ResponsiveToolbarScrollPane(row, new Insets(0, 0, 0, 5), false);
        scroll.setBorder(new EmptyBorder(4, 0, 4, 0));
        return scroll;
    }

    /**
     * Builds the per-profile (tab) NORTH area: the six-action profile toolbar
     * (New, Reset to Defaults, Reset to Saved, Reload, Delete, Help — the
     * node/profile/configuration pattern) above the search row. The profile
     * SELECTOR is intentionally omitted: each tab shows one profile and the tab
     * container drives switching. New and Delete are driven by the host
     * ({@link #profileHost}); the rest act on this profile's editor.
     *
     * @return the NORTH component for the profile (tab) view
     */
    private JComponent buildProfileViewNorth() {
        JPanel row = ConfigurationUtils.createProfileToolbarRow();

        JButton newBtn = new JButton();
        newBtn.setName("profileToolbar.newProfile");
        newBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "New Profile<br><br>Creates a new PostgreSQL profile via the setup wizard "
                        + "(engine install + optional database setup)."));
        newBtn.addActionListener(e -> openNewProfile());
        row.add(newBtn);

        JButton resetDefaultsBtn = new JButton();
        resetDefaultsBtn.setName("profileToolbar.resetDefaults");
        resetDefaultsBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Defaults<br><br>Copies the PostgreSQL engine's built-in default instance values "
                        + "into the current editor (unsaved). Does not write the configuration file."));
        resetDefaultsBtn.addActionListener(e -> resetProfileToDefaults());
        row.add(resetDefaultsBtn);

        JButton resetSavedBtn = new JButton();
        resetSavedBtn.setName("profileToolbar.resetSaved");
        resetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Discards unsaved changes, restoring the editor to the profile's "
                        + "saved (on-disk) content. Does not save."));
        resetSavedBtn.addActionListener(e -> resetProfileToSaved());
        row.add(resetSavedBtn);

        JButton reloadBtn = new JButton();
        reloadBtn.setName("profileToolbar.reload");
        reloadBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reload Configuration<br><br>Re-reads this profile from disk (e.g. after external edits). "
                        + "Unsaved changes in the editor are discarded."));
        reloadBtn.addActionListener(e -> reloadProfile());
        row.add(reloadBtn);

        JButton deleteBtn = new JButton();
        deleteBtn.setName("profileToolbar.delete");
        deleteBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Delete Profile<br><br>Permanently deletes this PostgreSQL profile. If the instance is running "
                        + "it is stopped first, the profile directory is removed and the tab closed."));
        deleteBtn.addActionListener(e -> deleteCurrentProfile());
        row.add(deleteBtn);

        // New / Reset to Defaults / Reload / Delete use the shared profile-action
        // icon catalog; Reset to Saved and Help are styled explicitly (the disk glyph
        // in the saved color, the question-circle glyph in the button color).
        ConfigurationUtils.configureProfileToolbar(newBtn, null, null, null, deleteBtn, reloadBtn, null, resetDefaultsBtn,
                null, null);
        ConfigurationUtils.styleProfileIconButton(resetSavedBtn, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());

        JButton helpBtn = new JButton();
        helpBtn.setName("profileToolbar.help");
        helpBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Help<br><br>Explains PostgreSQL profiles and the actions available in this toolbar."));
        helpBtn.addActionListener(e -> showProfileHelp());
        ConfigurationUtils.styleProfileIconButton(helpBtn, FontAwesome.QUESTION_CIRCLE, GuiColors.getButtonIcon(),
                GuiConstants.getToolBarIconSize());
        row.add(helpBtn);

        JScrollPane toolbarScroll = ConfigurationUtils.wrapProfileToolbarRow(row);
        JPanel north = new JPanel(new BorderLayout(0, 0));
        north.setOpaque(false);
        north.add(toolbarScroll, BorderLayout.NORTH);
        north.add(createProfileSearch(), BorderLayout.CENTER);
        return north;
    }

    private static final class SearchHit {
        final application.utils.gui.SearchMatchLabel label;
        final javax.swing.text.JTextComponent field;
        final int start;
        final int length;
        Object highlight;

        SearchHit(application.utils.gui.SearchMatchLabel label, javax.swing.text.JTextComponent field, int start,
                int length) {
            this.label = label;
            this.field = field;
            this.start = start;
            this.length = length;
        }
    }

    private SearchMatchPanel profileSearchPanel;
    private final List<SearchHit> searchHits = new ArrayList<>();
    private int activeSearchHit = -1;

    private void clearProfileSearchHighlights() {
        for (SearchHit hit : searchHits) {
            if (hit.highlight != null) {
                hit.field.getHighlighter().removeHighlight(hit.highlight);
            }
            if (hit.label != null) {
                hit.label.clearHighlightBands();
            }
        }
        searchHits.clear();
        activeSearchHit = -1;
    }

    /** Searches visible property labels and non-sensitive values in place; passwords are never matched. */
    private void applyProfileSearch(boolean scroll) {
        if (!profileView || profileSearchPanel == null) {
            return;
        }
        clearProfileSearchHighlights();
        String query = profileSearchPanel.getSearchText().trim().toLowerCase();
        if (!query.isEmpty()) {
            for (PropertyRow row : allPropertyRows) {
                if (row.label == null || !row.label.isVisible()) {
                    continue;
                }
                if (row.label instanceof application.utils.gui.SearchMatchLabel label) {
                    collectHits(label, null, label.getText(), query);
                }
                if (row.input instanceof javax.swing.text.JTextComponent field && !(field instanceof JPasswordField)
                        && row.input.isVisible()) {
                    collectHits(null, field, field.getText(), query);
                }
            }
            activeSearchHit = searchHits.isEmpty() ? -1 : 0;
            paintSearchHits();
        }
        profileSearchPanel.setChevronsVisible(!searchHits.isEmpty());
        profileSearchPanel.setMatchIndicatorText(
                searchHits.isEmpty() ? "" : (activeSearchHit + 1) + "/" + searchHits.size());
        if (scroll) {
            showActiveSearchHit();
        }
    }

    private void collectHits(application.utils.gui.SearchMatchLabel label, javax.swing.text.JTextComponent field,
            String text, String query) {
        String lower = text.toLowerCase();
        for (int i = lower.indexOf(query); i >= 0; i = lower.indexOf(query, i + query.length())) {
            searchHits.add(new SearchHit(label, field, i, query.length()));
        }
    }

    private void paintSearchHits() {
        Map<application.utils.gui.SearchMatchLabel, List<application.utils.gui.SearchMatchLabel.HighlightBand>> bands =
                new HashMap<>();
        for (int i = 0; i < searchHits.size(); i++) {
            SearchHit hit = searchHits.get(i);
            boolean active = i == activeSearchHit;
            if (hit.label != null) {
                bands.computeIfAbsent(hit.label, k -> new ArrayList<>())
                        .add(new application.utils.gui.SearchMatchLabel.HighlightBand(hit.start, hit.length,
                                active ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch()));
            } else if (hit.field.getHighlighter() instanceof javax.swing.text.DefaultHighlighter highlighter) {
                try {
                    if (hit.highlight != null) {
                        highlighter.removeHighlight(hit.highlight);
                    }
                    hit.highlight = highlighter.addHighlight(hit.start, hit.start + hit.length,
                            active ? application.utils.gui.SearchValueHighlight.PAINTER_ACTIVE
                                    : application.utils.gui.SearchValueHighlight.PAINTER);
                } catch (javax.swing.text.BadLocationException ex) {
                    hit.highlight = null;
                }
            }
        }
        bands.forEach((label, list) -> label.setHighlightBands(list));
    }

    private void navigateProfileSearch(boolean next) {
        if (searchHits.isEmpty()) {
            return;
        }
        int count = searchHits.size();
        activeSearchHit = next ? (activeSearchHit + 1) % count : (activeSearchHit - 1 + count) % count;
        paintSearchHits();
        profileSearchPanel.setMatchIndicatorText((activeSearchHit + 1) + "/" + count);
        showActiveSearchHit();
    }

    private void showActiveSearchHit() {
        if (activeSearchHit < 0) {
            return;
        }
        SearchHit hit = searchHits.get(activeSearchHit);
        JComponent target = hit.label != null ? hit.label : hit.field;
        target.scrollRectToVisible(new java.awt.Rectangle(0, 0, target.getWidth(), target.getHeight()));
    }

    private void applyProfileValueFilter() {
        if (!profileView || showUnsavedValues == null || currentProfile == null) {
            return;
        }
        for (PropertyRow row : allPropertyRows) {
            if (row.propertyKey == null || row.input == null) {
                continue;
            }
            Supplier<String> supplier = valueSuppliers.get(row.propertyKey);
            boolean unsaved = supplier != null && !supplier.get().equals(getProfileValue(row.propertyKey));
            boolean visible = unsaved ? showUnsavedValues.isSelected() : showSavedValues.isSelected();
            row.label.setVisible(visible);
            row.input.setVisible(visible);
            if (row.help != null) {
                row.help.setVisible(visible);
            }
        }
        updateInstanceButtonStates();
        applyEmbeddedFilter();
        revalidate();
        repaint();
        applyProfileSearch(false);
    }

    private void populateStep1Content(JPanel panel) {
        installedVersionLabel = new JLabel("No PostgreSQL version installed.");
        installedVersionLabel.setForeground(GuiColors.getFaintText());
        if (profileView) {
            panel.add(installedVersionLabel, "span, split 2");
            panel.add(step1StatusIcon, "wrap, gapbottom 5");
        } else {
            panel.add(installedVersionLabel, "span, wrap, gapbottom 5");
        }

        profileVersionLabel = new JLabel("Version:");
        panel.add(profileVersionLabel, "split 2, gaptop 5, hidemode 3");
        JPanel vPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        profileVersionPanel = vPanel;
        vPanel.setOpaque(false);

        majorVersionCombo = new JComboBox<>();
        minorVersionCombo = new JComboBox<>();
        patchVersionCombo = new JComboBox<>();
        ConfigurationUtils.fixComponentSize(majorVersionCombo);
        ConfigurationUtils.fixComponentSize(minorVersionCombo);
        ConfigurationUtils.fixComponentSize(patchVersionCombo);

        majorVersionCombo.addActionListener(e -> updateMinorVersions());
        minorVersionCombo.addActionListener(e -> updatePatchVersions());

        vPanel.add(majorVersionCombo);
        vPanel.add(new JLabel("."));
        vPanel.add(minorVersionCombo);
        vPanel.add(new JLabel("."));
        vPanel.add(patchVersionCombo);
        panel.add(vPanel, "growx, height pref!, wrap, gaptop 5, hidemode 3");

        downloadDatabaseBtn = new JButton("Download & Install");
        downloadDatabaseBtn.addActionListener(e -> downloadAndInstall());
        ConfigurationUtils.fixComponentSize(downloadDatabaseBtn);

        removeDatabaseBtn = new JButton("Remove & Uninstall");
        removeDatabaseBtn.addActionListener(e -> removeAndUninstallDatabase());
        ConfigurationUtils.fixComponentSize(removeDatabaseBtn);

        panel.add(downloadDatabaseBtn, "split 2, gapleft 5, hidemode 3");
        panel.add(removeDatabaseBtn, "wrap, hidemode 3");

        downloadStatusLabel = new JLabel("");
        downloadStatusLabel.setForeground(GuiColors.getFaintText());
        panel.add(downloadStatusLabel, "span, wrap");

        updateMajorVersions();
    }

    private String downloadedVersionText() {
        StringBuilder text = new StringBuilder("Downloaded PostgreSQL version: ")
                .append(currentProfile.getInstalledVersion());
        String os = currentProfile.getDownloadedOs();
        String arch = currentProfile.getDownloadedArch();
        if (os != null && !os.isBlank()) {
            text.append(' ').append(os);
        }
        if (arch != null && !arch.isBlank()) {
            text.append(' ').append(arch);
        }
        return text.toString();
    }

    @Override
    public void updateUIFromData() {
        if (currentProfile == null)
            return;
        if (downloadOnly) {
            boolean installed = isEngineInstalledForProfile();
            installedVersionLabel.setText(installed
                    ? downloadedVersionText()
                    : "No PostgreSQL version installed for this profile.");
            installedVersionLabel.setForeground(installed ? GuiColors.getSaved() : GuiColors.getFaintText());
            setStepStatus(step1StatusIcon, installed);
            profileVersionLabel.setVisible(!installed);
            profileVersionPanel.setVisible(!installed);
            selectedVersionLabel.setVisible(!installed);
            removeDatabaseBtn.setVisible(installed);
            revalidate();
            repaint();
            notifyDownloadStateChanged();
            return;
        }
        refreshStep2();
        refreshStep3();

        for (Map.Entry<String, JComponent> entry : propertyComponents.entrySet()) {
            String key = entry.getKey();
            JComponent comp = entry.getValue();
            String val = getProfileValue(key);
            if (comp instanceof JComboBox)
                ((JComboBox<?>) comp).setSelectedItem(val);
            else if (comp instanceof javax.swing.text.JTextComponent)
                ((javax.swing.text.JTextComponent) comp).setText(val);
            updateColor(comp, key);
        }

        boolean installed = currentProfile.isStep1Completed();
        installedVersionLabel.setText(installed
                ? "Installed PostgreSQL version: " + currentProfile.getInstalledVersion()
                : "No PostgreSQL version installed for this profile.");
        installedVersionLabel.setForeground(installed ? GuiColors.getSaved() : GuiColors.getFaintText());
        if (profileView) {
            profileVersionLabel.setVisible(!installed);
            profileVersionPanel.setVisible(!installed);
            downloadDatabaseBtn.setVisible(!installed);
            removeDatabaseBtn.setVisible(installed);
        }

        pathLabel.setText("Profile Directory: "
                + (loadedProfileName != null ? getProfilePath(loadedProfileName).toAbsolutePath().toString()
                        : "N/A"));

        boolean s1 = currentProfile.isStep1Completed();
        boolean s2 = s1 && currentProfile.isStep2Completed();
        boolean s3 = s2 && currentProfile.isStep3Completed();

        setStepStatus(step1StatusIcon, profileView && !s1 ? null : s1);
        setStepStatus(step2StatusIcon, s1 ? s2 : null);
        setStepStatus(step3StatusIcon, s2 ? s3 : null);

        if (step2HeaderLabel != null)
            step2HeaderLabel.setVisible(s1);
        if (step2ContentPanel != null && !profileView)
            step2ContentPanel.setVisible(s1);
        if (step3HeaderLabel != null)
            step3HeaderLabel.setVisible(s2);
        if (step3ContentPanel != null && !profileView)
            step3ContentPanel.setVisible(s2);

        if (profileView) {
            setSectionEnabled(step2ContentPanel, s1);
            // Embedded steps manage their own control states; they exist only when initialized.
            if (!s2) {
                setSectionEnabled(step3ContentPanel, false);
                setSectionEnabled(step4ContentPanel, false);
            }
            applyProfileValueFilter();
        }
        updateProfileButtonStates();
    }

    private static void setSectionEnabled(Component component, boolean enabled) {
        component.setEnabled(enabled);
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                setSectionEnabled(child, enabled);
            }
        }
    }

    private String getProfileValue(String key) {
        if (currentProfile == null)
            return "";
        switch (key) {
            case "adminUsername":
                return currentProfile.getAdminUsername();
            case "adminPassword":
                return currentProfile.getAdminPassword();
            default:
                return currentProfile.getConfiguration().getOrDefault(key, "");
        }
    }

    private void refreshStep2() {
        if (step2ContentPanel == null || currentProfile == null)
            return;
        step2ContentPanel.removeAll();
        allPropertyRows.removeIf(row -> row.originalParent == step2ContentPanel);

        JPanel toolbar = null;
        if (profileView) {
            toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
            toolbar.setOpaque(false);
            resetDefaultsBtn = new JButton();
            resetDefaultsBtn.setName("initialization.resetDefaults");
            ConfigurationUtils.configureProfileToolbar(null, null, null, null, null, null, null,
                    resetDefaultsBtn, null, null);
            resetDefaultsBtn.setToolTipText("Reset displayed parameters with known defaults (does not save)");
            resetDefaultsBtn.addActionListener(event -> {
                for (PropertyRow row : allPropertyRows) {
                    String defaultValue = INSTANCE_DEFAULTS.get(row.propertyKey);
                    if (row.originalParent == step2ContentPanel && defaultValue != null
                            && row.input instanceof javax.swing.text.JTextComponent field
                            && row.input.isVisible() && field.isEditable()) {
                        field.setText(defaultValue);
                    }
                }
            });
            toolbar.add(resetDefaultsBtn);
            resetInstanceBtn = new JButton();
            resetInstanceBtn.setName("initialization.resetSaved");
            ConfigurationUtils.styleProfileIconButton(resetInstanceBtn, FontAwesome.HDD_O, GuiColors.getSaved(),
                    GuiConstants.getToolBarIconSize());
            resetInstanceBtn.setToolTipText("Reset instance fields to their saved values");
            resetInstanceBtn.addActionListener(event -> {
                for (PropertyRow row : allPropertyRows) {
                    if (row.originalParent == step2ContentPanel && row.propertyKey != null
                            && row.input instanceof javax.swing.text.JTextComponent field && row.input.isVisible()) {
                        field.setText(getProfileValue(row.propertyKey));
                    }
                }
            });
            toolbar.add(resetInstanceBtn);
            step2ContentPanel.add(toolbar, "span, growx, wrap");
        }
        for (String key : currentProfile.getVisibleProperties()) {
            addProperty(step2ContentPanel, key, key);
        }
        if (!currentProfile.isStep2Completed()) {
            addProperty(step2ContentPanel, "adminUsername", "Admin Username");
            addPasswordProperty(step2ContentPanel, "adminPassword", "Admin Password");
        }
        addQuickAddSection(step2ContentPanel);

        JPanel actions = new JPanel(new MigLayout("fillx, insets 0, gap 5, wrap"));
        actions.setOpaque(false);
        JPanel actionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        actionRow.setOpaque(false);
        if (profileView) {
            instanceStatusLabel = new JLabel(currentProfile.isStep2Completed()
                ? "PostgreSQL instance initialized." : "PostgreSQL instance not initialized.");
            instanceStatusLabel.setForeground(GuiColors.getFaintText());
            JPanel statusRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
            statusRow.setOpaque(false);
            statusRow.add(instanceStatusLabel);
            statusRow.add(step2StatusIcon);
            actions.add(statusRow, "growx");
        }
        initializeDatabaseBtn = new JButton("Initialize Database");
        initializeDatabaseBtn.addActionListener(e -> initializeDB());
        if (profileView) {
            initializeDatabaseBtn.setVisible(!currentProfile.isStep2Completed());
        }
        actionRow.add(initializeDatabaseBtn);
        if (profileView && instanceHelp != null) {
            actionRow.add(instanceHelp);
        }
        actions.add(actionRow, "growx");

        updateConfigFileBtn = new JButton("Save all to postgresql.conf"); // Renamed as per request
        if (profileView) {
            updateConfigFileBtn.setText("");
            updateConfigFileBtn.setName("initialization.saveDisplayed");
            updateConfigFileBtn.setToolTipText("Save modified parameters to postgresql.conf");
            ConfigurationUtils.configureProfileToolbar(null, updateConfigFileBtn, null, null, null, null, null,
                    null, null, null);
        }
        updateConfigFileBtn.addActionListener(e -> updateConfigFile());
        updateConfigFileBtn.setVisible(profileView || currentProfile.isStep2Completed());
        (profileView ? toolbar : actionRow).add(updateConfigFileBtn);

        openConfigFileBtn = new JButton("Open config");
        if (profileView) {
            openConfigFileBtn.setText("");
            openConfigFileBtn.setName("initialization.openConfig");
            openConfigFileBtn.setToolTipText("Open postgresql.conf");
            ConfigurationUtils.styleProfileIconButton(openConfigFileBtn, FontAwesome.FOLDER_OPEN,
                    GuiColors.getButtonIcon(), GuiConstants.getToolBarIconSize());
        }
        openConfigFileBtn.setVisible(profileView || currentProfile.isStep2Completed());
        openConfigFileBtn.addActionListener(e -> {
            try {
                Desktop.getDesktop().open(PathUtils.resolvePath(currentProfile.getConfigFilePath()).toFile());
            } catch (Exception ex) {
                logger.warn("Cannot open PostgreSQL configuration", ex);
                JOptionPane.showMessageDialog(this, "Cannot open the PostgreSQL configuration: " + ex.getMessage(),
                        "Open configuration", JOptionPane.ERROR_MESSAGE);
            }
        });
        (profileView ? toolbar : actionRow).add(openConfigFileBtn);
        if (profileView) {
            HelpButton toolbarHelp = new HelpButton();
            toolbarHelp.setToolTipText("Instance editor help");
            toolbarHelp.addActionListener(e -> HelpDialog.show(toolbarHelp, "PostgreSQL instance",
                    HelpDialog.profileContent("Instance",
                            "Unsaved values differ from postgresql.conf; Saved values match it. The icon actions "
                                    + "reset displayed values to the saved state, save them to postgresql.conf or "
                                    + "open the file. Resetting does not save. Saving is available once the instance "
                                    + "is initialized.")));
            toolbar.add(toolbarHelp);
        }
        if (profileView) {
            actions.add(buildAutoLifecycleRow(), "growx, gaptop 5");
        }
        step2ContentPanel.add(actions, "span, growx, wrap, gaptop 5");

        step2ContentPanel.revalidate();
        step2ContentPanel.repaint();
    }

    private PostgresDatabasesStep embeddedDatabasesStep;
    private PostgresUsersStep embeddedUsersStep;
    private WizardContext embeddedContext;
    private String embeddedProfileName;

    /**
     * The auto start/stop row of the Instance section (profile view). These flags
     * are the single source of truth for the application-managed lifecycle of this
     * database instance and are persisted directly to the profile's metadata file;
     * the Node Configuration panel edits the same flags for the linked profile.
     */
    private JPanel buildAutoLifecycleRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        row.setOpaque(false);
        JCheckBox autoStart = new JCheckBox("Auto-start with the application");
        JCheckBox autoStop = new JCheckBox("Auto-stop on shutdown");
        autoStart.setName("instance.autoStartCheck");
        autoStop.setName("instance.autoStopCheck");
        autoStart.setSelected(currentProfile.isAutoStart());
        autoStop.setSelected(currentProfile.isAutoStop());
        autoStart.setToolTipText("When checked, the application starts this PostgreSQL instance when it launches.");
        autoStop.setToolTipText("When checked, the application stops this PostgreSQL instance when it shuts down.");
        autoStart.addActionListener(e -> persistAutoLifecycle(autoStart, autoStop));
        autoStop.addActionListener(e -> persistAutoLifecycle(autoStart, autoStop));
        row.add(autoStart);
        row.add(autoStop);
        return row;
    }

    /** Persists the current auto start/stop state to the profile metadata. */
    private void persistAutoLifecycle(JCheckBox autoStart, JCheckBox autoStop) {
        try {
            currentProfile.setAutoStartAndStop(autoStart.isSelected(), autoStop.isSelected());
        } catch (Exception e) {
            logger.warn("Could not save auto start/stop for PostgreSQL profile '{}': {}",
                    currentProfile.getProfileName(), e.getMessage());
        }
    }

    /**
     * Profile view: the install wizard's own Databases and Users steps (SSOT) are embedded
     * once the instance is initialized, bound to the saved profile in attach mode so existing
     * databases and users show as saved. Before initialization only a hint is shown.
     */
    private void refreshEmbeddedProfileSteps() {
        boolean initialized = currentProfile.isStep2Completed();
        allPropertyRows.removeIf(row -> row.originalParent == step3ContentPanel
                || row.originalParent == step4ContentPanel);
        step3ContentPanel.removeAll();
        step4ContentPanel.removeAll();
        if (embeddedDatabasesStep == null || embeddedAttached != initialized
                || !java.util.Objects.equals(embeddedProfileName, currentProfile.getProfileName())) {
            bindEmbeddedSteps(initialized);
        }
        step3ContentPanel.setLayout(new MigLayout("fillx, insets 10, gap 5, hidemode 3", "[grow]"));
        step4ContentPanel.setLayout(new MigLayout("fillx, insets 10, gap 5, hidemode 3", "[grow]"));
        step3ContentPanel.add(embeddedDatabasesStep.getPanel(), "growx, wrap");
        if (initialized) {
            addProperty(step4ContentPanel, "adminUsername", "Admin Username");
            addPasswordProperty(step4ContentPanel, "adminPassword", "Admin Password");
        }
        step4ContentPanel.add(embeddedUsersStep.getPanel(), "span, growx, wrap");
        if (!initialized) {
            // Visible but inert until the instance exists (same as the MariaDB sections).
            setSectionEnabled(step3ContentPanel, false);
            setSectionEnabled(step4ContentPanel, false);
        }
        repaintSteps();
    }

    private boolean embeddedAttached;

    private void bindEmbeddedSteps(boolean attach) {
        embeddedAttached = attach;
        embeddedProfileName = currentProfile.getProfileName();
        embeddedContext = new WizardContext();
        embeddedContext.setName(embeddedProfileName);
        embeddedContext.setAttachToExistingProfile(attach);
        embeddedContext.setAdminUsername(currentProfile.getAdminUsername());
        embeddedContext.setAdminPassword(currentProfile.getAdminPassword());
        List<WizardContext.DatabaseDraft> databases = new ArrayList<>();
        if (attach) {
            for (PostgresProfile.DatabaseInfo database : currentProfile.getCreatedDatabases()) {
                databases.add(new WizardContext.DatabaseDraft(database.name, ""));
            }
        }
        embeddedContext.setDatabasesDraft(databases);
        embeddedDatabasesStep = new PostgresDatabasesStep();
        embeddedDatabasesStep.hideEmbeddedHeading();
        embeddedDatabasesStep.onEnter(embeddedContext);
        embeddedUsersStep = new PostgresUsersStep();
        embeddedUsersStep.hideEmbeddedHeading();
        embeddedUsersStep.onEnter(embeddedContext);
        applyEmbeddedFilter();
    }

    private void applyEmbeddedFilter() {
        if (embeddedDatabasesStep == null) {
            return;
        }
        String text = profileSearchPanel == null ? "" : profileSearchPanel.getSearchField().getText();
        boolean unsaved = showUnsavedValues == null || showUnsavedValues.isSelected();
        boolean saved = showSavedValues == null || showSavedValues.isSelected();
        embeddedDatabasesStep.setExternalFilter(text, unsaved, saved);
        embeddedUsersStep.setExternalFilter(text, unsaved, saved);
    }

    private void repaintSteps() {
        for (JPanel section : List.of(step3ContentPanel, step4ContentPanel)) {
            section.revalidate();
            section.repaint();
        }
    }

    private void refreshStep3() {
        if (step3ContentPanel == null || currentProfile == null)
            return;
        if (profileView) {
            refreshEmbeddedProfileSteps();
            return;
        }
        step3ContentPanel.removeAll();
        JPanel userContent = step3ContentPanel;
        allPropertyRows.removeIf(row -> row.originalParent == step3ContentPanel
                || row.originalParent == step4ContentPanel);

        // Admin section
        if (currentProfile.isStep2Completed()) {
            addSectionHeader(userContent, "Admin Credentials", null, false);
            addProperty(userContent, "adminUsername", "Admin Username");
            addPasswordProperty(userContent, "adminPassword", "Admin Password");
        }

        // DB list
        addSectionHeader(step3ContentPanel, "Created Databases", null, false);
        dbListPanel = new JPanel(new MigLayout("fillx, insets 0, gap 5", "[][grow][][]"));
        dbListPanel.setOpaque(false);
        updateDatabaseListUI();
        step3ContentPanel.add(dbListPanel, "span, growx, wrap, gaptop 10");

        JPanel addDbPanel = new JPanel(new MigLayout("insets 0, gap 5",
                "[]" + GuiConstants.KEY_VALUE_GAP + "[grow][]"));
        addDbPanel.setOpaque(false);
        JTextField dbNameF = createStyledTextField("signum");
        JButton addDbBtn = new JButton("ADD");
        addDbBtn.addActionListener(e -> {
            String name = dbNameF.getText().trim();
            if (!name.isEmpty()) {
                try {
                    currentProfile.addCreatedDatabase(
                            PostgresSqlIdentifiers.requireDatabaseName(name), "", "");
                    updateUIFromData();
                } catch (IllegalArgumentException ex) {
                    JOptionPane.showMessageDialog(this, ex.getMessage(), "Invalid database name",
                            JOptionPane.WARNING_MESSAGE);
                } catch (Exception ex) {
                    logger.error("Add DB fail", ex);
                }
            }
        });
        addDbPanel.add(new JLabel("New Database:"));
        addDbPanel.add(dbNameF, "growx");
        addDbPanel.add(addDbBtn, "wrap");
        step3ContentPanel.add(addDbPanel, "span, growx, wrap");

        // Users list
        addSectionHeader(userContent, "Database Users", null, false);
        userListPanel = new JPanel(new MigLayout("fillx, insets 0, gap 5"));
        userListPanel.setOpaque(false);
        updateUserListUI();
        userContent.add(userListPanel, "span, growx, wrap");

        // Add User section
        addSectionHeader(userContent, "Add New User", null, false);
        JPanel addUserPanel = new JPanel(new MigLayout("insets 0, gap 5, fillx",
                "[pref!]" + GuiConstants.KEY_VALUE_GAP + "[grow][pref!]"
                        + GuiConstants.KEY_VALUE_GAP + "[grow]", ""));
        addUserPanel.setOpaque(false);

        JTextField newU = createStyledTextField("");
        JComboBox<String> newH = new JComboBox<>(TYPICAL_HOSTS);
        newH.setEditable(true);
        JPasswordField newP = new JPasswordField();

        addUserPanel.add(new JLabel("User:"));
        addUserPanel.add(newU, "growx");
        addUserPanel.add(new JLabel("Host:"));
        addUserPanel.add(newH, "growx, wrap");
        addUserPanel.add(new JLabel("Password:"));
        addUserPanel.add(newP, "growx, span, wrap");

        tempGrantsContainer = new JPanel(new MigLayout("insets 0, fillx, gap 5"));
        tempGrantsContainer.setOpaque(false);
        addUserPanel.add(tempGrantsContainer, "span, growx, wrap");

        JButton addUserBtn = new JButton("ADD USER");
        addUserBtn.addActionListener(e -> {
            String name = newU.getText().trim();
            String pass = new String(newP.getPassword());
            String host = newH.getSelectedItem().toString();
            if (!name.isEmpty()) {
                try {
                    String user = PostgresSqlIdentifiers.requireUserName(name);
                    String h = PostgresSqlIdentifiers.requireHost(host);
                    currentProfile.addCreatedUser(user, pass, h, new ArrayList<>(tempGrantsForNewUser));
                    tempGrantsForNewUser.clear();
                    updateUIFromData();
                    newU.setText("");
                    newP.setText("");
                } catch (IllegalArgumentException ex) {
                    JOptionPane.showMessageDialog(this, ex.getMessage(), "Invalid user",
                            JOptionPane.WARNING_MESSAGE);
                } catch (Exception ex) {
                    logger.error("Add user fail", ex);
                }
            }
        });
        addUserPanel.add(addUserBtn, "span, wrap, gaptop 5");
        userContent.add(addUserPanel, "span, growx, wrap");
        updateTempGrantsUI();

        JButton runSetupBtn = new JButton("Run Setup (Apply SQL)");
        runSetupBtn.addActionListener(e -> runSetup());
        userContent.add(runSetupBtn, "span, wrap, gaptop 10");

        step3ContentPanel.revalidate();
        step3ContentPanel.repaint();
        userContent.revalidate();
        userContent.repaint();
    }

    private void updateDatabaseListUI() {
        if (dbListPanel == null)
            return;
        dbListPanel.removeAll();
        for (PostgresProfile.DatabaseInfo db : currentProfile.getCreatedDatabases()) {
            dbListPanel.add(new JLabel("Database: " + db.name), "growx");
            JButton del = new JButton(IconFontSwing.buildIcon(FontAwesome.TRASH, GuiConstants.getHelpIconSize(),
                    GuiColors.getContrastRed()));
            del.addActionListener(e -> {
                try {
                    currentProfile.removeDatabase(db.id);
                    updateUIFromData();
                } catch (Exception ex) {
                }
            });
            dbListPanel.add(del, "wrap");
        }
    }

    private void updateUserListUI() {
        if (userListPanel == null)
            return;
        userListPanel.removeAll();
        if (currentProfile != null) {
            for (PostgresProfile.UserInfo user : currentProfile.getCreatedUsers()) {
                JPanel uPanel = new JPanel(new MigLayout("fillx, insets 5, gap 5", "[][grow][][]"));
                uPanel.setBorder(BorderFactory.createTitledBorder("User: " + user.username + "@" + user.host));
                uPanel.setOpaque(false);

                uPanel.add(new JLabel("Grants:"), "span, wrap");
                for (PostgresProfile.UserGrant grant : user.grants) {
                    String dbName = grant.databaseId.equals("global") ? "GLOBAL"
                            : currentProfile.getCreatedDatabases().stream().filter(d -> d.id.equals(grant.databaseId))
                                    .map(d -> d.name).findFirst().orElse("?");
                    uPanel.add(new JLabel(dbName + ": " + grant.permissions), "growx");

                    JButton delG = new JButton(IconFontSwing.buildIcon(FontAwesome.TRASH,
                            GuiConstants.getHelpIconSize(), GuiColors.getContrastRed()));
                    delG.setToolTipText("Revoke");
                    delG.addActionListener(e -> {
                        try {
                            currentProfile.removeUserGrant(user.id, grant.databaseId);
                            updateUIFromData();
                        } catch (Exception ex) {
                        }
                    });
                    uPanel.add(delG, "wrap");
                }

                JButton delU = new JButton("Delete User", IconFontSwing.buildIcon(FontAwesome.USER_TIMES,
                        GuiConstants.getHelpIconSize(), GuiColors.getContrastRed()));
                delU.addActionListener(e -> {
                    if (JOptionPane.showConfirmDialog(this,
                            "Delete user " + user.username + "?") == JOptionPane.YES_OPTION) {
                        try {
                            currentProfile.removeUser(user.id);
                            updateUIFromData();
                        } catch (Exception ex) {
                        }
                    }
                });
                uPanel.add(delU, "span, right");
                userListPanel.add(uPanel, "growx, wrap");
            }
        }
    }

    private void updateTempGrantsUI() {
        if (tempGrantsContainer == null)
            return;
        tempGrantsContainer.removeAll();
        tempGrantsContainer.setLayout(new MigLayout("fillx, insets 0, gap 5", "[][grow][][]"));

        if (!tempGrantsForNewUser.isEmpty()) {
            for (PostgresProfile.UserGrant g : tempGrantsForNewUser) {
                String dbName = g.databaseId.equals("global") ? "GLOBAL"
                        : currentProfile.getCreatedDatabases().stream().filter(d -> d.id.equals(g.databaseId))
                                .map(d -> d.name).findFirst().orElse("?");
                tempGrantsContainer.add(new JLabel(dbName + ": " + g.permissions), "growx");
                JButton del = new JButton(IconFontSwing.buildIcon(FontAwesome.TIMES, GuiConstants.getHelpIconSize(),
                        GuiColors.getContrastRed()));
                del.addActionListener(e -> {
                    tempGrantsForNewUser.remove(g);
                    updateTempGrantsUI();
                });
                tempGrantsContainer.add(del, "wrap");
            }
            tempGrantsContainer.add(new JSeparator(), "span, growx, wrap");
        }

        JComboBox<String> dbSel = new JComboBox<>();
        dbSel.addItem("GLOBAL");
        currentProfile.getCreatedDatabases().forEach(d -> dbSel.addItem(d.name + " (" + d.id + ")"));

        // Use CheckSelectionComboBox logic like in MariaDB
        String propKey = "temp_new_user_perms";
        JComponent permsPanel = createPermissionCheckboxesPanel(propKey, "ALL", true);

        tempGrantsContainer.add(new JLabel("New Grant:"));
        tempGrantsContainer.add(dbSel, "growx");
        tempGrantsContainer.add(permsPanel, "growx");

        JButton addG = new JButton("Add Grant");
        addG.addActionListener(e -> {
            String sel = (String) dbSel.getSelectedItem();
            String id = sel.equals("GLOBAL") ? "global" : sel.substring(sel.lastIndexOf('(') + 1, sel.length() - 1);
            tempGrantsForNewUser.add(new PostgresProfile.UserGrant(id, getPermissionsString(propKey)));
            updateTempGrantsUI();
        });
        tempGrantsContainer.add(addG, "wrap");

        tempGrantsContainer.revalidate();
        tempGrantsContainer.repaint();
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
        valueSuppliers.put(propertyKey, comboBox::getSelectedItemsString);
        return comboBox;
    }

    private String getPermissionsString(String propertyKey) {
        JComponent comp = propertyComponents.get(propertyKey);
        if (comp instanceof DatabaseConfigurationUtils.CheckSelectionComboBox) {
            return ((DatabaseConfigurationUtils.CheckSelectionComboBox) comp).getSelectedItemsString();
        }
        return "";
    }

    private void updateProfileButtonsUI() {
        // The saveProfileBtn was removed, ensure this argument is null
        ConfigurationUtils.configureProfileToolbar(newProfileBtn, null, null, renameProfileBtn, deleteProfileBtn,
                reloadProfileBtn, refreshProfilesBtn, profileResetDefaultsBtn, null, null);
        // "Reset to Saved" carries the saved state color with the disk glyph (the SQLite /
        // module-logging pattern).
        if (profileResetSavedBtn != null) {
            ConfigurationUtils.styleProfileIconButton(profileResetSavedBtn, FontAwesome.HDD_O, GuiColors.getSaved(),
                    GuiConstants.getToolBarIconSize());
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (allPropertyRows != null) {
            for (PropertyRow row : allPropertyRows) {
                if (row.propertyKey == null && row.label != null) {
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

    private void addQuickAddSection(JPanel panel) {
        JPanel quickAdd = new JPanel(new MigLayout(profileView ? "fillx, insets 0, gap 5" : "insets 0, gap 5",
                profileView ? "[grow][grow][][]" : "[][][grow][]"));
        quickAdd.setOpaque(false);
        quickAdd.add(new JLabel("Add Parameter:"), profileView ? "span, wrap" : "align label");
        JComboBox<String> paramCombo = new JComboBox<>(COMMON_POSTGRES_PARAMS);
        paramCombo.setEditable(true);
        ConfigurationUtils.styleInputComponent(paramCombo);
        ConfigurationUtils.fixComponentSize(paramCombo);
        JTextField valField = createStyledTextField("");
        JButton addBtn = profileView ? new JButton() : new JButton("Add");
        if (profileView) {
            paramCombo.setSelectedItem("");
            valField.putClientProperty("JTextField.placeholderText", "Value");
            ConfigurationUtils.fixComponentSize(valField);
            quickAdd.add(paramCombo, "w 40::, growx");
            quickAdd.add(valField, "w 40::, growx");
            ConfigurationUtils.styleNewProfileButton(addBtn);
            addBtn.setName("initialization.add");
            addBtn.getAccessibleContext().setAccessibleName("Add parameter");
            addBtn.setToolTipText("Add selected parameter to the custom configuration area.");
        } else {
            quickAdd.add(paramCombo);
            quickAdd.add(valField, "growx");
        }
        addBtn.addActionListener(e -> {
            String k = (String) paramCombo.getSelectedItem();
            if (k != null && !k.trim().isEmpty()) {
                if (profileView && currentProfile.getVisibleProperties().contains(k.trim())) {
                    JOptionPane.showMessageDialog(this, "That parameter is already present.", "Add Parameter",
                            JOptionPane.WARNING_MESSAGE);
                    return;
                }
                currentProfile.addVisibleProperty(k.trim(), valField.getText().trim());
                updateUIFromData();
            }
        });
        quickAdd.add(addBtn, profileView ? "" : "wrap");
        if (profileView) {
            HelpButton addHelp = new HelpButton();
            addHelp.setToolTipText("Add Parameter information");
            addHelp.addActionListener(e -> HelpDialog.show(addHelp, "PostgreSQL Parameter Information",
                    HelpDialog.profileContent("Add Parameter",
                            "Select or type a PostgreSQL parameter, enter its value, and click Add. "
                                    + "The parameter is written to postgresql.conf during initialization or when "
                                    + "the configuration file is updated. Consult the PostgreSQL documentation "
                                    + "for supported parameters and values.")));
            quickAdd.add(addHelp, "wrap");
        }
        panel.add(quickAdd, "span, growx, wrap, gaptop 10");
    }

    private void addProperty(JPanel panel, String key, String labelText) {
        PropertyRow row = new PropertyRow(key, labelText, panel);
        JLabel label = new application.utils.gui.SearchMatchLabel(labelText);
        row.label = label;

        JTextField field = createStyledTextField(getProfileValue(key));
        if (profileView && currentProfile.isStep2Completed() && "adminUsername".equals(key)) {
            field.setEditable(false);
        }
        propertyComponents.put(key, field);
        valueSuppliers.put(key, () -> field.getText());
        field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void update() {
                updateColor(field, key);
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

        row.input = field;
        panel.add(label, profileView ? "alignx left" : "alignx right");
        panel.add(field, "split 2, growx, height pref!");
        row.help = createPropertyHelp(key, labelText);
        panel.add(row.help, "wrap");
        allPropertyRows.add(row);
    }

    private void addPasswordProperty(JPanel panel, String key, String labelText) {
        PropertyRow row = new PropertyRow(key, labelText, panel);
        JLabel label = new application.utils.gui.SearchMatchLabel(labelText);
        row.label = label;
        panel.add(label, profileView ? "alignx left" : "alignx right");

        JPasswordField pf = new JPasswordField(currentProfile.getAdminPassword());
        ConfigurationUtils.styleInputComponent(pf);
        if (profileView && currentProfile.isStep2Completed()) {
            pf.setEditable(false);
        }
        propertyComponents.put(key, pf);
        valueSuppliers.put(key, () -> new String(pf.getPassword()));
        pf.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void update() { updateColor(pf, key); }
            public void insertUpdate(javax.swing.event.DocumentEvent e) { update(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { update(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { update(); }
        });
        row.input = pf;
        panel.add(pf, "split 2, growx, height pref!");
        row.help = createPropertyHelp(key, labelText);
        panel.add(row.help, "wrap");
        allPropertyRows.add(row);
    }

    private HelpButton createPropertyHelp(String key, String title) {
        HelpButton help = new HelpButton();
        help.setToolTipText(title + " information");
        help.addActionListener(event -> {
            String description = switch (key) {
                case "port" -> "TCP port on which this PostgreSQL instance accepts connections.";
                case "adminUsername" -> "Administrator account created when the instance is initialized.";
                case "adminPassword" -> "Password for the administrator account created during initialization.";
                case "max_connections" -> "Maximum number of simultaneous connections accepted by the server.";
                case "shared_buffers" -> "Memory allocated to PostgreSQL's shared buffer cache.";
                default -> "PostgreSQL server parameter saved in postgresql.conf.";
            };
            JPanel content = HelpDialog.profileContent(title, description);
            HelpDialog.addSubsection(content, "When it applies");
            content.add(HelpDialog.paragraph(key.startsWith("admin")
                    ? "Credentials are set during initialization. Saving postgresql.conf does not change the server account."
                    : "Instance settings are used during initialization or saved to postgresql.conf after initialization. Some changes require a server restart."));
            HelpDialog.show(help, title, content);
        });
        return help;
    }

    private void addSectionHeader(JPanel panel, String title, JLabel statusIcon, boolean isFirst) {
        PropertyRow row = new PropertyRow(null, title, panel);
        JLabel label = new JLabel(title);
        label.setFont(UIManager.getFont("Label.font").deriveFont(Font.BOLD, 14f));
        label.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, GuiColors.getSeparator()));
        row.label = label;
        if (title.contains("Step 2"))
            step2HeaderLabel = label;
        if (title.contains("Step 3"))
            step3HeaderLabel = label;

        String gap = (isFirst ? "" : "gaptop 15, ") + "gapbottom 5, hidemode 3";
        panel.add(label, gap + ", span 2, split 2, growx");
        if (statusIcon != null)
            panel.add(statusIcon, gap + ", wrap");
        else
            panel.add(new JLabel(), "wrap");
        allPropertyRows.add(row);
    }

    private void loadProfileInternal(String name) {
        this.loadedProfileName = name;
        tempGrantsForNewUser.clear();
        if (name == null || name.trim().isEmpty())
            this.currentProfile = new PostgresProfile(null);
        else {
            Path json = getProfilePath(name).resolve("profile.json");
            if (Files.exists(json)) {
                try {
                    this.currentProfile = new PostgresProfile(name,
                            JsonParser.parseReader(Files.newBufferedReader(json)).getAsJsonObject());
                } catch (Exception e) {
                    logger.error("Error loading profile: {}", e.getMessage());
                    this.currentProfile = new PostgresProfile(name);
                }
            } else
                this.currentProfile = new PostgresProfile(name);
        }
        this.activeProfileName = name;
        refreshStep2();
        updateUIFromData();
        updateProfileComboBoxColor();
    }

    private void updateColor(JComponent comp, String key) {
        if (currentProfile == null)
            return;
        String saved = getProfileValue(key);
        String current = valueSuppliers.get(key) != null ? valueSuppliers.get(key).get() : "";

        String applied = appliedProfileSettings.has(key) ? appliedProfileSettings.get(key).getAsString() : "";

        boolean unsaved = !current.equals(saved);
        Color color;
        if (unsaved)
            color = GuiColors.getUnsaved();
        else if (!profileView && appliedProfileSettings.has(key) && current.equals(applied))
            color = GuiColors.getApplied();
        else
            color = GuiColors.getSaved();
        comp.setForeground(color);

        // The key label shares the row's state color (the logging-profile
        // panels' label/value pattern) — same state, same call site; the
        // * marker signals an unsaved change only.
        PropertyRow row = allPropertyRows.stream()
                .filter(r -> key.equals(r.propertyKey))
                .findFirst()
                .orElse(null);
        if (row != null && row.label != null) {
            row.label.setForeground(color);
            row.label.setText(unsaved ? row.labelText + " *" : row.labelText);
        }
        if (dirtyStatusCallback != null) {
            dirtyStatusCallback.run();
        }
        applyProfileValueFilter();
    }

    private void updateInstanceButtonStates() {
        if (!profileView || currentProfile == null) {
            return;
        }
        boolean installed = currentProfile.isStep1Completed();
        boolean changed = false;
        for (PropertyRow row : allPropertyRows) {
            if (row.originalParent != step2ContentPanel || row.propertyKey == null || !row.input.isVisible()) {
                continue;
            }
            Supplier<String> supplier = valueSuppliers.get(row.propertyKey);
            if (supplier != null && !supplier.get().equals(getProfileValue(row.propertyKey))) {
                changed = true;
            }
        }
        if (resetDefaultsBtn != null) {
            boolean differs = false;
            for (PropertyRow row : allPropertyRows) {
                String defaultValue = INSTANCE_DEFAULTS.get(row.propertyKey);
                if (row.originalParent == step2ContentPanel && defaultValue != null
                        && row.input instanceof javax.swing.text.JTextComponent field
                        && row.input.isVisible() && field.isEditable() && !field.getText().equals(defaultValue)) {
                    differs = true;
                }
            }
            resetDefaultsBtn.setEnabled(installed && differs);
        }
        if (resetInstanceBtn != null) {
            resetInstanceBtn.setEnabled(installed && changed);
        }
        if (updateConfigFileBtn != null) {
            updateConfigFileBtn.setEnabled(installed && currentProfile.isStep2Completed());
        }
        if (openConfigFileBtn != null) {
            openConfigFileBtn.setEnabled(installed && currentProfile.isStep2Completed()
                    && currentProfile.getConfigFilePath() != null);
        }
    }

    private void toggleConsole() {
        if (consoleAnimator != null && consoleAnimator.isRunning())
            return;
        isConsoleExpanded = !isConsoleExpanded;
        consoleChevron.setDrawing(isConsoleExpanded ? CustomDrawings.Chevron.UP : CustomDrawings.Chevron.DOWN);

        final int targetH = isConsoleExpanded ? consoleHeight : 0;
        final int startH = consoleWrapper.getHeight();

        consoleAnimator = new Timer(10, new ActionListener() {
            long start = System.currentTimeMillis();

            @Override
            public void actionPerformed(ActionEvent e) {
                float progress = Math.min(1f, (System.currentTimeMillis() - start) / 200f);
                progress = 1.0f - (float) Math.pow(1.0f - progress, 3); // Ease out

                int h = (int) (startH + (targetH - startH) * progress);
                consoleWrapper.setPreferredSize(new Dimension(consoleWrapper.getWidth(), h));
                dbControlPanel.revalidate();

                if (progress >= 1f)
                    ((Timer) e.getSource()).stop();
            }
        });
        consoleAnimator.start();
    }

    private JTextField createStyledTextField(String text) {
        JTextField tf = new JTextField(text);
        ConfigurationUtils.styleInputComponent(tf);
        ConfigurationUtils.fixComponentSize(tf);
        return tf;
    }

    /**
     * Sets the host-level profile lifecycle (the tab container drives New / Delete).
     *
     * @param host the owning engine panel (never {@code null} in normal use)
     */
    void setProfileHost(DatabaseProfileHost host) {
        this.profileHost = host;
        // The Delete action is only available when a host (the tab container)
        // owns profile removal; reflect that in the button's enabled state.
        if (deleteProfileBtn != null) {
            deleteProfileBtn.setEnabled(host != null);
        }
    }

    /** New Profile toolbar action — the host opens the engine's new-profile wizard. */
    private void openNewProfile() {
        if (profileHost != null) {
            profileHost.openNewProfile();
        }
    }

    /** Delete Profile toolbar action — the host confirms, stops (if running) and removes. */
    private void deleteCurrentProfile() {
        if (profileHost != null) {
            profileHost.deleteProfile(loadedProfileName);
        }
    }

    /** Reset to Defaults — sets the instance fields to the engine's built-in defaults (unsaved). */
    private void resetProfileToDefaults() {
        for (PropertyRow row : allPropertyRows) {
            String defaultValue = INSTANCE_DEFAULTS.get(row.propertyKey);
            if (row.originalParent == step2ContentPanel && defaultValue != null
                    && row.input instanceof javax.swing.text.JTextComponent field
                    && row.input.isVisible() && field.isEditable()) {
                field.setText(defaultValue);
            }
        }
    }

    /** Reset to Saved — discards unsaved changes, restoring the editor to the saved (on-disk) state. */
    private void resetProfileToSaved() {
        reloadProfile();
    }

    private void createNewProfile() {
        String n = NewProfileNameDialog.show(this, "");
        if (n != null && !n.isEmpty()) {
            try {
                Path p = getProfilePath(n);
                if (Files.exists(p)) {
                    JOptionPane.showMessageDialog(this, "Profile already exists.", "Error", JOptionPane.ERROR_MESSAGE);
                } else {
                    Files.createDirectories(p);
                    PostgresProfile np = new PostgresProfile(n);
                    np.saveToProfileJson(new HashMap<>());
                    refreshProfileList();
                    profileComboBox.setSelectedItem(n);
                }
            } catch (Exception e) {
                logger.error("Create fail", e);
                JOptionPane.showMessageDialog(this, "Failed: " + e.getMessage());
            }
        }
    }

    private void refreshProfileList() {
        profileComboBox.removeAllItems();
        DatabaseConfigurationUtils.getProfileNames(confFolder, "PostgreSQL").forEach(profileComboBox::addItem);

        if (profileComboBox.getItemCount() > 0) {
            if (activeProfileName != null)
                profileComboBox.setSelectedItem(activeProfileName);
            else if (loadedProfileName != null)
                profileComboBox.setSelectedItem(loadedProfileName);
            else
                profileComboBox.setSelectedIndex(0);
        }
        updateProfileButtonStates();
    }

    private void updateProfileButtonStates() {
        String sel = (String) profileComboBox.getSelectedItem();
        boolean hasProf = sel != null && !sel.trim().isEmpty();
        boolean s1 = currentProfile != null && currentProfile.isStep1Completed();
        boolean s2 = currentProfile != null && currentProfile.isStep2Completed();

        renameProfileBtn.setEnabled(hasProf);
        deleteProfileBtn.setEnabled(hasProf);
        if (startDbBtn != null)
            startDbBtn.setEnabled(s1 && s2);
        if (stopDbBtn != null)
            stopDbBtn.setEnabled(s1 && s2);
        if (restartDbBtn != null)
            restartDbBtn.setEnabled(s1 && s2);
    }

    private void renameProfile(String old) {
        if (old == null)
            return;
        String n = (String) JOptionPane.showInputDialog(this, "Enter new name for profile '" + old + "':",
                "Rename Profile", JOptionPane.PLAIN_MESSAGE,
                null, null, old);
        if (n == null || n.trim().isEmpty() || n.equals(old))
            return;

        Path oldPath = getProfilePath(old);
        Path newPath = getProfilePath(n);

        if (Files.exists(newPath)) {
            JOptionPane.showMessageDialog(this, "Profile '" + n + "' already exists.", "Hiba",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }

        // Ellenőrizzük, hogy ez-e a futó profil
        boolean isThisRunning = old.equals(runningProfileName);

        if (isThisRunning) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "The profile '" + old + "' is currently in use.\n" +
                            "Renaming it will cause the Node and Database to shut down and restart automatically.\n\n" +
                            "Do you want to proceed?",
                    "Confirm Node Restart",
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice != JOptionPane.YES_OPTION)
                return;
        }

        executeRenameProfileWorker(old, n, oldPath, newPath, isThisRunning);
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

        if (!downloadOnly && !isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- Renaming PostgreSQL profile: " + oldName + " -> " + newName + " ---");

        new SwingWorker<Void, ProgressInfo>() {
            @Override
            protected Void doInBackground() throws Exception {
                if (isRunning) {
                    publish(new ProgressInfo("Stopping node lifecycle...", 10));
                    NodeModule.getInstance().stopAll();
                    Thread.sleep(2000);

                    publish(new ProgressInfo("Stopping PostgreSQL instance...", 30));
                    currentProfile.stopInstance((msg, p) -> publish(new ProgressInfo(msg, 30 + (p / 5))));
                }

                publish(new ProgressInfo("Moving profile folder...", 60));
                Files.move(oldPath, newPath);

                publish(new ProgressInfo("Updating metadata...", 70));
                ConfigurationUtils.updateAppliedProfile(
                        ConfigurationUtils.getProfileMetadataPath(confFolder, Signum.DATABASE_SUBFOLDER),
                        "PostgreSQL:" + newName);

                if (oldName.equals(loadedProfileName)) {
                    loadedProfileName = newName;
                    if (currentProfile != null)
                        currentProfile.setProfileName(newName);
                }
                if (oldName.equals(runningProfileName)) {
                    runningProfileName = newName;
                    activeProfileName = newName;
                }

                if (isRunning) {
                    publish(new ProgressInfo("Restarting PostgreSQL instance...", 80));
                    if (currentProfile != null) {
                        currentProfile.ensureInstanceRunning((msg, p) -> publish(new ProgressInfo(msg, 80 + (p / 10))));
                    }

                    publish(new ProgressInfo("Restarting node lifecycle...", 95));
                    NodeModule manager = NodeModule.getInstance();
                    
                    Signum s = manager.get(runningProfileName); if (s != null) s.start();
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
                    refreshProfileList();
                    profileComboBox.setSelectedItem(newName);
                    updateUIFromData();
                    JOptionPane.showMessageDialog(PostgreSQLConfigurationPanel.this, "Profile renamed successfully.");
                } catch (Exception e) {
                    logger.error("Rename operation failed", e);
                    JOptionPane.showMessageDialog(PostgreSQLConfigurationPanel.this,
                            "Error: " + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()), "Error",
                            JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progressDialog.setVisible(true);
    }

    private void deleteProfile(String n) {
        if (n == null)
            return;
        if (JOptionPane.showConfirmDialog(this, "Delete profile '" + n + "' and all data?", "Confirm",
                JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
            try {
                DatabaseConfigurationUtils.deleteDirectoryRecursively(getProfilePath(n));
                refreshProfileList();
            } catch (Exception e) {
                JOptionPane.showMessageDialog(this, "Delete failed");
            }
        }
    }

    private void filterProperties(String text) {
        boolean isSearch = text != null && !text.trim().isEmpty();
        if (isSearch) {
            searchResultsPanel.removeAll();
            String low = text.toLowerCase();
            for (PropertyRow row : allPropertyRows) {
                if (row.propertyKey != null
                        && (row.propertyKey.toLowerCase().contains(low) || row.labelText.toLowerCase().contains(low))) {
                    if (row.input instanceof JTextField source && !(source instanceof JPasswordField)) {
                        JTextField result = new JTextField();
                        result.setDocument(source.getDocument());
                        result.setEditable(source.isEditable());
                        result.setEnabled(source.isEnabled());
                        ConfigurationUtils.styleInputComponent(result);
                        searchResultsPanel.add(new JLabel(row.labelText), "align label");
                        searchResultsPanel.add(result, "growx, wrap");
                    }
                }
            }
            contentCardLayout.show(contentContainer, "SEARCH");
        } else {
            contentCardLayout.show(contentContainer, "SETTINGS");
        }
        revalidate();
        repaint();
    }

    private void saveProfile() {
        String selected = (String) profileComboBox.getSelectedItem();
        if (selected == null)
            return;

        ConfigurationUtils.updateAppliedProfile(
                ConfigurationUtils.getProfileMetadataPath(confFolder, Signum.DATABASE_SUBFOLDER),
                "PostgreSQL:" + selected);
        this.runningProfileName = selected;
        this.activeProfileName = selected;
        updateProfileComboBoxColor();
    }

    private void setStepStatus(JLabel label, Boolean success) {
        if (success == null) {
            label.setVisible(false);
            return;
        }
        label.setIcon(success ? checkIcon : errorIcon);
        label.setVisible(true);
    }

    private void appendLog(String s) {
        SwingUtilities.invokeLater(() -> {
            try {
                javax.swing.text.Document doc = consoleTextPane.getDocument();
                doc.insertString(doc.getLength(), s + "\n", null);
                consoleTextPane.setCaretPosition(doc.getLength());
            } catch (Exception e) {
            }
        });
    }

    private void updateProfileComboBoxColor() {
        ConfigurationUtils.updateProfileComboBoxColor(profileComboBox, runningProfileName, loadedProfileName);
    }

    @FunctionalInterface
    private interface DbControlAction {
        void execute(DatabaseConfigurationUtils.ProgressListener l) throws Exception;
    }

    private void executeDbControlWorker(String actionName, DbControlAction action, String successMsg) {
        if (currentProfile == null)
            return;
        if (consoleChevron != null && !isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- " + actionName + " PostgreSQL Operation ---");

        final JProgressBar progressBar = DatabaseInstallationProgress.createBar();
        final JLabel statusLabel = new JLabel("Preparing...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel progressPanel = new JPanel(new MigLayout("fillx, insets 20", "[420:420:520,grow]", "[]10[]"));
        progressPanel.add(statusLabel, "growx, wmin 0, wrap");
        progressPanel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                actionName + " PostgreSQL", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        progressDialog.add(progressPanel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        new SwingWorker<Void, ProgressInfo>() {
            @Override
            protected Void doInBackground() throws Exception {
                action.execute((msg, p) -> publish(new ProgressInfo(msg, p)));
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
                    JOptionPane.showMessageDialog(PostgreSQLConfigurationPanel.this, successMsg, "Success",
                            JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception e) {
                    logger.error("{} PostgreSQL operation failed", actionName, e);
                    JOptionPane.showMessageDialog(PostgreSQLConfigurationPanel.this,
                            "Operation failed: " + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()),
                            "Operation Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progressDialog.setVisible(true);
    }

    /**
     * Runs a download/install action off the EDT behind a modal progress dialog, with
     * cooperative cancellation: closing the dialog cancels {@code cancelToken}, which
     * aborts the in-flight download/extract, and surfaces the suspended state.
     * <p>
     * Message dialogs mirror the MariaDB panel: success shows the passed message under
     * "Success", a cancel shows the "Download suspended" notice, and a failure shows
     * "Operation failed: …" under "Operation Error".
     * </p>
     *
     * @param cancelToken the token shared with the install action (closing the dialog cancels it)
     * @param action      the install action to run (receives the progress listener)
     * @param successMsg  the message shown on success
     */
    private void executeDownloadWorker(DatabaseConfigurationUtils.CancelToken cancelToken, DbControlAction action,
            String successMsg) {
        if (currentProfile == null)
            return;
        if (consoleChevron != null && !isConsoleExpanded)
            toggleConsole();
        appendLog("\n--- Downloading and Installing PostgreSQL ---");

        final JProgressBar progressBar = DatabaseInstallationProgress.createBar();
        final JLabel statusLabel = new JLabel("Preparing installation...");
        statusLabel.setFont(UIManager.getFont("Label.font"));

        JPanel progressPanel = new JPanel(new MigLayout("fillx, insets 20", "[420:420:520,grow]", "[]10[]"));
        progressPanel.add(statusLabel, "growx, wmin 0, wrap");
        progressPanel.add(progressBar, "growx");

        final JDialog progressDialog = new JDialog((Window) SwingUtilities.getWindowAncestor(this),
                "Installation Progress", Dialog.ModalityType.APPLICATION_MODAL);
        progressDialog.add(progressPanel);
        progressDialog.pack();
        progressDialog.setMinimumSize(new Dimension(450, progressDialog.getHeight()));
        progressDialog.setLocationRelativeTo(this);

        final SwingWorker<Void, ProgressInfo> worker = new SwingWorker<Void, ProgressInfo>() {
            @Override
            protected Void doInBackground() throws Exception {
                action.execute((msg, p) -> publish(new ProgressInfo(msg, p)));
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
                if (cancelToken.isCancelled()) {
                    JOptionPane.showMessageDialog(PostgreSQLConfigurationPanel.this,
                            "Download suspended. Any cleanup failures are recorded in the log.",
                            "Download Suspended", JOptionPane.INFORMATION_MESSAGE);
                    return;
                }
                try {
                    get();
                    updateUIFromData();
                    JOptionPane.showMessageDialog(PostgreSQLConfigurationPanel.this, successMsg, "Success",
                            JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception e) {
                    logger.error("PostgreSQL download/install failed", e);
                    JOptionPane.showMessageDialog(PostgreSQLConfigurationPanel.this,
                            "Operation failed: " + (e.getCause() != null ? e.getCause().getMessage() : e.getMessage()),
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
        progressDialog.setVisible(true);
    }

    private void updateMajorVersions() {
        final String versionListingUrl = resolveVersionListingEndpoint();
        final boolean vendorSource = versionListingUrl.equals(PostgresWindowsReleases.RELEASE_PAGE);
        final int requestGeneration = ++versionRequestGeneration;
        majorVersionCombo.removeAllItems();
        windowsReleases = List.of();
        notifyDownloadStateChanged();
        new SwingWorker<List<MainVersionInfo>, Void>() {
            private List<PostgresWindowsReleases.Release> fetchedReleases = List.of();

            @Override
            protected List<MainVersionInfo> doInBackground() throws Exception {
                if (vendorSource) {
                    if (!"windows".equalsIgnoreCase(currentOsName) || !"x64".equalsIgnoreCase(currentOsArch)) {
                        throw new IOException("Automatic PostgreSQL downloads are currently available for Windows x64 only.");
                    }
                    fetchedReleases = PostgresWindowsReleases.fetch();
                    return vendorVersionModels(fetchedReleases);
                }
                HttpURLConnection conn = (HttpURLConnection) new URL(versionListingUrl).openConnection();
                conn.setRequestProperty("User-Agent", "SignumConfigTool");
                int status = conn.getResponseCode();
                if (status == 200) {
                    String json = new String(conn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    JsonArray releasesJson = JsonParser.parseString(json).getAsJsonArray();
                    return PostgresApiModels.parseReleases(releasesJson, currentOsName, currentOsArch);
                }

                throw new IOException("Version listing returned HTTP " + status);
            }

            @Override
            protected void done() {
                if (requestGeneration != versionRequestGeneration) {
                    return;
                }
                try {
                    allMainVersions = get();
                    windowsVendorSource = vendorSource;
                    windowsReleases = fetchedReleases;
                    patchVersionCombo.setToolTipText(vendorSource
                            ? "Installer revision: only vendor-published, checksum-verified revisions are available."
                            : "Available patch versions for the selected release.");
                    majorVersionCombo.removeAllItems();
                    allMainVersions.stream()
                            .filter(v -> v.name != null && v.name.matches("\\d+"))
                            .sorted(Comparator
                                    .comparingInt((MainVersionInfo v) -> Integer.parseInt(v.name))
                                    .reversed())
                            .forEach(v -> majorVersionCombo.addItem(v.name));
                    if (downloadOnly && !isDownloadReady()) {
                        downloadStatusLabel.setText("No downloadable PostgreSQL versions are available.");
                    } else {
                        downloadStatusLabel.setText("");
                    }
                } catch (Exception e) {
                    logger.warn("Version fetch fail: {}", e.getMessage());
                    Throwable reason = e.getCause() == null ? e : e.getCause();
                    downloadStatusLabel.setText("Could not load PostgreSQL versions: " + reason.getMessage());
                }
                notifyDownloadStateChanged();
            }
        }.execute();
    }

    static List<MainVersionInfo> vendorVersionModels(List<PostgresWindowsReleases.Release> releases) {
        Map<String, MainVersionInfo> majors = new LinkedHashMap<>();
        for (PostgresWindowsReleases.Release release : releases) {
            MainVersionInfo major = majors.computeIfAbsent(release.major(), key -> {
                MainVersionInfo value = new MainVersionInfo();
                value.name = key;
                return value;
            });
            SubVersionInfo minor = major.subVersions.stream()
                    .filter(value -> value.name.equals(release.minor())).findFirst().orElse(null);
            if (minor == null) {
                minor = new SubVersionInfo();
                minor.name = release.minor();
                major.subVersions.add(minor);
            }
            PostgresApiModels.DownloadEntry entry = new PostgresApiModels.DownloadEntry();
            entry.file = release.version() + ".zip";
            minor.downloads.add(entry);
        }
        return new ArrayList<>(majors.values());
    }

    /**
     * Resolves the version-listing endpoint the panel fetches releases from.
     * <p>
     * The single source of truth is {@code database/settings.json} (the
     * {@code postgresql} section's {@code versionInfoUrl}/{@code versionListUrl}),
     * read through {@link DatabaseReleaseConfig}. When the configuration is absent
     * or leaves the endpoint blank, the vendor release page is used. Known
     * historical defaults are mapped to the vendor source without changing
     * the user's settings file.
     * </p>
     *
     * @return the version-listing endpoint (never null, never blank)
     */
    private String resolveVersionListingEndpoint() {
        try {
            return resolveVersionListingUrl(DatabaseReleaseConfig.load(DatabaseEngine.POSTGRESQL));
        } catch (DatabaseConfigException ex) {
            logger.warn("Falling back to the default PostgreSQL version-listing endpoint: {}",
                    ex.getMessage());
            return PostgresWindowsReleases.RELEASE_PAGE;
        }
    }

    /**
     * Chooses the version-listing endpoint: the configured URL when present, the
     * built-in default otherwise.
     *
     * @param config the release configuration (null: use the default)
     * @return the endpoint to fetch (never null, never blank)
     */
    static String resolveVersionListingUrl(DatabaseReleaseConfig config) {
        if (config != null && !config.versionInfoUrl().isBlank()) {
            String url = config.versionInfoUrl();
            if (!url.equals(GITHUB_RELEASES_API) && !url.equals(LEGACY_PLACEHOLDER_RELEASES_URL)) {
                return url;
            }
        }
        return PostgresWindowsReleases.RELEASE_PAGE;
    }

    private void updateMinorVersions() {
        minorVersionCombo.removeAllItems();
        String major = (String) majorVersionCombo.getSelectedItem();
        if (major != null && allMainVersions != null) {
            Optional<MainVersionInfo> mainVer = allMainVersions.stream()
                    .filter(v -> v.name.equals(major)).findFirst();
            mainVer.ifPresent(v -> v.subVersions.stream()
                    .sorted(Comparator.comparingInt((SubVersionInfo a) -> Integer.parseInt(a.name))
                            .reversed())
                    .forEach(a -> minorVersionCombo.addItem(a.name)));
        }
    }

    private void updatePatchVersions() {
        patchVersionCombo.removeAllItems();
        String major = (String) majorVersionCombo.getSelectedItem();
        String minor = (String) minorVersionCombo.getSelectedItem();
        if (major != null && minor != null && allMainVersions != null) {
            Optional<SubVersionInfo> subVer = allMainVersions.stream()
                    .filter(v -> v.name.equals(major))
                    .flatMap(v -> v.subVersions.stream().filter(a -> a.name.equals(minor)))
                    .findFirst();
            subVer.ifPresent(v -> v.downloads.forEach(d -> {
                // Extract patch version from filename like
                // embedded-postgres-binaries-windows-amd64-17.6.0.zip
                String file = d.file;
                if (file != null && file.contains(".zip")) {
                    String verPart = file.replace(".zip", "");
                    String[] parts = verPart.split("-");
                    if (parts.length > 0) {
                        String fullVer = parts[parts.length - 1];
                        String[] verDots = fullVer.split("\\.");
                        patchVersionCombo.addItem(verDots.length >= 3 ? verDots[2] : fullVer);
                    }
                }
            }));
        }
    }

    private void downloadAndInstall() {
        String patch = (String) patchVersionCombo.getSelectedItem();
        if (patch == null)
            return;
        String ver = String.format("%s.%s.%s", majorVersionCombo.getSelectedItem(), minorVersionCombo.getSelectedItem(),
                patch);
        // Cooperative cancellation: the token is shared by the progress dialog (closing it
        // cancels) and the install action, so closing aborts the download/extract in flight.
        final DatabaseConfigurationUtils.CancelToken token = new DatabaseConfigurationUtils.CancelToken();
        if (windowsVendorSource) {
            PostgresWindowsReleases.Release release = windowsReleases.stream()
                    .filter(candidate -> candidate.version().equals(ver)).findFirst().orElse(null);
            if (release == null) {
                JOptionPane.showMessageDialog(this, "The selected PostgreSQL release is no longer available.",
                        "Download PostgreSQL", JOptionPane.ERROR_MESSAGE);
                return;
            }
            executeDownloadWorker(token, l -> currentProfile.installWindowsRelease(release, l, token),
                    "Installation successful.");
            return;
        }
        // getOsName()/getOsArch() already return the platform tokens the
        // configuration understands (windows/macos/linux, x64/arm64).
        String os = currentOsName;
        String arch = currentOsArch.equalsIgnoreCase("x64") ? "amd64" : "arm64";
        String url;
        try {
            // The URL is resolved from database/settings.json (the user-editable
            // patterns), never hard-coded here.
            DatabaseReleaseConfig config = DatabaseReleaseConfig.load(
                    DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL);
            url = config.resolveDownloadUrl(ver, os, arch);
        } catch (DatabaseConfigException ex) {
            logger.error("Cannot resolve the PostgreSQL download URL: {}", ex.getMessage());
            appendLog("Cannot resolve the download URL: " + ex.getMessage());
            JOptionPane.showMessageDialog(this,
                    "Cannot resolve the download URL:\n" + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        executeDownloadWorker(token, l -> {
            if (downloadOnly) {
                Files.createDirectories(getProfilePath(loadedProfileName));
            }
            currentProfile.install(url, ver, currentOsArch, l, token);
        },
                "Installation successful.");
    }

    private void initializeDB() {
        Path dataPath = currentProfile.getDataPath();
        if (dataPath != null && Files.exists(dataPath)) {
            JOptionPane.showMessageDialog(this,
                    "The PostgreSQL data directory already exists. Initialization was not started; "
                            + "inspect the directory before proceeding.",
                    "Initialize PostgreSQL", JOptionPane.WARNING_MESSAGE);
            return;
        }
        PostgresProfile target = currentProfile;
        String oldUser = target.getAdminUsername();
        String oldPassword = target.getAdminPassword();
        Map<String, String> oldSettings = new LinkedHashMap<>(target.getConfiguration());
        try {
            stageInitializationInputs();
        } catch (IllegalArgumentException | IllegalStateException | IOException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Initialize PostgreSQL", JOptionPane.WARNING_MESSAGE);
            return;
        }
        executeDbControlWorker("Initializing", listener -> {
            try {
                target.initializeInstance(listener);
            } catch (IOException | InterruptedException | RuntimeException ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                target.setAdminUsername(oldUser);
                target.setAdminPassword(oldPassword);
                target.getConfiguration().clear();
                target.getConfiguration().putAll(oldSettings);
                throw new IOException("Initialization failed. A data directory may have been created; "
                        + "inspect it before retrying.", ex);
            }
        }, "Database instance initialized.");
    }

    void stageInitializationInputs() throws IOException {
        Map<String, String> settings = new LinkedHashMap<>();
        for (String key : currentProfile.getVisibleProperties()) {
            Supplier<String> supplier = valueSuppliers.get(key);
            if (supplier != null) {
                settings.put(key, supplier.get());
            }
        }
        currentProfile.configureInitialization(valueSuppliers.get("adminUsername").get(),
                valueSuppliers.get("adminPassword").get(), settings);
    }

    private void runSetup() {
        executeDbControlWorker("Setup", listener -> runProvisioning(listener), "SQL setup complete.");
    }

    /**
     * Applies the profile's databases and users through the validated, idempotent
     * {@link PostgresProvisioningService} (replacing the previous inline
     * SQL-concatenation path). Every identifier is validated and
     * escaped, a password never reaches logs or error messages, and a partial
     * failure preserves the successful items while surfacing what did not apply.
     *
     * @param listener progress callback (may be null)
     * @throws Exception when one or more items failed, so the caller shows the error
     */
    private void runProvisioning(DatabaseConfigurationUtils.ProgressListener listener) throws Exception {
        PostgresProvisioningService service = PostgresProvisioningService.production(currentProfile);
        List<PostgresProfile.DatabaseInfo> databases = currentProfile.getCreatedDatabases();
        List<String> failures = new ArrayList<>();

        List<String> dbNames = new ArrayList<>();
        for (PostgresProfile.DatabaseInfo db : databases) {
            dbNames.add(db.name);
        }
        for (PostgresProvisioningService.ProvisioningResult r : service.createDatabases(dbNames, listener)) {
            if (r.isFailure()) {
                failures.add("database '" + r.name() + "': " + r.error());
            }
        }

        for (PostgresProfile.UserInfo user : currentProfile.getCreatedUsers()) {
            Map<String, String> grants = grantsForProvisioning(databases, user.grants);
            PostgresProvisioningService.ProvisioningResult r = service.provisionUser(
                    user.username, user.host, user.password, grants, listener);
            if (r.isFailure()) {
                failures.add("user '" + r.name() + "': " + r.error());
            }
        }

        if (failures.isEmpty()) {
            currentProfile.saveToProfileJson(Collections.singletonMap("step3Completed", true));
            currentProfile.updateReadiness();
        } else {
            throw new DatabaseProvisioningException(failures);
        }
    }

    /**
     * Translates the panel's per-user grant rows into the service's target→token
     * form.
     * <p>
     * The panel stores a grant's target as a database UUID (or the literal
     * {@code global}); the service addresses it by database name (or its
     * {@code *} global token). The permission token is mapped to {@code ALL},
     * preserving the previous effective behaviour — the old raw-SQL path always
     * applied {@code ALL PRIVILEGES} and ignored the per-row selection.
     * </p>
     *
     * @param databases the profile's databases (the UUID → name source)
     * @param grants    the user's grant rows (may be null or empty)
     * @return the service's grants map (never null)
     */
    static Map<String, String> grantsForProvisioning(List<PostgresProfile.DatabaseInfo> databases,
            List<PostgresProfile.UserGrant> grants) {
        Map<String, String> dbIdToName = new HashMap<>();
        for (PostgresProfile.DatabaseInfo db : databases) {
            dbIdToName.put(db.id, db.name);
        }
        Map<String, String> result = new LinkedHashMap<>();
        if (grants != null) {
            for (PostgresProfile.UserGrant grant : grants) {
                String key = "global".equals(grant.databaseId)
                        ? PostgresProvisioningService.GLOBAL_GRANT
                        : dbIdToName.getOrDefault(grant.databaseId, grant.databaseId);
                result.put(key, normalizeGrantToken(grant.permissions));
            }
        }
        return result;
    }

    /**
     * Normalizes a stored permission token to a form the provisioning service will
     * accept: the PostgreSQL database-level set (CONNECT, CREATE, TEMPORARY) or ALL.
     * <p>
     * Tokens from the legacy (table-level) list are not valid database privileges, so
     * a selection containing any of them degrades to ALL — preserving the previous
     * effective behaviour instead of failing the setup.
     * </p>
     *
     * @param permissions the stored permission string (may be null or empty)
     * @return a service-acceptable token (never null)
     */
    static String normalizeGrantToken(String permissions) {
        if (permissions == null || permissions.trim().isEmpty()) {
            return PostgresProvisioningService.ALL_PERMISSIONS;
        }
        java.util.Set<String> valid = new java.util.HashSet<>(PostgresProvisioningService.GRANULAR_PERMISSIONS);
        valid.add(PostgresProvisioningService.ALL_PERMISSIONS);
        List<String> tokens = new ArrayList<>();
        for (String part : permissions.split(",")) {
            String t = part.trim().toUpperCase(java.util.Locale.ROOT);
            if (!t.isEmpty()) {
                tokens.add(t);
            }
        }
        for (String t : tokens) {
            if (!valid.contains(t)) {
                return PostgresProvisioningService.ALL_PERMISSIONS;
            }
        }
        return tokens.isEmpty() ? PostgresProvisioningService.ALL_PERMISSIONS : String.join(", ", tokens);
    }

    private void reloadProfile() {
        loadProfileInternal(loadedProfileName);
    }

    private void showProfileHelp() {
        JPanel content = HelpDialog.profileContent("PostgreSQL Profiles",
                "Use the profile toolbar to create, rename, delete, reload, or refresh PostgreSQL "
                        + "profiles. The setup steps guide you through installation and configuration.");
        HelpDialog.show(this, "PostgreSQL Profile Help", content);
    }

    private void updateConfigFile() {
        try {
            for (String key : List.of("adminUsername", "adminPassword")) {
                Supplier<String> supplier = valueSuppliers.get(key);
                if (supplier != null && !supplier.get().equals(getProfileValue(key))) {
                    JOptionPane.showMessageDialog(this,
                            "Administrator credentials cannot be changed by saving postgresql.conf. "
                                    + "Restore those fields before saving the configuration.",
                            "Save configuration", JOptionPane.WARNING_MESSAGE);
                    return;
                }
            }
            Map<String, String> changes = new LinkedHashMap<>();
            for (String key : currentProfile.getVisibleProperties()) {
                Supplier<String> supplier = valueSuppliers.get(key);
                if (supplier != null && !supplier.get().equals(currentProfile.getConfiguration().get(key))) {
                    changes.put(key, supplier.get());
                }
            }
            if (!changes.isEmpty()) {
                currentProfile.saveConfiguration(changes);
            }
            updateUIFromData();
        } catch (IOException e) {
            logger.error("Could not save PostgreSQL configuration", e);
            JOptionPane.showMessageDialog(this, "Could not save PostgreSQL configuration:\n" + e.getMessage(),
                    "Save configuration", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void removeAndUninstallDatabase() {
        if (JOptionPane.showConfirmDialog(this, "Uninstall binaries and wipe data directory?", "Confirm",
                JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
            try {
                currentProfile.uninstall();
                updateUIFromData();
                JOptionPane.showMessageDialog(this,
                        "Database binaries and data have been removed.\n"
                                + "The profile is now in a clean state.",
                        "Uninstall Successful", JOptionPane.INFORMATION_MESSAGE);
            } catch (Exception e) {
                logger.error("Error during uninstallation for profile '{}': {}", loadedProfileName,
                        e.getMessage(), e);
                JOptionPane.showMessageDialog(this,
                        "An error occurred during uninstallation: " + e.getMessage(),
                        "Uninstall Error", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private static class ProgressInfo {
        final String message;
        final int progress;

        ProgressInfo(String m, int p) {
            this.message = m;
            this.progress = p;
        }
    }
}
