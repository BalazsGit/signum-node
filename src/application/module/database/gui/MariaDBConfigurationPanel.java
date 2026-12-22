package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariadbProvisioningService;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardBusy;
import application.module.node.gui.wizard.WizardScrollPane;
import application.module.node.gui.wizard.steps.MariaDBDatabasesStep;
import application.module.node.gui.wizard.steps.MariaDBUsersStep;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import application.utils.gui.HelpButton;
import application.utils.gui.ProfileActionIcon;
import application.utils.gui.HelpDialog;
import application.utils.gui.ResponsiveToolbarScrollPane;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchPanel;
import application.utils.gui.SearchValueHighlight;
import jiconfont.icons.font_awesome.FontAwesome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.Highlighter;
import javax.swing.plaf.LabelUI;
import javax.swing.text.Position;
import javax.swing.text.View;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The MariaDB per-profile Configuration panel (redesign plan P3) — a vertical
 * stack of titled-border sections (one per installation step), each gated by
 * the previous step's state (progressive disclosure).
 * <p>
 * Sections (top to bottom):
 * <ol>
 *   <li><b>Engine &amp; Installation</b> — version, install status, binary folder
 *       (always enabled).</li>
 *   <li><b>Instance</b> — port, data directory, bind address, admin credentials,
 *       initialization status (enabled once the engine is installed).</li>
 *   <li><b>Databases</b> — the created databases (enabled once initialized).</li>
 *   <li><b>Users &amp; Grants</b> — the created database users, their grants and
 *       per-database permissions (enabled once initialized).</li>
 * </ol>
 * </p>
 * <p>
 * An unavailable section keeps its content visible but disabled. Gating
 * re-evaluates on every {@link MariaDBServerTasks} state transition and after
 * each install/initialize action. The preconditions are consistent:
 * installed → Instance; initialized → Users &amp; Grants and Databases
 * (both editors become available together once the instance is initialized).
 * </p>
 * <p>
 * A unified "Search" toolbar (the shared {@link SearchMatchPanel}, the Node
 * configuration panel's pattern) sits above the sections: it searches the
 * visible, non-sensitive labels and values of every section, marks each
 * occurrence, keeps an accurate "current/total" counter with previous/next
 * navigation (Enter wraps), and never matches password content. The embedded
 * wizard steps' own search boxes are hidden in this context (the hook), so the
 * toolbar is the single search of the surface (redesign plan §3.2 / §3.3).
 * </p>
 * <p>
 * Visual language: the Node/console pattern — titled-border sections with the
 * palette colors ({@link GuiColors}), default fonts ({@link GuiFontManager}) and
 * the standard separator.
 * </p>
 */
@SuppressWarnings("serial")
public class MariaDBConfigurationPanel extends JPanel {

    /** The module logger (slf4j — the database GUI convention). */
    private static final Logger LOGGER = LoggerFactory.getLogger(MariaDBConfigurationPanel.class);

    /** Gap between the stacked sections (px) — the Node content spacing. */
    private static final int SECTION_GAP_PX = 8;
    /** The inset inside a section (px) — the Node field padding. */
    private static final int SECTION_INSET_PX = 10;
    /** The gap between the action buttons of a section action row (px) — the Node toolbar gap. */
    private static final int ACTION_ROW_GAP_PX = 5;

    private final MariadbProfile profile;
    private final MariaDBServerTasks tasks;
    private final WizardContext context;
    private MariaDBUsersStep usersStep;
    private MariaDBDatabasesStep databasesStep;
    private JTextField adminAccountField;

    private final JPanel engineSection;
    private final JPanel instanceSection;
    private final JPanel usersSection;
    private final JPanel databasesSection;
    private MariaDBLegacyProfilePanel installer;
    private MariaDBLegacyProfilePanel initializer;
    /** Engine section action (the wizard's primary "Download & Install", SSOT trigger). */
    private JButton downloadActionButton;
    /** Engine section action (removal; visible only while something is installed). */
    /** Instance section action (the wizard's primary "Initialize Database", SSOT trigger). */
    private JButton initializeActionButton;
    private final MariaDBServerTasks.Listener stateListener;
    private boolean disposed;
    private Runnable dirtyStatusListener;
    /** The host-level profile lifecycle (New / Delete) — set once the tab container builds this panel. */
    private DatabaseProfileHost profileHost;
    /** Profile toolbar: create a new profile (the wizard). */
    private JButton newProfileBtn;
    /** Profile toolbar: reset the instance editor to the engine's built-in defaults (unsaved). */
    private JButton resetDefaultsBtn;
    /** Profile toolbar: discard unsaved changes, restore the editor to the saved (on-disk) state. */
    private JButton resetSavedBtn;
    /** Profile toolbar: re-read the profile from disk (discarding unsaved changes). */
    private JButton reloadProfileBtn;
    /** Profile toolbar: permanently delete this profile (the host confirms + stops + removes). */
    private JButton deleteProfileBtn;
    private final Map<JPanel, DisabledSection> disabledSections = new java.util.IdentityHashMap<>();

    /** The section stack (the vertical BoxLayout content below the search row). */
    private final JPanel sectionsPanel;
    /** The unified "Search" titled box — the single search of the configuration surface. */
    private final SearchMatchPanel searchPanel;
    private final JCheckBox showUnsaved;
    private final JCheckBox showSaved;
    /** Auto-start with the application (persisted to the profile metadata SSOT). */
    private JCheckBox autoStartCheck;
    /** Auto-stop on shutdown (persisted to the profile metadata SSOT). */
    private JCheckBox autoStopCheck;
    /** The live search matches (component + occurrence range), in display order. */
    private final List<Match> searchMatches = new ArrayList<>();
    private final Map<JComboBox<?>, Runnable> comboRendererRestorers = new java.util.IdentityHashMap<>();
    private final Map<JLabel, HtmlSearchLabelUI> htmlLabelUIs = new java.util.IdentityHashMap<>();
    private final List<Runnable> searchListenerRemovers = new ArrayList<>();
    private boolean searchRefreshQueued;
    private boolean paintingSearch;
    /** The index of the active (strong-highlighted) match, {@code -1} when none. */
    private int searchActiveIndex = -1;
    /**
     * True once the constructor finished. State callbacks that fire during
     * construction (the step onEnter/onExit EDT flushes pump the queue) must
     * not reach refresh() while the section fields are still unassigned.
     */
    private boolean constructed;

    /** Left inset matching the section borders. */
    private static final int SEARCH_ROW_INSET_LR_PX = 0;
    /** The right inset of the search row wrapper (px) — clears the responsive scrollbar. */
    private static final int SEARCH_ROW_INSET_R_PX = 5;
    /** The vertical padding around the search row (px) — the Node search-row spacing. */
    private static final int SEARCH_ROW_PADDING_PX = 4;
    /** The retry ticks for scrolling the active match into view before the viewport has its size. */
    private static final int REVEAL_ATTEMPTS = 10;

    /**
     * Creates the configuration panel for the given profile.
     *
     * @param profile the MariaDB profile this panel configures (never null)
     * @param tasks   the lifecycle bridge (never null) — drives the state + actions
     * @throws IllegalArgumentException if {@code profile} or {@code tasks} is null
     */
    public MariaDBConfigurationPanel(MariadbProfile profile, MariaDBServerTasks tasks) {
        if (profile == null || tasks == null) {
            throw new IllegalArgumentException("profile and tasks must not be null");
        }
        this.profile = profile;
        this.tasks = tasks;
        this.context = configurationContext();
        setOpaque(false);
        setLayout(new BorderLayout());

        // The section stack (the scrollable content below the search row).
        sectionsPanel = new JPanel();
        sectionsPanel.setOpaque(false);
        sectionsPanel.setLayout(new BoxLayout(sectionsPanel, BoxLayout.Y_AXIS));

        engineSection = buildEngineSection();
        instanceSection = buildInstanceSection();
        usersSection = buildUsersSection();
        databasesSection = buildDatabasesSection();
        databasesStep.addChangeListener(ignored -> {
            refreshDatabaseChoices();
            notifyDirtyStatusChanged();
        });
        usersStep.addChangeListener(ignored -> notifyDirtyStatusChanged());
        refreshDatabaseChoices();

        addSection(engineSection);
        addSection(instanceSection);
        addSection(databasesSection);
        addSection(usersSection);
        sectionsPanel.add(Box.createVerticalGlue());

        // The unified search row (the Node configuration panel's pattern): the
        // shared SearchMatchPanel in a responsive toolbar wrapper, pinned above
        // the scrollable sections. The match counter and the chevrons start
        // hidden; updateSearchMatchIndicator drives them from the live state.
        searchPanel = new SearchMatchPanel("Text to find in the configuration sections — labels and values (passwords are never matched)");
        searchPanel.setSearchTextListener(text -> applySearch(text, true));
        searchPanel.setSearchNavigationListener(this::navigateSearch);
        // Enter: jump to / advance the active match (the same as the console).
        searchPanel.setEnterListener(() -> navigateSearch(true));
        CheckboxGroupPanel stateFilter = new CheckboxGroupPanel("Show values");
        stateFilter.setName("configuration.stateFilter");
        showUnsaved = stateFilter.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        showSaved = stateFilter.addCheckbox("Saved", GuiColors.getSaved(), true);
        showUnsaved.setName("configuration.showUnsaved");
        showSaved.setName("configuration.showSaved");
        HelpButton stateHelp = new HelpButton();
        stateHelp.setToolTipText("Show values information");
        stateHelp.addActionListener(e -> HelpDialog.showValues(stateHelp,
                "Choose which configuration values to show.",
                List.of(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "The value has pending changes."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "The value matches its saved state."))));
        stateFilter.add(stateHelp);
        stateFilter.setChangeListener(button -> applyStateFilter());
        JPanel searchWrap = ConfigurationUtils.compactSearchFilterRow(stateFilter, searchPanel);
        applyStateFilter();
        JScrollPane searchScroll = new ResponsiveToolbarScrollPane(
                searchWrap, new Insets(0, SEARCH_ROW_INSET_LR_PX, 0, SEARCH_ROW_INSET_R_PX), false);
        searchScroll.setBorder(new EmptyBorder(SEARCH_ROW_PADDING_PX, 0, SEARCH_ROW_PADDING_PX, 0));
        // The profile-action toolbar (the node/profile/configuration pattern) sits
        // above the search row: New / Reset to Defaults / Reset to Saved / Reload /
        // Delete / Help, driving this profile's lifecycle.
        JPanel topArea = new JPanel(new BorderLayout(0, 0));
        topArea.setOpaque(false);
        topArea.add(buildProfileToolbar(), BorderLayout.NORTH);
        topArea.add(searchScroll, BorderLayout.CENTER);
        add(topArea, BorderLayout.NORTH);
        JScrollPane sectionsScroll = new WizardScrollPane(sectionsPanel,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        sectionsScroll.setName("configuration.sectionsScroll");
        sectionsScroll.setBorder(BorderFactory.createEmptyBorder());
        sectionsScroll.getVerticalScrollBar().setUnitIncrement(16);
        add(sectionsScroll, BorderLayout.CENTER);

        // Re-evaluate the gating whenever the lifecycle state changes.
        stateListener = (previous, current) -> SwingUtilities.invokeLater(this::refresh);
        tasks.addListener(stateListener);
        // Fully constructed now: queued state callbacks (fired during the
        // step onEnter/onExit EDT flushes) may safely reach refresh().
        constructed = true;
        refresh();
    }

    private void applyStateFilter() {
        boolean unsaved = showUnsaved.isSelected();
        boolean saved = showSaved.isSelected();
        initializer.setExternalInitializationStateFilter(unsaved, saved);
        databasesStep.setExternalStateFilter(unsaved, saved);
        usersStep.setExternalStateFilter(unsaved, saved);
        applySearch(searchPanel.getSearchText(), false);
    }

    /** Appends a section to the vertical stack with the standard gap. */
    private void addSection(JPanel section) {
        if (sectionsPanel.getComponentCount() > 0) {
            sectionsPanel.add(Box.createVerticalStrut(SECTION_GAP_PX));
        }
        section.setAlignmentX(LEFT_ALIGNMENT);
        sectionsPanel.add(section);
    }

    // ── Section builders ────────────────────────────────────────────────────

    /**
     * Engine &amp; Installation (always enabled): the wizard's own download/install UI
     * (SSOT — {@code MariaDBLegacyProfilePanel.downloadContentForProfile}) embedded
     * inline, so the section shows the exact same version selection, progress and
     * profile path as the install wizard.
     * <p>
     * The wizard drives its "Download &amp; Install" primary button (the bottom bar,
     * next to Cancel) from the step; the configuration surface embeds the
     * DOWNLOAD_ONLY content, which keeps that button hidden — so the section carries
     * the SAME action in its own titled border panel (the node pattern: an action
     * row below the content, {@code [action] [?]}). "Remove &amp; Uninstall" is
     * visible only while there is something to remove (the wizard's rule).
     * </p>
     */
    private JPanel buildEngineSection() {
        installer = MariaDBLegacyProfilePanel.downloadContentForProfile(profile);
        installer.setStateChangeCallback(this::refresh);
        customizeStepPanel(installer, "Engine & Installation");
        JPanel body = sectionBody();
        body.add(installer, BorderLayout.CENTER);

        downloadActionButton = actionButton("Download & Install",
                "Download and install the selected portable MariaDB version into this profile.",
                installer::triggerDownload);
        downloadActionButton.setName("engine.downloadAction");
        HelpButton help = new HelpButton();
        help.setToolTipText("Engine & Installation information");
        help.addActionListener(e -> {
            JPanel content = HelpDialog.profileContent("Engine & Installation",
                    "Downloads a portable MariaDB server and installs it into this profile. "
                    + "The binaries stay profile-local — no system-wide service is created.");
            HelpDialog.addSubsection(content, "Download & Install");
            content.add(HelpDialog.paragraph(
                    "Installs the selected version (major.minor.patch) into this profile. "
                    + "The action is enabled once the version list is loaded and a "
                    + "download exists for the current OS."));
            HelpDialog.addSubsection(content, "Remove & Uninstall");
            content.add(HelpDialog.paragraph(
                    "Removes all database binaries and data files from this profile, "
                    + "resetting it to a clean state (asks for confirmation)."));
            HelpDialog.show(help, "Engine & Installation", content);
        });
        body.add(actionRow(downloadActionButton, help), BorderLayout.SOUTH);
        return titledSection("Engine & Installation", body);
    }

    /**
     * Instance (enabled once installed): the wizard's own initialization UI (SSOT —
     * {@code MariaDBLegacyProfilePanel.initializeContentForProfile}) embedded inline:
     * the my.ini connection facts (port, data directory, max connections).
     * <p>
     * The wizard drives its "Initialize Database" primary button (next to Cancel)
     * from the step; the embedded INITIALIZE_ONLY content keeps that button hidden —
     * so the section carries the SAME action in its own titled border panel.
     * The action is visible until the instance is initialized (the wizard reverts
     * the button to plain navigation once initialized).
     * </p>
     */
    private JPanel buildInstanceSection() {
        initializer = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
        initializer.setStateChangeCallback(() -> {
            refresh();
            notifyDirtyStatusChanged();
        });
        customizeStepPanel(initializer, "Instance");
        JPanel body = sectionBody();
        body.add(initializer, BorderLayout.CENTER);

        initializeActionButton = actionButton("Initialize Database",
                "Initializes the MariaDB instance in the profile folder (writes my.ini and the data directory).",
                initializer::triggerInitialization);
        initializeActionButton.setName("instance.initializeAction");
        HelpButton help = new HelpButton();
        help.setToolTipText("Instance information");
        help.addActionListener(e -> {
            JPanel content = HelpDialog.profileContent("Instance",
                    "The MariaDB instance settings (my.ini): port, data directory and "
                    + "connection limits for this profile.");
            HelpDialog.addSubsection(content, "Initialize Database");
            content.add(HelpDialog.paragraph(
                    "Creates the instance in the profile folder (data directory + my.ini) "
                    + "from the settings above. Once initialized, the action is no longer "
                    + "offered (the Databases and Users sections become available)."));
            HelpDialog.show(help, "Instance", content);
        });
        JPanel instanceSouth = new JPanel(new BorderLayout(0, 4));
        instanceSouth.setOpaque(false);
        instanceSouth.add(actionRow(initializeActionButton, help), BorderLayout.NORTH);
        instanceSouth.add(buildAutoLifecycleRow(), BorderLayout.SOUTH);
        body.add(instanceSouth, BorderLayout.SOUTH);
        return titledSection("Instance", body);
    }

    /**
     * The auto start/stop row of the Instance section. These two flags are the
     * single source of truth for the application-managed lifecycle of this database
     * instance (auto-start on launch, auto-stop on shutdown) and are persisted
     * directly to the profile's metadata file; the Node Configuration panel edits
     * the same flags for the currently-linked profile.
     */
    private JPanel buildAutoLifecycleRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, ACTION_ROW_GAP_PX, 0));
        row.setOpaque(false);
        autoStartCheck = new JCheckBox("Auto-start with the application");
        autoStopCheck = new JCheckBox("Auto-stop on shutdown");
        autoStartCheck.setName("instance.autoStartCheck");
        autoStopCheck.setName("instance.autoStopCheck");
        autoStartCheck.setSelected(profile.isAutoStart());
        autoStopCheck.setSelected(profile.isAutoStop());
        autoStartCheck.setToolTipText("When checked, the application starts this MariaDB instance when it launches.");
        autoStopCheck.setToolTipText("When checked, the application stops this MariaDB instance when it shuts down.");
        autoStartCheck.addActionListener(ignored -> persistAutoLifecycle());
        autoStopCheck.addActionListener(ignored -> persistAutoLifecycle());
        row.add(autoStartCheck);
        row.add(autoStopCheck);
        return row;
    }

    /** Persists the current auto start/stop checkbox state to the profile metadata. */
    private void persistAutoLifecycle() {
        boolean start = autoStartCheck.isSelected();
        boolean stop = autoStopCheck.isSelected();
        try {
            profile.setAutoStartAndStop(start, stop);
        } catch (Exception e) {
            LOGGER.warn("Could not save auto start/stop for MariaDB profile '{}': {}",
                    profile.getProfileName(), e.getMessage());
        }
    }

    /**
     * Users &amp; Grants (enabled once initialized): the wizard's own users UI (SSOT —
     * {@code MariaDBUsersStep}) embedded inline, so the section shows the exact same
     * user-management interface as the install wizard. The {@link #customizeStepPanel}
     * hook lets this panel adapt the embedded UI (appearance/functionality) without
     * affecting the wizard, which uses the step directly.
     * <p>
     * A {@link WizardContext} carrying the profile name is bound via
     * {@code onEnter(...)} so the step's Save / Reset / Check-server actions can
     * resolve the profile and its provisioning service (the wizard calls the same
     * entry point when the user navigates to the step).
     * </p>
     */
    private JPanel buildUsersSection() {
        usersStep = new MariaDBUsersStep(this::provisioningService, false);
        usersStep.hideEmbeddedHeading();
        usersStep.onEnter(context);
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setOpaque(false);
        JPanel admin = new JPanel(new FlowLayout(FlowLayout.LEFT, ACTION_ROW_GAP_PX, 0));
        admin.setOpaque(false);
        adminAccountField = new JTextField(profile.getAdminUsername(), 12);
        adminAccountField.setName("users.adminAccount");
        adminAccountField.setEditable(false);
        adminAccountField.getAccessibleContext().setAccessibleName("Profile administrator account");
        JButton change = new JButton("Change credentials");
        change.setName("users.changeAdminCredentials");
        change.addActionListener(event -> changeAdminCredentials());
        HelpButton help = new HelpButton();
        help.setToolTipText("Administrator account information");
        help.addActionListener(event -> HelpDialog.showValues(help,
                "The administrator performs database and user operations. "
                        + "Credential changes apply to the running server and the profile.",
                List.of()));
        admin.add(new JLabel("Profile administrator"));
        admin.add(adminAccountField);
        admin.add(change);
        admin.add(help);
        body.add(new ResponsiveToolbarScrollPane(admin, new Insets(0, 0, 0, 0), false), BorderLayout.NORTH);
        body.add(usersStep.getPanel(), BorderLayout.CENTER);
        return titledStepSection("Users & Grants", body);
    }

    /**
     * Databases (enabled once initialized): the wizard's own databases UI (SSOT —
     * {@code MariaDBDatabasesStep}) embedded inline, so the section shows the exact same
     * database-management interface as the install wizard. The {@link #customizeStepPanel}
     * hook lets this panel adapt the embedded UI (appearance/functionality) without
     * affecting the wizard, which uses the step directly.
     * <p>
     * A {@link WizardContext} carrying the profile name is bound via
     * {@code onEnter(...)} so the step's Save / Reset / Test-access actions can
     * resolve the profile and its provisioning service (the wizard calls the same
     * entry point when the user navigates to the step).
     * </p>
     */
    private JPanel buildDatabasesSection() {
        databasesStep = new MariaDBDatabasesStep(this::provisioningService);
        databasesStep.setChangeAdminCredentialsHandler(this::changeAdminCredentials);
        databasesStep.hideEmbeddedHeading();
        databasesStep.onEnter(context);
        return titledStepSection("Databases", databasesStep.getPanel());
    }

    private void changeAdminCredentials() {
        try {
            profile.reloadSavedAdminCredentials();
        } catch (java.io.IOException e) {
            LOGGER.warn("Cannot reload saved administrator credentials for '{}'.", profile.getProfileName());
            JOptionPane.showMessageDialog(this, "Cannot read the saved administrator credentials. Reopen the profile.",
                    "Change admin credentials", JOptionPane.ERROR_MESSAGE);
            return;
        }
        adminAccountField.setText(profile.getAdminUsername());
        JTextField user = new JTextField(profile.getAdminUsername(), 20);
        JPasswordField password = new JPasswordField(20);
        JPasswordField confirmation = new JPasswordField(20);
        JPanel fields = new JPanel(new net.miginfocom.swing.MigLayout("wrap 2", "[][grow,fill]"));
        fields.add(new JLabel("Current admin"));
        fields.add(new JLabel(profile.getAdminUsername()));
        fields.add(new JLabel("New admin"));
        fields.add(user, "growx");
        fields.add(new JLabel("New password"));
        fields.add(password, "growx");
        fields.add(new JLabel("Confirm password"));
        fields.add(confirmation, "growx");
        if (JOptionPane.showConfirmDialog(this, fields, "Change server admin credentials",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        String newPassword = new String(password.getPassword());
        if (!newPassword.equals(new String(confirmation.getPassword()))) {
            JOptionPane.showMessageDialog(this, "The new passwords do not match.",
                    "Change admin credentials", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (newPassword.isEmpty() && JOptionPane.showConfirmDialog(this,
                "The administrator password will be empty. Continue?", "Empty admin password",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
            return;
        }
        String newUser = user.getText().trim();
        try {
            MariadbProvisioningService service = MariadbProvisioningService.production(profile);
            var result = WizardBusy.call(SwingUtilities.getWindowAncestor(this), "Changing admin credentials ...",
                    () -> service.changeAdminCredentials(newUser, newPassword));
            if (result.isFailure()) {
                JOptionPane.showMessageDialog(this, result.error(), "Change admin credentials",
                        JOptionPane.ERROR_MESSAGE);
            } else {
                databasesStep.setVerifiedAdminCredentials(newUser, newPassword);
                adminAccountField.setText(newUser);
                JOptionPane.showMessageDialog(this, "Server admin credentials changed.",
                        "Change admin credentials", JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (IllegalArgumentException e) {
            JOptionPane.showMessageDialog(this, e.getMessage(), "Change admin credentials", JOptionPane.ERROR_MESSAGE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            JOptionPane.showMessageDialog(this, "The operation was interrupted. Verify the server credentials.",
                    "Change admin credentials", JOptionPane.ERROR_MESSAGE);
        } catch (Exception e) {
            LOGGER.error("Admin credential operation failed unexpectedly: {}", e.getClass().getSimpleName());
            JOptionPane.showMessageDialog(this, "The operation failed unexpectedly. Verify the server credentials.",
                    "Change admin credentials", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Builds the {@link WizardContext} for the embedded wizard steps: a minimal
     * context carrying only the profile name (the steps read {@code context.getName()}
     * to resolve the profile and its provisioning service). No wizard-navigation
     * state (network, ports, drafts) is populated — the steps only need the name
     * for their save / reset / inspect actions.
     */
    private WizardContext configurationContext() {
        WizardContext ctx = new WizardContext();
        ctx.setName(profile.getProfileName());
        ctx.setAdminUsername(profile.getAdminUsername());
        ctx.setAdminPassword(profile.getAdminPassword());
        return ctx;
    }

    private MariadbProvisioningService provisioningService(WizardContext context) {
        return MariadbProvisioningService.production(MariadbProfile.forInstallation(profile.getProfileName()),
                (saved, keys) -> {
                    profile.acceptCommittedProvisioningMetadata(saved, keys);
                    if (keys.contains("adminUsername")) {
                        SwingUtilities.invokeLater(() -> {
                            if (!disposed) adminAccountField.setText(profile.getAdminUsername());
                        });
                    }
                });
    }

    private void refreshDatabaseChoices() {
        databasesStep.onExit(context);
        usersStep.onEnter(context);
    }

    // ── Gating + refresh ────────────────────────────────────────────────────

    /**
     * Re-evaluates the dependency gating from the current profile facts and
     * re-renders the status rows. A section is enabled only when its
     * precondition is met (installed → instance/maintenance; initialized →
     * users/databases/grants). The section action buttons mirror the same
     * facts: "Download &amp; Install" while not installed (enabled by the
     * installer's readiness SSOT), "Remove &amp; Uninstall" once installed,
     * "Initialize Database" until the instance is initialized.
     * Called on construction and on every lifecycle state change.
     */
    public void refresh() {
        if (!constructed || disposed) {
            return; // mid-construction state callback — the sections are not ready
        }
        boolean installed = profile.isInstalled();
        boolean initialized = profile.isInstanceInitialized();

        setSectionEnabled(instanceSection, installed);
        setSectionEnabled(usersSection, initialized);
        setSectionEnabled(databasesSection, initialized);

        // The section actions (the wizard's primary buttons, in the titled
        // sections): visible while their step is still pending.
        if (downloadActionButton != null) {
            downloadActionButton.setVisible(!installed);
            downloadActionButton.setEnabled(installer.isDownloadReady());
        }
        if (initializeActionButton != null) {
            initializeActionButton.setVisible(!initialized);
        }
    }

    // ── Host dirty/close contract (plan §3.4) ────────────────────────────────

    /**
     * The host unsaved-changes contract: {@code true} when the embedded
     * Instance, Users &amp; Grants or Databases editor holds edits that have not
     * been saved to the server or profile.
     * <p>
     * The predicate is the embedded steps' own row state — the same rows the
     * editors draw with the {@code *} unsaved marker — so the host's
     * close-warn matches what the user sees on screen.
     * </p>
     *
     * @return {@code true} when at least one embedded editor row is unsaved
     * @see MariaDBDatabasesStep#hasUnsavedChanges()
     * @see MariaDBUsersStep#hasUnsavedChanges()
     */
    public boolean hasUnsavedChanges() {
        if (!constructed) {
            return false; // mid-construction — no editor state exists yet
        }
        return initializer.hasEditedInitializationValues()
                || usersStep.hasUnsavedChanges() || databasesStep.hasUnsavedChanges();
    }

    /**
     * The host-contract unsaved-changes report for this panel (redesign plan
     * §3.4): the report text when {@link #hasUnsavedChanges()} is true,
     * otherwise {@code null} (nothing to warn about).
     *
     * @return the unsaved-changes report, or {@code null} when clean
     */
    public String getUnsavedChangesReport() {
        return hasUnsavedChanges()
                ? "The MariaDB configuration has unsaved changes (instance settings, accounts, permissions or databases)."
                : null;
    }

    void setOnDirtyStatusChanged(Runnable listener) {
        dirtyStatusListener = listener;
    }

    private void notifyDirtyStatusChanged() {
        if (constructed && !disposed && dirtyStatusListener != null) dirtyStatusListener.run();
    }

    // ── Profile toolbar (node/profile/configuration pattern) ────────────────

    /**
     * Sets the host-level profile lifecycle (the tab container drives New / Delete).
     *
     * @param host the owning engine panel (never {@code null} in normal use)
     */
    void setProfileHost(DatabaseProfileHost host) {
        this.profileHost = host;
    }

    /**
     * Builds the profile-action toolbar (the node/profile/configuration pattern):
     * six icon buttons — New, Reset to Defaults, Reset to Saved, Reload, Delete and
     * Help — sized, spaced and wrapped exactly like the shared profile toolbars
     * (the SQLite / module-logging SSOT). New and Delete are driven by the host
     * ({@link #profileHost}); the rest act on this profile's editor.
     *
     * @return the responsive toolbar scroll pane to add at the top of the panel
     */
    private JScrollPane buildProfileToolbar() {
        JPanel row = ConfigurationUtils.createProfileToolbarRow();

        newProfileBtn = new JButton();
        newProfileBtn.setName("profileToolbar.newProfile");
        newProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "New Profile<br><br>Creates a new MariaDB profile via the setup wizard "
                        + "(engine install + optional database setup)."));
        newProfileBtn.addActionListener(e -> openNewProfile());
        row.add(newProfileBtn);

        resetDefaultsBtn = new JButton();
        resetDefaultsBtn.setName("profileToolbar.resetDefaults");
        resetDefaultsBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Defaults<br><br>Copies the MariaDB engine's built-in default instance values "
                        + "into the current editor (unsaved). Does not write the configuration file."));
        resetDefaultsBtn.addActionListener(e -> resetToDefaults());
        row.add(resetDefaultsBtn);

        resetSavedBtn = new JButton();
        resetSavedBtn.setName("profileToolbar.resetSaved");
        resetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Discards unsaved changes, restoring the editor to the profile's "
                        + "saved (on-disk) content. Does not save."));
        resetSavedBtn.addActionListener(e -> resetFromSaved());
        row.add(resetSavedBtn);

        reloadProfileBtn = new JButton();
        reloadProfileBtn.setName("profileToolbar.reload");
        reloadProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reload Configuration<br><br>Re-reads this profile from disk (e.g. after external edits). "
                        + "Unsaved changes in the editor are discarded."));
        reloadProfileBtn.addActionListener(e -> reloadProfile());
        row.add(reloadProfileBtn);

        deleteProfileBtn = new JButton();
        deleteProfileBtn.setName("profileToolbar.delete");
        deleteProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Delete Profile<br><br>Permanently deletes this MariaDB profile. If the instance is running "
                        + "it is stopped first, the profile directory is removed and the tab closed."));
        deleteProfileBtn.addActionListener(e -> deleteProfile());
        row.add(deleteProfileBtn);

        // New / Reset to Defaults / Reload / Delete map to the profile-action icon
        // catalog; Reset to Saved and Help are styled explicitly (the disk glyph in
        // the saved color, the question-circle glyph in the button color).
        ConfigurationUtils.configureProfileToolbar(newProfileBtn, null, null, null, deleteProfileBtn,
                reloadProfileBtn, null, resetDefaultsBtn, null, null);
        ConfigurationUtils.styleProfileIconButton(resetSavedBtn, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());

        JButton helpBtn = new JButton();
        helpBtn.setName("profileToolbar.help");
        helpBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Help<br><br>Explains MariaDB profiles and the actions available in this toolbar."));
        helpBtn.addActionListener(e -> showProfileHelp());
        ConfigurationUtils.styleProfileIconButton(helpBtn, FontAwesome.QUESTION_CIRCLE, GuiColors.getButtonIcon(),
                GuiConstants.getToolBarIconSize());
        row.add(helpBtn);

        return ConfigurationUtils.wrapProfileToolbarRow(row);
    }

    /** New Profile toolbar action — the host opens the engine's new-profile wizard. */
    private void openNewProfile() {
        if (profileHost != null) {
            profileHost.openNewProfile();
        }
    }

    /** Delete Profile toolbar action — the host confirms, stops (if running) and removes. */
    private void deleteProfile() {
        if (profileHost != null) {
            profileHost.deleteProfile(profile.getProfileName());
        }
    }

    /** Reset to Defaults — sets the instance settings to the engine defaults (unsaved). */
    private void resetToDefaults() {
        profile.resetConfigurationToDefaults();
        initializer.updateUIFromData();
        refresh();
        notifyDirtyStatusChanged();
    }

    /** Reset to Saved — discards unsaved changes, restoring the editor to the saved state. */
    private void resetFromSaved() {
        refreshEditorFromProfile();
    }

    /** Reload — (confirming while dirty) re-reads the profile from disk and refreshes the editor. */
    private void reloadProfile() {
        if (hasUnsavedChanges()) {
            Object[] options = { "Discard and Reload", "Cancel" };
            int result = JOptionPane.showOptionDialog(this,
                    "You have unsaved changes. Are you sure you want to reload from disk and discard these changes?",
                    "Confirm Reload", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]);
            if (result != JOptionPane.YES_OPTION) {
                return;
            }
        }
        try {
            profile.reloadFromDisk();
        } catch (java.io.IOException e) {
            LOGGER.error("Failed to reload MariaDB profile '{}'", profile.getProfileName(), e);
            JOptionPane.showMessageDialog(this, "Failed to reload the profile: " + e.getMessage(),
                    "Reload", JOptionPane.ERROR_MESSAGE);
            return;
        }
        refreshEditorFromProfile();
    }

    /** Re-reads the instance editor and the embedded server-backed steps from the profile, then re-gates. */
    private void refreshEditorFromProfile() {
        initializer.updateUIFromData();
        databasesStep.onExit(context);
        usersStep.onExit(context);
        databasesStep.onEnter(context);
        usersStep.onEnter(context);
        refresh();
        notifyDirtyStatusChanged();
    }

    /**
     * Builds the structured help content for the Help button (the compact
     * {@link HelpDialog} with the toolbar actions listed alongside their actual
     * icons — the same pattern as the node configuration panel's help).
     */
    private void showProfileHelp() {
        JComponent content = HelpDialog.profileContent("MariaDB Profiles",
                "A MariaDB profile is a self-contained, portable MariaDB server (binaries, data and my.ini) "
                        + "with its own databases and users. Use the toolbar to manage profiles.");
        javax.swing.JTabbedPane tabs = HelpDialog.tabs();
        tabs.addTab("Toolbar actions", HelpDialog.toolbarActionsTab(
                new HelpDialog.ActionItem(newProfileBtn.getIcon(), "New Profile",
                        "Creates a new MariaDB profile via the setup wizard."),
                new HelpDialog.ActionItem(resetDefaultsBtn.getIcon(), "Reset to Defaults",
                        "Copies the engine's built-in default instance values into the editor (unsaved)."),
                new HelpDialog.ActionItem(resetSavedBtn.getIcon(), "Reset to Saved",
                        "Discards unsaved changes, restoring the editor to the profile's saved content."),
                new HelpDialog.ActionItem(reloadProfileBtn.getIcon(), "Reload Configuration",
                        "Re-reads the profile from disk, discarding unsaved changes."),
                new HelpDialog.ActionItem(deleteProfileBtn.getIcon(), "Delete Profile",
                        "Permanently deletes this profile (the instance is stopped first if running).")));
        content.add(tabs);
        HelpDialog.show(this, "MariaDB Profiles", content);
    }

    // ── Unified configuration search (plan §3.2 / §3.3) ──────────────────────

    /** The unified "Search" toolbar (the panel's single search box). */
    public SearchMatchPanel getSearchPanel() {
        return searchPanel;
    }

    void setProfileProgressSink(java.util.function.Consumer<String> sink) {
        installer.setProfileProgressSink(sink);
        initializer.setProfileProgressSink(sink);
    }

    /**
     * Applies the live search (redesign plan §3.3): clears the previous
     * highlights, collects every visible, non-sensitive occurrence across the
     * sections (labels and text values; passwords are never matched), marks
     * each occurrence, sets the "current/total" counter and — when
     * {@code scrollToActive} — scrolls the first match into view.
     * <p>
     * Hidden (gated / collapsed) content contributes no matches, so the
     * counters stay honest while a section is unavailable.
     * </p>
     *
     * @param text          the raw search text (null-safe)
     * @param scrollToActive scroll the first match into view (the text-change behavior)
     */
    private void applySearch(String text, boolean scrollToActive) {
        removeSearchListeners();
        clearSearchHighlights();
        searchMatches.clear();
        searchActiveIndex = -1;
        String query = text == null ? "" : text.trim();
        if (!query.isEmpty()) {
            Pattern pattern = Pattern.compile(Pattern.quote(query), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            collectMatches(sectionsPanel, pattern);
            if (!searchMatches.isEmpty()) {
                searchActiveIndex = 0;
            }
            paintAllMatches();
            observeSearchContent(sectionsPanel);
        }
        updateSearchMatchIndicator(query.isEmpty() || searchMatches.isEmpty() ? "" : formatSearchIndicator());
        if (scrollToActive && searchActiveIndex >= 0) {
            showActiveSearchMatch();
        }
        sectionsPanel.revalidate();
        sectionsPanel.repaint();
    }

    /**
     * Moves the active (strong) highlight to the next/previous match (wrapping)
     * and scrolls it into view — the console's chevron behavior. A no-op while
     * there is no non-empty query or no match.
     *
     * @param next {@code true} for the next match, {@code false} for the previous
     */
    private void navigateSearch(boolean next) {
        String query = searchPanel.getSearchText().trim();
        if (query.isEmpty() || searchMatches.isEmpty()) {
            return;
        }
        int count = searchMatches.size();
        int oldIndex = searchActiveIndex;
        searchActiveIndex = next
                ? (searchActiveIndex + 1) % count
                : (searchActiveIndex - 1 + count) % count;
        if (oldIndex >= 0 && oldIndex < count && oldIndex != searchActiveIndex) {
            paintingSearch = true;
            try {
                paintMatch(searchMatches.get(oldIndex), false);
            } finally {
                paintingSearch = false;
            }
        }
        paintingSearch = true;
        try {
            paintMatch(searchMatches.get(searchActiveIndex), true);
        } finally {
            paintingSearch = false;
        }
        updateSearchMatchIndicator(formatSearchIndicator());
        showActiveSearchMatch();
    }

    /** @return the "current/total" indicator text (e.g. "1/23") — assumes a non-empty match list */
    private String formatSearchIndicator() {
        return (searchActiveIndex + 1) + "/" + searchMatches.size();
    }

    /**
     * Updates the match counter and the chevron visibility (the Node
     * configuration panel's rule): both are hidden when the indicator text is
     * empty (no query or no match).
     *
     * @param text the indicator text ("" hides the counter and the chevrons)
     */
    private void updateSearchMatchIndicator(String text) {
        boolean hasMatches = text != null && !text.isEmpty();
        searchPanel.setChevronsVisible(hasMatches);
        searchPanel.setMatchIndicatorText(text);
    }

    /** Removes every search highlight (bands, highlighter ranges, label backgrounds). */
    private void clearSearchHighlights() {
        comboRendererRestorers.values().forEach(Runnable::run);
        comboRendererRestorers.clear();
        for (Match match : searchMatches) {
            clearMatch(match);
        }
        searchMatches.clear();
        searchActiveIndex = -1;
    }

    /**
     * Recursively collects the visible, non-sensitive search occurrences in
     * display order. {@link JPasswordField} content is never searched (the
     * shared rule: passwords are out of search scope), and the search box's own
     * field lives outside the sections (it is not traversed).
     *
     * @param root  the container to scan (the section stack)
     * @param pattern the case-insensitive literal query
     */
    private void collectMatches(Container root, Pattern pattern) {
        for (Component child : root.getComponents()) {
            if (!child.isVisible()) {
                continue;
            }
            if (child instanceof JPasswordField) {
                continue; // never search password content
            }
            if (child instanceof JComboBox<?> combo && !combo.isEditable()) {
                collectComboMatches(combo, pattern);
            } else if (child instanceof SearchMatchLabel label) {
                addOccurrences(label, label.getText(), pattern);
            } else if (child instanceof JLabel label) {
                Object view = label.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey);
                if (view instanceof javax.swing.text.View htmlView) {
                    try {
                        javax.swing.text.Document document = htmlView.getDocument();
                        addOccurrences(label, document.getText(0, document.getLength()), pattern);
                    } catch (BadLocationException e) {
                        LOGGER.warn("Cannot search an HTML label", e);
                    }
                } else {
                    addOccurrences(label, label.getText(), pattern);
                }
            } else if (child instanceof JTextComponent text) {
                try {
                    addOccurrences(text, text.getDocument().getText(0, text.getDocument().getLength()), pattern);
                } catch (BadLocationException e) {
                    LOGGER.warn("Cannot search a text component", e);
                }
            } else if (child instanceof Container nested) {
                collectMatches(nested, pattern);
            }
        }
    }

    private <T> void collectComboMatches(JComboBox<T> combo, Pattern pattern) {
        int selected = combo.getSelectedIndex();
        if (selected < 0 || combo.getRenderer() == null) {
            return;
        }
        Component rendered = combo.getRenderer().getListCellRendererComponent(
                new javax.swing.JList<T>(), combo.getItemAt(selected), -1, false, false);
        if (rendered instanceof JLabel label) {
            addOccurrences(combo, label.getText(), pattern);
        }
    }

    private void observeSearchContent(Container root) {
        java.awt.event.ContainerListener containerListener = new java.awt.event.ContainerAdapter() {
            @Override public void componentAdded(java.awt.event.ContainerEvent e) { queueSearchRefresh(); }
            @Override public void componentRemoved(java.awt.event.ContainerEvent e) { queueSearchRefresh(); }
        };
        root.addContainerListener(containerListener);
        searchListenerRemovers.add(() -> root.removeContainerListener(containerListener));
        for (Component child : root.getComponents()) {
            if (child instanceof JPasswordField) {
                continue;
            }
            java.awt.event.ComponentListener visibilityListener = new java.awt.event.ComponentAdapter() {
                @Override public void componentShown(java.awt.event.ComponentEvent e) { queueSearchRefresh(); }
                @Override public void componentHidden(java.awt.event.ComponentEvent e) { queueSearchRefresh(); }
            };
            child.addComponentListener(visibilityListener);
            searchListenerRemovers.add(() -> child.removeComponentListener(visibilityListener));
            if (child instanceof JComboBox<?> combo) {
                java.awt.event.ActionListener listener = e -> queueSearchRefresh();
                combo.addActionListener(listener);
                searchListenerRemovers.add(() -> combo.removeActionListener(listener));
            }
            if (child instanceof JLabel label) {
                java.beans.PropertyChangeListener listener = e -> queueSearchRefresh();
                label.addPropertyChangeListener("text", listener);
                searchListenerRemovers.add(() -> label.removePropertyChangeListener("text", listener));
            } else if (child instanceof JTextComponent text) {
                javax.swing.text.Document document = text.getDocument();
                javax.swing.event.DocumentListener listener = new javax.swing.event.DocumentListener() {
                    @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { queueSearchRefresh(); }
                    @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { queueSearchRefresh(); }
                    @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { queueSearchRefresh(); }
                };
                document.addDocumentListener(listener);
                searchListenerRemovers.add(() -> document.removeDocumentListener(listener));
            }
            if (child instanceof Container nested) {
                observeSearchContent(nested);
            }
        }
    }

    private void queueSearchRefresh() {
        if (paintingSearch || searchRefreshQueued || disposed) {
            return;
        }
        searchRefreshQueued = true;
        SwingUtilities.invokeLater(() -> {
            searchRefreshQueued = false;
            if (!disposed && !searchPanel.getSearchText().isBlank()) {
                applySearch(searchPanel.getSearchText(), false);
            }
        });
    }

    private void removeSearchListeners() {
        searchListenerRemovers.forEach(Runnable::run);
        searchListenerRemovers.clear();
    }

    /** Appends one {@link Match} per non-overlapping occurrence in {@code text}. */
    private void addOccurrences(JComponent component, String text, Pattern pattern) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            searchMatches.add(new Match(component, matcher.start(), matcher.end() - matcher.start()));
        }
    }

    /** Paints every match (the active one in the strong palette color). */
    private void paintAllMatches() {
        for (int i = 0; i < searchMatches.size(); i++) {
            paintMatch(searchMatches.get(i), i == searchActiveIndex);
        }
    }

    /**
     * Paints (or re-paints) a single match with the active or the plain palette
     * color. For a {@link SearchMatchLabel} the label's bands are recomputed as
     * a whole (all of its occurrences, the active one in the strong color).
     */
    private void paintMatch(Match match, boolean active) {
        if (match.component instanceof SearchMatchLabel label) {
            paintLabelBands(label);
            return;
        }
        if (match.component instanceof JComboBox<?> combo) {
            installComboSearchRenderer(combo);
            combo.repaint();
            return;
        }
        if (match.component instanceof JTextComponent text) {
            // addHighlight(start, end, painter) lives on DefaultHighlighter
            // (the Highlighter interface only manages Highlight objects). JDK 25
            // declares the return as Object — cast it to the known Highlight.
            if (text.getHighlighter() instanceof DefaultHighlighter defaultHighlighter) {
                try {
                    if (match.highlight != null) {
                        defaultHighlighter.removeHighlight(match.highlight);
                    }
                    @SuppressWarnings("unchecked")
                    Highlighter.Highlight highlight =
                            (Highlighter.Highlight) defaultHighlighter.addHighlight(match.start, match.start + match.length,
                                    active ? SearchValueHighlight.PAINTER_ACTIVE : SearchValueHighlight.PAINTER);
                    match.highlight = highlight;
                } catch (BadLocationException e) {
                    // The component's text changed between collecting and painting
                    // the match (e.g. the user typed) — skip this stale occurrence.
                    LOGGER.debug("Skipping stale search highlight at [{}..{}): {}",
                            match.start, match.start + match.length, e.getMessage());
                }
            }
        } else if (match.component instanceof JLabel label) {
            // Plain labels cannot paint per-range bands — mark ONLY the matched
            // ranges by embedding background-color spans into the label's text
            // (JLabel renders basic HTML); the rest of the text stays untouched.
            paintPlainLabel(label);
        }
    }

    private <T> void installComboSearchRenderer(JComboBox<T> combo) {
        if (comboRendererRestorers.containsKey(combo)) {
            return;
        }
        javax.swing.ListCellRenderer<? super T> original = combo.getRenderer();
        LabelUI[] wrappedUi = new LabelUI[1];
        JLabel[] wrappedLabel = new JLabel[1];
        javax.swing.ListCellRenderer<T> highlighted = (list, value, index, selected, focused) -> {
            Component rendered = original.getListCellRendererComponent(list, value, index, selected, focused);
            if (index == -1 && rendered instanceof JLabel label && label.getText() != null
                    && !label.getText().regionMatches(true, 0, "<html", 0, 5)) {
                List<Match> matches = new ArrayList<>();
                for (Match match : searchMatches) {
                    if (match.component == combo && match.start + match.length <= label.getText().length()) {
                        matches.add(match);
                    }
                }
                if (!matches.isEmpty()) {
                    label.setText(markedText(label.getText(), matches));
                }
            }
            if (rendered instanceof JLabel label && javax.swing.plaf.basic.BasicHTML.isHTMLString(label.getText())) {
                HtmlSearchLabelUI ui = htmlLabelUIs.get(label);
                if (ui == null || label.getUI() != ui) {
                    ui = new HtmlSearchLabelUI(label.getUI());
                    htmlLabelUIs.put(label, ui);
                    label.setUI(ui);
                    wrappedUi[0] = ui.delegate;
                    wrappedLabel[0] = label;
                }
            }
            return rendered;
        };
        combo.setRenderer(highlighted);
        comboRendererRestorers.put(combo, () -> {
            if (combo.getRenderer() == highlighted) {
                combo.setRenderer(original);
            }
            if (wrappedLabel[0] != null) {
                HtmlSearchLabelUI ui = htmlLabelUIs.remove(wrappedLabel[0]);
                if (ui != null && wrappedLabel[0].getUI() == ui) {
                    wrappedLabel[0].setUI(wrappedUi[0]);
                }
            }
        });
    }

    /**
     * Re-highlights a plain {@link JLabel} (ALL of its current matches) by
     * embedding a background-color span around each occurrence — only the
     * matched text ranges are marked, the label's full text otherwise stays
     * intact. Occurrences whose range no longer fits the label's current text
     * (the label changed since collection) leave the label alone, and labels
     * that already carry HTML markup are highlighted in their rendered document
     * without changing the markup.
     */
    private void paintPlainLabel(JLabel label) {
        String base = label.getText();
        for (Match match : searchMatches) {
            if (match.component == label && match.originalText != null
                    && match.paintedHtml != null && match.paintedHtml.equals(base)) {
                base = match.originalText;
                break;
            }
        }
        if (base == null || base.isEmpty()) {
            return;
        }
        List<Match> labelMatches = new ArrayList<>();
        for (Match m : searchMatches) {
            if (m.component == label) {
                labelMatches.add(m);
            }
        }
        if (labelMatches.isEmpty()) {
            return;
        }
        if (javax.swing.plaf.basic.BasicHTML.isHTMLString(base)) {
            paintHtmlLabel(label);
            return;
        }
        // Every range must still fit the label's current text — otherwise the
        // label changed and painting stale ranges would mark the wrong text.
        for (Match m : labelMatches) {
            if (m.start < 0 || m.start + m.length > base.length()) {
                return;
            }
        }
        String html = markedText(base, labelMatches);
        label.setText(html);
        for (Match m : labelMatches) {
            m.originalText = base;
            m.paintedHtml = html;
        }
    }

    private void paintHtmlLabel(JLabel label) {
        HtmlSearchLabelUI ui = htmlLabelUIs.get(label);
        if (ui == null || label.getUI() != ui) {
            ui = new HtmlSearchLabelUI(label.getUI());
            htmlLabelUIs.put(label, ui);
            label.setUI(ui);
        }
        label.repaint();
    }

    // Swing's HTML views do not reliably repaint dynamically changed background attributes.
    private final class HtmlSearchLabelUI extends LabelUI {
        private final LabelUI delegate;

        private HtmlSearchLabelUI(LabelUI delegate) {
            this.delegate = delegate;
        }

        @Override public void installUI(JComponent component) { delegate.installUI(component); }
        @Override public void uninstallUI(JComponent component) { delegate.uninstallUI(component); }
        @Override public java.awt.Dimension getPreferredSize(JComponent component) { return delegate.getPreferredSize(component); }
        @Override public java.awt.Dimension getMinimumSize(JComponent component) { return delegate.getMinimumSize(component); }
        @Override public java.awt.Dimension getMaximumSize(JComponent component) { return delegate.getMaximumSize(component); }
        @Override public int getBaseline(JComponent component, int width, int height) {
            // BasicComboBoxUI and BasicLabelUI subtract insets (and combo arrow
            // width) before calling BasicHTML.getHTMLBaseline, which throws
            // IllegalArgumentException if the remaining width or height is < 0
            // and aborts the enclosing BoxLayout (leaving xTotal null).
            java.awt.Insets insets = component.getInsets();
            int innerWidth = width - (insets == null ? 0 : insets.left + insets.right);
            int innerHeight = height - (insets == null ? 0 : insets.top + insets.bottom);
            if (innerWidth < 0 || innerHeight < 0) {
                return -1;
            }
            return delegate.getBaseline(component, width, height);
        }
        @Override public Component.BaselineResizeBehavior getBaselineResizeBehavior(JComponent component) {
            return delegate.getBaselineResizeBehavior(component);
        }

        @Override
        public void paint(java.awt.Graphics graphics, JComponent component) {
            JLabel label = (JLabel) component;
            Object property = label.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey);
            if (property instanceof View view) {
                java.awt.Insets insets = label.getInsets();
                java.awt.Rectangle available = new java.awt.Rectangle(insets.left, insets.top,
                        label.getWidth() - insets.left - insets.right,
                        label.getHeight() - insets.top - insets.bottom);
                java.awt.Rectangle text = new java.awt.Rectangle();
                javax.swing.Icon icon = label.isEnabled() ? label.getIcon() : label.getDisabledIcon();
                SwingUtilities.layoutCompoundLabel(label, graphics.getFontMetrics(label.getFont()),
                        label.getText(), icon, label.getVerticalAlignment(), label.getHorizontalAlignment(),
                        label.getVerticalTextPosition(), label.getHorizontalTextPosition(),
                        available, new java.awt.Rectangle(), text, label.getIconTextGap());
                for (Match match : searchMatches) {
                    if (match.component != label) continue;
                    graphics.setColor(colorForMatch(match));
                    for (int i = match.start; i < match.start + match.length; i++) {
                        try {
                            java.awt.Rectangle from = view.modelToView(i, text, Position.Bias.Forward).getBounds();
                            java.awt.Rectangle to = view.modelToView(i + 1, text, Position.Bias.Backward).getBounds();
                            if (from.y == to.y && to.x != from.x) {
                                graphics.fillRect(Math.min(from.x, to.x), from.y,
                                        Math.abs(to.x - from.x), from.height);
                            }
                        } catch (BadLocationException e) {
                            LOGGER.debug("Skipping stale HTML search highlight at {}", i, e);
                            break;
                        }
                    }
                }
            }
            delegate.paint(graphics, component);
        }
    }

    private String markedText(String base, List<Match> labelMatches) {
        labelMatches.sort((a, b) -> Integer.compare(a.start, b.start));
        StringBuilder sb = new StringBuilder();
        int cursor = 0;
        for (Match m : labelMatches) {
            if (m.start < cursor) {
                continue;
            }
            sb.append(escapeHtmlForLabel(base.substring(cursor, m.start)));
            String hex = Integer.toHexString(colorForMatch(m).getRGB() & 0xFFFFFF);
            sb.append("<span style=\"background-color:#").append(hex).append("\">")
              .append(escapeHtmlForLabel(base.substring(m.start, m.start + m.length)))
              .append("</span>");
            cursor = m.start + m.length;
        }
        sb.append(escapeHtmlForLabel(base.substring(cursor)));
        return "<html>" + sb + "</html>";
    }

    /** True when the match is the current (strong) one. */
    private boolean isActiveMatch(Match m) {
        return searchActiveIndex >= 0 && searchMatches.get(searchActiveIndex) == m;
    }

    /** The match's palette color (active = strong, plain otherwise). */
    private Color colorForMatch(Match m) {
        return isActiveMatch(m) ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch();
    }

    /** Escapes HTML special characters for embedding inside a generated span. */
    private static String escapeHtmlForLabel(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Rebuilds the label's occurrence bands from the current match state. */
    private void paintLabelBands(SearchMatchLabel label) {
        List<SearchMatchLabel.HighlightBand> bands = new ArrayList<>();
        for (Match match : searchMatches) {
            if (match.component == label) {
                boolean matchActive = searchActiveIndex >= 0
                        && searchMatches.get(searchActiveIndex) == match;
                bands.add(new SearchMatchLabel.HighlightBand(match.start, match.length,
                        matchActive ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch()));
            }
        }
        label.setHighlightBands(bands);
    }

    /** Removes the highlight of a single match (idempotent). */
    private void clearMatch(Match match) {
        if (match.component instanceof SearchMatchLabel label) {
            label.clearHighlight();
        } else if (match.component instanceof JTextComponent text && match.highlight != null) {
            text.getHighlighter().removeHighlight(match.highlight);
            match.highlight = null;
        } else if (match.component instanceof JLabel label) {
            HtmlSearchLabelUI ui = htmlLabelUIs.remove(label);
            if (ui != null) {
                if (label.getUI() == ui) label.setUI(ui.delegate);
                label.repaint();
            } else if (match.paintedHtml != null && match.paintedHtml.equals(label.getText())) {
                // We still own the label's text (it is exactly the HTML we
                // painted) — restore the plain text. A label that updated its
                // text in the meantime is left untouched.
                label.setText(match.originalText);
                match.paintedHtml = null;
                match.originalText = null;
            }
        }
    }

    /** Scrolls the active match into the enclosing viewport (the Node reveal pattern). */
    private void showActiveSearchMatch() {
        if (searchActiveIndex < 0 || searchActiveIndex >= searchMatches.size()) {
            return;
        }
        JComponent target = searchMatches.get(searchActiveIndex).component;
        SwingUtilities.invokeLater(() -> revealActiveMatch(target, REVEAL_ATTEMPTS));
    }

    /**
     * Brings {@code target} into the enclosing viewport (the panel is hosted in a
     * scroll pane). Retries for a few event ticks: after a layout change the
     * viewport gets its size only on the next validate pass.
     *
     * @param target       the match component to reveal
     * @param attemptsLeft the remaining retry ticks
     */
    private void revealActiveMatch(JComponent target, int attemptsLeft) {
        if (attemptsLeft <= 0 || !target.isShowing()) {
            return;
        }
        for (Container parent = target.getParent(); parent != null; parent = parent.getParent()) {
            if (!(parent instanceof JViewport viewport) || viewport.getView() == null) {
                continue;
            }
            Rectangle view = viewport.getViewRect();
            if (view.isEmpty()) {
                SwingUtilities.invokeLater(() -> revealActiveMatch(target, attemptsLeft - 1));
                return;
            }
            Point topLeft = SwingUtilities.convertPoint(target, 0, 0, viewport.getView());
            Point bottomRight = SwingUtilities.convertPoint(target, target.getWidth(), target.getHeight(), viewport.getView());
            Rectangle bounds = new Rectangle(topLeft);
            bounds.add(bottomRight);
            if (!view.contains(bounds)) {
                int x = Math.max(0, Math.min(bounds.x, bounds.x + bounds.width - view.width));
                int y = Math.max(0, Math.min(bounds.y, bounds.y + bounds.height - view.height));
                viewport.setViewPosition(new Point(x, y));
            }
        }
        target.repaint();
    }

    // ── Component helpers (the Node visual language) ────────────────────────

    /** A section's body panel: transparent, BorderLayout, the standard inset. */
    private JPanel sectionBody() {
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(SECTION_INSET_PX, SECTION_INSET_PX, SECTION_INSET_PX, SECTION_INSET_PX));
        return body;
    }

    /** The standard action button (the Node button look — {@code fixComponentSize}). */
    private static JButton actionButton(String text, String tooltip, Runnable action) {
        JButton button = new JButton(text);
        ConfigurationUtils.fixComponentSize(button);
        button.setToolTipText(tooltip);
        button.setFocusable(false);
        button.addActionListener(e -> action.run());
        return button;
    }

    /**
     * The section action row (the node pattern): a transparent, left-aligned row
     * of the standard gap. The help button travels right after its action, the
     * node's {@code [action] [?]} placement.
     */
    private static JPanel actionRow(JComponent... components) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, ACTION_ROW_GAP_PX, 0));
        row.setOpaque(false);
        for (JComponent component : components) {
            row.add(component);
        }
        return row;
    }

    /**
     * Wraps a body panel in a titled-border section (the Node section look):
     * the palette title color, the standard border and a bold title font.
     */
    private JPanel titledSection(String title, JPanel body) {
        JPanel section = new JPanel(new BorderLayout());
        section.setOpaque(false);
        section.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        section.setBorder(new TitledBorder(
                BorderFactory.createLineBorder(GuiColors.getSeparator()),
                title,
                TitledBorder.LEFT, TitledBorder.TOP,
                new Font(Font.SANS_SERIF, Font.BOLD, 12),
                GuiColors.getButtonIcon()));
        section.add(body, BorderLayout.CENTER);
        return section;
    }

    /**
     * Embeds a wizard step panel in a titled-border section, applying the
     * {@link #customizeStepPanel} hook first. The hook is the configuration panel's
     * point of control: it can adapt the embedded UI (appearance/functionality) for this
     * context without touching the shared step (and therefore without affecting the
     * install wizard, which uses the step directly).
     *
     * @param title     the section title
     * @param stepPanel the wizard step panel to embed (never null)
     * @return the titled section
     */
    private JPanel titledStepSection(String title, JComponent stepPanel) {
        customizeStepPanel(stepPanel, title);
        JPanel body = sectionBody();
        body.add(stepPanel, BorderLayout.CENTER);
        return titledSection(title, body);
    }

    /**
     * Customization hook for the embedded wizard step panels.
     * <p>
     * Override (or subclass) this to adapt a step panel's appearance or behaviour for the
     * configuration panel — e.g. hide wizard-only controls, relabel buttons, or reflow the
     * layout. This hook runs only in the configuration panel; the install wizard builds
     * its steps directly and is never affected.
     * </p>
     * <p>
     * The default adaptation hides the step's own search box: the unified search
     * toolbar (this panel's "Search" box) is the single search of the configuration
     * surface (redesign plan §3.2 "one coherent global search/filter toolbar"), so the
     * two searches would otherwise compete. The host also supplies the shared
     * Unsaved/Saved filter to the embedded editors.
     * </p>
     *
     * @param stepPanel the embedded step panel to adapt
     * @param title     the section it is embedded in (useful to customize per section)
     */
    protected void customizeStepPanel(JComponent stepPanel, String title) {
        // The unified search toolbar is this panel's single search: hide the
        // embedded step's own search box in the configuration context (the
        // wizard keeps it — it uses the step directly, never through this hook).
        hideEmbeddedSearch(stepPanel);
    }

    /** Hides every embedded {@link SearchMatchPanel} in the step panel's subtree. */
    private static void hideEmbeddedSearch(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof SearchMatchPanel) {
                child.setVisible(false);
            } else if (child instanceof Container nested) {
                hideEmbeddedSearch(nested);
            }
        }
    }

    /**
     * Grays the section out while its precondition is unmet. The content stays
     * VISIBLE (never hidden) — Swing's disabled rendering does the graying — and
     * the precondition hint (the section's SOUTH label) is shown only while the
     * section is disabled. Re-enabling never touches individually disabled
     * controls inside the section (their own {@code enabled} flag is preserved).
     *
     * @param section the titled section (null-safe: mid-construction callbacks)
     * @param enabled whether the section's precondition is met
     */
    private void setSectionEnabled(JPanel section, boolean enabled) {
        if (section == null) {
            return; // the panel is mid-construction (queued state callback)
        }
        DisabledSection previous = disabledSections.get(section);
        if (!enabled && previous == null) {
            previous = new DisabledSection();
            previous.watch(section);
            disabledSections.put(section, previous);
        } else if (enabled && previous != null) {
            previous.restore();
            disabledSections.remove(section);
        }
        section.setEnabled(enabled);
        section.revalidate();
        section.repaint();
    }

    private static final class DisabledSection {
        private final Map<Component, Boolean> previous = new java.util.LinkedHashMap<>();
        private final List<Runnable> removers = new ArrayList<>();
        private boolean active = true;

        void watch(Container parent) {
            java.awt.event.ContainerListener listener = new java.awt.event.ContainerAdapter() {
                @Override public void componentAdded(java.awt.event.ContainerEvent event) {
                    disable(event.getChild());
                }
            };
            parent.addContainerListener(listener);
            removers.add(() -> parent.removeContainerListener(listener));
            for (Component child : parent.getComponents()) {
                disable(child);
            }
        }

        private void disable(Component child) {
            if (previous.containsKey(child)) {
                return;
            }
            previous.put(child, child.isEnabled());
            child.setEnabled(false);
            java.beans.PropertyChangeListener listener = event -> {
                if (active && Boolean.TRUE.equals(event.getNewValue())) {
                    previous.put(child, true);
                    SwingUtilities.invokeLater(() -> {
                        if (active) {
                            child.setEnabled(false);
                        }
                    });
                }
            };
            child.addPropertyChangeListener("enabled", listener);
            removers.add(() -> child.removePropertyChangeListener("enabled", listener));
            if (child instanceof Container nested) {
                watch(nested);
            }
        }

        void restore() {
            active = false;
            removers.forEach(Runnable::run);
            previous.forEach(Component::setEnabled);
        }
    }

    /**
     * The download/readiness state of the Engine section action (delegates to
     * the embedded installer's SSOT): {@code true} once the version list is
     * loaded and a download exists for the current OS.
     *
     * @return the installer's download readiness
     */
    boolean isDownloadReady() {
        return installer != null && installer.isDownloadReady();
    }

    MariaDBLegacyProfilePanel initializationEditor() {
        return initializer;
    }

    MariaDBLegacyProfilePanel installationEditor() {
        return installer;
    }

    void setGlobalSettings(GlobalSettings settings) {
        installer.setGlobalSettings(settings);
        initializer.setGlobalSettings(settings);
    }

    void updateUIFromData() {
        installer.updateUIFromData();
        initializer.updateUIFromData();
        refresh();
    }

    void refreshUIColors() {
        installer.refreshUIColors();
        initializer.refreshUIColors();
    }

    /** Detaches callbacks when the owning profile is closed. */
    public void dispose() {
        removeSearchListeners();
        clearSearchHighlights();
        disposed = true;
        dirtyStatusListener = null;
        disabledSections.values().forEach(DisabledSection::restore);
        disabledSections.clear();
        tasks.removeListener(stateListener);
        installer.setStateChangeCallback(null);
        initializer.setStateChangeCallback(null);
        setProfileProgressSink(null);
    }

    /**
     * One searchable occurrence: the component carrying it, the range within
     * the component's text and the painting state of that occurrence.
     *
     * @param component          the matched component (label or text field; never a password field)
     * @param start              the zero-based start offset of the occurrence
     * @param length             the occurrence length (the query length)
     */
    private static final class Match {
        final JComponent component;
        final int start;
        final int length;
        /** The text-component highlighter highlight (null until painted / after cleared). */
        Highlighter.Highlight highlight;
        /** The plain label's original text (null until painted / after cleared). */
        String originalText;
        /** The exact HTML this match last painted onto its label (ownership guard on clear). */
        String paintedHtml;

        Match(JComponent component, int start, int length) {
            this.component = component;
            this.start = start;
            this.length = length;
        }

    }

}