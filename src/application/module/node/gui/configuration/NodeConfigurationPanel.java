package application.module.node.gui.configuration;
import com.formdev.flatlaf.FlatClientProperties;
import application.utils.config.ModuleIds;

import application.module.logging.LoggingAssignmentStore;
import application.module.node.NodeModule;
import application.module.node.Signum;
import application.module.node.crypto.Crypto;
import application.module.node.gui.NodePanel;
import application.module.node.gui.wizard.MariaDBProfileAttachWizard;
import application.module.node.gui.wizard.PostgresProfileAttachWizard;
import application.module.node.gui.wizard.steps.DatabaseSelectionStep;
import application.module.node.profile.EffectiveNodeProps;
import application.module.node.profile.NodeProfile;
import application.module.node.profile.NodeProfileRepository;
import application.module.node.profile.ProfileCreateDefaults;
import application.module.node.profile.ProfileDiffCalculator;
import application.module.node.profile.ProfileNameSuggester;
import application.module.node.profile.ProfileRuntimeService;
import application.module.node.profile.ProfileConfig;
import application.module.node.profile.SqliteDatabasePaths;
import application.module.database.gui.DatabaseConfigurationPanel;
import application.module.database.profile.MariadbProfile;
import application.module.database.profile.PostgresProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.Constants;
import application.module.node.props.Prop;
import application.module.node.props.Props;
import application.module.node.util.Convert;
import application.port.ConfiguredPorts;
import application.port.PortConflictFeature;
import application.port.PortPresentation;
import jiconfont.icons.font_awesome.FontAwesome;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ComboBoxItemToolTips;
import application.utils.gui.ComboSearchHighlightRenderer;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.SessionValueInitialization;
import application.utils.gui.DialogUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.ProfileCopyDialog;
import application.utils.gui.GuiUtils;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.NewProfileChoiceDialog;
import application.utils.gui.FlatPlusButton;
import application.utils.gui.FlatIconButton;
import application.utils.gui.ProfileActionIcon;
import application.utils.gui.ResponsiveToolbarScrollPane;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchPanel;
import application.utils.gui.SearchValueHighlight;
import application.utils.gui.IconFontCache;
import application.utils.io.PathUtils;
import jiconfont.swing.IconFontSwing;
import net.miginfocom.swing.MigLayout;

import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionAdapter;
import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.text.BadLocationException;
import javax.swing.text.Highlighter;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class NodeConfigurationPanel extends JPanel {

    private NodeProfile savedProfile;
    /** Session-stable, per-profile initialized-value snapshot (the BOLD value cue). */
    private final SessionValueInitialization sessionInit = new SessionValueInitialization();
    /** Values accepted by this editor session; distinct from the wizard's accepted-value baseline. */
    private NodeProfile editorProfile;
    private NodeProfile appliedProfile;

    /**
     * F5 (node.gui hybrid routing, Q7/D7): this per-node view component logs on the
     * owned node's isolated {@code NodeLoggers} (node context) once a {@link Signum} is
     * attached; otherwise (late binding / headless) it falls back to the class-based
     * (global) logger. The node-context &rarr; System Console forward path is unchanged.
     */
    private org.apache.logging.log4j.Logger nodeContextLogger() {
        Signum s = this.signum;
        if (s != null) {
            return s.loggers().forClass(NodeConfigurationPanel.class);
        }
        return org.apache.logging.log4j.LogManager.getLogger(NodeConfigurationPanel.class);
    }

    private final Map<String, Supplier<String>> valueSuppliers = new HashMap<>();
    private final Map<String, JComponent> propertyComponents = new HashMap<>();
    private final Map<String, JTextArea> portValidationLabels = new HashMap<>();
    private final Map<String, JButton> portRestoreButtons = new HashMap<>();

    /**
     * The editable, state-aware select menus of the value rows, keyed by the
     * combo itself: every regular input row is an EDITABLE select whose editor
     * text is the row's current value and whose dropdown model is rebuilt on
     * every state change ({@link #rebuildStateAwareComboModel}) with the
     * current value plus exactly the baseline values the state keeps
     * selectable ({@link ProfileValueState#dropdownBaselines}). The mapped
     * value carries the row's property and the fixed option catalog (selects
     * with one) or a {@code null} catalog for free-form value rows.
     */
    private final Map<JComboBox<String>, StateAwareCombo> stateAwareCombos = new HashMap<>();

    /**
     * The state-aware selects whose dropdown is currently being rebuilt — the
     * re-entrancy guard of {@link #rebuildStateAwareComboModel} (the combo's
     * own event chain must not re-trigger a rebuild for a select that is
     * mid-rebuild).
     */
    private final Set<JComboBox<?>> rebuildingCombos = new HashSet<>();

    /**
     * The property and the fixed option catalog (may be {@code null} — no
     * catalog, only the state-driven current/saved/applied entries) of one
     * state-aware select.
     */
    private record StateAwareCombo(Prop<?> prop, String[] options) {
    }

    /**
     * Per-item editors for the list-typed properties, keyed by property name. A
     * list value is shown as one single-line field per stored item (each with a
     * trash icon) plus an "add" row; its value (de)serializes by the property's
     * on-disk delimiter (',' for the Jetty DoS whitelists, ';' otherwise).
     */
    private final Map<String, ListEditor> listEditors = new HashMap<>();

    /**
     * The multi-line list input components (the PK-conversion wrapper around
     * the pkChecks list editor — the bare editors are already {@link ListEditor}
     * instances) that must NOT be pinned to a one-line height by
     * {@link ConfigurationUtils#fixComponentSize} in {@link #updateUI()}: that
     * call caps the component's MAXIMUM size, which would squash a
     * multi-item list to a single line after an L&F change.
     */
    private final Set<JComponent> multilineInputs = new HashSet<>();

    /**
     * The value search highlight currently shown on each value component
     * (at most one per row; replaced on every search update).
     */
    private final Map<JTextComponent, Object> searchValueHighlights = new IdentityHashMap<>();

    /**
     * The original renderer of every non-editable combo box whose renderer
     * was swapped for a {@link ComboSearchHighlightRenderer} while a search
     * match band is shown on its selected value (restored on clear).
     */
    private final Map<JComboBox<?>, ListCellRenderer<?>> originalComboRenderers = new IdentityHashMap<>();

    /**
     * Painters for value search highlights — the palette's SSOT search colors
     * (the same ones the console "find" feature uses): the soft match color
     * for every match, the active color for the match being navigated to.
     * The actual painting is the shared {@link SearchValueHighlight} utility
     * (the same bands the module logging profile panels' row search uses).
     */
    static final Highlighter.HighlightPainter SEARCH_MATCH_PAINTER =
            SearchValueHighlight.PAINTER;

    static final Highlighter.HighlightPainter SEARCH_MATCH_PAINTER_ACTIVE =
            SearchValueHighlight.PAINTER_ACTIVE;

    private static final Map<String, String> helpTexts = new HashMap<>();
    private static volatile boolean helpTextsInitialized;
    private final Map<String, String> defaultValues = new HashMap<>();
    private final Runnable restartAction;

    // Database link UI (the "Linked Database Profile" controls of the JDBC
    // Connection URL row; the former separate "Linked Profiles" tab was
    // merged into the JDBC row — that control takes over its role)
    private JCheckBox autoStartDbCheck;
    private JCheckBox autoStopDbCheck;
    /** The DB engine's Auto Start/Stop row (server engines only — hidden for SQLite). */
    private JPanel autoDbRow;

    private String savedLinkedDb = "";
    private String editorLinkedDb = "";
    /**
     * The database link the node runs (or will run) with — the applied
     * baseline of the link element in the JDBC row's tuple color coding.
     * Set on load (== {@code savedLinkedDb}, the loaded-file philosophy) and
     * refreshed by Apply, alongside {@code appliedProfile}.
     */
    private String appliedLinkedDb = "";
    private boolean savedDbAutoStart = false;
    private boolean savedDbAutoStop = false;
    private boolean editorDbAutoStart = false;
    private boolean editorDbAutoStop = false;

    private final Runnable backAction;
    private final Runnable switchAction;
    private final String confFolder;

    /**
     * Per-profile {@code Signum} facade injected by {@code NodeProfilePanel} (Facade
     * Pattern). Provides this node's own {@link application.module.node.instance.NodeCoreContext}
     * and, with it, the running {@code PropertyService}. In the multi-node architecture
     * each node profile owns its own facade, so this panel intentionally has <b>no</b>
     * global "active node" pointer. May be {@code null} until the node has started.
     */
    private Signum signum;
    private Path propertiesFile;
    /**
     * Host callback for the New Profile toolbar button: receives the choice
     * selected in the shared {@link NewProfileChoiceDialog} (launch the setup
     * wizard or create a new empty profile). {@code null} until the host
     * (the node profile window) wires it — with no handler the button shows a
     * notice instead of a dead click.
     */
    private java.util.function.Consumer<NewProfileChoiceDialog.Choice> newProfileHandler;

    /**
     * Wires the New Profile toolbar button to the host's creation paths.
     *
     * @param handler invoked on the EDT with the user's choice from the
     *                {@link NewProfileChoiceDialog} (wizard / empty profile)
     */
    public void setNewProfileHandler(java.util.function.Consumer<NewProfileChoiceDialog.Choice> handler) {
        this.newProfileHandler = handler;
    }
    private final java.util.List<PropertyRow> allPropertyRows = new ArrayList<>();
    /** Live search (console-style): the rows matching the current query. */
    private final List<PropertyRow> searchMatches = new ArrayList<>();
    private int searchActiveIndex = -1;
    /**
     * Unified search box (field, match counter, chevron buttons) shared with
     * the console's filter header — the "Search" titled box of the search row.
     */
    private SearchMatchPanel searchMatchPanel;
    /**
     * The "Show values" titled box holding the value-status visibility
     * checkboxes (the shared CheckboxGroupPanel, like the console header's
     * "Show levels" box). While all of its checkboxes are selected the group
     * filters nothing (tabbed view); any unchecked box switches to the flat
     * results view listing only the still-selected states.
     */
    private CheckboxGroupPanel statusPanel;
    /**
     * Value-status visibility checkboxes of the search panel (moved here from
     * the bottom legend row, which listed them as plain color boxes). Each
     * one is colored with its value-level state color and is selected by
     * default. While all four are selected everything is visible (tabbed
     * view); when any of them is not selected, the rows of the deselected
     * state(s) are neither listed nor displayed (flat results view, combined
     * with the search text when it is not empty).
     */
    private JCheckBox showUnsavedBox;
    private JCheckBox showUnsavedAppliedBox;
    private JCheckBox showSavedBox;
    private JCheckBox showAppliedBox;
    /**
     * Content container: the "TABS" card holds the tabbed configuration, the
     * "SEARCH" card a flat list of the matching rows from ALL tabs. While a
     * search is active the tabs are hidden and the matches are listed flat
     * (with live highlighting); clearing the search field brings the tabbed
     * view back.
     */
    private CardLayout contentCardLayout;
    private JPanel contentContainer;
    private JPanel searchResultsPanel;
    /** True while the "SEARCH" card is up (row parts are living in the results list). */
    private boolean searchViewActive = false;
    /** The match set the flat results list currently displays (skips no-op rebuilds). */
    private List<PropertyRow> lastListedMatches;
    private JTabbedPane categoryTabbedPane;
    private JButton newProfileBtn;
    private JButton saveBtn;
    private JButton applyBtn;
    private JButton helpBtn;
    private boolean overallDirty = false;
    private JButton renameProfileBtn;
    private JButton deleteProfileBtn;
    private JButton copyProfileDataBtn;
    private JButton saveAsBtn;
    private JButton resetToDefaultBtn;
    /**
     * The "Reset to Saved" toolbar button: restores every editor control to the
     * loaded profile's SAVED (on-disk) baseline, discarding unsaved changes.
     * Yellow (the Saved state color) with the {@code FontAwesome.HDD_O} disk
     * glyph — the icon signals the baseline it loads (the module logging
     * panels' baseline-reset pattern).
     */
    private JButton resetSavedBtn;
    /**
     * The "Reset to Applied" toolbar button: restores every editor control to
     * the APPLIED (running) baseline — the configuration the node runs with.
     * Green (the Applied state color) with the {@code FontAwesome.DOWNLOAD}
     * glyph. Inactive while every value already matches the applied baseline.
     */
    private JButton resetAppliedBtn;
    private JButton reloadProfileBtn;
    private String runningProfileName;
    private String loadedProfileName;
    private int currentAddingTabIndex = -1;
    /** The category tab index of the Database tab (hosts the JDBC link row). */
    private int databaseTabIndex = -1;
    private boolean isProgrammaticChange = false;

    /**
     * Wizard mode: the panel was opened from the node setup wizard's advanced
     * settings. The top profile toolbar row shows ONLY the Copy Configuration
     * icon button (the same icon / styling / tooltip as the node console tab's
     * toolbar — the wizard dialog's button row keeps Save / Cancel), the
     * category tabs shrink to the dialog width instead of demanding a
     * horizontal scrollbar (see {@link #createScrollPane}). Values have only
     * saved and unsaved states against the accepted virtual profile, because
     * no node is running yet.
     */
    private boolean wizardMode = false;

    /**
     * Wizard mode: the maximum PREFERRED width of one category tab's content
     * inside its scroll pane (see {@link #createScrollPane}). The advanced
     * dialog's viewport is ~900px wide; capping the preferred width keeps the
     * tabbed pane's preferred size inside it, so no horizontal scrollbar
     * appears (the content's MINIMUM width — every element compressed — is
     * well below the cap, so nothing is clipped).
     */
    private static final int WIZARD_TAB_MAX_PREF_WIDTH = 880;

    /**
     * The wizard's <b>virtual in-memory profile</b> (wizard mode only): the
     * panel's data source and save target. Non-null means the profile FILE does
     * not exist yet — the wizard's finish step creates it from this in-memory
     * profile — so the editor performs no file I/O and no database-side
     * persistence (assignment metadata, auto SQLite database profile): the
     * finish step applies the same SSOT rules with the final values.
     */
    private NodeProfile virtualProfile = null;

    public NodeConfigurationPanel(Runnable restartAction, String confFolder, Runnable backAction,
            Runnable switchAction) {
        this(restartAction, confFolder, backAction, switchAction, null);
    }

    /**
     * Creates a configuration panel for a specific node profile.
     * <p>
     * In the multi-node architecture there is no "active node": each panel belongs to
     * a specific node. Pass the node's own profile name explicitly so the panel does
     * not have to fall back to a global lookup.
     * </p>
     *
     * @param restartAction restart callback
     * @param confFolder    configuration folder
     * @param backAction    back callback (may be null)
     * @param switchAction  switch callback (may be null)
     * @param profileName   the node's own profile name, or {@code null} to fall back to
     *                      the legacy global lookup
     */
    public NodeConfigurationPanel(Runnable restartAction, String confFolder, Runnable backAction,
            Runnable switchAction, String profileName) {
        this(restartAction, confFolder, backAction, switchAction, profileName, null);
    }

    /**
     * Creates a configuration panel for a specific node profile, optionally in
     * "wizard mode" (opened from the node setup wizard's advanced settings).
     * <p>
     * Wizard mode here means the <b>virtual (in-memory) profile</b>: the panel
     * loads from and saves to the given in-memory {@code NodeProfile} — the
     * profile FILE does not exist yet (the wizard's finish step creates it).
     * </p>
     *
     * @param virtualProfile the wizard's in-memory session profile (wizard mode),
     *                       or {@code null} for normal (console) mode where the
     *                       profile file on disk is loaded and saved
     */
    public NodeConfigurationPanel(Runnable restartAction, String confFolder, Runnable backAction,
            Runnable switchAction, String profileName, NodeProfile virtualProfile) {
        this(restartAction, confFolder, backAction, switchAction, profileName, virtualProfile, null);
    }

    /**
     * The full wizard-mode constructor: the panel loads from and saves to the
     * virtual (in-memory) {@code virtualProfile} (no file I/O — the profile
     * file is created only by the wizard's finish step).
     *
     * @param virtualProfile      the wizard's in-memory session profile (non-null:
     *                            this IS wizard mode)
     * @param originalAppliedBaseline optional baseline retained for callers
     *                                that provide one; wizard presentation
     *                                compares only against the virtual profile
     */
    public NodeConfigurationPanel(Runnable restartAction, String confFolder, Runnable backAction,
            Runnable switchAction, String profileName, NodeProfile virtualProfile,
            Properties originalAppliedBaseline) {
        super(new BorderLayout());
        nodeContextLogger().debug("NodeConfigurationPanel constructor START");
        this.wizardMode = virtualProfile != null;
        this.virtualProfile = virtualProfile;
        this.restartAction = restartAction;
        this.confFolder = confFolder;
        this.backAction = backAction;
        this.switchAction = switchAction;

        // Determine the currently applied profile name once at startup. Prefer the
        // explicitly passed node profile name (per-node ownership); only fall back to
        // the legacy global lookup when none was provided (single-node / headless).
        String resolvedProfileName = (profileName != null && !profileName.isEmpty())
                ? profileName
                : Signum.PROPERTIES_NAME;
        this.runningProfileName = resolvedProfileName;
        this.loadedProfileName = this.runningProfileName;

        // Use the unified profile loader to resolve the properties file path.
        // VIRTUAL (wizard) mode: resolved but never created or read — the
        // editor's data lives in the in-memory session profile until the
        // wizard's finish persists the file.
        this.propertiesFile = ConfigurationUtils.resolveNodeProfilePath(this.loadedProfileName);

        this.savedProfile = new NodeProfile(this.loadedProfileName);
        this.editorProfile = new NodeProfile(this.loadedProfileName);
        if (virtualProfile != null) {
            // VIRTUAL (in-memory) load: the wizard's session profile holds the
            // accepted values so far (no file on disk to read). They are the
            // editor's saved baseline.
            Properties editorValues = copyProperties(virtualProfile.getProperties());
            this.editorProfile.setProperties(copyProperties(editorValues));
            this.savedProfile.setProperties(copyProperties(editorValues));
        } else {
            ConfigurationUtils.ensureConfigFileExists(this.propertiesFile);
            try (FileInputStream in = new FileInputStream(propertiesFile.toFile())) {
                this.savedProfile.getProperties().load(in);
            } catch (Exception e) {
                e.printStackTrace();
            }
            this.editorProfile.setProperties(copyProperties(this.savedProfile.getProperties()));
        }

        this.appliedProfile = new NodeProfile(this.loadedProfileName);
        // The values LOADED from the profile file ARE the applied values (the
        // applied baseline of the value-status coloring): this node runs — or
        // will run — with exactly this profile, so whatever the profile
        // loaded into the editor states is what the node uses. The baseline is
        // refreshed when the profile is reloaded from disk or the changes are
        // saved AND applied. It is deliberately NOT populated from the live
        // PropertyService: its string form can drift from the file's form (and
        // it is empty until the node starts, falling back to the application
        // defaults), which used to color freshly loaded profile values "saved"
        // instead of "applied". Wizard presentation does not expose applied
        // state, and uses the accepted in-memory profile as its saved baseline.
        this.appliedProfile.setProperties(copyProperties(
                originalAppliedBaseline != null ? originalAppliedBaseline
                        : this.savedProfile.getProperties()));

        this.renameProfileBtn = new JButton();
        this.deleteProfileBtn = new JButton();
        this.categoryTabbedPane = new JTabbedPane();
        // Same scroll-type tab layout as every other tabbed pane in the app
        // (GuiManager policy from gui-settings.json, SCROLL by default).
        GuiUtils.applyDefaultTabLayoutPolicy(categoryTabbedPane);
        // No border around the tabbed pane itself: the only vertical spacing
        // between the search panel above and the tab area must be the search
        // panel's own EmptyBorder (the L&F default border would add more).
        this.categoryTabbedPane.setBorder(BorderFactory.createEmptyBorder());
        // Initialize buttons early to avoid NullPointerException in listeners during UI
        // construction. The toolbar is icon-only: the tooltip is the single source of
        // information about each action.
        this.newProfileBtn = new JButton();
        this.saveBtn = new JButton();
        this.applyBtn = new JButton();
        this.helpBtn = new JButton();
        
        nodeContextLogger().debug("NodeConfigurationPanel - calling loadAppliedProperties()");
        loadAppliedProperties();
        
        nodeContextLogger().debug("NodeConfigurationPanel - deferring initHelpTexts/initUI/loadProfileLinks to EDT (async)");
        
        // Defer heavy UI construction + profile link loading to EDT to avoid blocking the constructor.
        // initHelpTexts is ~1500 lines of HashMap.put calls, initUI builds 3000+ components,
        // and loadProfileLinks needs the JDBC link row built by initUI.
        SwingUtilities.invokeLater(() -> {
            try {
                nodeContextLogger().debug("NodeConfigurationPanel - async initHelpTexts START");
                initHelpTexts();
                nodeContextLogger().debug("NodeConfigurationPanel - async initHelpTexts DONE");
                
                nodeContextLogger().debug("NodeConfigurationPanel - async initUI START");
                initUI();
                nodeContextLogger().debug("NodeConfigurationPanel - async initUI DONE");
                
                nodeContextLogger().debug("NodeConfigurationPanel - async loadProfileLinks START for: {}", loadedProfileName);
                loadProfileLinks(loadedProfileName);
                nodeContextLogger().debug("NodeConfigurationPanel - async loadProfileLinks DONE");
            } catch (Exception e) {
                nodeContextLogger().error("NodeConfigurationPanel - async init FAILED", e);
            }
        });
        
        nodeContextLogger().debug("NodeConfigurationPanel constructor returned (UI will be built asynchronously)");
    }

    /**
     * Runs a profile toolbar action with a defensive guard: a failure (e.g. an
     * error while constructing its dialog) is logged and surfaced in an error
     * dialog instead of dying inside the button listener as a silent no-op.
     */
    private void runProfileAction(String actionName, Runnable action) {
        try {
            action.run();
        } catch (Exception ex) {
            nodeContextLogger().error("{} failed for profile '{}'", actionName, loadedProfileName, ex);
            JOptionPane.showMessageDialog(this, actionName + " failed: " + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void initUI() {
        JPanel bodyPanel = new JPanel(new BorderLayout());

        // --- Profile Panel (the shared profile-action toolbar row: identical
        //     button size / gap / margins to the module logging profile panels
        //     and the node profile toolbar) ---
        JPanel profilePanel = ConfigurationUtils.createProfileToolbarRow();

        // Wizard mode (the setup wizard's advanced dialog): the top toolbar
        // row carries ONLY the Copy Configuration icon button — the same icon,
        // styling and tooltip as the node console tab's toolbar row. The other
        // profile actions do not apply while the node is still being created
        // (the dialog's button row keeps Save / Cancel).
        newProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "New Profile<br><br>Creates a new, independent node profile. "
                        + "Choose the setup wizard or start with an empty profile."));
        newProfileBtn.addActionListener(e -> runProfileAction("New Profile", this::newProfile));
        if (!wizardMode) {
            profilePanel.add(newProfileBtn);
        }

        copyProfileDataBtn = new JButton();
        copyProfileDataBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Copy Configuration<br><br>Selects another node profile and "
                        + "loads its configuration into this editor. This replaces the current editor values; "
                        + "unsaved changes are discarded after confirmation. Use Save to write the copied "
                        + "configuration to this profile."));
        copyProfileDataBtn.addActionListener(e -> runProfileAction("Copy Configuration", this::copyProfileData));
        // Copy stays in the row in wizard mode too: the wizard dialog's former
        // "Copy Configuration" text button was replaced by this very icon, in
        // the dialog's top row (the console tab's toolbar counterpart).
        profilePanel.add(copyProfileDataBtn);

        resetToDefaultBtn = new JButton();
        resetToDefaultBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Default<br><br>Copies the hardcoded application default values "
                        + "into the current editor (unsaved). Press Save to persist."));
        resetToDefaultBtn.addActionListener(e -> resetToDefaults());
        profilePanel.add(resetToDefaultBtn);

        // The two baseline reset buttons sit next to "Reset to Default": each
        // restores the editor from one specific baseline — the saved on-disk
        // content (the disk glyph) or the running applied configuration (the
        // download glyph). The icon + color deliberately match that baseline's
        // state color, so the glyph alone signals which baseline it loads (the
        // module logging panels' baseline-reset pattern). Like the other profile
        // actions, they are hidden in wizard mode (the profile file and the
        // running baseline do not exist yet while the node is created).
        resetSavedBtn = new JButton();
        resetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Discards unsaved changes, restoring every value to the "
                        + "profile's saved (on-disk) configuration. Does not save or apply.<br>"
                        + "Active only while there are unsaved changes."));
        resetSavedBtn.setEnabled(false);
        resetSavedBtn.addActionListener(e -> runProfileAction("Reset to Saved", this::resetFromSaved));

        resetAppliedBtn = new JButton();
        resetAppliedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Applied<br><br>Restores every value to the applied (running) "
                        + "configuration — the one the node currently runs with. Does not save "
                        + "or apply.<br>Active only while a value differs from the applied "
                        + "baseline."));
        resetAppliedBtn.setEnabled(false);
        resetAppliedBtn.addActionListener(e -> runProfileAction("Reset to Applied", this::resetFromApplied));
        if (!wizardMode) {
            profilePanel.add(resetSavedBtn);
            profilePanel.add(resetAppliedBtn);
        }

        renameProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Rename Profile<br><br>Renames this node profile and its data paths. If the node is "
                        + "running, it is stopped during the rename and returned to its previous state "
                        + "(running, paused, or stopped)."));
        renameProfileBtn.addActionListener(e -> runProfileAction("Rename Profile",
                () -> renameProfile(loadedProfileName)));
        if (!wizardMode) {
            profilePanel.add(renameProfileBtn);
        }

        saveBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Save<br><br>Saves all unsaved changes to the current profile<br>"
                        + "(reviewing them in a dialog first). Does NOT restart the node.<br>"
                        + "Active only while there are unsaved changes."));
        saveBtn.setEnabled(false);
        saveBtn.addActionListener(e -> runProfileAction("Save", this::saveProfile));
        if (!wizardMode) {
            profilePanel.add(saveBtn);
        }

        // Save As (the former "Clone Configuration"): saves the editor's current
        // values to a NEW profile. Grouped immediately after Save (both are
        // save-family actions; Save is the primary). The FILE_O (new document)
        // glyph (vs Save's floppy) + saved color signal "save to a new destination".
        saveAsBtn = new JButton();
        saveAsBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Save As<br><br>Saves this editor's current configuration, including unsaved "
                        + "changes, to a NEW profile. The existing profile is not changed, and the new "
                        + "profile is not started."));
        saveAsBtn.addActionListener(e -> runProfileAction("Save As", this::saveAsProfile));
        if (!wizardMode) {
            profilePanel.add(saveAsBtn);
        }

        applyBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Apply<br><br>Applies the saved changes, marks the profile as applied<br>"
                        + "and restarts the node so they take effect.<br>"
                        + "Active only while there are saved, not yet applied changes."));
        applyBtn.setEnabled(false);
        applyBtn.addActionListener(e -> runProfileAction("Apply", this::applyProfile));
        if (!wizardMode) {
            profilePanel.add(applyBtn);
        }

        reloadProfileBtn = new JButton();
        reloadProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reload Configuration<br><br>Re-reads the current profile file from disk (e.g. after external edits).<br>"
                        + "Unsaved changes in the editor are discarded."));
        reloadProfileBtn.addActionListener(e -> runProfileAction("Reload Configuration", this::reloadProfile));
        if (!wizardMode) {
            profilePanel.add(reloadProfileBtn);
        }

        deleteProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Delete Profile<br><br>Permanently deletes this profile, its settings<br>"
                        + "(optionally its database files) and closes its tab.<br>"
                        + "If the node is running it will be stopped (and not restarted)."));
        deleteProfileBtn.addActionListener(e -> runProfileAction("Delete Profile",
                () -> deleteProfile(loadedProfileName)));
        if (!wizardMode) {
            profilePanel.add(deleteProfileBtn);
        }

        updateProfileButtonsUI();

        helpBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Help<br><br>Explains profile management and the actions available in this toolbar."));
        helpBtn.addActionListener(e -> HelpDialog.show(this, "Node Configuration Profiles",
                buildConfigurationHelpContent()));
        if (!wizardMode) {
            profilePanel.add(helpBtn);
        }

        // The standard responsive toolbar wrapper (shared insets/policies —
        // identical margins to the logging profile panels' toolbar).
        JScrollPane profileScrollPane = ConfigurationUtils.wrapProfileToolbarRow(profilePanel);

        // --- Search panel: the unified SearchMatchPanel shared with the
        // console's filter header — a compact, left-aligned "Search" titled
        // box (16-column field, match counter, chevron buttons) instead of a
        // full-width bar. The match counter and the chevrons start hidden;
        // updateSearchMatchIndicator drives them from the live match state.
        searchMatchPanel = new SearchMatchPanel(
                "Text to find in the configuration — property names, property keys, or values (live highlighting)");
        searchMatchPanel.setSearchTextListener(text -> applySearch(text, true));
        searchMatchPanel.setSearchNavigationListener(this::navigateSearch);
        // Enter: jump to / advance the active match (same as the console).
        searchMatchPanel.setEnterListener(() -> navigateSearch(true));

        // Value-status visibility checkboxes in their own compact titled box
        // (the shared CheckboxGroupPanel, like the console filter header's
        // "Show levels" box), placed BEFORE the "Search" box: moved here from the
        // bottom legend row, which listed them as plain color boxes plus the
        // help button. Each is colored with its value-level state color and
        // selected by default (everything visible, tabbed view). Unchecking
        // any of them lists only the rows whose state is still selected
        // (flat results view, combined with the search text when it is not
        // empty). They are a pure visibility FILTER, not a search: with an
        // empty search text the search itself (highlighting, match counter,
        // chevrons) stays off.
        statusPanel = new CheckboxGroupPanel("Show values");
        statusPanel.setChangeListener(button -> applySearch(searchMatchPanel.getSearchText(), true));

        // Compact labels (no trailing "value(s)"): the pane title "Show values"
        // already says what is being filtered, so the boxes save the space.
        showUnsavedBox = statusPanel.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        showUnsavedBox.setToolTipText(
                wizardMode
                        ? "Show / hide values that differ from the accepted virtual profile."
                        : "Show / hide the values that match neither the saved profile file nor the running "
                                + "node. Combined with the search text when it is not empty.");

        showUnsavedAppliedBox = statusPanel.addCheckbox("Unsaved Applied",
                GuiColors.getUnsavedApplied(), true);
        showUnsavedAppliedBox.setToolTipText(
                wizardMode
                        ? "Show / hide the values that differ from the accepted virtual profile but match "
                                + "the original profile baseline."
                        : "Show / hide the values that differ from the saved profile file but match exactly "
                                + "what the running node is using.");
        showUnsavedAppliedBox.setVisible(!wizardMode);

        showSavedBox = statusPanel.addCheckbox("Saved", GuiColors.getSaved(), true);
        showSavedBox.setToolTipText(
                wizardMode
                        ? "Show / hide values accepted in the virtual profile."
                        : "Show / hide the values that are saved in the profile file but differ from the "
                                + "running node.");

        showAppliedBox = statusPanel.addCheckbox("Saved Applied", GuiColors.getApplied(), true);
        showAppliedBox.setToolTipText(
                wizardMode
                        ? "Show / hide the values accepted in the virtual profile that also match the "
                                + "original profile baseline."
                        : "Show / hide the values that are saved in the profile file AND match exactly what "
                                + "the running node is using.");
        showAppliedBox.setVisible(!wizardMode);

        JButton colorHelpBtn = new HelpButton();
        colorHelpBtn.setToolTipText("Show values information");
        colorHelpBtn.addActionListener(e -> showColorLegendHelp());
        statusPanel.add(colorHelpBtn);

        // The search box is wrapped in the same responsive toolbar scroll
        // wrapper the profile row and the console filter header use, and added
        // as CENTER (like the console): it receives the row's full available
        // width, so when the window narrows past the box's content width a
        // horizontal scrollbar appears below it. (A WEST placement would keep
        // the wrapper's preferred width and clip the overflow instead.) The
        // thin 4px empty border lives on the WRAPPER (not the box): it clears
        // the row above and the possibly appearing scrollbar below.
        JPanel searchRow = new JPanel(new BorderLayout());
        // A transparent left-flow wrapper between the scroll pane and the
        // titled box: the scroll pane's viewport stretches its own
        // (BorderLayout) content wrapper to the row's full width, so without
        // this the titled box — and its border — would span the entire
        // window. The wrapper absorbs the stretch and keeps the border
        // hugging the box's content.
        JPanel searchPanelWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        searchPanelWrap.setOpaque(false);
        // Unify the two boxes' heights (tracking the standard combo height,
        // measured with all search children shown) so the row stays even
        // when the font / L&F changes — the box-level counterpart of the
        // dropdown unification of styleComboEditor.
        ConfigurationUtils.unifyTitledBoxHeights(statusPanel, searchMatchPanel);
        // The first box aligns with the row's 10px left inset; only the gap
        // BETWEEN the status and search boxes is 4px.
        searchPanelWrap.add(statusPanel);
        searchPanelWrap.add(Box.createHorizontalStrut(4));
        searchPanelWrap.add(searchMatchPanel);
        JScrollPane searchScroll = new ResponsiveToolbarScrollPane(searchPanelWrap, new Insets(0, 10, 0, 5), false);
        searchScroll.setBorder(new EmptyBorder(4, 0, 4, 0));
        searchRow.add(searchScroll, BorderLayout.CENTER);
        // The 5px toolbar-to-search-row vgap and the NORTH/CENTER placement
        // mirror the module logging profile panels' top area (a
        // BorderLayout(0, 5) wrapper with the toolbar NORTH and the search
        // row CENTER), so the toolbar row and the search row land at the same
        // vertical positions in both tabs. (A NORTH/SOUTH pair in a plain
        // BorderLayout would sit flush — no gap — and be 5px off.)
        JPanel northPanel = new JPanel(new BorderLayout(0, 5));
        // Both modes show the standard profile toolbar row on top — in wizard
        // mode it carries only the Copy Configuration icon (see above).
        northPanel.add(profileScrollPane, BorderLayout.NORTH);
        northPanel.add(searchRow, BorderLayout.CENTER);
        bodyPanel.add(northPanel, BorderLayout.NORTH);

        // No border around the tabbed pane itself

        // Clear list before rebuilding UI (in case of re-init)
        allPropertyRows.clear();
        searchMatches.clear();
        searchActiveIndex = -1;
        searchViewActive = false;
        lastListedMatches = null;

        nodeContextLogger().debug("initUI - START");
        
        // --- API Server Settings ---
        nodeContextLogger().debug("initUI - Building API tab");
        currentAddingTabIndex = 0;
        JPanel apiPanel = createCategoryPanel();
        addProperty(apiPanel, Props.API_SERVER, "Enable API Server");
        addProperty(apiPanel, Props.API_PORT, "API Port");
        addProperty(apiPanel, Props.API_LISTEN, "API Listen Interface");
        addListProperty(apiPanel, Props.API_ALLOWED, "Allowed IPs");
        addSecretListProperty(apiPanel, Props.API_ADMIN_KEY_LIST, "Admin Password (API Key)");
        addProperty(apiPanel, Props.API_SSL, "Enable SSL");
        addProperty(apiPanel, Props.API_DOC_MODE, "API Documentation Mode", new String[] { "modern", "legacy", "off" });
        addProperty(apiPanel, Props.API_UI_DIR, "UI Directory");
        addProperty(apiPanel, Props.API_WEBSOCKET_ENABLE, "Enable WebSockets");
        addProperty(apiPanel, Props.API_WEBSOCKET_PORT, "WebSocket Port");
        addProperty(apiPanel, Props.API_WEBSOCKET_HEARTBEAT_INTERVAL, "WebSocket Heartbeat Interval");
        addProperty(apiPanel, Props.API_WEBSOCKET_MAX_CONNECTIONS, "Max WebSocket Connections");
        addListProperty(apiPanel, Props.API_ALLOWED_ORIGINS, "CORS Allowed Origins");
        addProperty(apiPanel, Props.API_ACCEPT_SURPLUS_PARAMS, "Accept Surplus Params");
        addProperty(apiPanel, Props.API_SERVER_ENFORCE_POST, "Enforce POST");
        addProperty(apiPanel, Props.API_SERVER_IDLE_TIMEOUT, "Idle Timeout");
        addProperty(apiPanel, Props.API_BLOCKS_MAX_TRANSACTIONS, "Max Transactions per Page");
        addProperty(apiPanel, Props.API_SSL_KEY_STORE_PATH, "SSL KeyStore Path");
        addPasswordProperty(apiPanel, Props.API_SSL_KEY_STORE_PASSWORD, "SSL KeyStore Password");
        addProperty(apiPanel, Props.API_SSL_LETSENCRYPT_PATH, "SSL LetsEncrypt Path");
        finalizeCategoryPanel(apiPanel);
        categoryTabbedPane.addTab("API Settings", createScrollPane(apiPanel));
        nodeContextLogger().debug("initUI - API tab done");

        // --- Database Settings ---
        nodeContextLogger().debug("initUI - Building Database tab");
        currentAddingTabIndex = 1;
        databaseTabIndex = currentAddingTabIndex;
        // Tighter row gap than the other tabs: the database entries should
        // read as one continuous list.
        JPanel dbPanel = createCategoryPanel(3);
        addJdbcUrlProperty(dbPanel, (Prop<String>) Props.DB_URL, "JDBC Connection URL");
        addProperty(dbPanel, Props.DB_CONNECTIONS, "Max Connections");
        addProperty(dbPanel, Props.DB_ARCHIVAL_MODE, "Archival Mode",
                new String[] { "ARCHIVE", "TRIM", "PRUNE" }, false);
        addProperty(dbPanel, Props.DB_OPTIMIZE, "Optimize DB on Start/Stop");
        addProperty(dbPanel, Props.DB_SQLITE_JOURNAL_MODE, "SQLite Journal Mode",
                new String[] { "WAL", "DELETE", "TRUNCATE", "PERSIST", "MEMORY", "OFF" });
        addProperty(dbPanel, Props.DB_SQLITE_SYNCHRONOUS, "SQLite Synchronous",
                new String[] { "NORMAL", "FULL", "OFF" });
        addProperty(dbPanel, Props.DB_SQLITE_CACHE_SIZE, "SQLite Cache Size");
        addProperty(dbPanel, Props.DB_INSERT_BATCH_MAX_SIZE, "DB Insert Batch Size");
        addProperty(dbPanel, Props.DB_SKIP_CHECK, "Skip DB Check on Start");
        addProperty(dbPanel, Props.DB_CONNECTION_RETRY_ENABLED, "DB Connection Retry");
        addProperty(dbPanel, Props.DB_CONNECTION_RETRY_MAX_ATTEMPTS, "DB Connection Retry Max Attempts");
        addProperty(dbPanel, Props.DB_CONNECTION_RETRY_INTERVAL_MS, "DB Connection Retry Interval (ms)");
        addProperty(dbPanel, Props.NODE_BLOCK_CACHE_MB, "Block Cache (MB)");
        finalizeCategoryPanel(dbPanel);
        categoryTabbedPane.addTab("Database", createScrollPane(dbPanel));
        nodeContextLogger().debug("initUI - Database tab done");

        // --- P2P Networking ---
        nodeContextLogger().debug("initUI - Building P2P tab");
        currentAddingTabIndex = 2;
        JPanel p2pPanel = createCategoryPanel();
        addProperty(p2pPanel, Props.P2P_PORT, "P2P Port");
        addProperty(p2pPanel, Props.P2P_LISTEN, "P2P Listen Interface");
        addProperty(p2pPanel, Props.P2P_UPNP, "Enable UPnP");
        addProperty(p2pPanel, Props.P2P_MY_PLATFORM, "My Platform");
        addProperty(p2pPanel, Props.P2P_MY_ADDRESS, "My External Address");
        addProperty(p2pPanel, Props.P2P_SHARE_MY_ADDRESS, "Share My Address");
        addListProperty(p2pPanel, Props.P2P_BOOTSTRAP_PEERS, "Bootstrap Peers");
        addListProperty(p2pPanel, Props.P2P_REBROADCAST_TO, "Rebroadcast To");
        addProperty(p2pPanel, Props.P2P_NUM_BOOTSTRAP_CONNECTIONS, "Num Bootstrap Connections");
        addListProperty(p2pPanel, Props.P2P_BLACKLISTED_PEERS, "Blacklisted Peers");
        addProperty(p2pPanel, Props.P2P_MAX_CONNECTIONS, "Max Connections");
        addProperty(p2pPanel, Props.P2P_MAX_BLOCKS, "Max Blocks per Req");
        addProperty(p2pPanel, Props.P2P_TIMEOUT_CONNECT_MS, "Connect Timeout (ms)");
        addProperty(p2pPanel, Props.P2P_TIMEOUT_READ_MS, "Read Timeout (ms)");
        addProperty(p2pPanel, Props.P2P_TIMEOUT_IDLE_MS, "Idle Timeout (ms)");
        addProperty(p2pPanel, Props.P2P_BLACKLISTING_TIME_MS, "Blacklisting Time (ms)");
        addProperty(p2pPanel, Props.P2P_ENABLE_TX_REBROADCAST, "Enable Tx Rebroadcast");
        addProperty(p2pPanel, Props.P2P_USE_PEERS_DB, "Use Peers DB");
        addProperty(p2pPanel, Props.P2P_SAVE_PEERS, "Save Peers");
        addProperty(p2pPanel, Props.P2P_GET_MORE_PEERS, "Get More Peers");
        addProperty(p2pPanel, Props.P2P_GET_MORE_PEERS_THRESHOLD, "Get More Peers Threshold");
        addProperty(p2pPanel, Props.P2P_SEND_TO_LIMIT, "Send To Limit");
        addProperty(p2pPanel, Props.P2P_MAX_UNCONFIRMED_TRANSACTIONS, "Max Unconfirmed Txs");
        addProperty(p2pPanel, Props.P2P_MAX_PERCENTAGE_UNCONFIRMED_TRANSACTIONS_FULL_HASH_REFERENCE,
                "Max Unconfirmed Txs Full Hash Ref %");
        addProperty(p2pPanel, Props.P2P_MAX_UNCONFIRMED_TRANSACTIONS_RAW_SIZE_BYTES_TO_SEND,
                "Max Unconfirmed Txs Raw Size Bytes");
        finalizeCategoryPanel(p2pPanel);
        categoryTabbedPane.addTab("P2P Networking", createScrollPane(p2pPanel));
        nodeContextLogger().debug("initUI - P2P tab done");

        // --- Mining & GPU ---
        nodeContextLogger().debug("initUI - Building Mining tab");
        currentAddingTabIndex = 3;
        JPanel miningPanel = createCategoryPanel();
        addProperty(miningPanel, Props.GPU_ACCELERATION, "Enable GPU Acceleration");
        addProperty(miningPanel, Props.GPU_AUTODETECT, "Auto-Detect GPU");
        addProperty(miningPanel, Props.GPU_PLATFORM_IDX, "GPU Platform Index");
        addProperty(miningPanel, Props.GPU_DEVICE_IDX, "GPU Device Index");
        addProperty(miningPanel, Props.GPU_MEM_PERCENT, "GPU Memory Usage (%)");
        addProperty(miningPanel, Props.GPU_UNVERIFIED_QUEUE, "Unverified Queue Size");
        addProperty(miningPanel, Props.GPU_DYNAMIC_HASHES_PER_BATCH, "Dynamic Hashes Per Batch");
        addProperty(miningPanel, Props.GPU_HASHES_PER_BATCH, "Hashes Per Batch");
        addSecretListProperty(miningPanel, Props.SOLO_MINING_PASSPHRASES, "Solo Mining Passphrases");
        addSecretListProperty(miningPanel, Props.REWARD_RECIPIENT_PASSPHRASES, "Reward Recipient Passphrases");
        addProperty(miningPanel, Props.ALLOW_OTHER_SOLO_MINERS, "Allow Other Solo Miners");
        finalizeCategoryPanel(miningPanel);
        categoryTabbedPane.addTab("Mining & GPU", createScrollPane(miningPanel));
        nodeContextLogger().debug("initUI - Mining tab done");

        // --- System & Advanced ---
        nodeContextLogger().debug("initUI - Building System tab");
        currentAddingTabIndex = 4;
        JPanel systemPanel = createCategoryPanel();
        addProperty(systemPanel, Props.APPLICATION, "Application Name");
        addProperty(systemPanel, Props.VERSION, "Node Version");
        addProperty(systemPanel, Props.NODE_AUTOSTART, "Auto-Start on App Launch");
        addProperty(systemPanel, Props.NETWORK_NAME, "Network Name");
        addProperty(systemPanel, Props.CPU_NUM_CORES, "CPU Cores Limit");
        addProperty(systemPanel, Props.BLOCK_PROCESS_THREAD_DELAY, "Thread Delay (ms)");
        addProperty(systemPanel, Props.MAX_INDIRECTS_PER_BLOCK, "Max Indirects Per Block");
        addProperty(systemPanel, Props.EXPERIMENTAL, "Enable Experimental Features");
        addProperty(systemPanel, Props.MEASUREMENT_ACTIVE, "Enable Metrics/Measurement");
        addProperty(systemPanel, Props.MEASUREMENT_DIR, "Measurement Dir");
        addProperty(systemPanel, Props.SETTINGS_DIR, "Settings Dir");
        // Per-node file log (node.fileLog.*) is configured in the Logging GUI (F4.4 SSOT);
        // the legacy Per-Node File Log fields here (bus-level ProfileFileAppender) are removed.
        addProperty(systemPanel, Props.ICON_LOCATION, "Icon Location");
        addProperty(systemPanel, Props.AUTO_POP_OFF_ENABLED, "Enable Auto Pop-Off");
        addProperty(systemPanel, Props.INITIAL_POP_OFF_ENABLED, "Enable Initial Safety Pop-Off");
        addProperty(systemPanel, Props.POP_OFF_SKIP_DB_CHECK, "Skip DB Check on Manual Pop-Off");
        addProperty(systemPanel, Props.AUTO_CONSISTENCY_RESOLVE_ENABLED, "Enable Auto DB Resolve");
        addProperty(systemPanel, Props.INDIRECT_INCOMING_SERVICE_ENABLE, "Enable Indirect Incoming Service");
        addProperty(systemPanel, Props.NODE_AT_PROCESSOR_CACHE_BLOCK_COUNT, "AT Processor Cache (Blocks)");
        addProperty(systemPanel, Props.NODE_SHUTDOWN_TIMEOUT, "Shutdown Timeout (sec)");
        addProperty(systemPanel, Props.NODE_CHECKPOINT_HEIGHT, "Checkpoint Height");
        addProperty(systemPanel, Props.NODE_CHECKPOINT_HASH, "Checkpoint Hash");
        addListProperty(systemPanel, Props.NODE_PK_CHECKS, "PK Checks");
        addProperty(systemPanel, Props.ENABLE_AT_DEBUG_LOG, "Enable AT Debug Log");
        addProperty(systemPanel, Props.CASH_BACK_ID, "Cash Back ID");
        addProperty(systemPanel, Props.CASH_BACK_FACTOR, "Cash Back Factor");
        addProperty(systemPanel, Props.ALIAS_RENEWAL_FREQUENCY, "Alias Renewal Frequency");
        finalizeCategoryPanel(systemPanel);
        categoryTabbedPane.addTab("System & Advanced", createScrollPane(systemPanel));
        nodeContextLogger().debug("initUI - System tab done");

        // --- Dev & Debug ---
        nodeContextLogger().debug("initUI - Building Dev tab");
        currentAddingTabIndex = 5;
        JPanel devPanel = createCategoryPanel();
        addProperty(devPanel, Props.DEV_OFFLINE, "Offline Mode");
        addProperty(devPanel, Props.DEV_TIMEWARP, "Time Warp");
        addProperty(devPanel, Props.DEV_MOCK_MINING, "Mock Mining");
        addProperty(devPanel, Props.DEV_MOCK_MINING_DEADLINE, "Mock Mining Deadline");
        addProperty(devPanel, Props.NODE_TEST_UNCONFIRMED_TRANSACTIONS, "Test Unconfirmed Txs");
        addProperty(devPanel, Props.DEV_DUMP_PEERS_VERSION, "Dump Peers Version");
        addProperty(devPanel, Props.NODE_DEBUG_TRACE_ENABLED, "Debug Trace Enabled");
        addProperty(devPanel, Props.NODE_DEBUG_TRACE_QUOTE, "Debug Trace Quote");
        addProperty(devPanel, Props.NODE_DEBUG_TRACE_SEPARATOR, "Debug Trace Separator");
        addProperty(devPanel, Props.NODE_DEBUG_LOG_CONFIRMED, "Log Confirmed");
        addListProperty(devPanel, Props.NODE_DEBUG_TRACE_ACCOUNTS, "Debug Trace Accounts");
        addProperty(devPanel, Props.NODE_DEBUG_TRACE_LOG, "Debug Trace Log File");
        addProperty(devPanel, Props.NODE_COMMUNICATION_LOGGING_MASK, "Communication Logging Mask");
        finalizeCategoryPanel(devPanel);
        categoryTabbedPane.addTab("Dev & Debug", createScrollPane(devPanel));
        nodeContextLogger().debug("initUI - Dev tab done");

        // --- Jetty Server ---
        nodeContextLogger().debug("initUI - Building Jetty tab");
        currentAddingTabIndex = 6;
        JPanel jettyPanel = createCategoryPanel();
        addProperty(jettyPanel, Props.JETTY_API_GZIP_FILTER, "API Gzip Filter");
        addProperty(jettyPanel, Props.JETTY_API_GZIP_FILTER_MIN_GZIP_SIZE, "API Gzip Min Size");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER, "API DoS Filter");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_MAX_REQUEST_PER_SEC, "API DoS Max Req/Sec");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_THROTTLED_REQUESTS, "API DoS Throttled Reqs");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_DELAY_MS, "API DoS Delay (ms)");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_MAX_WAIT_MS, "API DoS Max Wait (ms)");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_MAX_REQUEST_MS, "API DoS Max Req (ms)");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_THROTTLE_MS, "API DoS Throttle (ms)");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_MAX_IDLE_TRACKER_MS, "API DoS Max Idle Tracker (ms)");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_TRACK_SESSIONS, "API DoS Track Sessions");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_INSERT_HEADERS, "API DoS Insert Headers");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_REMOTE_PORT, "API DoS Remote Port");
        addListProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_IP_WHITELIST, "API DoS IP Whitelist");
        addProperty(jettyPanel, Props.JETTY_API_DOS_FILTER_MANAGED_ATTR, "API DoS Managed Attr");

        addProperty(jettyPanel, Props.JETTY_P2P_GZIP_FILTER, "P2P Gzip Filter");
        addProperty(jettyPanel, Props.JETTY_P2P_GZIP_FILTER_MIN_GZIP_SIZE, "P2P Gzip Min Size");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER, "P2P DoS Filter");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_MAX_REQUESTS_PER_SEC, "P2P DoS Max Req/Sec");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_THROTTLED_REQUESTS, "P2P DoS Throttled Reqs");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_DELAY_MS, "P2P DoS Delay (ms)");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_MAX_WAIT_MS, "P2P DoS Max Wait (ms)");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_MAX_REQUEST_MS, "P2P DoS Max Req (ms)");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_THROTTLE_MS, "P2P DoS Throttle (ms)");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_MAX_IDLE_TRACKER_MS, "P2P DoS Max Idle Tracker (ms)");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_TRACK_SESSIONS, "P2P DoS Track Sessions");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_INSERT_HEADERS, "P2P DoS Insert Headers");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_REMOTE_PORT, "P2P DoS Remote Port");
        addListProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_IP_WHITELIST, "P2P DoS IP Whitelist");
        addProperty(jettyPanel, Props.JETTY_P2P_DOS_FILTER_MANAGED_ATTR, "P2P DoS Managed Attr");
        finalizeCategoryPanel(jettyPanel);
        categoryTabbedPane.addTab("Jetty Server", createScrollPane(jettyPanel));
        nodeContextLogger().debug("initUI - Jetty tab done");

        // --- Network Constants ---
        nodeContextLogger().debug("initUI - Building Network tab");
        currentAddingTabIndex = 7;
        JPanel netPanel = createCategoryPanel();
        addProperty(netPanel, Props.BLOCK_TIME, "Block Time");
        addProperty(netPanel, Props.DECIMAL_PLACES, "Decimal Places");
        addProperty(netPanel, Props.ONE_COIN_NQT, "One Coin NQT");
        addProperty(netPanel, Props.GENESIS_BLOCK_ID, "Genesis Block ID");
        addProperty(netPanel, Props.GENESIS_TIMESTAMP, "Genesis Timestamp");
        addProperty(netPanel, Props.ADDRESS_PREFIX, "Address Prefix");
        addProperty(netPanel, Props.VALUE_SUFIX, "Value Suffix");
        addProperty(netPanel, Props.BLOCK_REWARD_START, "Block Reward Start");
        addProperty(netPanel, Props.BLOCK_REWARD_CYCLE, "Block Reward Cycle");
        addProperty(netPanel, Props.BLOCK_REWARD_CYCLE_PERCENTAGE, "Block Reward Cycle %");
        addProperty(netPanel, Props.BLOCK_REWARD_LIMIT_HEIGHT, "Block Reward Limit Height");
        addProperty(netPanel, Props.BLOCK_REWARD_LIMIT_AMOUNT, "Block Reward Limit Amount");
        addProperty(netPanel, Props.NETWORK_PARAMETERS, "Network Parameters Class");

        addProperty(netPanel, Props.REWARD_RECIPIENT_ENABLE_BLOCK_HEIGHT, "Reward Recipient Start");
        addProperty(netPanel, Props.DIGITAL_GOODS_STORE_BLOCK_HEIGHT, "DGS Start");
        addProperty(netPanel, Props.AUTOMATED_TRANSACTION_BLOCK_HEIGHT, "AT Start");
        addProperty(netPanel, Props.AT_FIX_BLOCK_2_BLOCK_HEIGHT, "AT Fix 2 Start");
        addProperty(netPanel, Props.AT_FIX_BLOCK_3_BLOCK_HEIGHT, "AT Fix 3 Start");
        addProperty(netPanel, Props.AT_FIX_BLOCK_4_BLOCK_HEIGHT, "AT Fix 4 Start");
        addProperty(netPanel, Props.AT_FIX_BLOCK_5_BLOCK_HEIGHT, "AT Fix 5 Start");
        addProperty(netPanel, Props.PRE_POC2_BLOCK_HEIGHT, "Pre-PoC2 Start");
        addProperty(netPanel, Props.POC2_BLOCK_HEIGHT, "PoC2 Start");
        addProperty(netPanel, Props.SODIUM_BLOCK_HEIGHT, "Sodium Start");
        addProperty(netPanel, Props.SIGNUM_HEIGHT, "Signum Start");
        addProperty(netPanel, Props.POC_PLUS_HEIGHT, "PoC+ Start");
        addProperty(netPanel, Props.SPEEDWAY_HEIGHT, "Speedway Start");
        addProperty(netPanel, Props.SMART_TOKEN_HEIGHT, "Smart Token Start");
        addProperty(netPanel, Props.SMART_FEES_HEIGHT, "Smart Fees Start");
        addProperty(netPanel, Props.SMART_ATS_HEIGHT, "Smart ATs Start");
        addProperty(netPanel, Props.DISTRIBUTION_FIX_BLOCK_HEIGHT, "Distribution Fix Start");
        addProperty(netPanel, Props.PK_BLOCK_HEIGHT, "PK Block Start");
        addProperty(netPanel, Props.PK2_BLOCK_HEIGHT, "PK2 Block Start");
        addProperty(netPanel, Props.PK_BLOCKS_PAST, "PK Blocks Past");
        addProperty(netPanel, Props.PK_API_BLOCK, "PK API Block");
        addProperty(netPanel, Props.SMART_ALIASES_HEIGHT, "Smart Aliases Start");
        addProperty(netPanel, Props.DEV_NEXT_FORK_BLOCK_HEIGHT, "Dev Next Fork Start");
        addProperty(netPanel, Props.HARDENING_HEIGHT, "Hardening Start");
        // Consensus-critical start height: fixed by the protocol for the whole
        // chain, so the field is shown gray (non-editable). Letting a single
        // node override it would desynchronize its consensus view from the
        // rest of the network, so it is display-only here.
        JComponent hardeningStartInput = propertyComponents.get(Props.HARDENING_HEIGHT.getName());
        if (hardeningStartInput != null) {
            hardeningStartInput.setEnabled(false);
        }
        finalizeCategoryPanel(netPanel);
        categoryTabbedPane.addTab("Network Constants", createScrollPane(netPanel));
        nodeContextLogger().debug("initUI - Network tab done");

        // --- Linked Profiles: NO separate tab. The "Linked Database Profile"
        //     control (checkbox + profile card + auto start/stop boxes) of the
        //     JDBC Connection URL row (Database tab) takes over its role, and
        //     the logging assignment is managed on the Logging tab (SSOT).

        // --- Content: the category tabs (search highlights matches in place) ---
        nodeContextLogger().debug("initUI - Adding category tabs");
        // --- Content Container (CardLayout: tabbed settings vs flat search
        //     results). While a search is active the tabbed pane is hidden and
        //     the matching rows (from every tab) are listed flat; clearing the
        //     search field restores the tabbed view. ---
        contentCardLayout = new CardLayout();
        contentContainer = new JPanel(contentCardLayout);
        contentContainer.add(categoryTabbedPane, "TABS");
        searchResultsPanel = createCategoryPanel(5);
        contentContainer.add(createScrollPane(searchResultsPanel), "SEARCH");
        bodyPanel.add(contentContainer, BorderLayout.CENTER);

        // --- Bottom Panel with Buttons and File Path ---
        JPanel bottomPanel = new JPanel(new BorderLayout(10, 0));
        bottomPanel.setBorder(new EmptyBorder(5, 10, 5, 5));

        // File path field
        JLabel pathLabel = new JLabel("Configuration File: " + propertiesFile.toAbsolutePath().toString());
        pathLabel.setForeground(GuiColors.getFaintText());
        bottomPanel.add(pathLabel, BorderLayout.CENTER);

        JPanel bottomContainer = new JPanel(new BorderLayout());
        bottomContainer.add(new JSeparator(SwingConstants.HORIZONTAL), BorderLayout.NORTH);
        bottomContainer.add(bottomPanel, BorderLayout.CENTER);

        // No panel-wide horizontal scroll wrapper here: the individual rows
        // (profile button row, search row) each have their own responsive
        // scroll wrapper and show their own scrollbar right below themselves
        // when the window narrows. Wrapping the whole body would steal the
        // compression from those rows (so their scrollbars never appeared) and
        // added an unwanted scrollbar at the very bottom of the panel.
        add(bodyPanel, BorderLayout.CENTER);
        add(bottomContainer, BorderLayout.SOUTH);

        // Configured-port presentation (plan §C): refresh the port-declaration
        // index now that every port row exists (flag off = clears any
        // decoration, so a disabled flag behaves exactly as before).
        refreshConfiguredPortPresentation();

        nodeContextLogger().debug("initUI - COMPLETED ({} tabs)", categoryTabbedPane.getTabCount());
    }

    @Override
    public void updateUI() {
        super.updateUI();
        // Re-style and re-size input fields (borders and fonts)
        if (allPropertyRows != null) {
            allPropertyRows.forEach(row -> {
                if (row.input != null) {
                    ConfigurationUtils.styleInputComponent(row.input);
                    if (row.input instanceof JComboBox cb && cb.isEditable()) {
                        // An L&F change replaces the combo's editor component —
                        // the padding styleComboEditor computed for the old
                        // editor is gone, so re-pad: the editable select would
                        // otherwise revert to the new L&F's natural (shorter)
                        // height and render lower than the plain selects.
                        ConfigurationUtils.styleComboEditor(cb);
                    }
                    // The multi-line list inputs (the per-item list editor and
                    // its PK-conversion wrapper) are NOT pinned to a one-line
                    // height: fixComponentSize caps the component's MAXIMUM
                    // size, which would squash a multi-item list to a single
                    // line.
                    if (!(row.input instanceof ListEditor) && !multilineInputs.contains(row.input)) {
                        ConfigurationUtils.fixComponentSize(row.input);
                    }
                }
            });
        }
        // The list editors' own combos (item rows + add row) live INSIDE the
        // editor panel, so the row loop above never reaches their editors —
        // re-pad them explicitly after an L&F change (the same plain-vs-
        // editable height unification as at construction). (Guarded: this
        // method also runs from the super constructor, before the subclass
        // fields exist — the same reason the row loop above is guarded.)
        if (listEditors != null) {
            for (ListEditor le : listEditors.values()) {
                ConfigurationUtils.styleComboEditor(le.addField);
                le.installAddEnterAction();
                for (JComboBox<String> item : le.itemFields) {
                    ConfigurationUtils.styleComboEditor(item);
                }
                le.refreshInputWidths();
            }
        }
        // The db.URL section's fields live INSIDE the JDBC panel (the row's
        // input is the wrapper, so the row loop above never reaches them) —
        // re-derive their unified border / height / editor padding from the
        // new metrics, so a font growth moves them exactly like the rest of
        // the configuration. (Guarded: this method also runs from the super
        // constructor, before the subclass fields exist.)
        if (propertyComponents != null) {
            JdbcConfigurationPanel jdbc = jdbcPanel();
            if (jdbc != null) {
                jdbc.reunifyControlStyles();
            }
        }
        // Re-apply the value-state COLOR coding after the re-style: a font /
        // L&F change replaces the UI delegates, and every EDITABLE combo's
        // editor component is recreated by the new delegate — the
        // updateColor() foreground set on the old editor (and, with some
        // delegates, on plain text inputs) is gone, so the unsaved / applied
        // colors would silently disappear until the next edit. Refreshing the
        // colors LAST (after every re-style above) re-sets them on the NEW
        // editor components, the list-editor item fields and the JDBC
        // section, and re-resolves the dirty-label asterisks. (Guarded:
        // this method also runs from the super constructor, before the
        // profiles are loaded.)
        if (propertyComponents != null && savedProfile != null && appliedProfile != null) {
            refreshUIColors();
            // updateComponentTreeUI refreshes this panel before it refreshes
            // descendant combo-box UIs. Their editors are recreated after the
            // synchronous color pass above, so re-apply colors once the full
            // tree update has completed.
            SwingUtilities.invokeLater(() -> {
                if (propertyComponents != null && savedProfile != null && appliedProfile != null) {
                    refreshUIColors();
                }
            });
        }
        refreshStatusFilterColors();
        updateProfileButtonsUI();
    }

    /**
     * Re-sets the "Show values" checkbox colors from the CURRENT palette —
     * the state colors are theme-dependent palette values, so a theme
     * change must refresh them (a font-only change is a no-op). (Guarded:
     * this method also runs from the super constructor, before the boxes
     * exist.)
     */
    private void refreshStatusFilterColors() {
        if (showUnsavedBox == null) {
            return;
        }
        showUnsavedBox.setForeground(GuiColors.getUnsaved());
        showUnsavedAppliedBox.setForeground(GuiColors.getUnsavedApplied());
        showSavedBox.setForeground(GuiColors.getSaved());
        showAppliedBox.setForeground(GuiColors.getApplied());
    }

    private void updateProfileButtonsUI() {
        ConfigurationUtils.configureProfileToolbar(newProfileBtn, saveBtn, applyBtn, renameProfileBtn,
                deleteProfileBtn, reloadProfileBtn, null, resetToDefaultBtn,
                copyProfileDataBtn, saveAsBtn);
        float iconSize = GuiConstants.getToolBarIconSize();
        // Reload is node-config's "refresh" action (re-read from disk), so it
        // carries the REFRESH glyph — the same icon the other panels' refresh
        // buttons use.
        ConfigurationUtils.styleProfileIconButton(reloadProfileBtn, FontAwesome.REFRESH,
                GuiColors.getButtonIcon(), iconSize);
        // Save / Apply are tinted with their value-state colors (the "saved"
        // and "applied" palette colors) so they read as the two halves of the
        // save-then-apply flow instead of two identical floppy icons.
        ConfigurationUtils.styleProfileIconButton(saveBtn, FontAwesome.FLOPPY_O, GuiColors.getSaved(), iconSize);
        ConfigurationUtils.styleProfileIconButton(applyBtn, FontAwesome.CHECK_SQUARE_O, GuiColors.getApplied(), iconSize);
        // The two baseline reset buttons carry the state color of the baseline
        // they load (the disk glyph for saved, the download glyph for applied).
        ConfigurationUtils.styleProfileIconButton(resetSavedBtn, FontAwesome.HDD_O, GuiColors.getSaved(), iconSize);
        ConfigurationUtils.styleProfileIconButton(resetAppliedBtn, FontAwesome.DOWNLOAD, GuiColors.getApplied(), iconSize);
        // The help button keeps the same flat toolbar style (size, border) as
        // the other profile-action buttons.
        ConfigurationUtils.styleProfileIconButton(helpBtn, FontAwesome.QUESTION_CIRCLE, GuiColors.getButtonIcon(),
                iconSize);
    }

    private void refreshUIColors() {
        for (Map.Entry<String, JComponent> entry : propertyComponents.entrySet()) {
            updateColor(entry.getValue(), entry.getKey(), defaultValues.get(entry.getKey()));
            Prop<?> prop = allPropertyRows.stream()
                    .filter(row -> row.prop != null && entry.getKey().equals(row.prop.getName()))
                    .map(row -> row.prop)
                    .findFirst()
                    .orElse(null);
            if (prop != null && isValidatedPort(prop)) {
                updatePortValidation(prop);
            }
        }
    }

    /**
     * Recomputes the live match set for the given query and updates the UI.
     * While a query is active (or a value-status visibility checkbox is not
     * selected) the tabbed pane is hidden and every matching row (from every
     * tab) is listed flat in the search-results card with its matching
     * substring highlighted; an empty query together with all four
     * visibility checkboxes selected brings the tabbed view back. With a
     * non-empty query the search UI (highlighting, match counter, chevron
     * navigation) is active; in the filter-only case (query empty, a status
     * checkbox off) the flat list is a plain filtered view — the search UI
     * stays off. When {@code scrollToActive} is true the first match is also
     * brought into view (search-box input); a refresh caused by the user
     * editing a value must NOT yank the scroll around, so it passes false.
     */
    private void applySearch(String text, boolean scrollToActive) {
        clearSearchHighlights();
        searchMatches.clear();
        searchActiveIndex = -1;

        String query = text == null ? "" : text.trim();
        // The search-panel visibility checkboxes act as a value-status
        // filter: while all four are selected every row is visible (tabbed
        // view); when any of them is off only the rows whose state is still
        // selected are listed (when that filter is inactive the state is
        // irrelevant). The query keeps only the text matches (when it is
        // empty everything passes).
        boolean statusFilterActive = !statusPanel.isAllSelected();
        boolean filterActive = !query.isEmpty() || statusFilterActive;
        if (filterActive) {
            String lowerQuery = query.toLowerCase(Locale.ROOT);
            for (PropertyRow row : allPropertyRows) {
                if ((query.isEmpty() || isRowSearchMatch(row, lowerQuery))
                        && (!statusFilterActive || isRowStatusVisible(row))) {
                    searchMatches.add(row);
                }
            }
            // The active-match index belongs to the search itself: in the
            // filter-only case (no search text) the flat list is merely a
            // filtered view, so there is no match to navigate to and the
            // chevrons plus the "current/total" counter stay off.
            if (!query.isEmpty() && !searchMatches.isEmpty()) {
                searchActiveIndex = 0;
            }
        }

        if (!filterActive) {
            if (searchViewActive) {
                restoreAllRows();
                contentCardLayout.show(contentContainer, "TABS");
                searchViewActive = false;
            }
            lastListedMatches = null;
        } else if (!sameMatchSet(searchMatches, lastListedMatches)) {
            // (Re)build the flat results list: return the rows currently in it
            // to their category panels, then move the matching rows into it.
            // When the match set is unchanged (e.g. the user keeps typing in a
            // value) nothing is moved, so focus and scroll stay put.
            restoreAllRows();
            searchResultsPanel.removeAll();
            for (PropertyRow row : searchMatches) {
                searchResultsPanel.add(row.label, row.labelConstraints);
                searchResultsPanel.add(row.input, row.inputConstraints);
                if (row.extra != null) {
                    searchResultsPanel.add(row.extra, row.extraConstraints);
                }
                // The JDBC row carries its ? icon INSIDE the row's input
                // wrapper (the checkbox row) — its row.help is null.
                if (row.help != null) {
                    searchResultsPanel.add(row.help, row.helpConstraints);
                }
                if (row.validation != null) {
                    searchResultsPanel.add(row.validation, row.validationConstraints);
                }
                searchResultsPanel.add(row.separator, row.separatorConstraints);
            }
            contentCardLayout.show(contentContainer, "SEARCH");
            searchViewActive = true;
            lastListedMatches = new ArrayList<>(searchMatches);
        }

        // Text matches get their exact occurrence highlighted; with the
        // unsaved-changes filter alone (no search text) there are no match
        // ranges to paint — every listed row already carries its
        // "(unsaved changes)" label hint.
        if (!query.isEmpty()) {
            for (int i = 0; i < searchMatches.size(); i++) {
                paintSearchMatch(searchMatches.get(i), query, i == searchActiveIndex);
            }
        }
        // Filter-only results (no search text) carry no match counter and no
        // chevron navigation — that is search UI, not filter UI.
        updateSearchMatchIndicator(!query.isEmpty() ? formatSearchIndicator() : "");
        if (scrollToActive && searchActiveIndex >= 0) {
            showActiveSearchMatch();
        }
        revalidate();
        repaint();
    }

    /** True when both lists hold the same rows (identity, in order) — i.e. the flat results list does not need a rebuild. */
    private boolean sameMatchSet(List<PropertyRow> a, List<PropertyRow> b) {
        if (b == null || a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) != b.get(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns every row that currently sits in the flat search-results list to
     * its category panel. Section headers and the other (untracked) children
     * of the category panels are never touched, so the tabbed view is restored
     * exactly as it was.
     */
    private void restoreAllRows() {
        for (PropertyRow row : allPropertyRows) {
            if (row.label != null && row.label.getParent() == searchResultsPanel) {
                restoreRow(row);
            }
        }
    }

    /**
     * Re-inserts one row's parts into its category panel, contiguously at the
     * earliest saved child position and in their original relative order
     * (sorted by saved index). Inserting at the saved positions re-occupies
     * exactly the slots the parts originally held, so the surrounding layout
     * (headers, other rows, the bottom filler) is left untouched.
     */
    private void restoreRow(PropertyRow row) {
        JPanel parent = row.originalParent;
        Component[] parts = { row.label, row.input, row.extra, row.help, row.validation, row.separator };
        Object[] constraints = { row.labelConstraints, row.inputConstraints, row.extraConstraints,
                row.helpConstraints, row.validationConstraints, row.separatorConstraints };
        int[] indices = { row.labelIndex, row.inputIndex, row.extraIndex, row.helpIndex, row.validationIndex,
                row.separatorIndex };
        // Insertion-sort the (part, constraint, index) triples by saved index;
        // null parts sort to the end.
        for (int i = 1; i < parts.length; i++) {
            Component part = parts[i];
            Object constraint = constraints[i];
            int index = indices[i];
            int j = i - 1;
            while (j >= 0 && (parts[j] == null || index < indices[j])) {
                parts[j + 1] = parts[j];
                constraints[j + 1] = constraints[j];
                indices[j + 1] = indices[j];
                j--;
            }
            parts[j + 1] = part;
            constraints[j + 1] = constraint;
            indices[j + 1] = index;
        }
        int pos = -1;
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] != null) {
                pos = indices[i];
                break;
            }
        }
        if (pos < 0) {
            return;
        }
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == null) {
                continue;
            }
            parent.add(parts[i], constraints[i], Math.min(pos, parent.getComponentCount()));
            pos++;
        }
    }

    /**
     * Re-applies the active search after the user edits a value: the match
     * set depends on the value text, so a value edit can add or remove
     * matches and the counter/highlights must follow — without navigating
     * (the user is typing inside the row, so tabs/scroll stay put).
     */
    private void refreshSearchFromValueEdit() {
        if (searchMatchPanel != null) {
            applySearch(searchMatchPanel.getSearchText(), false);
        }
    }

    /**
     * Registers a property row for the live search and — when the row has a
     * searchable value text component — keeps the match set in sync while
     * the user edits the value (e.g. a query that matched the old text must
     * stop matching once it is edited away).
     */
    private void addPropertyRow(PropertyRow row) {
        if (!wizardMode && row.input != null) {
            // Non-wizard: keep a usable minimum width on the row input so
            // narrowing the window overflows the viewport and surfaces the
            // horizontal scrollbar (the MigLayout column stays shrink-friendly;
            // a 'wmin' column constraint would break the lazy row build).
            java.awt.Dimension min = row.input.getMinimumSize();
            row.input.setMinimumSize(new java.awt.Dimension(Math.max(min.width, 120), min.height));
        }
        allPropertyRows.add(row);
        // Save the parts' child indices so the row can be re-inserted at its
        // original position when the search view is dismissed. (The reduced
        // JDK has no Container.indexOfComponent — use getComponentZOrder.)
        row.labelIndex = row.originalParent.getComponentZOrder(row.label);
        row.inputIndex = row.originalParent.getComponentZOrder(row.input);
        if (row.extra != null) {
            row.extraIndex = row.originalParent.getComponentZOrder(row.extra);
        }
        if (row.help != null) {
            row.helpIndex = row.originalParent.getComponentZOrder(row.help);
        }
        if (row.validation != null) {
            row.validationIndex = row.originalParent.getComponentZOrder(row.validation);
        }
        row.separatorIndex = row.originalParent.getComponentZOrder(row.separator);
        JTextComponent value = rowValueTextComponent(row);
        if (value != null) {
            value.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    refreshSearchFromValueEdit();
                }

                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    refreshSearchFromValueEdit();
                }

                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    refreshSearchFromValueEdit();
                }
            });
        }
        // A non-editable select has no document: its selected value (and
        // therefore the match set) changes on item selection instead.
        if (row.input instanceof JComboBox<?> comboBox && !comboBox.isEditable()) {
            comboBox.addItemListener(e -> {
                if (!isProgrammaticChange) {
                    refreshSearchFromValueEdit();
                }
            });
        }
    }

    /**
     * @return true when the query is in the row's visible text: the label
     *         name, the label's property key line, the value displayed in
     *         the row's input component, or — for a non-editable select —
     *         the value currently selected in it. Non-text inputs without a
     *         displayed value (such as check boxes) are deliberately NOT
     *         searched — only what the user can see can be a match, the
     *         same way the console only matches visible log text.
     */
    static boolean isRowSearchMatch(PropertyRow row, String lowerQuery) {
        if (row.labelText.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        String keyText = rowLabelKeyText(row);
        if (keyText != null && keyText.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        JTextComponent valueText = rowValueTextComponent(row);
        if (valueText != null && valueText.getText().toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        String comboValue = rowComboSelectedText(row);
        if (comboValue != null && comboValue.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        // List editors (Allowed IPs, Admin Password, ...): search the individual items.
        if (row.input instanceof ListEditor listEditor) {
            for (JComboBox<String> combo : listEditor.itemFields) {
                String itemText = stateAwareComboText(combo);
                if (!itemText.isEmpty() && itemText.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** @return the selected item of the row's NON-editable combo box as text,
     *         or {@code null} when the row has no such combo or nothing is
     *         selected. Editable combos are already covered by their editor
     *         text field ({@link #rowValueTextComponent}).
     */
    private static String rowComboSelectedText(PropertyRow row) {
        if (row.input instanceof JComboBox<?> comboBox && !comboBox.isEditable()) {
            Object selected = comboBox.getSelectedItem();
            return selected == null ? null : selected.toString();
        }
        return null;
    }

    /** @return the row's property key line (the label's second line) text, or null when the row has none */
    private static String rowLabelKeyText(PropertyRow row) {
        return row.label instanceof SearchMatchLabel searchLabel ? searchLabel.getKeyText() : null;
    }

    /**
     * Highlights the exact matching part of one row: the query's occurrence
     * in the label name, or in the label's property key line when the name
     * does not match, and/or in the value text or the selected value of a
     * non-editable select (a row is a match when at least one of them
     * contains the query — nothing more is highlighted).
     * The active match uses the strong palette color, the others the soft
     * one (the same SSOT colors as the console "find").
     */
    private void paintSearchMatch(PropertyRow row, String query, boolean active) {
        Color color = active ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch();
        Highlighter.HighlightPainter painter =
                active ? SEARCH_MATCH_PAINTER_ACTIVE : SEARCH_MATCH_PAINTER;
        if (row.label instanceof SearchMatchLabel searchLabel) {
            String lowerQuery = query.toLowerCase(Locale.ROOT);
            int nameIdx = row.labelText.toLowerCase(Locale.ROOT).indexOf(lowerQuery);
            String keyText = searchLabel.getKeyText();
            int keyIdx = keyText == null ? -1 : keyText.toLowerCase(Locale.ROOT).indexOf(lowerQuery);
            if (nameIdx >= 0) {
                // The name line takes priority: it is the prominent line.
                searchLabel.setHighlightRange(nameIdx, query.length());
                searchLabel.setHighlightColor(color);
            } else if (keyIdx >= 0) {
                searchLabel.setKeyHighlightRange(keyIdx, query.length());
                searchLabel.setHighlightColor(color);
            }
        }
        highlightValueMatch(row, query, painter);
        highlightComboValueMatch(row, query, color);
    }

    /**
     * Moves the active (strong) highlight to the next/previous match
     * (wrapping) and scrolls it into view — the console's chevron behavior.
     * Only a real (non-empty) search supports navigation; the filter-only
     * flat list is not a search, so an empty query is a no-op (the chevrons
     * are hidden in that mode anyway).
     */
    private void navigateSearch(boolean next) {
        String query = searchMatchPanel.getSearchText().trim();
        if (query.isEmpty() || searchMatches.isEmpty()) {
            return;
        }
        int count = searchMatches.size();
        int oldIndex = searchActiveIndex;
        searchActiveIndex = next
                ? (searchActiveIndex + 1) % count
                : (searchActiveIndex - 1 + count) % count;
        if (!query.isEmpty()) {
            if (oldIndex >= 0 && oldIndex < count && oldIndex != searchActiveIndex) {
                paintSearchMatch(searchMatches.get(oldIndex), query, false);
            }
            paintSearchMatch(searchMatches.get(searchActiveIndex), query, true);
        }
        updateSearchMatchIndicator(formatSearchIndicator());
        showActiveSearchMatch();
    }

    /** @return the "current/total" indicator text (e.g. "1/23"), or "" when nothing matches */
    private String formatSearchIndicator() {
        return searchMatches.isEmpty() ? "" : (searchActiveIndex + 1) + "/" + searchMatches.size();
    }

    /**
     * Updates the match counter next to the search field (sized to its text,
     * mirroring {@code ConsoleFilterHeader#setSearchMatchIndicatorText}); an
     * empty text hides the counter. The chevron buttons share the indicator's
     * visibility: with no match there is nothing to navigate to, so both are
     * hidden until the search produces a match again.
     */
    private void updateSearchMatchIndicator(String text) {
        boolean hasMatches = text != null && !text.isEmpty();
        // The chevrons are only useful while a search has matches (same rule
        // as the console filter header) — hidden while filter-only or idle.
        searchMatchPanel.setChevronsVisible(hasMatches);
        searchMatchPanel.setMatchIndicatorText(text);
    }

    /**
     * Brings the active match into view. The flat results list has a single
     * viewport, so the row is scrolled there (the reveal is retried for a few
     * event ticks because after a card switch the results viewport gets its
     * size only on the next layout pass), and — when the row matches by
     * value — the highlighted occurrence is made visible inside the value
     * component.
     */
    private void showActiveSearchMatch() {
        if (searchActiveIndex < 0 || searchActiveIndex >= searchMatches.size()) {
            return;
        }
        PropertyRow row = searchMatches.get(searchActiveIndex);
        if (row.label == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> revealActiveMatch(row, 10));
    }

    /**
     * Scrolls the given row into view in the enclosing viewport (the flat
     * results list's) and reveals its value highlight. Retries while the
     * viewport is not showing or has no size yet (a card switch is laid out
     * on the next validate event). The view position is computed and clamped
     * explicitly — the same arithmetic as {@code JViewport#scrollRectToVisible},
     * but without relying on its implementation silently doing nothing for an
     * unsized/invalid viewport.
     */
    private void revealActiveMatch(PropertyRow row, int attemptsLeft) {
        JComponent rowComponent = row.label;
        JViewport viewport = null;
        for (Container c = rowComponent.getParent(); c != null; c = c.getParent()) {
            if (c instanceof JViewport) {
                viewport = (JViewport) c;
                break;
            }
        }
        if (viewport == null) {
            return;
        }
        if (!viewport.isShowing() || viewport.getExtentSize().height <= 0) {
            if (attemptsLeft > 0) {
                SwingUtilities.invokeLater(() -> revealActiveMatch(row, attemptsLeft - 1));
            }
            return;
        }
        // The row's bounds converted into the viewport's view coordinates.
        Rectangle bounds = rowComponent.getBounds();
        Container c = rowComponent;
        while (c != null && c != viewport) {
            Container parent = c.getParent();
            if (parent == null) {
                return;
            }
            bounds.translate(c.getX(), c.getY());
            c = parent;
        }
        Point position = viewport.getViewPosition();
        Dimension extent = viewport.getExtentSize();
        int targetY = position.y;
        if (bounds.y < position.y) {
            targetY = bounds.y;
        } else if (bounds.y + bounds.height > position.y + extent.height) {
            targetY = bounds.y + bounds.height - extent.height;
        }
        int maxY = Math.max(0, viewport.getViewSize().height - extent.height);
        targetY = Math.max(0, Math.min(maxY, targetY));
        viewport.setViewPosition(new Point(position.x, targetY));
        revealValueMatch(row);
    }

    /**
     * Makes the active row's value highlight visible. When the row matches
     * by value (not by label) the highlighted occurrence can sit outside the
     * value component's own visible window (a long text field, a list row
     * below the fold) — in that case the component is scrolled to the
     * occurrence. Moving the caret there does not take focus and selects
     * nothing; it only makes the highlighted band visible.
     */
    private void revealValueMatch(PropertyRow row) {
        String query = searchMatchPanel.getSearchText().trim();
        if (query.isEmpty()) {
            return;
        }
        if (row.labelText.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) {
            return; // the label band is already visible
        }
        String keyText = rowLabelKeyText(row);
        if (keyText != null && keyText.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) {
            return; // the key-line band is already visible
        }
        JTextComponent value = rowValueTextComponent(row);
        if (value == null) {
            return;
        }
        int idx = value.getText().toLowerCase(Locale.ROOT).indexOf(query.toLowerCase(Locale.ROOT));
        if (idx >= 0) {
            value.setCaretPosition(idx);
        }
    }

    /** Removes every search highlight (label bands, key-line bands, value marks and combo bands) from all rows. */
    private void clearSearchHighlights() {
        for (PropertyRow row : allPropertyRows) {
            if (row.label instanceof SearchMatchLabel searchLabel) {
                searchLabel.clearHighlight();
                searchLabel.clearKeyHighlight();
                row.label.setText(isRowDirty(row) ? row.labelText + " *" : row.labelText);
            }
        }
        clearValueHighlights();
        clearComboHighlights();
    }

    /**
     * The text component holding the row's editable value, if any: plain
     * text/password fields and text areas directly, the editor field of an
     * editable combo box, or the text area of a scrollable list property.
     * Returns {@code null} for rows whose value is not editable text
     * (check boxes, non-editable combos — the selected value of the latter
     * is matched via {@link #rowComboSelectedText} — and compound panels).
     */
    private static JTextComponent rowValueTextComponent(PropertyRow row) {
        JComponent input = row.input;
        if (input instanceof JTextComponent textComponent) {
            return textComponent;
        }
        if (input instanceof JComboBox<?> comboBox) {
            // Only an EDITABLE combo actually shows its editor text field; a
            // non-editable one renders its selection without it, so there is
            // no visible text to match or highlight there.
            if (comboBox.isEditable() && comboBox.getEditor() != null
                    && comboBox.getEditor().getEditorComponent() instanceof JTextComponent textComponent) {
                return textComponent;
            }
            return null;
        }
        if (input instanceof JScrollPane scrollPane) {
            if (scrollPane.getViewport().getView() instanceof JTextComponent textComponent) {
                return textComponent;
            }
        }
        return null;
    }

    /**
     * (Re)highlights the first occurrence of the query inside the row's
     * value text component with the given painter (soft for a plain match,
     * strong for the active match). At most one highlight per component —
     * the previous one is replaced.
     */
    private void highlightValueMatch(PropertyRow row, String query, Highlighter.HighlightPainter painter) {
        JTextComponent target = rowValueTextComponent(row);
        if (target == null) {
            // ListEditor items: highlight each matching item's editor text
            // component with the same document highlighter as value fields.
            if (row.input instanceof ListEditor listEditor) {
                highlightListEditorItems(listEditor, query, painter);
            }
            return;
        }
        Object previous = searchValueHighlights.remove(target);
        if (previous != null) {
            target.getHighlighter().removeHighlight(previous);
        }
        String value = target.getText();
        int idx = value.toLowerCase(Locale.ROOT).indexOf(query.toLowerCase(Locale.ROOT));
        if (idx < 0) {
            return;
        }
        try {
            searchValueHighlights.put(target,
                    target.getHighlighter().addHighlight(idx, idx + query.length(), painter));
        } catch (BadLocationException e) {
            // range outside the document bounds — nothing to highlight
        }
    }

    /**
     * Highlights the matching items inside a {@link ListEditor} using the
     * document highlighter on each item's editor text component. ListEditor
     * items are editable combos, so the band is painted via
     * {@link javax.swing.text.Highlighter} on the editor's {@code JTextField}
     * (the same mechanism as regular value fields).
     */
    private void highlightListEditorItems(ListEditor listEditor, String query,
            Highlighter.HighlightPainter painter) {
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        for (JComboBox<String> combo : listEditor.itemFields) {
            if (combo.getEditor() == null) {
                continue;
            }
            if (!(combo.getEditor().getEditorComponent() instanceof JTextComponent editor)) {
                continue;
            }
            String itemText = editor.getText();
            int idx = itemText.toLowerCase(Locale.ROOT).indexOf(lowerQuery);
            if (idx < 0) {
                continue;
            }
            // Remove any previous highlight on this editor
            Object previous = searchValueHighlights.remove(editor);
            if (previous != null) {
                editor.getHighlighter().removeHighlight(previous);
            }
            try {
                searchValueHighlights.put(editor,
                        editor.getHighlighter().addHighlight(idx, idx + query.length(), painter));
                editor.repaint();
            } catch (BadLocationException e) {
                // range outside the document bounds — nothing to highlight
            }
        }
    }

    /**
     * Shows the search-match band behind the selected value of the row's
     * non-editable combo box (a non-editable combo has no text component a
     * document highlight could live in, so its renderer is swapped for a
     * {@link ComboSearchHighlightRenderer} that paints the band). Only
     * called when the query matches the selected value; the original
     * renderer is remembered and restored by {@link #clearComboHighlights()}.
     */
    private void highlightComboValueMatch(PropertyRow row, String query, Color color) {
        if (!(row.input instanceof JComboBox<?> comboBox) || comboBox.isEditable()) {
            return;
        }
        String value = rowComboSelectedText(row);
        if (value == null) {
            return;
        }
        int idx = value.toLowerCase(Locale.ROOT).indexOf(query.toLowerCase(Locale.ROOT));
        if (idx < 0) {
            return;
        }
        if (!originalComboRenderers.containsKey(comboBox)) {
            originalComboRenderers.put(comboBox, comboBox.getRenderer());
        }
        ComboSearchHighlightRenderer renderer = new ComboSearchHighlightRenderer();
        renderer.setBand(query, color);
        renderer.setDelegateRenderer(comboBox.getRenderer());
        comboBox.setRenderer(renderer);
        comboBox.repaint();
    }

    /** Restores the original renderer of every combo box that carries a search band. */
    private void clearComboHighlights() {
        for (Map.Entry<JComboBox<?>, ListCellRenderer<?>> entry : originalComboRenderers.entrySet()) {
            JComboBox<?> comboBox = entry.getKey();
            if (comboBox.getRenderer() instanceof ComboSearchHighlightRenderer) {
                // The captured wildcard of JComboBox<?> does not line up with
                // setRenderer's bound — the renderer is re-erased at runtime.
                @SuppressWarnings({"unchecked", "rawtypes"})
                ListCellRenderer<Object> original = (ListCellRenderer) entry.getValue();
                comboBox.setRenderer(original);
                comboBox.repaint();
            }
        }
        originalComboRenderers.clear();
    }

    /** Removes all search-match highlights added to value components. */
    private void clearValueHighlights() {
        for (Map.Entry<JTextComponent, Object> entry : searchValueHighlights.entrySet()) {
            entry.getKey().getHighlighter().removeHighlight(entry.getValue());
        }
        searchValueHighlights.clear();
    }

    public String getLoadedProfileName() {
        return loadedProfileName;
    }

    // ── Setup-wizard integration API ─────────────────────────────────────────
    // The wizard's node-configuration step opens this panel in a modal dialog
    // (the Copy Configuration icon on the editor's top toolbar row + a
    // Save / Cancel button row at the bottom). These methods expose the
    // toolbar actions the dialog drives (same semantics as the node console
    // toolbar). The wizard's port fields stay in sync through the virtual
    // (in-memory) session profile — the editor's authoritative source:
    // wizard → virtual profile → editor on open, virtual profile → wizard on
    // close.

    /**
     * Copy-configuration action (the same one as the node console toolbar):
     * discovers the existing profiles and copies the selected one's
     * configuration into THIS profile's editor (the editor keeps belonging to
     * the current profile; the copied values show up as unsaved changes).
     */
    public void copyProfileDataAction() {
        runProfileAction("Copy Configuration", this::copyProfileData);
    }

    /**
     * Save-or-discard flow for the wizard's advanced dialog: with no unsaved
     * changes {@code onDone} runs immediately; otherwise the panel's own
     * Save / Discard / Cancel dialog decides (SAVE or DISCARD run
     * {@code onDone} and return {@code true}; CANCEL keeps the editor open and
     * returns {@code false}).
     */
    public boolean saveOrDiscardThen(Runnable onDone) {
        String report = getUnsavedChangesReport();
        if (report == null) {
            if (onDone != null) {
                onDone.run();
            }
            return true;
        }
        ProfileSaveApplyDialog.Result result = ProfileSaveApplyDialog.show(this, loadedProfileName, report);
        if (result == ProfileSaveApplyDialog.Result.DISCARD) {
            reloadFromDisk();
            if (onDone != null) {
                onDone.run();
            }
            return true;
        }
        if (result != ProfileSaveApplyDialog.Result.SAVE) {
            return false;
        }
        if (doSaveCurrentProfile()) {
            if (onDone != null) {
                onDone.run();
            }
            return true;
        }
        return false;
    }

    /**
     * Loads the per-profile database assignment and the DB auto start/stop
     * flags, in the storage model:
     * <ul>
     *   <li><b>server engines</b> (MariaDB/PostgreSQL): the explicit link is
     *       stored in {@code profiles.json} (a server URL cannot tell which
     *       database profile it belongs to). The auto start/stop flags live on
     *       the <b>linked database profile</b> (its {@code profile.json}) — the
     *       single source of truth — and are read from there; this surface
     *       simply edits that profile's flags;</li>
     *   <li><b>SQLite</b> (file-based): the link is <b>derived</b> from the
     *       saved {@code DB.Url} convention path inside
     *       {@link JdbcConfigurationPanel#loadInitial} — it is never stored,
     *       and there is no database profile to carry the auto start/stop
     *       flags (embedded engine), so both are left unchecked;</li>
     *   <li>legacy node metadata is migrated centrally into {@code profiles.json}
     *       before these values are read.</li>
     * </ul>
     * Afterwards the deterministic initial-link resolution populates the JDBC
     * row and the row's colors and dirty state are re-settled against the
     * baselines (this method runs asynchronously after the initial property
     * load, so without the settle the load-time colors and the category-tab
     * markers would stay stale).
     */
    private void loadProfileLinks(String profileName) {
        isProgrammaticChange = true;
        try {
            String currentUrl = editorProfile.getProperty(Props.DB_URL.getName(), getSafeDefault(Props.DB_URL));
            boolean sqliteUrl = currentUrl != null && currentUrl.toLowerCase(Locale.ROOT).startsWith("jdbc:sqlite:");

            ProfileConfig profileConfig = new ProfileConfig();
            String dbLink = profileConfig.getDatabaseProfileLink(profileName);

            JdbcConfigurationPanel jdbc = jdbcPanel();
            if (jdbc != null) {
                // The single, deterministic initial-link resolution (explicit
                // link > SQLite convention derivation > manual) — see
                // JdbcConfigurationPanel#loadInitial. Server engines pass the
                // recorded assignment; for a SQLite URL the link is derived
                // from the properties inside the panel, so nothing is passed.
                jdbc.loadInitial(sqliteUrl ? null : dbLink, currentUrl,
                        editorProfile.getProperty(Props.DB_USERNAME.getName(), getSafeDefault(Props.DB_USERNAME)),
                        editorProfile.getProperty(Props.DB_PASSWORD.getName(), getSafeDefault(Props.DB_PASSWORD)));
                JComponent wrapper = propertyComponents.get(Props.DB_URL.getName());
                if (wrapper != null) {
                    LinkedDbModeSelector modeSelector = (LinkedDbModeSelector) wrapper.getClientProperty("useProfileCheck");
                    if (modeSelector != null) {
                        modeSelector.setLinkedMode(jdbc.isLinkedMode());
                    }
                }
                // Load the auto start/stop flags from the linked database profile
                // (the single source of truth); SQLite / no link leaves them off.
                applyLinkedDbAutoFlags(jdbc);
            }
        } finally {
            isProgrammaticChange = false;
        }

        updateAutoDbCheckboxesState();
        savedLinkedDb = databaseLinkOf(
                savedProfile.getProperty(Props.DB_URL.getName(), getSafeDefault(Props.DB_URL)), profileName);
        editorLinkedDb = getLinkedDbProfile();
        // The applied baseline of the link element: the link of the profile
        // the node actually runs with (derived for SQLite, recorded for
        // server engines) — not the loaded profile's effective link.
        appliedLinkedDb = databaseLinkOfAppliedProfile();
        savedDbAutoStart = autoStartDbCheck != null && autoStartDbCheck.isSelected();
        savedDbAutoStop = autoStopDbCheck != null && autoStopDbCheck.isSelected();
        editorDbAutoStart = savedDbAutoStart;
        editorDbAutoStop = savedDbAutoStop;
        refreshUIColors();
        // The link and every baseline above are now settled. Recompute the
        // category-tab dirty markers here too: the initial build may have set a
        // marker before the link resolved (a transient value), and without this
        // settle a saved, unchanged profile would keep showing a stale "Database *"
        // after a restart (refreshUIColors only settles the row colors).
        updateDirtyStatus();
    }

    /**
     * Loads the auto start/stop flags of the database profile the JDBC panel is
     * currently linked to (the single source of truth) into the two checkboxes.
     * A SQLite link or an unlinked panel leaves both unchecked.
     */
    private void applyLinkedDbAutoFlags(JdbcConfigurationPanel jdbc) {
        boolean[] flags = readLinkedDbAutoFlags(jdbc);
        if (autoStartDbCheck != null) {
            autoStartDbCheck.setSelected(flags != null && flags[0]);
        }
        if (autoStopDbCheck != null) {
            autoStopDbCheck.setSelected(flags != null && flags[1]);
        }
    }

    /**
     * Persists the given auto start/stop flags to the database profile the JDBC
     * panel is linked to (the single source of truth). A SQLite link or an unlinked
     * panel is a no-op.
     */
    private void writeLinkedDbAutoFlags(JdbcConfigurationPanel jdbc, boolean autoStart, boolean autoStop) {
        if (jdbc == null) {
            return;
        }
        DatabaseConfigurationPanel.DatabaseEngine engine = jdbc.getEngine();
        String dbProfileName = jdbc.getProfileName();
        if (dbProfileName == null || dbProfileName.isBlank()) {
            return;
        }
        try {
            if (engine == DatabaseConfigurationPanel.DatabaseEngine.MARIADB) {
                new MariadbProfile(dbProfileName).setAutoStartAndStop(autoStart, autoStop);
            } else if (engine == DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL) {
                PostgresProfile.loadExisting(dbProfileName).setAutoStartAndStop(autoStart, autoStop);
            }
        } catch (Exception e) {
            nodeContextLogger().warn("Could not save auto start/stop to database profile '{}': {}",
                    dbProfileName, e.getMessage());
        }
    }

    /**
     * Reads the auto start/stop flags of the database profile the JDBC panel is
     * linked to. Returns {@code null} for a SQLite link, an unlinked panel or a
     * profile that cannot be loaded.
     */
    private boolean[] readLinkedDbAutoFlags(JdbcConfigurationPanel jdbc) {
        if (jdbc == null) {
            return null;
        }
        DatabaseConfigurationPanel.DatabaseEngine engine = jdbc.getEngine();
        String dbProfileName = jdbc.getProfileName();
        if (dbProfileName == null || dbProfileName.isBlank()) {
            return null;
        }
        try {
            if (engine == DatabaseConfigurationPanel.DatabaseEngine.MARIADB) {
                MariadbProfile profile = MariadbProfile.forInstallation(dbProfileName);
                return new boolean[]{profile.isAutoStart(), profile.isAutoStop()};
            }
            if (engine == DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL) {
                PostgresProfile profile = PostgresProfile.loadExisting(dbProfileName);
                return new boolean[]{profile.isAutoStart(), profile.isAutoStop()};
            }
        } catch (Exception e) {
            nodeContextLogger().warn("Could not read auto start/stop from database profile '{}': {}",
                    dbProfileName, e.getMessage());
        }
        return null;
    }

    /** The unified JDBC panel of the DB.Url row (or {@code null} before the row is built). */
    private JdbcConfigurationPanel jdbcPanel() {
        JComponent wrapper = propertyComponents.get(Props.DB_URL.getName());
        return wrapper == null ? null : (JdbcConfigurationPanel) wrapper.getClientProperty("profilePanel");
    }

    /**
     * The database link of the applied (the node's running baseline) profile:
     * derived from its {@code DB.Url} for SQLite, the recorded assignment
     * ({@code profiles.json}) for server engines — the applied baseline of
     * the JDBC row's link element.
     */
    private String databaseLinkOfAppliedProfile() {
        NodeProfile applied = appliedProfile != null ? appliedProfile : savedProfile;
        if (applied == null) {
            return "";
        }
        String url = applied.getProperty(Props.DB_URL.getName(), getSafeDefault(Props.DB_URL));
        return databaseLinkOf(url, applied.getName());
    }

    /**
     * The database link a profile's {@code DB.Url} names: the convention
     * derivation for SQLite (the profile must exist), the recorded assignment
     * for server engines, empty when none applies.
     */
    private String databaseLinkOf(String url, String profileName) {
        if (url != null && url.toLowerCase(Locale.ROOT).startsWith("jdbc:sqlite:")) {
            SqliteDatabasePaths.SqliteUrlParts parts = SqliteDatabasePaths.splitUrl(url);
            if (parts != null && SqliteDatabasePaths.isDbFile(parts.fileName())) {
                String derived = SqliteDatabasePaths.deriveProfileName(parts.dir());
                if (derived != null && Files.isDirectory(SqliteDatabasePaths.profileDir(derived))) {
                    return "SQLite:" + derived;
                }
            }
            return "";
        }
        String link = profileName == null ? null : new ProfileConfig().getDatabaseProfileLink(profileName);
        return link == null ? "" : link;
    }

    /**
     * The host-side half of a link change (the panel's
     * {@link JdbcConfigurationPanel.LinkChangeListener}): keeps the database-URL
     * source selector in sync with the panel's mode (the panel may
     * auto-unlink itself, e.g. an unmaterializable link at load) and persists the
     * effective link into profiles.json — unless the change is
     * programmatic (the initial load pass persists nothing).
     */
    private void onJdbcLinkChanged(JdbcConfigurationPanel panel, JdbcConfigurationPanel.JdbcState state) {
        JComponent wrapper = propertyComponents.get(Props.DB_URL.getName());
        if (wrapper != null) {
            LinkedDbModeSelector modeSelector = (LinkedDbModeSelector) wrapper.getClientProperty("useProfileCheck");
            if (modeSelector != null && modeSelector.isLinkedMode() != panel.isLinkedMode()) {
                isProgrammaticChange = true;
                try {
                    modeSelector.setLinkedMode(panel.isLinkedMode());
                } finally {
                    isProgrammaticChange = false;
                }
            }
        }
        if (!isProgrammaticChange) {
            saveDatabaseAssignment(loadedProfileName);
        }
        updateAutoDbCheckboxesState();
    }

    /**
     * The engine-specific lead of the DB.Url row's "+" button tooltip (D1):
     * MariaDB offers its attach variant (a new name installs, an existing
     * profile attaches), SQLite a plain file-profile wizard, the remaining
     * server engines the generic server-profile wizard.
     */
    private static String createProfileTooltipLead(DatabaseConfigurationPanel.DatabaseEngine engine) {
        if (engine == DatabaseConfigurationPanel.DatabaseEngine.MARIADB) {
            return "Create a new MariaDB profile (install, databases, users) or attach an existing one";
        }
        if (engine == DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL) {
            return "Create a new PostgreSQL profile (install, databases, users) or attach an existing one";
        }
        if (engine == DatabaseConfigurationPanel.DatabaseEngine.SQLITE) {
            return "Create a SQLite database profile";
        }
        return "Create a new database profile" + (engine == null ? "" : " for " + engine.getDisplayName());
    }

    /**
     * The DB profile-wizard launcher (SSOT:
     * {@link DatabaseSelectionStep#defaultProfileWizardLauncher}); package-private
     * so the GUI regression tests can substitute a headless implementation
     * (the same injectability the install wizard's connection step has).
     * <p>
     * MariaDB exception (follow-up plan §2): the Node configuration's {@code +}
     * opens the attach variant ({@link MariaDBProfileAttachWizard}) whose first
     * step accepts a new name (the original creation flow) or an existing
     * profile (the attach session).
     */
    private DatabaseSelectionStep.DatabaseProfileWizardLauncher dbProfileWizardLauncher =
            productionDbProfileWizardLauncher();
    private boolean customDbProfileWizardLauncher;
    private java.util.function.BiFunction<Component, String, PostgresProfileAttachWizard.Selection>
            postgresAttachWizardLauncher = PostgresProfileAttachWizard::show;

    /**
     * The panel's production launcher: MariaDB opens the attach variant
     * (the Node configuration's {@code +}, follow-up plan §2); every other
     * engine keeps the shared SSOT mapping
     * ({@link DatabaseSelectionStep#defaultProfileWizardLauncher}).
     */
    static DatabaseSelectionStep.DatabaseProfileWizardLauncher productionDbProfileWizardLauncher() {
        return (engine, suggested) -> {
            if (engine == DatabaseConfigurationPanel.DatabaseEngine.MARIADB) {
                return MariaDBProfileAttachWizard.show(null, suggested);
            }
            if (engine == DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL) {
                PostgresProfileAttachWizard.Selection selection = PostgresProfileAttachWizard.show(null, suggested);
                return selection == null ? null : selection.profileName();
            }
            return DatabaseSelectionStep.defaultProfileWizardLauncher(engine, suggested);
        };
    }

    /** @param launcher the substitute launcher (null restores the production SSOT). */
    void setDbProfileWizardLauncher(DatabaseSelectionStep.DatabaseProfileWizardLauncher launcher) {
        customDbProfileWizardLauncher = launcher != null;
        this.dbProfileWizardLauncher = launcher != null
                ? launcher
                : productionDbProfileWizardLauncher();
    }

    void setPostgresAttachWizardLauncher(
            java.util.function.BiFunction<Component, String, PostgresProfileAttachWizard.Selection> launcher) {
        postgresAttachWizardLauncher = launcher != null ? launcher : PostgresProfileAttachWizard::show;
    }

    /**
     * The DB.Url row's discreet "+": creates a new database profile for the
     * engine the editor currently shows (SSOT mapping:
     * {@link DatabaseSelectionStep#defaultProfileWizardLauncher} — the same
     * engine → profile-wizard mapping the install wizard uses) prefilled with
     * this node profile's name (the same SSOT the auto-link uses: the node
     * profile name as the database profile name), then selects the created
     * profile and links it — the ONLY way a new database profile is created
     * from the DB.Url row (the editor's profile select is a plain,
     * non-editable dropdown over existing profiles). A cancelled wizard
     * changes nothing.
     */
    private void onCreateDbProfileClick(JdbcConfigurationPanel jdbc) {
        DatabaseConfigurationPanel.DatabaseEngine engine = jdbc.getEngine();
        if (engine == null) {
            return;
        }
        String suggested = loadedProfileName != null && !loadedProfileName.isBlank()
                ? loadedProfileName.trim()
                : ProfileNameSuggester.baseName(false, null, false, 0);
        String created;
        PostgresProfileAttachWizard.Selection postgresSelection = null;
        try {
            if (engine == DatabaseConfigurationPanel.DatabaseEngine.POSTGRESQL && !customDbProfileWizardLauncher) {
                postgresSelection = postgresAttachWizardLauncher.apply(this, suggested);
                created = postgresSelection == null ? null : postgresSelection.profileName();
            } else {
                created = dbProfileWizardLauncher.create(engine, suggested);
            }
        } catch (RuntimeException e) {
            nodeContextLogger().warn("The database profile wizard failed", e);
            JOptionPane.showMessageDialog(this, "The database profile wizard failed: " + e.getMessage(),
                    "Database profile", JOptionPane.ERROR_MESSAGE);
            return;
        } finally {
            jdbc.refreshProfiles();
        }
        if (created == null || created.trim().isEmpty()) {
            return; // cancelled
        }
        if (postgresSelection != null) {
            try {
                jdbc.linkPostgresSelection(created, postgresSelection.url(), postgresSelection.username());
            } catch (IllegalStateException ex) {
                nodeContextLogger().warn("The selected PostgreSQL connection could not be linked", ex);
                JOptionPane.showMessageDialog(this, ex.getMessage(), "Database profile", JOptionPane.ERROR_MESSAGE);
                return;
            }
            updateAutoDbCheckboxesState();
            updateDirtyStatus();
            refreshUIColors();
            return;
        }
        // Re-discover the profiles (the new one exists on disk now), select the
        // created profile, then enable the link mode (the link-change callback
        // persists the assignment and syncs the "Linked Database Profile" box).
        JComponent combo = jdbc.getProfileComboComponent();
        if (combo instanceof JComboBox<?> select) {
            select.setSelectedItem(created.trim());
        }
        jdbc.requestLinkMode(true);
        updateAutoDbCheckboxesState();
        updateDirtyStatus();
        refreshUIColors();
    }

    /**
     * Persists the current per-profile database assignment into
     * {@code profiles.json}:
     * <ul>
     *   <li><b>server engines</b>: the effective link (empty in manual mode)
     *       is recorded — it is the only way to know which database profile a
     *       server URL belongs to. An unresolved recorded MariaDB link is
     *       retained until the user explicitly changes the selection;</li>
     *   <li><b>SQLite</b> (file-based): nothing is recorded — the assignment
     *       is derived from the {@code DB.Url} convention path; the auto
     *       start/stop flags are N/A and cleared (embedded engine);</li>
     *   <li>server engines: the DB auto start/stop flags are recorded.</li>
     * </ul>
     * This never moves the saved-link baseline ({@code savedLinkedDb}): a link
     * change is an <b>unsaved</b> (dirty) change until the profile is
     * explicitly saved — the baseline is updated on load, on the explicit
     * save, and on apply only.
     */
    private void saveDatabaseAssignment(String profileName) {
        if (virtualProfile != null) {
            return;
        }
        JdbcConfigurationPanel jdbc = jdbcPanel();
        boolean sqlite = jdbc == null || jdbc.getEngine() == DatabaseConfigurationPanel.DatabaseEngine.SQLITE;
        boolean autoStart = autoStartDbCheck != null && autoStartDbCheck.isSelected();
        boolean autoStop = autoStopDbCheck != null && autoStopDbCheck.isSelected();

        ProfileConfig profileConfig = new ProfileConfig();
        String unresolved = jdbc == null ? "" : jdbc.getUnresolvedRecordedLink();
        String db = !unresolved.isEmpty() ? unresolved
                : (sqlite || !jdbc.isLinkedMode()) ? null : jdbc.getLink();
        profileConfig.setDatabaseProfileLink(profileName, db);
        // The auto start/stop flags live on the linked database profile (SSOT);
        // the node profile only records the link itself.
        writeLinkedDbAutoFlags(jdbc, autoStart, autoStop);

        savedDbAutoStart = autoStart;
        savedDbAutoStop = autoStop;
    }

    /**
     * Automatically creates (or updates) the SQLite database profile matching the
     * manual (non-linked) SQLite configuration: every new SQLite database setting
     * creates a new SQLite database profile in the database module's profile area
     * ({@code ./database/SQLite/<profile>/profile.json}). The profile name is
     * derived from the configuration's directory
     * ({@link SqliteDatabasePaths#deriveProfileName}) — a linkable name, never a
     * free UI input. Linked configurations are skipped because they already
     * reference an existing profile, and a configuration without a derivable
     * profile name (e.g. the convention base itself or a foreign path) or
     * without a database file creates nothing.
     */
    private void autoCreateSqliteDatabaseProfile(Properties props) {
        try {
            String dbUrl = props.getProperty(Props.DB_URL.getName());
            if (dbUrl == null || !dbUrl.startsWith("jdbc:sqlite:"))
                return;
            JdbcConfigurationPanel p = jdbcPanel();
            if (p == null || p.isLinkedMode())
                return;
            SqliteDatabasePaths.SqliteUrlParts parts = SqliteDatabasePaths.splitUrl(dbUrl);
            if (parts == null || !SqliteDatabasePaths.isDbFile(parts.fileName()))
                return; // no well-formed file to anchor the profile to
            String profileName = SqliteDatabasePaths.deriveProfileName(parts.dir());
            if (profileName == null) {
                // No derivable profile name: the path is not under the
                // per-profile convention — nothing to create (custom path).
                return;
            }
            if (!DatabaseConfigurationUtils.isValidProfileName(profileName)) {
                nodeContextLogger().warn(
                        "Skipping auto-created SQLite database profile: invalid profile name '{}'",
                        profileName);
                return;
            }
            ProfileCreateDefaults.ensureSqliteDatabaseProfile(profileName, dbUrl);
            nodeContextLogger().info("Auto-created/updated SQLite database profile '{}' (URL: {})",
                    profileName, dbUrl);
        } catch (Exception e) {
            nodeContextLogger().warn("Failed to auto-create SQLite database profile", e);
        }
    }

    /**
     * Validates all managed property values against their declared types.
     * Returns a list of human-readable error messages (empty when all values are valid).
     */
    private List<String> validatePropertyValues() {
        List<String> errors = new ArrayList<>();
        for (PropertyRow row : allPropertyRows) {
            if (row.prop == null) continue;
            String key = row.prop.getName();
            Supplier<String> supplier = valueSuppliers.get(key);
            if (supplier == null) continue;
            String value = supplier.get();
            if (value == null || value.isBlank()) continue; // empty = use default
            String error = validateSingleValue(row.prop, value);
            if (error != null) {
                errors.add("• " + row.labelText + " (" + key + "): " + error);
            }
        }
        return errors;
    }

    private String validateSingleValue(Prop<?> prop, String value) {
        Object defaultValue = prop.getDefaultValue();
        if (defaultValue instanceof Integer) {
            return validateIntegerValue(value);
        } else if (defaultValue instanceof Boolean) {
            return validateBooleanValue(value);
        }
        return null; // String and other types: always valid
    }

    private String validateIntegerValue(String value) {
        try {
            String v = value.trim();
            int radix = 10;
            if (v.matches("(?i)^0x.+$")) {
                v = v.replaceFirst("^0x", "");
                radix = 16;
            } else if (v.matches("(?i)^0b[01]+$")) {
                v = v.replaceFirst("^0b", "");
                radix = 2;
            }
            Integer.parseInt(v, radix);
            return null;
        } catch (NumberFormatException e) {
            return "'" + value + "' is not a valid number";
        }
    }

    private String validateBooleanValue(String value) {
        String v = value.trim();
        if (v.matches("(?i)^1|active|true|yes|on$") || v.matches("(?i)^0|false|no|off$")) {
            return null;
        }
        return "'" + value + "' is not a valid boolean (use true/false)";
    }

    /**
     * Saves the currently loaded profile: writes the effective UI values to the
     * profile's store — the profile FILE (preserving its original format) in
     * normal mode, the virtual in-memory session profile in wizard mode — and
     * refreshes the saved state, dirty markers and colors.
     *
     * @return {@code true} on success, {@code false} on failure
     */
    private boolean doSaveCurrentProfile() {
        try {
            // Validate all property values before saving
            List<String> validationErrors = validatePropertyValues();
            if (!validationErrors.isEmpty()) {
                StringBuilder msg = new StringBuilder(
                        "The following values are invalid and cannot be saved:\n\n");
                for (String error : validationErrors) {
                    msg.append(error).append("\n");
                }
                msg.append("\nPlease correct the invalid values and try again.");
                JOptionPane.showMessageDialog(this, msg.toString(), "Invalid Configuration",
                        JOptionPane.ERROR_MESSAGE);
                return false;
            }

            JdbcConfigurationPanel jdbcEditor = jdbcPanel();
            if (jdbcEditor != null && jdbcEditor.getValidationError() != null) {
                JOptionPane.showMessageDialog(this, jdbcEditor.getValidationError(), "Invalid Database Configuration",
                        JOptionPane.ERROR_MESSAGE);
                return false;
            }
            Properties propsToSave = getPropertiesFromUI();
            if (virtualProfile != null) {
                // VIRTUAL (in-memory) save: the wizard's session profile is the
                // authoritative store. No file write (the profile file is
                // created only by the wizard's finish step), no database
                // assignment metadata and no auto SQLite database profile —
                // the node profile does not exist on disk yet, and the finish
                // step applies the same SSOT rules with the final values.
                isProgrammaticChange = true;
                try {
                    // MERGE, never replace: the profile format is minimal
                    // overrides — getPropertiesFromUI() omits every key whose
                    // value equals the property's default. A replace would drop
                    // those keys (and every key the editor does not manage)
                    // from the session profile, and the wizard's read-back
                    // would see "absent" where "default" was meant. Per managed
                    // key the merge mirrors the file save exactly: a value
                    // present in the editor updates the session profile; an
                    // absent one (the row reverted to its default) clears the
                    // stale value; unmanaged keys are kept.
                    Properties virtualProps = virtualProfile.getProperties();
                    for (String key : valueSuppliers.keySet()) {
                        String value = propsToSave.getProperty(key);
                        if (value != null) {
                            virtualProps.setProperty(key, value);
                        } else {
                            virtualProps.remove(key);
                        }
                    }
                    this.editorProfile = new NodeProfile(loadedProfileName);
                    this.editorProfile.setProperties(copyProperties(virtualProps));
                    this.savedProfile.setProperties(copyProperties(virtualProps));
                    refreshStateAwareEditors(virtualProps);
                } finally {
                    isProgrammaticChange = false;
                }
                // The wizard has accepted these values into its virtual
                // session profile, but its disk-saved baseline remains
                // unchanged until Finish creates the profile file.
                editorLinkedDb = getLinkedDbProfile();
                savedLinkedDb = editorLinkedDb;
                editorDbAutoStart = autoStartDbCheck != null && autoStartDbCheck.isSelected();
                editorDbAutoStop = autoStopDbCheck != null && autoStopDbCheck.isSelected();
                savedDbAutoStart = editorDbAutoStart;
                savedDbAutoStop = editorDbAutoStop;
                updateDirtyStatus();
                refreshUIColors();
                return true;
            }
            ConfigurationUtils.savePropertiesPreservingFormat(propertiesFile, propsToSave,
                    propertyComponents.keySet());

            isProgrammaticChange = true;
            try {
                this.savedProfile = new NodeProfile(loadedProfileName);
                this.savedProfile.setProperties(propsToSave);
                this.editorProfile = new NodeProfile(loadedProfileName);
                this.editorProfile.setProperties(copyProperties(propsToSave));
                refreshStateAwareEditors(propsToSave);
            } finally {
                isProgrammaticChange = false;
            }
            saveDatabaseAssignment(loadedProfileName);
            autoCreateSqliteDatabaseProfile(propsToSave);
            // The auto-created database profile may make the (manual) SQLite
            // URL linkable now: re-derive the automatic SQLite link so the
            // checkbox follows the properties (the link callback syncs the
            // checkbox and the persistence).
            JdbcConfigurationPanel jdbc = jdbcPanel();
            if (jdbc != null) {
                jdbc.rediscoverSqliteLink();
                // The explicit save moves the saved-link baseline to the final
                // effective link (the link-change persistence alone never does
                // — a link change is unsaved until the profile is saved).
                savedLinkedDb = getLinkedDbProfile();
            }
            editorLinkedDb = savedLinkedDb;
            editorDbAutoStart = savedDbAutoStart;
            editorDbAutoStop = savedDbAutoStop;
            updateDirtyStatus();
            refreshUIColors();
            return true;
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Error saving profile: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
            e.printStackTrace();
            return false;
        }
    }

    private void refreshStateAwareEditors(Properties acceptedValues) {
        boolean previousProgrammaticChange = isProgrammaticChange;
        isProgrammaticChange = true;
        try {
            for (Map.Entry<JComboBox<String>, StateAwareCombo> entry : stateAwareCombos.entrySet()) {
                JComboBox<String> comboBox = entry.getKey();
                Prop<?> prop = entry.getValue().prop();
                String key = prop.getName();
                String value = acceptedValues.getProperty(key, defaultValues.get(key));
                if (value == null) {
                    value = "";
                }
                comboBox.setSelectedItem(propertyValueForEditing(prop, value));
                updateColor(comboBox, key, defaultValues.get(key));
            }
        } finally {
            isProgrammaticChange = previousProgrammaticChange;
        }
    }

    /**
     * New Profile toolbar action: shows the shared {@link NewProfileChoiceDialog}
     * (launch the setup wizard, or create a new empty profile) and hands the
     * selection to the host callback wired via {@link #setNewProfileHandler}.
     * With no host handler the button explains where profiles are created.
     */
    private void newProfile() {
        if (newProfileHandler == null) {
            JOptionPane.showMessageDialog(this,
                    "New profiles are created from the node profile window (the \"+\" button of the profile tabs).",
                    "New Profile", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        NewProfileChoiceDialog.Choice choice = NewProfileChoiceDialog.show(this);
        if (choice != null) {
            newProfileHandler.accept(choice);
        }
    }

    /**
     * Save toolbar action. Reviews the unsaved changes in a dialog (the profile
     * name cannot be changed here - the currently loaded profile is always the
     * target) and saves them. It does <b>not</b> apply anything — use the Apply
     * button to restart the node with the saved configuration.
     */
    private void saveProfile() {
        String name = loadedProfileName;
        if (name == null) {
            return;
        }
        if ((Signum.NODE_SUBFOLDER + "-default").equals(name)) {
            JOptionPane.showMessageDialog(this, "The system default profile template cannot be modified.",
                    "Action Not Allowed", JOptionPane.WARNING_MESSAGE);
            return;
        }

        String report = getUnsavedChangesReport();
        if (report == null) {
            JOptionPane.showMessageDialog(this, "There are no unsaved changes in profile '" + name + "'.",
                    "Save", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        ProfileSaveApplyDialog.Result result = ProfileSaveApplyDialog.show(this, name, report);
        if (result == ProfileSaveApplyDialog.Result.DISCARD) {
            // The review dialog already listed the changes and the user explicitly
            // chose to discard them — reload the saved profile from disk without a
            // second confirmation.
            reloadFromDisk();
            JOptionPane.showMessageDialog(this,
                    "Unsaved changes discarded — the editor now shows the saved configuration of profile '"
                            + name + "'.",
                    "Changes Discarded", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (result != ProfileSaveApplyDialog.Result.SAVE) {
            return;
        }
        if (doSaveCurrentProfile()) {
            JOptionPane.showMessageDialog(this, "Profile '" + name + "' saved successfully.",
                    "Success", JOptionPane.INFORMATION_MESSAGE);
            // A saved edit is a refresh trigger (plan §C): the saved
            // configuration may now own a port the user is about to compare.
            refreshConfiguredPortPresentation();
        }
    }

    /**
     * Apply toolbar action. Applies the <b>saved</b> configuration of the loaded
     * profile: marks it applied and restarts the node so the changes take effect.
     * Only usable while there are saved, not yet applied changes.
     */
    private void applyProfile() {
        String name = loadedProfileName;
        if (name == null) {
            return;
        }
        if ((Signum.NODE_SUBFOLDER + "-default").equals(name)) {
            JOptionPane.showMessageDialog(this, "The system default profile template cannot be modified.",
                    "Action Not Allowed", JOptionPane.WARNING_MESSAGE);
            return;
        }
        int choice = DialogUtils.confirm(this,
                DialogUtils.actionIcon(FontAwesome.CHECK_SQUARE_O, GuiColors.getApplied()),
                "Apply Configuration",
                applyConfirmationMessage(name),
                JOptionPane.YES_NO_OPTION, null, null);
        if (choice == JOptionPane.YES_OPTION) {
            applySavedChanges();
        }
    }

    static String applyConfirmationMessage(String profileName) {
        return "Apply the saved configuration for profile '" + profileName + "'?\n\n"
                + "The node will restart to apply the changes.";
    }

    /**
     * Marks the currently loaded profile as applied and restarts the node
     * service so the freshly saved configuration takes effect immediately.
     */
    private void applySavedChanges() {
        ConfigurationUtils.updateAppliedProfile(
                getProfilesConfigPath(),
                loadedProfileName);
        // The freshly saved values are now the applied baseline: the node
        // restarts with them, so the editor's value-status coloring turns them
        // from "saved" (on disk, not yet applied) to "applied".
        this.appliedProfile = new NodeProfile(loadedProfileName);
        this.appliedProfile.setProperties(copyProperties(this.savedProfile.getProperties()));
        // The link the node runs with after the restart — the applied
        // baseline of the JDBC row's link element (mirrors appliedProfile).
        this.appliedLinkedDb = getLinkedDbProfile();
        refreshUIColors();
        if (restartAction != null) {
            restartAction.run();
        }
    }

    public boolean checkUnsavedChangesAndProceed(Runnable onProceed, Runnable onCancel) {
        String report = getUnsavedChangesReport();
        if (report == null) {
            if (onProceed != null)
                onProceed.run();
            return true;
        }

        Object[] message = {
                "You have unsaved changes in profile '" + loadedProfileName + "'.",
                report,
                "What would you like to do?"
        };
        Object[] options = { "Save", "Discard", "Cancel" };
        Window owner = SwingUtilities.getWindowAncestor(this);
        JOptionPane optionPane = new JOptionPane(message, JOptionPane.QUESTION_MESSAGE,
                JOptionPane.YES_NO_CANCEL_OPTION, null, options, options[0]);
        JDialog dialog = optionPane.createDialog(owner, "Unsaved Changes");
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
        Object result = optionPane.getValue();

        if (Objects.equals(result, options[0])) {
            if (doSaveCurrentProfile()) {
                if (onProceed != null)
                    onProceed.run();
                return true;
            }
            return false;
        } else if (Objects.equals(result, options[1])) {
            isProgrammaticChange = true;
            updateUIFromProperties(editorProfile.getProperties());
            updateDirtyStatus();
            isProgrammaticChange = false;
            if (onProceed != null)
                onProceed.run();
            return true;
        } else {
            if (onCancel != null)
                onCancel.run();
            return false;
        }
    }

    private String getUnsavedChangesReport() {
        StringBuilder report = new StringBuilder(
                "<html><b>Unsaved changes in Node Configuration (Profile: '" + loadedProfileName + "'):</b><ul>");
        boolean changesFound = false;
        for (PropertyRow row : allPropertyRows) {
            if (isRowDirty(row)) {
                changesFound = true;
                String savedValue = editorProfile.getProperty(row.prop.getName());
                if (savedValue == null)
                    savedValue = getSafeDefault(row.prop);
                Supplier<String> supplier = valueSuppliers.get(row.prop.getName());
                String newValue = (supplier != null) ? supplier.get() : "";
                if (newValue == null)
                    newValue = "";

                boolean isList = listEditors.containsKey(row.prop.getName());

                String displaySaved = savedValue;
                String displayNew = newValue;

                if (isList) {
                    displaySaved = normalizeListValue(savedValue, ";");
                    displayNew = normalizeListValue(newValue, "\n");
                }

                report.append("<li>").append(row.labelText).append(": '")
                        .append(displaySaved.length() > 50 ? displaySaved.substring(0, 47) + "..." : displaySaved)
                        .append("' &rarr; '")
                        .append(displayNew.length() > 50 ? displayNew.substring(0, 47) + "..." : displayNew)
                        .append("'</li>");
            }
        }
        report.append("</ul></html>");
        return changesFound ? report.toString() : null;
    }

    /**
     * Copy toolbar action: opens the "Copy Configuration" dialog and copies
     * the selected profile's configuration into this editor. The editor keeps
     * belonging to the <b>current</b> profile (its name and saved state do not
     * change), so the copied values show up as unsaved changes that can be
     * adjusted and saved with Save &amp; Apply. Unsaved changes in the editor
     * are discarded (with confirmation).
     */
    private void copyProfileData() {
        String selected = loadedProfileName;
        if (selected == null) {
            return;
        }
        List<String> profiles = ConfigurationUtils.fetchProfileNames(
                ConfigurationUtils.getNodeProfilesDir(), null).stream()
                        .collect(Collectors.toList());
        // No profiles to copy from: the button should have been disabled,
        // but guard defensively.
        if (profiles.isEmpty()) {
            return;
        }
        String source = ProfileCopyDialog.show(this, profiles, selected);
        if (source == null || source.trim().isEmpty()) {
            return;
        }

        if (hasUnsavedChanges()) {
            String message = "You have unsaved changes. Are you sure you want to copy from the selected profile and discard these changes?";
            Object[] options = { "Discard and Copy", "Cancel" };
            int result = JOptionPane.showOptionDialog(this, message, "Copy Profile Data",
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE,
                    null, options, options[1]);
            if (result != JOptionPane.YES_OPTION) {
                return;
            }
        }

        Path sourceFile = ConfigurationUtils.resolveNodeProfilePath(source);
        Properties loaded = new Properties();
        if (Files.exists(sourceFile)) {
            try (FileInputStream in = new FileInputStream(sourceFile.toFile())) {
                loaded.load(in);
            } catch (Exception e) {
                JOptionPane.showMessageDialog(this, "Error copying profile data: " + e.getMessage(), "Error",
                        JOptionPane.ERROR_MESSAGE);
                return;
            }
        }

        // The editor keeps belonging to the current profile: only the values
        // (and the linked profiles) are copied over, so the copied values show
        // up as unsaved changes relative to the current profile's saved state.
        isProgrammaticChange = true;
        try {
            updateUIFromProperties(loaded);
        } finally {
            isProgrammaticChange = false;
        }
        loadProfileLinks(source);
        updateDirtyStatus();
    }

    /**
     * Save As toolbar action (the former "Clone Configuration"): opens the
     * "Save As" dialog and creates a <b>new</b> profile from the current
     * (unsaved, editor) effective state.
     * <p>
     * Only the values that differ from the application default are copied
     * (minimal-override file, consistent with the profile design). Create-only
     * semantics: the new profile is not started, the source profile's editor
     * state is left untouched (unsaved changes are preserved), and the new
     * profile keeps the source's ports and database settings as-is.
     */
    private void saveAsProfile() {
        String source = loadedProfileName;
        if (source == null || source.trim().isEmpty()) {
            return;
        }

        String newName;
        List<ProfileDiffCalculator.ProfileDiffEntry> labeled;
        try {
            // Diff against the default from the current (unsaved, editor) effective
            // state. getPropertiesFromUI() already holds the minimal overrides, so
            // it doubles as the effective state for the SSOT diff computation.
            Properties effective = getPropertiesFromUI();
            List<ProfileDiffCalculator.ProfileDiffEntry> diff = ProfileDiffCalculator
                    .diffAgainstDefault(effective, defaultValues);

            // Human-readable names from the property labels of this editor.
            Map<String, String> keyToLabel = new HashMap<>();
            for (PropertyRow row : allPropertyRows) {
                keyToLabel.putIfAbsent(row.prop.getName(), row.labelText);
            }
            labeled = new ArrayList<>(diff.size());
            for (ProfileDiffCalculator.ProfileDiffEntry entry : diff) {
                String label = keyToLabel.get(entry.getKey());
                labeled.add(label != null && !label.isEmpty() && !label.equals(entry.getKey())
                        ? new ProfileDiffCalculator.ProfileDiffEntry(entry.getKey(), entry.getValue(), label)
                        : entry);
            }

            Set<String> taken = new HashSet<>(NodeProfileRepository.listProfiles());
            String suggested = ProfileNameSuggester.nextSaveAsName(source, taken);
            newName = ProfileSaveAsDialog.show(this, source, labeled, suggested, taken);
        } catch (Exception e) {
            // Never leave the user with a silent no-op: any failure while
            // preparing the dialog (or the dialog itself) is surfaced and
            // logged explicitly instead of dying inside the button listener.
            nodeContextLogger().error("Failed to open the Save As dialog for profile '{}'", source, e);
            JOptionPane.showMessageDialog(this, "Error opening the Save As dialog: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (newName == null) {
            return; // cancelled
        }

        try {
            // Creation chain (SSOT: ProfileRuntimeService): profile file from the
            // minimal-override payload + logging-association copy.
            String created = ProfileRuntimeService.saveAsProfile(source, newName,
                    ProfileDiffCalculator.toProperties(labeled));
            // Tab registration: adds the new profile tab and selects it
            // (idempotent; safe no-op when the Node GUI has not been created).
            NodeModule.getInstance().openProfileConfiguration(created);
            JOptionPane.showMessageDialog(this,
                    "Profile '" + created + "' was created from '" + source + "'.",
                    "Save As", JOptionPane.INFORMATION_MESSAGE);
        } catch (IllegalArgumentException | IOException e) {
            nodeContextLogger().error("Save As failed: profile '{}' -> '{}'", source, newName, e);
            JOptionPane.showMessageDialog(this, "Error in Save As: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Reloads the <b>current</b> profile file from disk into the editor —
     * intended for picking up changes made externally (e.g. the properties file
     * was edited by hand). Unsaved UI changes are discarded (with confirmation).
     */
    private void reloadProfile() {
        if (loadedProfileName == null) {
            return;
        }
        if (hasUnsavedChanges()) {
            String message = "You have unsaved changes. Are you sure you want to reload from disk and discard these changes?";
            Object[] options = { "Discard and Reload", "Cancel" };
            int result = JOptionPane.showOptionDialog(this, message, "Confirm Reload",
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE,
                    null, options, options[1]);
            if (result != JOptionPane.YES_OPTION) {
                return;
            }
        }
        reloadFromDisk();
    }

    /**
     * Re-reads the <b>current</b> profile into the editor, discarding unsaved UI
     * changes <b>without confirmation</b> — from the profile file on disk in
     * normal mode, from the virtual in-memory session profile in wizard mode
     * (the profile file does not exist yet). Callers must have already asked
     * the user (the Reload Profile confirmation, or the Save dialog's Discard
     * action).
     */
    private void reloadFromDisk() {
        if (virtualProfile != null) {
            // VIRTUAL (in-memory) reload: the wizard's session profile is the
            // only source (there is no file on disk to read).
            Properties loaded = copyProperties(virtualProfile.getProperties());
            isProgrammaticChange = true;
            try {
                editorProfile = new NodeProfile(loadedProfileName);
                editorProfile.setProperties(copyProperties(loaded));
                updateUIFromProperties(loaded);
            } finally {
                isProgrammaticChange = false;
            }
            JdbcConfigurationPanel jdbc = jdbcPanel();
            if (jdbc != null) {
                jdbc.resetWorkingState();
            }
            loadProfileLinks(loadedProfileName);
            updateDirtyStatus();
            return;
        }
        Path targetFile = ConfigurationUtils.resolveNodeProfilePath(loadedProfileName);
        if (Files.exists(targetFile)) {
            try (FileInputStream in = new FileInputStream(targetFile.toFile())) {
                Properties loaded = new Properties();
                isProgrammaticChange = true;
                try {
                    loaded.load(in);
                    savedProfile = new NodeProfile(loadedProfileName);
                    savedProfile.setProperties(copyProperties(loaded));
                    editorProfile = new NodeProfile(loadedProfileName);
                    editorProfile.setProperties(copyProperties(loaded));
                    // A reload re-reads the file into the editor and the saved
                    // baseline only. It must NOT move the applied baseline: the
                    // running node keeps its configuration until a restart, so a
                    // value that was "saved, not yet applied" stays SAVED (yellow)
                    // after a reload instead of silently turning APPLIED (green).
                    // The applied baseline is re-anchored only on a restart
                    // (onNodeRestarted) or when the user Applies.
                    updateUIFromProperties(loaded);
                } finally {
                    isProgrammaticChange = false;
                }
                // Re-derive the JDBC row from disk exactly like the initial
                // load: fresh database-profile discovery, the deterministic
                // link resolution (explicit link > SQLite convention >
                // manual) with the "Linked Database Profile" checkbox
                // following it, and the baselines (saved + applied link)
                // reset to the reloaded values. The panel's remembered
                // per-engine / per-profile working states are discarded —
                // nothing of the pre-reload UI state may survive.
                JdbcConfigurationPanel jdbc = jdbcPanel();
                if (jdbc != null) {
                    jdbc.resetWorkingState();
                }
                loadProfileLinks(loadedProfileName);
                updateDirtyStatus();
            } catch (Exception e) {
                JOptionPane.showMessageDialog(this, "Error reloading profile: " + e.getMessage(), "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    /**
     * Node (re)start synchronization: once the node (re)starts it runs with
     * the profile file on disk — the db.URL section, the value-state
     * coloring and the Apply button's state must reflect that without a
     * manual Reload. With no unsaved editor changes this is a full reload
     * from disk (exactly the Reload button's refresh); while the user is
     * mid-edit the unsaved work is left untouched and only the applied
     * baseline (what the node now runs with) is re-anchored to the
     * on-disk state.
     */
    public void onNodeRestarted() {
        if (loadedProfileName == null) {
            return;
        }
        if (virtualProfile != null) {
            // VIRTUAL (in-memory) wizard mode: the node is not started until
            // the wizard finishes — there is no restart to synchronize with
            // and no on-disk state to re-anchor the baselines to.
            return;
        }
        // A restart (re)loads the on-disk configuration into the node. When
        // there is no unsaved work the editor is refreshed too (a full reload
        // from disk — exactly the Reload button's refresh); while the user is
        // mid-edit the unsaved work is left untouched. In BOTH cases the
        // applied baseline — the one thing that moves on a restart — is
        // re-anchored to the on-disk state (what the node now runs with).
        if (!hasUnsavedChanges()) {
            reloadFromDisk();
        }
        Path targetFile = ConfigurationUtils.resolveNodeProfilePath(loadedProfileName);
        if (!Files.exists(targetFile)) {
            return;
        }
        try (FileInputStream in = new FileInputStream(targetFile.toFile())) {
            Properties disk = new Properties();
            disk.load(in);
            this.appliedProfile = new NodeProfile(loadedProfileName);
            this.appliedProfile.setProperties(copyProperties(disk));
        } catch (Exception e) {
            nodeContextLogger().warn("Could not refresh the applied baseline after the node restart", e);
            return;
        }
        this.appliedLinkedDb = databaseLinkOfAppliedProfile();
        refreshUIColors();
        updateDirtyStatus();
    }

    private void resetToDefaults() {
        Properties defaultProps = new Properties();
        for (Map.Entry<String, String> entry : defaultValues.entrySet()) {
            defaultProps.setProperty(entry.getKey(), entry.getValue());
        }
        isProgrammaticChange = true;
        try {
            updateUIFromProperties(defaultProps);
            loadProfileLinks(loadedProfileName);
            updateDirtyStatus();
            refreshUIColors();
        } finally {
            isProgrammaticChange = false;
        }
        JOptionPane.showMessageDialog(this,
                "All settings reset to application defaults. Remember to save if you want to keep these changes.",
                "Reset to Defaults", JOptionPane.INFORMATION_MESSAGE);
    }

    /**
     * The "Reset to Saved" toolbar action: restores every editor control to the
     * loaded profile's SAVED (on-disk) baseline — discarding any unsaved
     * changes. It only touches the editor: it does NOT save, apply, or change
     * the applied baseline. After it runs the editor is clean (no unsaved
     * changes) and every row reads against the saved baseline.
     */
    private void resetFromSaved() {
        if (savedProfile == null) {
            return;
        }
        isProgrammaticChange = true;
        try {
            updateUIFromProperties(copyProperties(savedProfile.getProperties()));
            loadProfileLinks(loadedProfileName);
            updateDirtyStatus();
            refreshUIColors();
        } finally {
            isProgrammaticChange = false;
        }
    }

    /**
     * The "Reset to Applied" toolbar action: restores every editor control to
     * the APPLIED (running) baseline — the configuration the node currently
     * runs with. It only touches the editor: it does NOT save, apply, or change
     * the applied baseline. Values that differ from the saved configuration show
     * up as unsaved changes (press Save to persist them).
     */
    private void resetFromApplied() {
        if (appliedProfile == null) {
            return;
        }
        isProgrammaticChange = true;
        try {
            updateUIFromProperties(copyProperties(appliedProfile.getProperties()));
            loadProfileLinks(loadedProfileName);
            updateDirtyStatus();
            refreshUIColors();
        } finally {
            isProgrammaticChange = false;
        }
    }

    private void updateProfileButtonStates() {
        boolean isReadOnly = isReadOnlyProfile();
        saveBtn.setEnabled(overallDirty && !isReadOnly);
        applyBtn.setEnabled(!isReadOnly && hasSavedNotAppliedChanges());
        renameProfileBtn.setEnabled(!isReadOnly);
        deleteProfileBtn.setEnabled(!isReadOnly);
        saveAsBtn.setEnabled(!isReadOnly);
        // Copy Configuration is only available when there is at least one profile
        // to copy from (an empty profiles directory means no source).
        if (copyProfileDataBtn != null) {
            List<String> profiles = ConfigurationUtils.fetchProfileNames(
                    ConfigurationUtils.getNodeProfilesDir(), null);
            copyProfileDataBtn.setEnabled(!isReadOnly && !profiles.isEmpty());
        }
    }

    /**
     * Renames the selected profile — <b>state-preserving, runtime, no full app restart</b> (D3):
     * pre-guard for unsaved changes (Save / Discard / Cancel), node-state capture, then the
     * rename chain (stop → file + metadata + data-path operations → GUI rebuild → state
     * restoration) via {@link ProfileRuntimeService#renameProfile}.
     */
    public void renameProfile(String oldProfileName) {
        if (oldProfileName == null || oldProfileName.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "No profile selected to rename.", "Rename Profile",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if ((Signum.NODE_SUBFOLDER + "-default").equals(oldProfileName)) {
            JOptionPane.showMessageDialog(this, "The system default profile cannot be renamed.",
                    "Action Not Allowed", JOptionPane.WARNING_MESSAGE);
            return;
        }
        checkUnsavedChangesAndProceed(() -> startRename(oldProfileName), null);
    }

    /**
     * Continues the rename after the unsaved-changes pre-guard (EDT): captures the node's
     * pre-rename state (D3), shows the rename dialog, then runs the blocking rename chain
     * (stop → meta → GUI rebuild → state restoration) on a background thread — the EDT stays
     * responsive with a wait cursor and disabled profile-action buttons.
     */
    private void startRename(String oldProfileName) {
        // State capture (D3): the node's pre-rename state drives the post-rename restoration.
        Signum signum = NodeModule.getInstance().get(oldProfileName);
        boolean nodeRunning = signum != null
                && (signum.getState() == Signum.State.RUNNING || signum.getState() == Signum.State.STARTING);
        boolean nodeUserPaused = nodeRunning
                && signum.getOperatingState() == Signum.OperatingState.PAUSED_USER;

        Set<String> taken = new HashSet<>(NodeProfileRepository.listProfiles());
        taken.remove(oldProfileName); // the current name is the (no-op) starting point
        String newName = ProfileRenameDialog.show(this, oldProfileName, nodeRunning, nodeUserPaused,
                oldProfileName, taken);
        if (newName == null || newName.equals(oldProfileName)) {
            return; // cancelled or unchanged
        }

        // The node GUI (tab owner) — captured on the EDT before the background work starts.
        NodePanel gui = (NodePanel) NodeModule.getInstance().getUI();
        final boolean[] guiRebuilt = { false };

        setProfileActionButtonsEnabled(false);
        Cursor previousCursor = getCursor();
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        application.utils.gui.GuiExecutors.prepare().execute(() -> {
            try {
                // The blocking rename chain (stop → meta → rebuild → state restoration).
                ProfileRuntimeService.renameProfile(oldProfileName, newName, () -> SwingUtilities
                        .invokeLater(() -> {
                            // GUI reinitialization: the tab's profile panel rebuilds under the new name.
                            if (gui != null) {
                                gui.renameProfileTab(oldProfileName, newName, true);
                                guiRebuilt[0] = true;
                            }
                        }));
            } catch (Exception e) {
                nodeContextLogger().error("Failed to rename profile '{}' -> '{}'", oldProfileName, newName, e);
                SwingUtilities.invokeLater(() -> {
                    setCursor(previousCursor);
                    setProfileActionButtonsEnabled(true);
                    updateProfileButtonStates();
                    JOptionPane.showMessageDialog(this,
                            "Error renaming profile: " + e.getMessage(), "Error",
                            JOptionPane.ERROR_MESSAGE);
                });
                return;
            }
            SwingUtilities.invokeLater(() -> {
                setCursor(previousCursor);
                setProfileActionButtonsEnabled(true);
                updateProfileButtonStates();
                // When the tab was not rebuilt (no node GUI), this panel stays visible —
                // repoint it at the renamed profile file. (When the tab was rebuilt, this
                // (old) panel is already replaced by the fresh one, which loads from disk.)
                if (!guiRebuilt[0]) {
                    this.propertiesFile = ConfigurationUtils.resolveNodeProfilePath(newName);
                    this.loadedProfileName = newName;
                    this.savedProfile = new NodeProfile(newName);
                    this.editorProfile = new NodeProfile(newName);
                }
                JOptionPane.showMessageDialog(this,
                        "Profile '" + oldProfileName + "' was renamed to '" + newName + "'.",
                        "Rename Profile", JOptionPane.INFORMATION_MESSAGE);
            });
        });
    }

    /**
     * Enables/disables all profile-action toolbar buttons (used while a blocking profile
     * operation runs in the background).
     */
    private void setProfileActionButtonsEnabled(boolean enabled) {
        for (JButton button : new JButton[] { newProfileBtn, saveBtn, applyBtn, renameProfileBtn,
                deleteProfileBtn, copyProfileDataBtn, saveAsBtn, resetToDefaultBtn, resetSavedBtn,
                resetAppliedBtn, reloadProfileBtn, helpBtn }) {
            if (button != null) {
                button.setEnabled(enabled);
            }
        }
    }

    /**
     * Deletes the given profile (Delete toolbar action): confirms in the delete dialog
     * (running-node warning + optional SQLite data deletion), then runs the blocking delete
     * chain (stop → registry teardown → file + metadata → optional data) on a background
     * thread — the EDT stays responsive with a wait cursor and disabled profile-action
     * buttons. The profile tab is removed afterwards (and this panel disposed with it).
     */
    private void deleteProfile(String profileName) {
        if (profileName == null || profileName.trim().isEmpty()) {
            return;
        }
        String name = profileName.trim();
        if ((Signum.NODE_SUBFOLDER + "-default").equals(name)) {
            JOptionPane.showMessageDialog(this, "The system profiles cannot be deleted.", "Action Not Allowed",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }

        // State capture (drives the dialog's state text + the data-deletion checkbox).
        Signum signum = NodeModule.getInstance().get(name);
        boolean nodeRunning = signum != null
                && (signum.getState() == Signum.State.RUNNING || signum.getState() == Signum.State.STARTING);
        boolean sqliteConfigured = ProfileRuntimeService.usesPerProfileSqliteDatabase(name);

        ProfileDeleteDialog.Confirmation confirmation = ProfileDeleteDialog.show(this, name, nodeRunning,
                sqliteConfigured);
        if (confirmation == null) {
            return; // cancelled
        }
        boolean deleteData = confirmation.deleteData();

        // The node GUI (tab owner) — captured on the EDT before the background work starts.
        NodePanel gui = (NodePanel) NodeModule.getInstance().getUI();
        // The dialog window outlives this panel: its tab (and the panel) is removed after
        // the delete, so the result dialogs are owned by the window, not by 'this'.
        final Window owner = SwingUtilities.windowForComponent(this);

        setProfileActionButtonsEnabled(false);
        Cursor previousCursor = getCursor();
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        application.utils.gui.GuiExecutors.prepare().execute(() -> {
            try {
                // The blocking delete chain (stop → registry teardown → file + metadata → data).
                ProfileRuntimeService.deleteProfile(name, deleteData);
            } catch (Exception e) {
                nodeContextLogger().error("Failed to delete profile '{}'", name, e);
                SwingUtilities.invokeLater(() -> {
                    setCursor(previousCursor);
                    setProfileActionButtonsEnabled(true);
                    updateProfileButtonStates();
                    JOptionPane.showMessageDialog(owner,
                            "Error deleting profile: " + e.getMessage(), "Error",
                            JOptionPane.ERROR_MESSAGE);
                });
                return;
            }
            SwingUtilities.invokeLater(() -> {
                // GUI cleanup: the tab is removed (and this panel disposed). The profile file
                // is already gone from the chain — removeProfileTab's repository call is a
                // tolerated no-op then.
                if (gui != null) {
                    gui.removeProfileTab(name);
                }
                setCursor(previousCursor);
                if (owner != null) {
                    JOptionPane.showMessageDialog(owner,
                            "Profile '" + name + "' deleted successfully.", "Success",
                            JOptionPane.INFORMATION_MESSAGE);
                }
            });
        });
    }

    /**
     * Builds the structured help content shown by the profile toolbar's Help
     * button, rendered in the compact {@link HelpDialog} (the same pattern as
     * the module logging profile panels): a sectioned paragraph, the value-state
     * row-color legend with the palette's real state colors, and the toolbar
     * actions with their actual icons and colors (the same icon + color pairing
     * as the toolbar itself — see {@link #updateProfileButtonsUI} and
     * {@link ConfigurationUtils#configureProfileToolbar}).
     */
    private JComponent buildConfigurationHelpContent() {
        JComponent content = HelpDialog.profileContent("Node Configuration Profiles",
                "A node configuration profile is a set of settings for one node profile. The selected profile "
                        + "is edited here; Save writes changes to its configuration file, while Apply selects "
                        + "it for the node and restarts it when required. Use the toolbar to manage profiles.");
        // The two big sections sit in side-by-side tabs to keep the dialog short; the
        // "Profile links and files" note stays below the tabs.
        javax.swing.JTabbedPane tabs = HelpDialog.tabs();
        tabs.addTab("Toolbar actions", HelpDialog.toolbarActionsTab(
                new HelpDialog.ActionItem(newProfileBtn.getIcon(), "New Profile",
                "Opens the dialog to launch the setup wizard (guided database/connection/node setup) "
                        + "or to create a new empty profile pre-filled with the application default "
                        + "values."),
                new HelpDialog.ActionItem(copyProfileDataBtn.getIcon(), "Copy Configuration",
                        "Loads another profile's configuration into this editor; copied values become unsaved."),
                new HelpDialog.ActionItem(resetToDefaultBtn.getIcon(), "Reset to Defaults",
                        "Copies the application's defaults into the current editor (unsaved)."),
                new HelpDialog.ActionItem(resetSavedBtn.getIcon(), "Reset to Saved",
                        "Restores the current editor to the profile's saved configuration."),
                new HelpDialog.ActionItem(resetAppliedBtn.getIcon(), "Reset to Applied",
                        "Restores the current editor to the configuration the node is running with."),
                new HelpDialog.ActionItem(renameProfileBtn.getIcon(), "Rename Profile",
                        "Changes the name of the selected configuration profile."),
                new HelpDialog.ActionItem(saveBtn.getIcon(), "Save",
                "Saves all unsaved changes to the current profile (reviewing them in a dialog first "
                        + "— you can save, discard all unsaved changes, or cancel). It does not "
                        + "restart the node. Active only while there are unsaved changes."),
                new HelpDialog.ActionItem(saveAsBtn.getIcon(), "Save As",
                        "Saves the current editor values to a new profile; the source profile remains unchanged."),
                new HelpDialog.ActionItem(applyBtn.getIcon(), "Apply",
                "Applies the saved configuration — marks the profile as applied and restarts the "
                        + "node so the changes take effect. Active only while there are saved, not "
                        + "yet applied changes."),
                new HelpDialog.ActionItem(reloadProfileBtn.getIcon(), "Reload Configuration",
                        "Reloads the current profile from disk, discarding unsaved changes."),
                new HelpDialog.ActionItem(deleteProfileBtn.getIcon(), "Delete Profile",
                "Permanently deletes the selected profile — its node is stopped (if running, and "
                        + "not restarted), the profile settings are removed (optionally its SQLite "
                        + "database data) and its tab is closed.")));
        JComponent markings = HelpDialog.tabContent();
        HelpDialog.addSubsection(markings, "Color descriptions");
        JLabel appliedSquare = new JLabel("■");
        appliedSquare.setForeground(GuiColors.getApplied());
        markings.add(HelpDialog.cueRow(appliedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "The value the running node is applying (applied)."));
        HelpDialog.addRowGap(markings);
        JLabel savedSquare = new JLabel("■");
        savedSquare.setForeground(GuiColors.getSaved());
        markings.add(HelpDialog.cueRow(savedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "The value saved in the profile file (initialized)."));
        HelpDialog.addRowGap(markings);
        JLabel unsavedSquare = new JLabel("■");
        unsavedSquare.setForeground(GuiColors.getUnsaved());
        markings.add(HelpDialog.cueRow(unsavedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "A value differing from the saved one (unsaved)."));
        HelpDialog.addSubsection(markings, "Text types");
        markings.add(HelpDialog.cueRow(new JLabel("<html><b>Bold</b></html>"),
                HelpDialog.CUE_GLYPH_COLUMN_WIDTH, "The initialized (saved) value."));
        HelpDialog.addRowGap(markings);
        markings.add(HelpDialog.cueRow(new JLabel("<html><i>Italic</i></html>"),
                HelpDialog.CUE_GLYPH_COLUMN_WIDTH, "The built-in default value."));
        HelpDialog.addRowGap(markings);
        markings.add(HelpDialog.cueRow(new JLabel("*"),
                HelpDialog.CUE_GLYPH_COLUMN_WIDTH, "A marker of unsaved changes."));
        tabs.addTab("Value markings", markings);
        HelpDialog.addGap(content, 20);
        content.add(tabs);
        HelpDialog.addSection(content, "Profile links and files");
        content.add(HelpDialog.paragraph(
                "The <b>database</b> profile link is managed on the Database tab's \"Linked "
                        + "Database Profile\" / \"Custom db.URL\" selector, and the <b>logging</b> "
                        + "profile assignment on the Logging tab.<br><br>"
                        + "Profiles are stored as \".properties\" files within the node "
                        + "sub-directory of the configuration folder."));
        return content;
    }

    private boolean hasUnsavedChanges() {
        for (PropertyRow row : allPropertyRows) {
            if (isRowDirty(row)) {
                return true;
            }
        }
        return false;
    }

    private boolean isRowDirty(PropertyRow row) {
        String savedValue = editorProfile.getProperty(row.prop.getName());
        boolean isDefault = (savedValue == null);
        // Compare with the accepted editor/session value, resolving its default.
        String saved = isDefault ? getSafeDefault(row.prop) : savedValue;
        if (saved == null)
            saved = "";
        if (!Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(row.prop.getName())) {
            saved = saved.trim();
        }

        Supplier<String> supplier = valueSuppliers.get(row.prop.getName());
        String val = (supplier != null) ? supplier.get() : "";
        if (val == null)
            val = ""; // Ensure non-null for comparison

        boolean dirty = false;

        // Special handling for JCheckBox as its value is boolean, not string directly
        if (row.input instanceof JCheckBox) {
            boolean savedBool = "true".equalsIgnoreCase(saved) || "yes".equalsIgnoreCase(saved)
                    || "1".equals(saved) || "on".equalsIgnoreCase(saved);
            boolean valBool = "true".equalsIgnoreCase(val);
            return (savedBool != valBool);
        }

        // List property detection: the row has a per-item editor (addListProperty).
        boolean isList = listEditors.containsKey(row.prop.getName());

        if (isList) {
            String normalizedVal = normalizeListValue(val, "\n");
            String normalizedSaved = normalizeListValue(saved, ";");
            dirty = !normalizedVal.equals(normalizedSaved);
        } else if (Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(row.prop.getName())) {
            dirty = !val.equals(saved);
        } else {
            dirty = !val.trim().equals(saved.trim());
        }

        if (Props.DB_URL.getName().equals(row.prop.getName())) {
            // The JDBC row is dirty when any of its effective values
            // (URL / username / password) differs from the accepted values —
            // the tuple model (the link itself is isDbLinkDirty's job).
            return jdbcValuesDirty();
        }

        return dirty;
    }

    private boolean isComponentDirty(Prop<?> prop) {
        String key = prop.getName();
        String saved = editorProfile.getProperty(key, getSafeDefault(prop));
        String current = valueSuppliers.get(key) != null ? valueSuppliers.get(key).get() : "";
        return Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(key)
                ? !current.equals(saved)
                : !current.trim().equals(saved.trim());
    }

    /**
     * The DB engine's Auto Start/Stop row: visible for server engines only.
     * SQLite is an embedded engine — there is no separate database engine to
     * start or stop, so the row is N/A and hidden there (its flags are not
     * tracked either — see {@link #isDbLinkDirty()}).
     */
    private void updateAutoDbCheckboxesState() {
        if (autoStartDbCheck == null || autoStopDbCheck == null) {
            return;
        }
        JdbcConfigurationPanel p = jdbcPanel();
        boolean sqlite = p == null || p.getEngine() == DatabaseConfigurationPanel.DatabaseEngine.SQLITE;
        if (autoDbRow != null) {
            autoDbRow.setVisible(!sqlite);
        }
        autoStartDbCheck.setEnabled(true);
        autoStopDbCheck.setEnabled(true);
    }

    private void updateDirtyStatus() {
        boolean overallDirty = false;
        for (int i = 0; i < categoryTabbedPane.getTabCount(); i++) {
            boolean tabDirty = false;
            for (PropertyRow row : allPropertyRows) {
                if (row.tabIndex == i && isRowDirty(row)) {
                    tabDirty = true;
                    break;
                }
            }

            if (i == databaseTabIndex && !tabDirty) {
                tabDirty = isDbLinkDirty();
            }

            String title = categoryTabbedPane.getTitleAt(i);
            if (tabDirty) {
                if (!title.endsWith(" *"))
                    categoryTabbedPane.setTitleAt(i, title + " *");
                overallDirty = true;
            } else {
                if (title.endsWith(" *"))
                    categoryTabbedPane.setTitleAt(i, title.substring(0, title.length() - 2));
            }
        }
        // Icon-only toolbar: the dirty marker moves from the button label to the
        // tooltip (the category tab titles keep their "*" marker). The two halves
        // of the save-then-apply flow are independently usable:
        //   Save  — only while there is something to save (unsaved changes);
        //   Apply — only while there are saved, not yet applied changes.
        saveBtn.setToolTipText(ConfigurationUtils.profileTooltip(overallDirty
                ? "Save — you have unsaved changes"
                : "Save"));
        saveBtn.setEnabled(overallDirty);

        boolean savedNotApplied = hasSavedNotAppliedChanges();
        applyBtn.setToolTipText(ConfigurationUtils.profileTooltip(savedNotApplied
                ? "Apply<br><br>Applies the saved changes, marks the profile as applied<br>"
                        + "and restarts the node so they take effect."
                : "Apply<br><br>Applies the saved changes, marks the profile as applied<br>"
                        + "and restarts the node so they take effect.<br>"
                        + "Active only while there are saved, not yet applied changes."));
        applyBtn.setEnabled(savedNotApplied);
        // The two baseline reset buttons follow their usefulness: "Reset to
        // Saved" discards unsaved changes (meaningful only while there is
        // something to discard); "Reset to Applied" restores the running
        // baseline (meaningful only while some value diverges from it). Both
        // stay disabled for the read-only system template.
        if (resetSavedBtn != null) {
            resetSavedBtn.setEnabled(!isReadOnlyProfile() && hasUnsavedChanges());
        }
        if (resetAppliedBtn != null) {
            resetAppliedBtn.setEnabled(!isReadOnlyProfile() && hasNonAppliedChanges());
        }
        this.overallDirty = overallDirty;

        // The Save button is an icon-only toolbar button: its size is uniform
        // with the other toolbar icons via styleProfileIconButton (and is
        // stable — the dirty marker lives in the tooltip, not the label).
        // Deliberately NO fixComponentSize here: that helper sizes TEXT
        // components (height = fontHeight + 10), which would make this button
        // ~3px taller than its icon-only siblings, grow the whole toolbar row
        // and offset the buttons in the same position relative to the other
        // profile toolbars (e.g. the module logging profiles) when switching
        // tabs.

        // The value-status visibility filter of the search panel depends on
        // the value states: when the flat results view is up, re-apply the
        // current search so the listed rows follow saves/reloads/copies. The
        // sameMatchSet guard keeps this a no-op when the set did not change,
        // so focus and scroll position stay put.
        if (searchViewActive && searchMatchPanel != null) {
            applySearch(searchMatchPanel.getSearchText(), false);
        }
    }

    /**
     * Whether the <b>saved</b> profile (what is on disk for the loaded profile)
     * differs from the <b>applied</b> baseline (what the node is actually
     * running) — i.e. there are saved, not yet applied changes the Apply
     * button can act on.
     */
    private boolean hasSavedNotAppliedChanges() {
        if (savedProfile == null || appliedProfile == null) {
            return false;
        }
        Set<String> keys = new HashSet<>(savedProfile.getProperties().stringPropertyNames());
        keys.addAll(appliedProfile.getProperties().stringPropertyNames());
        for (String key : keys) {
            String saved = savedProfile.getProperty(key, "");
            String applied = appliedProfile.getProperty(key, "");
            if (!saved.trim().equals(applied.trim())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the loaded profile is the read-only {@code node-default} reference
     * template. File-backed profiles, including one named {@code node}, are editable.
     */
    private boolean isReadOnlyProfile() {
        return Signum.DEFAULT_PROPERTIES_NAME.equals(loadedProfileName);
    }

    /**
     * Whether any editor value diverges from the APPLIED (running) baseline —
     * i.e. some row is not applied on the applied axis (its state is
     * {@link ValueStatus#SAVED} or {@link ValueStatus#UNSAVED}), so there is a
     * value to restore from the running baseline. Reuses the same per-row state
     * resolution ({@link #rowStatus}) the color coding uses, so the button's
     * enablement can never disagree with the row colors.
     */
    private boolean hasNonAppliedChanges() {
        if (appliedProfile == null) {
            return false;
        }
        for (PropertyRow row : allPropertyRows) {
            ValueStatus status = rowStatus(row);
            if (status == ValueStatus.SAVED || status == ValueStatus.UNSAVED) {
                return true;
            }
        }
        return false;
    }

    private boolean isDbLinkDirty() {
        // The auto start/stop flags only count while their row is visible
        // (server engines — for SQLite the row is hidden and the flags are
        // N/A, so a stale checkbox state must not mark the row dirty).
        return !editorLinkedDb.equals(getLinkedDbProfile()) ||
                (autoStartDbCheck != null && autoStartDbCheck.isVisible()
                        && editorDbAutoStart != autoStartDbCheck.isSelected()) ||
                (autoStopDbCheck != null && autoStopDbCheck.isVisible()
                        && editorDbAutoStop != autoStopDbCheck.isSelected());
    }


    private Path getProfilesConfigPath() {
        return PathUtils.resolvePath(confFolder).resolve(Signum.NODE_SUBFOLDER).resolve("profiles.json");
    }

    private Properties getPropertiesFromUI() {
        Properties props = new Properties();
        for (Map.Entry<String, Supplier<String>> entry : valueSuppliers.entrySet()) {
            String key = entry.getKey();
            String newValue = entry.getValue().get();
            String defaultValue = defaultValues.get(key);

            if (newValue != null && !newValue.equals(defaultValue)) {
                props.setProperty(key, newValue);
            }
        }
        return props;
    }

    private void updateUIFromProperties(Properties props) {
        for (Map.Entry<String, JComponent> entry : propertyComponents.entrySet()) {
            String key = entry.getKey();
            JComponent comp = entry.getValue();

            if (comp instanceof JPanel && Props.DB_URL.getName().equals(key)) {
                String val = props.getProperty(key, defaultValues.get(key));
                String user = props.getProperty(Props.DB_USERNAME.getName(),
                        defaultValues.get(Props.DB_USERNAME.getName()));
                String pass = props.getProperty(Props.DB_PASSWORD.getName(),
                        defaultValues.get(Props.DB_PASSWORD.getName()));

                // A programmatic load into manual mode (no link callback);
                // the link recorded in the metadata is preserved by the host.
                JdbcConfigurationPanel p = jdbcPanel();
                if (p != null) {
                    p.forceManual(val, user, pass);
                    LinkedDbModeSelector useProfileCheck = (LinkedDbModeSelector) comp.getClientProperty("useProfileCheck");
                    if (useProfileCheck != null && useProfileCheck.isLinkedMode()) {
                        useProfileCheck.setLinkedMode(false);
                    }
                }
                updateColor(comp, key, defaultValues.get(key));
                continue;
            }

            String val = props.getProperty(key);
            if (val == null) {
                val = defaultValues.get(key);
            }
            if (val == null)
                val = "";

            ListEditor editor = listEditors.get(key);
            if (editor != null) {
                editor.setItems(splitList(val));
                updateColor(comp, key, defaultValues.get(key));
                continue;
            }

            if (comp instanceof JCheckBox) {
                boolean isSelected = "true".equalsIgnoreCase(val) || "yes".equalsIgnoreCase(val) || "1".equals(val)
                        || "on".equalsIgnoreCase(val);
                ((JCheckBox) comp).setSelected(isSelected);
            } else if (comp instanceof JComboBox) {
                StateAwareCombo stateAware = stateAwareCombos.get(comp);
                ((JComboBox<?>) comp).setSelectedItem(stateAware == null
                        ? ConfigurationUtils.propertyValueForEditing(val)
                        : propertyValueForEditing(stateAware.prop(), val));
            } else if (comp instanceof javax.swing.text.JTextComponent) {
                ((javax.swing.text.JTextComponent) comp).setText(val);
            }
            updateColor(comp, key, defaultValues.get(key));
        }
    }

    private String[] getSuggestions(String propName) {
        Set<String> suggestions = new LinkedHashSet<>();
        String current = editorProfile.getProperty(propName);
        if (current != null && !current.isEmpty()) {
            suggestions.add(current);
        }

        // TODO check this part (why don't use Signum constants and utility method for
        // this?)
        Path[] paths = {
                PathUtils.resolvePath(confFolder).resolve(ModuleIds.NODE).resolve("profiles/template/node-default.properties"),
                PathUtils.resolvePath("conf/node/profiles/template/node-default.properties"),
                PathUtils.resolvePath("../conf/node/profiles/template/node-default.properties"),
                PathUtils.resolvePath("node/node/profiles/template/node-default.properties")
        };

        for (Path path : paths) {
            if (Files.exists(path)) {
                try {
                    List<String> lines = Files.readAllLines(path);
                    for (String line : lines) {
                        String trimmed = line.trim();
                        if (trimmed.startsWith("#")) {
                            String content = trimmed.substring(1).trim();
                            if (content.startsWith(propName)) {
                                String remainder = content.substring(propName.length()).trim();
                                if (remainder.startsWith("=")) {
                                    String val = remainder.substring(1).trim();
                                    if (!val.isEmpty()) {
                                        suggestions.add(val);
                                    }
                                }
                            }
                        }
                    }
                    break;
                } catch (Exception e) {
                    // ignore
                }
            }
        }
        return suggestions.toArray(new String[0]);
    }

    private JPanel createCategoryPanel() {
        return createCategoryPanel(5);
    }

    private JPanel createCategoryPanel(int rowGap) {
        if (wizardMode) {
            // Wizard: original 2-column layout with split-based input spanning.
            MigLayout layout = new MigLayout("fillx, insets 10, gap " + rowGap,
                    ConfigurationUtils.PROPERTY_PANEL_COLUMNS, "");
            return new ViewportWidthPanel(layout, false);
        }
        // Non-wizard: 3 explicit columns.
        // Column 1 (labels): ABSOLUTE width 380, never shrinks (shrink 0).
        // Column 2 (inputs): grows and absorbs the shrink; the row inputs carry
        // a component-level minimum width (see addPropertyRow) so narrowing the
        // window overflows and surfaces the horizontal scrollbar.
        // Column 3 (help buttons): content-sized.
        // capPreferredToMin=true so the panel's preferred width equals its
        // minimum — when the JViewport stops tracking the viewport width
        // (scrollbar appears), the view stays at minimum size and the input
        // fields do not suddenly stretch.
        MigLayout layout = new MigLayout("fillx, insets 10, gap " + rowGap,
                "[380!, shrink 0]" + GuiConstants.KEY_VALUE_GAP + "[grow, shrink 100][]", "");
        return new ViewportWidthPanel(layout, true);
    }

    private static final class ViewportWidthPanel extends RowTablePanel implements Scrollable {
        /** When true (non-wizard mode), the panel's preferred width is capped
            to its minimum. This prevents the JViewport from stretching the view
            (and its input fields) when it stops tracking the viewport width and
            sizes the view to its preferred size — the scrollbar appears without
            a visible layout jump. */
        private final boolean capPreferredToMin;

        private ViewportWidthPanel(LayoutManager layout, boolean capPreferredToMin) {
            super(layout, ConfigurationUtils.ROW_TABLE_HORIZONTAL_INSET_PX, RowTablePanel.RowSeparator.class);
            this.capPreferredToMin = capPreferredToMin;
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension pref = super.getPreferredSize();
            if (capPreferredToMin) {
                Dimension min = getMinimumSize();
                return new Dimension(Math.min(pref.width, min.width), pref.height);
            }
            return pref;
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(16, orientation == SwingConstants.HORIZONTAL
                    ? visibleRect.width - 16 : visibleRect.height - 16);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            Container parent = getParent();
            if (parent instanceof JLayer<?>) {
                parent = parent.getParent();
            }
            return parent instanceof JViewport viewport
                    && viewport.getWidth() >= getMinimumSize().width;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    private void finalizeCategoryPanel(JPanel panel) {
        panel.add(new JLabel(), "pushy");
    }

    private JSeparator createPropertySeparator() {
        return new RowTablePanel.RowSeparator();
    }

    private JScrollPane createScrollPane(JPanel panel) {
        ViewportWidthPanel rows = (ViewportWidthPanel) panel;
        JScrollPane scrollPane = new JScrollPane(rows.createLayer());
        rows.trackViewport(scrollPane.getViewport());
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        if (wizardMode) {
            // Wizard mode (the ~900px advanced dialog): the category content's
            // PREFERRED width — a long label column next to a wide input row
            // (the Database tab measures ~1114px: 409px labels + the 682px JDBC
            // row) — exceeds the dialog viewport, which is what made the
            // dialog's horizontal scrollbar appear even though every element
            // FITS (the content's minimum width, ~723px, is well below the
            // dialog width). The scroll pane's preferred width is capped so
            // the tabbed pane's preferred size stays inside the dialog width
            // (no OUTER horizontal scrollbar either). Allow inner tabs to
            // scroll only when their minimum content width cannot fit, keeping
            // controls such as the port restore and help icons reachable.
            scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
            Dimension pref = panel.getPreferredSize();
            if (pref.width > WIZARD_TAB_MAX_PREF_WIDTH) {
                scrollPane.setPreferredSize(new Dimension(WIZARD_TAB_MAX_PREF_WIDTH, pref.height));
            }
        }
        // Non-wizard (console) mode: the default AS_NEEDED policy is fine —
        // the row inputs compress down to their wmin and then overflow, so
        // narrowing the window surfaces the horizontal scrollbar.
        return scrollPane;
    }

    private void addProperty(JPanel panel, Prop<?> prop, String labelText) {
        addProperty(panel, prop, labelText, null, false);
    }

    private void addProperty(JPanel panel, Prop<?> prop, String labelText, String[] options) {
        addProperty(panel, prop, labelText, options, false);
    }

    /**
     * Sets the per-profile {@code Signum} facade for this configuration panel.
     * Called by {@code NodeProfilePanel} after construction, mirroring how the
     * console panel is wired. Replaces the deprecated static
     * {@code Signum.getPropertyService()} bridge with a per-node, instance-scoped
     * lookup (no global active-instance indirection).
     *
     * @param signum this profile's Signum facade (may be null before start)
     */
    public void setSignum(Signum signum) {
        this.signum = signum;
    }

    public void loadAppliedProperties() {
        // No-op (intentional): the values loaded from the profile ARE the
        // applied values (see the appliedProfile initialization in the
        // constructor). This method used to overwrite that baseline with the
        // live PropertyService values, but their string form drifts from the
        // profile file's form (and until the node starts the baseline is
        // empty, falling back to the application defaults) — which colored
        // freshly loaded profile values "saved" instead of "applied". Kept for
        // API compatibility: ConfigurationPanel still invokes it on node
        // state changes.
        nodeContextLogger().debug("loadAppliedProperties - no-op: the loaded profile values are the applied baseline");
    }

    private void addSectionHeader(JPanel panel, String title, boolean isFirst) {
        JLabel label = new JLabel(title);
        label.setFont(UIManager.getFont("Label.font").deriveFont(Font.BOLD, 14f));
        panel.add(label, (isFirst ? "" : "gaptop 15, ") + "span, growx, wrap, gapbottom 5");
    }

    private void addProperty(JPanel panel, Prop<?> prop, String labelText, String[] options, boolean editable) {
        // Label — with the exact property key rendered below the name
        // (unified key style, see SearchMatchLabel#setKeyText).
        PropertyRow row = new PropertyRow(prop, labelText, panel, currentAddingTabIndex);
        SearchMatchLabel label = new SearchMatchLabel(labelText);
        label.setKeyText(prop.getName());
        row.label = label;
        row.labelConstraints = "align label";
        panel.add(label, row.labelConstraints);

        // Input Component
        String savedValue = editorProfile.getProperty(prop.getName());
        if (savedValue == null) {
            savedValue = getSafeDefault(prop);
        }
        savedValue = propertyValueForEditing(prop, savedValue);
        defaultValues.put(prop.getName(), getSafeDefault(prop));

        JComponent inputComponent;

        if (prop.getDefaultValue() instanceof Boolean) {
            JCheckBox checkBox = new JCheckBox();
            boolean isSelected = "true".equalsIgnoreCase(savedValue) || "yes".equalsIgnoreCase(savedValue)
                    || "1".equals(savedValue) || "on".equalsIgnoreCase(savedValue);
            checkBox.setSelected(isSelected);
            inputComponent = checkBox;
            valueSuppliers.put(prop.getName(), () -> String.valueOf(checkBox.isSelected()));
            checkBox.addActionListener(e -> {
                if (isProgrammaticChange)
                    return;
                updateColor(checkBox, prop.getName(), getSafeDefault(prop));
                updateDirtyStatus();
            });
        } else if (options != null) {
            JComboBox<String> comboBox;
            if (savedValue != null && Arrays.asList(options).contains(savedValue)) {
                // The ORIGINAL non-editable select: the fixed option catalog.
                // Every dropdown entry is colored by its own value state
                // (applied green, saved yellow, the current value in the row's
                // own state — see the renderer).
                comboBox = new JComboBox<>(options);
                comboBox.setPrototypeDisplayValue("Prototype");
                comboBox.setSelectedItem(savedValue);
                valueSuppliers.put(prop.getName(),
                        () -> ConfigurationUtils.propertyValueFromEditing((String) comboBox.getSelectedItem()));
            } else {
                // The saved value is not in the fixed options (a custom value):
                // the select joins the state-aware value model — editable, with
                // the option catalog plus the state's baseline values in its
                // dropdown, exactly like the regular input rows.
                comboBox = createStateAwareValueCombo(prop, savedValue, options);
                valueSuppliers.put(prop.getName(),
                        () -> ConfigurationUtils.propertyValueFromEditing(
                                propertyComboText(prop, comboBox)));
            }
            ConfigurationUtils.fixComponentSize(comboBox);
            if (!wizardMode) {
                // Cap the preferred width so the panel's preferred size stays
                // small enough for the JViewport to stretch it to the viewport
                // width. The 'growx' MigLayout constraint then fills the input
                // to the available space; without this cap the viewport would
                // keep the panel at its wide preferred width (prototype-based)
                // and the input column could never shrink.
                Dimension cp = comboBox.getPreferredSize();
                comboBox.setPreferredSize(new Dimension(80, cp.height));
            }
            inputComponent = comboBox;
            if (!comboBox.isEditable()) {
                // the state-aware factory already wired the renderer of the editable case
                comboBox.setRenderer(stateAwareItemRenderer(prop, comboBox,
                        () -> (String) comboBox.getSelectedItem()));
            }
            comboBox.addActionListener(e -> {
                if (isProgrammaticChange)
                    return;
                updateColor(comboBox, prop.getName(), getSafeDefault(prop));
                updateDirtyStatus();
            });
        } else {
            // A regular input row is an EDITABLE select (not a plain text
            // field): its editor text is the row's current value (styled
            // exactly like the former text field) and its dropdown carries the
            // state's baseline values (the saved and/or applied value), so the
            // user can pick a baseline back in one click.
            JComboBox<String> comboBox = createStateAwareValueCombo(prop, savedValue, null);
            if (!wizardMode) {
                Dimension cp = comboBox.getPreferredSize();
                comboBox.setPreferredSize(new Dimension(80, cp.height));
            }
            inputComponent = comboBox;
            valueSuppliers.put(prop.getName(),
                    () -> ConfigurationUtils.propertyValueFromEditing(
                            propertyComboText(prop, comboBox)));
        }

        JTextArea portValidationLabel = null;
        JButton portRestoreButton = null;
        if (isValidatedPort(prop)) {
            portValidationLabel = new JTextArea(2, 32);
            portValidationLabel.setEditable(false);
            portValidationLabel.setFocusable(false);
            portValidationLabel.setLineWrap(true);
            portValidationLabel.setWrapStyleWord(true);
            portValidationLabel.setOpaque(false);
            portValidationLabel.setFont(UIManager.getFont("Label.font"));
            portValidationLabel.setForeground(GuiColors.getContrastRed());
            portValidationLabel.setVisible(false);
            // Zero the preferred/minimum width so the error label never
            // inflates the input column's preferred size. The label still
            // displays its (wrapped) text, but its width is driven entirely
            // by the MigLayout cell, not by its own 32-char preferred size.
            Dimension vp = portValidationLabel.getPreferredSize();
            portValidationLabel.setPreferredSize(new Dimension(0, vp.height));
            portValidationLabel.setMinimumSize(new Dimension(0, vp.height));
            portValidationLabels.put(prop.getName(), portValidationLabel);

            portRestoreButton = new JButton();
            portRestoreButton.setToolTipText("Reset to Default");
            ConfigurationUtils.styleProfileIconButton(portRestoreButton, FontAwesome.UNDO,
                    GuiColors.getButtonIcon(), GuiConstants.getToolBarIconSize());
            portRestoreButton.setVisible(false);
            portRestoreButton.addActionListener(event -> resetPortToDefault(prop));
            portRestoreButtons.put(prop.getName(), portRestoreButton);
            row.extra = portRestoreButton;
            row.extraConstraints = "hidemode 3";
            row.validation = portValidationLabel;
            row.validationConstraints = "skip 1, span 2, growx, wmin 0, wrap, hidemode 3";
        }

        updateColor(inputComponent, prop.getName(), getSafeDefault(prop));
        if (wizardMode) {
            row.inputConstraints = inputComponent instanceof JCheckBox
                    ? "split 2, height pref!"
                    : "split " + (portRestoreButton == null ? 2 : 3) + ", growx, height pref!";
        } else {
            row.inputConstraints = "growx, height pref!";
        }
        panel.add(inputComponent, row.inputConstraints);
        if (portRestoreButton != null) {
            panel.add(portRestoreButton, row.extraConstraints);
        }
        propertyComponents.put(prop.getName(), inputComponent);
        if (Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(prop.getName())
            && inputComponent instanceof JComboBox<?> comboBox) {
        installDebugTraceSeparatorEditor((JComboBox<String>) comboBox);
        }

        // Help Button
        JButton helpBtn = new HelpButton();
        helpBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        helpBtn.setToolTipText("Click for more info");
        helpBtn.addActionListener(e ->

        showHelp(prop, labelText));

        row.input = inputComponent;

        row.help = helpBtn;
        row.helpConstraints = "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP + ", wrap";
        panel.add(helpBtn, row.helpConstraints);
        if (portValidationLabel != null) {
            panel.add(portValidationLabel, row.validationConstraints);
            installPortValidationListener(prop, inputComponent);
            updatePortValidation(prop);
        }
        row.separator = createPropertySeparator();
        row.separatorConstraints = ConfigurationUtils.PROPERTY_SEPARATOR_CONSTRAINTS;
        panel.add(row.separator, row.separatorConstraints);

        addPropertyRow(row);
    }

    private static boolean isValidatedPort(Prop<?> prop) {
        return Props.API_PORT.getName().equals(prop.getName())
                || Props.P2P_PORT.getName().equals(prop.getName())
                || Props.API_WEBSOCKET_PORT.getName().equals(prop.getName());
    }

    private void installPortValidationListener(Prop<?> prop, JComponent input) {
        if (!(input instanceof JComboBox<?> comboBox) || !comboBox.isEditable()) {
            return;
        }
        JComponent editorComponent = (JComponent) comboBox.getEditor().getEditorComponent();
        javax.swing.text.JTextComponent editorText = findEditorText(editorComponent);
        if (editorText != null) {
            editorText.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                @Override
                public void insertUpdate(javax.swing.event.DocumentEvent event) {
                    schedulePortValidation(prop);
                }

                @Override
                public void removeUpdate(javax.swing.event.DocumentEvent event) {
                    schedulePortValidation(prop);
                }

                @Override
                public void changedUpdate(javax.swing.event.DocumentEvent event) {
                    schedulePortValidation(prop);
                }
            });
        }
        comboBox.addActionListener(event -> schedulePortValidation(prop));
    }

    private void schedulePortValidation(Prop<?> prop) {
        SwingUtilities.invokeLater(() -> updatePortValidation(prop));
    }

    private void updatePortValidation(Prop<?> prop) {
        String key = prop.getName();
        Supplier<String> supplier = valueSuppliers.get(key);
        String value = supplier == null ? "" : supplier.get();
        String error = ConfigurationUtils.portValidationError(portLabel(prop), value);
        JTextArea validationLabel = portValidationLabels.get(key);
        if (validationLabel != null) {
            validationLabel.setText(error == null ? "" : error);
            validationLabel.setVisible(error != null);
            validationLabel.setToolTipText(error);
        }

        JComponent input = propertyComponents.get(key);
        // Guard the editor: during an L&F update (updateUI) it is briefly NULL.
        if (input instanceof JComboBox<?> comboBox && comboBox.isEditable()
                && comboBox.getEditor() != null) {
            JComponent editor = (JComponent) comboBox.getEditor().getEditorComponent();
            javax.swing.text.JTextComponent editorText = findEditorText(editor);
            if (editorText != null) {
                editorText.putClientProperty(FlatClientProperties.OUTLINE,
                        error == null ? null : FlatClientProperties.OUTLINE_ERROR);
                editorText.setToolTipText(error);
            }
            editor.putClientProperty(FlatClientProperties.OUTLINE,
                    error == null ? null : FlatClientProperties.OUTLINE_ERROR);
            comboBox.setToolTipText(error);
        }
        JButton restoreButton = portRestoreButtons.get(key);
        if (restoreButton != null) {
            restoreButton.setVisible(error != null);
        }
        if (validationLabel != null && validationLabel.getParent() != null) {
            // Preserve the horizontal scroll position across the layout change:
            // toggling the validation label / restore button revalidates the
            // panel, and the JViewport can reset the scroll offset to 0 (or max).
            java.awt.Component parent = validationLabel.getParent();
            final int savedScrollX;
            {
                int sx = -1;
                for (java.awt.Component c = parent.getParent(); c != null; c = c.getParent()) {
                    if (c instanceof JScrollPane sp) {
                        sx = sp.getHorizontalScrollBar().getValue();
                        break;
                    }
                }
                savedScrollX = sx;
            }
            parent.revalidate();
            parent.repaint();
            if (savedScrollX >= 0) {
                SwingUtilities.invokeLater(() -> {
                    for (java.awt.Component c2 = parent.getParent(); c2 != null; c2 = c2.getParent()) {
                        if (c2 instanceof JScrollPane sp2) {
                            sp2.getHorizontalScrollBar().setValue(
                                    Math.min(savedScrollX,
                                            sp2.getHorizontalScrollBar().getMaximum()));
                            break;
                        }
                    }
                });
            }
        }

        // Re-derive the configured-port presentation (plan §C) from the cached
        // snapshot on every edit: the current value may have changed (strike
        // must follow it), and on a VALID port the owner tooltip must be
        // restored — the validation logic above clears it. An invalid value is
        // never struck (parsePort fails), so the validation message always wins.
        if (PORT_PRESENTATION_FLAG.isEnabled() && configuredPortsSnapshot != null
                && validationLabel != null) {
            applyPortPropertyPresentation(configuredPortsSnapshot, loadedProfileName, prop);
        }
    }

    private static String portLabel(Prop<?> prop) {
        if (Props.API_PORT.getName().equals(prop.getName())) {
            return "API port";
        }
        if (Props.P2P_PORT.getName().equals(prop.getName())) {
            return "P2P port";
        }
        return "WebSocket port";
    }

    private void resetPortToDefault(Prop<?> prop) {
        String key = prop.getName();
        String value = getSafeDefault(prop);
        JComponent input = propertyComponents.get(key);
        if (input instanceof JComboBox<?> comboBox && comboBox.isEditable()) {
            comboBox.getEditor().setItem(value);
            updatePortValidation(prop);
            updateColor(input, key, getSafeDefault(prop));
            updateDirtyStatus();
        }
    }

    // ── Configured-port presentation (follow-up plan §C; flag: PortConflictFeature) ──
    //
    // A port configured by ANOTHER profile is struck through in the editable
    // field and in the popup candidates, with a tooltip naming the owning
    // profiles. Presentation only: validation, reservation and start-time
    // enforcement are untouched, and the port-validation message always wins
    // over the owner tooltip when the current value is invalid.

    /** The three listener port rows the configured-port presentation decorates. */
    private static final List<Prop<Integer>> PORT_PRESENTATION_PROPS = List.of(
            Props.API_PORT, Props.P2P_PORT, Props.API_WEBSOCKET_PORT);

    /** The code-level flag (plan §6.1): default enabled, presentation-only. */
    private static final PortConflictFeature PORT_PRESENTATION_FLAG = new PortConflictFeature();

    /**
     * The latest delivered snapshot (EDT-only access); kept so that per-edit
     * revalidation can re-derive the decoration from the cached owners without
     * touching the disk.
     */
    private ConfiguredPorts.Snapshot configuredPortsSnapshot;

    /**
     * Refreshes the configured-port presentation for this panel's port rows:
     * loads the production snapshot off the EDT (stale results discarded) and
     * applies the decoration. With the flag off this clears any previous
     * decoration instead, so a disabled flag behaves exactly as before.
     */
    private void refreshConfiguredPortPresentation() {
        if (!PORT_PRESENTATION_FLAG.isEnabled()) {
            clearConfiguredPortPresentation();
            return;
        }
        String currentProfile = loadedProfileName;
        ConfiguredPorts.refreshAsync(snapshot -> {
            this.configuredPortsSnapshot = snapshot;
            applyConfiguredPortPresentation(snapshot, currentProfile);
        });
    }

    private void applyConfiguredPortPresentation(ConfiguredPorts.Snapshot snapshot,
            String currentProfile) {
        for (Prop<?> prop : PORT_PRESENTATION_PROPS) {
            applyPortPropertyPresentation(snapshot, currentProfile, prop);
        }
    }

    /**
     * Applies (or clears) the decoration on ONE port row: the editor text is
     * struck through only while its current value is a valid port configured
     * by another profile, the popup candidates are decorated per item, and the
     * port-validation message always wins over the owner tooltip.
     */
    private void applyPortPropertyPresentation(ConfiguredPorts.Snapshot snapshot,
            String currentProfile, Prop<?> prop) {
        JComponent input = propertyComponents.get(prop.getName());
        if (!(input instanceof JComboBox<?> comboBox) || !comboBox.isEditable()
                || comboBox.getEditor() == null
                || !(comboBox.getEditor().getEditorComponent() instanceof JComponent editor)) {
            return;
        }
        Supplier<String> supplier = valueSuppliers.get(prop.getName());
        String text = supplier == null ? "" : supplier.get();
        String validationError = ConfigurationUtils.portValidationError(portLabel(prop), text);
        Integer port = PortPresentation.parsePort(text);
        List<ConfiguredPorts.Owner> owners = port == null
                ? List.of()
                : snapshot.ownersOf(port, currentProfile);
        boolean struck = port != null && !owners.isEmpty() && validationError == null;
        if (struck) {
            PortPresentation.decorate(editor, true,
                    PortPresentation.tooltip(owners, snapshot.isIncomplete()));
        } else if (PortPresentation.isDecorated(editor)) {
            PortPresentation.decorate(editor, false, null);
            if (validationError != null) {
                // The clear restored the pre-decoration tooltip: the current
                // validation message must be the one that stays visible.
                editor.setToolTipText(validationError);
            }
        }
        PortPresentation.decoratePopup(comboBox,
                p -> snapshot.ownersOf(p, currentProfile),
                snapshot.isIncomplete());
    }

    private void clearConfiguredPortPresentation() {
        this.configuredPortsSnapshot = null;
        for (Prop<?> prop : PORT_PRESENTATION_PROPS) {
            JComponent input = propertyComponents.get(prop.getName());
            if (!(input instanceof JComboBox<?> comboBox)) {
                continue;
            }
            if (comboBox.getEditor() != null
                    && comboBox.getEditor().getEditorComponent() instanceof JComponent editor) {
                if (PortPresentation.isDecorated(editor)) {
                    PortPresentation.decorate(editor, false, null);
                }
            }
            PortPresentation.decoratePopup(comboBox, null, false);
        }
    }

    /**
     * The EDITABLE, state-aware select that is the input of every regular
     * value row (and of a select whose saved value is not in its fixed
     * options): the editor text is the row's current value (styled exactly
     * like the former plain text field) and the dropdown model is rebuilt on
     * every state change by {@link #rebuildStateAwareComboModel} with the
     * option catalog (selects with one, {@code null} for free-form value
     * rows) plus exactly the baseline values the row's state keeps
     * selectable. The dropdown entries are colored per item by
     * {@link #stateAwareItemRenderer} and the row's own value coloring stays
     * driven by the editor text (the value supplier reads it too).
     */
    private JComboBox<String> createStateAwareValueCombo(Prop<?> prop, String savedValue, String[] options) {
        JComboBox<String> comboBox = new JComboBox<>(new String[0]);
        comboBox.setEditable(true);
        stateAwareCombos.put(comboBox, new StateAwareCombo(prop, options));
        // the editor TEXT FIELD (wrapped by a panel with the Metal L&F) is
        // styled like a regular input, with the same left margin as the
        // regular (non-editable) selects.
        ConfigurationUtils.styleComboEditor(comboBox);
        // The editor text is the row's current value — seed it with the
        // (default-resolved) saved value, exactly like the former plain text
        // fields did. Flagged: the seed fires document events that must not
        // queue a refresh. (Without an explicit seed the initial rebuild's
        // model swap would leave the editor EMPTY — before the typed-text
        // restore existed, that swap silently left it at the model's first
        // entry, which happened to be the saved baseline, and that accident
        // is what used to fill the inputs on load.)
        boolean prevFlag = isProgrammaticChange;
        isProgrammaticChange = true;
        try {
            if (savedValue != null && !savedValue.trim().isEmpty()) {
                comboBox.getEditor().setItem(savedValue);
            }
            rebuildStateAwareComboModel(comboBox, prop, savedValue);
        } finally {
            isProgrammaticChange = prevFlag;
        }
        comboBox.setRenderer(stateAwareItemRenderer(prop, comboBox, () -> propertyComboText(prop, comboBox)));
        // The editor text IS the value — track its changes exactly like the old
        // plain text fields did. The L&F alone is not reliable for this: the
        // Metal editor's text field is NOT the editor component, so Swing does
        // not propagate typed (or programmatically set) characters to an action
        // event synchronously — the dirty state and colors would lag the typing.
        javax.swing.event.DocumentListener listener = new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                onEditorTextChange(comboBox, prop);
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                onEditorTextChange(comboBox, prop);
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
            }
        };
        bindStateAwareEditorDocument(comboBox, listener);
        comboBox.addActionListener(e -> {
            if (isProgrammaticChange)
                return;
            updateColor(comboBox, prop.getName(), getSafeDefault(prop));
            updateDirtyStatus();
        });
        return comboBox;
    }

    private void bindStateAwareEditorDocument(
            JComboBox<String> comboBox, javax.swing.event.DocumentListener documentListener) {
        class EditorDocumentBinding implements java.beans.PropertyChangeListener {
            private JTextComponent editorText;
            private javax.swing.text.Document document;

            private void refresh() {
                ComboBoxEditor editor = comboBox.getEditor();
                JTextComponent currentEditorText = editor == null
                        ? null
                        : findEditorText((JComponent) editor.getEditorComponent());
                if (currentEditorText != editorText) {
                    if (editorText != null) {
                        editorText.removePropertyChangeListener("document", this);
                    }
                    editorText = currentEditorText;
                    if (editorText != null) {
                        editorText.addPropertyChangeListener("document", this);
                    }
                }

                javax.swing.text.Document currentDocument = editorText == null
                        ? null
                        : editorText.getDocument();
                if (currentDocument != document) {
                    if (document != null) {
                        document.removeDocumentListener(documentListener);
                    }
                    document = currentDocument;
                    if (document != null) {
                        document.addDocumentListener(documentListener);
                    }
                }
            }

            @Override
            public void propertyChange(java.beans.PropertyChangeEvent event) {
                refresh();
            }
        }

        EditorDocumentBinding binding = new EditorDocumentBinding();
        comboBox.addPropertyChangeListener("editor", binding);
        comboBox.addPropertyChangeListener("UI", binding);
        binding.refresh();
    }

    /**
     * The color / dirty-state refresh for a state-aware select's typed text —
     * the document-listener twin of the combo's action listener (selections
     * arrive through the action, typing through the document).
     * <p>The refresh is DEFERRED: the listener runs inside a document-change
     * notification, and the model rebuild touches the editor text (the L&F
     * reconfigures the editor on every model swap) — mutating a document while
     * its own notification is in flight is forbidden by Swing ("Attempt to
     * mutate in notification"). Deferred, the refresh settles after the
     * pending document events (exactly like the old plain text fields did).
     */
    private void onEditorTextChange(JComboBox<String> comboBox, Prop<?> prop) {
        if (isProgrammaticChange)
            return;
        SwingUtilities.invokeLater(() -> {
            // Flagged: the refresh rebuilds the dropdown (a model swap, and the
            // typed-text restore after it, both touch the editor text) — the
            // restore's own document events must not reschedule this refresh
            // again (an endless deferred cycle).
            isProgrammaticChange = true;
            try {
                updateColor(comboBox, prop.getName(), getSafeDefault(prop));
                updateDirtyStatus();
            } finally {
                isProgrammaticChange = false;
            }
        });
    }

    /**
     * The text component of a combo editor (the editor component itself with
     * the Basic L&F, its child text field with the Metal one — the editor
     * component there is a panel wrapping the field).
     */
    private static javax.swing.text.JTextComponent findEditorText(JComponent c) {
        if (c instanceof javax.swing.text.JTextComponent t) {
            return t;
        }
        if (c instanceof java.awt.Container cont) {
            for (java.awt.Component child : cont.getComponents()) {
                if (child instanceof javax.swing.text.JTextComponent t) {
                    return t;
                }
            }
        }
        return null;
    }

    /**
     * The current (live) text of an editable state-aware combo — what the
     * user typed or selected into the editor, the row's current value
     * (trimmed, empty string for a null editor item).
     */
    private static String stateAwareComboText(JComboBox<String> comboBox) {
        // During an L&F update (updateUI) the combo's UI is swapped and the
        // editor's client-property is briefly NULL — fall back to the selected
        // item so renderers and size computations cannot NPE in that window.
        var editor = comboBox.getEditor();
        Object item = editor != null ? editor.getItem() : comboBox.getSelectedItem();
        return item == null ? "" : item.toString().trim();
    }

    private static String propertyComboText(Prop<?> prop, JComboBox<String> comboBox) {
        // During an L&F update (updateUI) the combo's UI is swapped and the editor is
        // briefly NULL — fall back to the selected item so renderers and value suppliers
        // cannot NPE in that window (same guard as stateAwareComboText).
        var editor = comboBox.getEditor();
        Object item = editor != null ? editor.getItem() : comboBox.getSelectedItem();
        String text = item == null ? "" : item.toString();
        return Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(prop.getName())
                ? text
                : text.trim();
    }

    private void installDebugTraceSeparatorEditor(JComboBox<String> comboBox) {
        javax.swing.text.JTextComponent editor =
                findEditorText((JComponent) comboBox.getEditor().getEditorComponent());
        if (editor == null) {
            throw new IllegalStateException("Debug trace separator editor is not a text component");
        }
        if (editor.getDocument() instanceof javax.swing.text.AbstractDocument document) {
            document.setDocumentFilter(new javax.swing.text.DocumentFilter() {
                @Override
                public void insertString(FilterBypass bypass, int offset, String text,
                        javax.swing.text.AttributeSet attributes) throws BadLocationException {
                    super.insertString(bypass, offset, ConfigurationUtils.encodeWhitespaceForEditing(text), attributes);
                }

                @Override
                public void replace(FilterBypass bypass, int offset, int length, String text,
                        javax.swing.text.AttributeSet attributes) throws BadLocationException {
                    super.replace(bypass, offset, length, ConfigurationUtils.encodeWhitespaceForEditing(text),
                            attributes);
                }
            });
        }
        editor.setFocusTraversalKeysEnabled(false);
        editor.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("TAB"), "insertVisibleTabEscape");
        editor.getActionMap().put("insertVisibleTabEscape", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                editor.replaceSelection("\\t");
            }
        });
    }

    private static String propertyValueForEditing(Prop<?> prop, String value) {
        return Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(prop.getName())
                ? ConfigurationUtils.debugTraceSeparatorForEditing(value)
                : ConfigurationUtils.propertyValueForEditing(value);
    }

    /**
     * Rebuilds the dropdown of one state-aware select from the row's current
     * 4-state ({@link ProfileValueState}): the option catalog (when the row
     * has one) is always present, the row's current value is always part of
     * the model (the dropdown is never empty) and the baseline entries are
     * exactly {@link ProfileValueState#dropdownBaselines} — the saved value
     * (SAVED / UNSAVED_APPLIED / UNSAVED), the applied value (UNSAVED), or
     * none (SAVED_APPLIED).
     */
    private void rebuildStateAwareComboModel(JComboBox<String> comboBox, Prop<?> prop, String savedValue) {
        // Re-entrancy guard: the combo's own event chain (editor text change,
        // model selection change) can re-trigger this rebuild while a rebuild
        // for the same combo is already in flight — the in-flight rebuild has
        // (or is about to have) the correct items, so a nested one is
        // redundant. Without the guard the chain (setSelectedItem → editor
        // setText → document listener → updateColor → rebuild) never settles.
        if (rebuildingCombos.contains(comboBox)) {
            return;
        }
        rebuildingCombos.add(comboBox);
        try {
            String current = propertyComboText(prop, comboBox);
            String saved = propertyValueForEditing(prop,
                    savedValue == null ? getSafeDefault(prop) : savedValue);
            String applied = appliedProfile.getProperty(prop.getName());
            if (applied == null)
                applied = getSafeDefault(prop);
            applied = propertyValueForEditing(prop, applied);
            LinkedHashSet<String> items = new LinkedHashSet<>();
            StateAwareCombo info = stateAwareCombos.get(comboBox);
            String[] options = info == null ? null : info.options();
            if (options != null) {
                for (String option : options)
                    items.add(option);
            }
            if (!current.isEmpty())
                items.add(current);
            List<String> baselines = wizardMode
                    ? (current.equals(saved) ? List.of() : List.of(saved))
                    : propertyDropdownBaselines(prop, current, saved, applied);
            for (String baseline : baselines) {
                items.add(baseline);
            }
            // Include the session-initialized value (BOLD cue) and the built-in
            // default (ITALIC cue) as selectable entries, so the user can pick
            // them directly from the dropdown — the same baselines the font
            // style marks on the closed value display. Each is gated by its
            // feature flag: a disabled cue contributes no dropdown entry.
            if (ConfigurationUtils.SHOW_INIT_CUE) {
                String initValue = sessionInit.initializedValue(loadedProfileName, prop.getName());
                if (initValue != null && !initValue.isBlank()) {
                    items.add(initValue);
                }
            }
            if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
                String defaultValue = getSafeDefault(prop);
                if (defaultValue != null && !defaultValue.isBlank()) {
                    items.add(defaultValue);
                }
            }
            // Every editor / model touch below is PROGRAMMATIC, so it runs
            // flagged: the restore fires document events (and the pre-swap
            // selection can fire the combo's action), and neither may schedule
            // a refresh of its own. Without the flag, the INITIAL rebuild of
            // every row (empty editor, before the load fills the values) would
            // queue a deferred refresh that paints the row UNSAVED — the empty
            // editor against the saved baseline — and sticks the dirty star on
            // every tab (a reported regression: the JDBC tests match their tab
            // by the EXACT unmarked title).
            boolean prevFlag = isProgrammaticChange;
            isProgrammaticChange = true;
            try {
                // Keep the (typed) current value as the editor item before
                // swapping the model; when the user has typed something that is
                // not among the entries the selection simply drops (the editor
                // text stays as typed).
                String typed = comboBox.getEditor().getItem() instanceof String s ? s : "";
                if (!typed.isEmpty()) {
                    comboBox.setSelectedItem(typed);
                } else {
                    comboBox.setSelectedIndex(-1);
                }
                comboBox.setModel(new DefaultComboBoxModel<>(items.toArray(new String[0])));
                // Keep the model selection in sync with the editor text.
                // Restoring only the text leaves the model selected on its
                // first item; a later UI-delegate refresh can then overwrite
                // the editor with that unrelated value.
                comboBox.setSelectedItem(typed);
                // An emptied input stays EMPTY (it is an unsaved value, not a
                // reason to fill a baseline back in).
                if (!typed.equals(stateAwareComboText(comboBox))) {
                    comboBox.getEditor().setItem(typed);
                }
            } finally {
                isProgrammaticChange = prevFlag;
            }
        } finally {
            rebuildingCombos.remove(comboBox);
        }
    }

    /**
     * The dropdown renderer of the state-aware (and the original non-editable)
     * selects: every entry is colored by the state of its OWN value — the
     * entry equal to the row's current value displays the row's own state
     * (gray for unsaved-but-applied, the state that is not visible on the
     * row's label/input itself), an applied baseline green only when it is
     * also saved (otherwise gray unsaved-applied), a saved baseline yellow,
     * everything else normal text color.
     * <p>
     * Every entry's TOOLTIP carries the same baseline lines the closed
     * editor and the logging profile panels' dropdowns show (their
     * {@code valueTooltip}): "Default value: X" when the entry equals the
     * built-in default, "Init value: X" when it equals the session-initialized
     * value — each gated by its feature flag — followed by the entry's own
     * state ("Status: ..."). Both hover paths (the popup list's
     * {@link ComboBoxItemToolTips} supplier and the rendered cell) build it
     * with the shared {@link #buildValueTooltip}, so the closed display and
     * the open dropdown never disagree.
     * </p>
     */
    /**
     * When sizing a non-editable combo's DISPLAY area the L&F invokes the
     * renderer with a NULL list (BasicComboBoxUI.getDisplaySize), and this
     * JDK's DefaultListCellRenderer does not tolerate that (NPE) — a shared
     * throwaway list stands in; the renderer overwrites the colors it would
     * copy from the list for every value entry anyway.
     */
    private static final JList<?> RENDERER_FALLBACK_LIST = new JList<>(new String[0]);

    private DefaultListCellRenderer stateAwareItemRenderer(Prop<?> prop, JComboBox<?> combo,
            Supplier<String> currentValue) {
        return new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean isSelected, boolean cellHasFocus) {
                if (list != null && index >= 0) {
                    ComboBoxItemToolTips.install(list, item -> {
                        if (!(item instanceof String text)) {
                            return null;
                        }
                        String saved = savedProfile.getProperty(prop.getName());
                        if (saved == null) {
                            saved = getSafeDefault(prop);
                        }
                        String applied = appliedProfile.getProperty(prop.getName());
                        if (applied == null) {
                            applied = getSafeDefault(prop);
                        }
                        saved = propertyValueForEditing(prop, saved);
                        applied = propertyValueForEditing(prop, applied);
                        // The shared value tooltip (the closed editor and the
                        // logging panels' dropdown use the same recipe): the
                        // Default / Init baseline lines when this entry equals
                        // those baselines, then the entry's own state.
                        return buildValueTooltip(prop.getName(), text, getSafeDefault(prop),
                                presentationStatus(propertyItemStatus(prop, text, currentValue.get(), saved, applied)));
                    });
                }
                Component c = super.getListCellRendererComponent(
                        list == null ? RENDERER_FALLBACK_LIST : list, value, index, isSelected, cellHasFocus);
                if (value instanceof String) {
                    String saved = savedProfile.getProperty(prop.getName());
                    if (saved == null)
                        saved = getSafeDefault(prop);
                    String applied = appliedProfile.getProperty(prop.getName());
                    if (applied == null)
                        applied = getSafeDefault(prop);
                    saved = propertyValueForEditing(prop, saved);
                    applied = propertyValueForEditing(prop, applied);
                    // Session-stable initialized cue: the saved value at the
                    // profile's first render (open time) is captured once per
                    // profile+key and never moves during the session.
                    sessionInit.capture(loadedProfileName, prop.getName(), saved);
                    ValueStatus status = presentationStatus(propertyItemStatus(
                            prop, (String) value, currentValue.get(), saved, applied));
                    c.setForeground(ConfigurationUtils.selectedComboColor(
                            combo, value, status.color(), status != ValueStatus.UNSAVED));
                    // The per-entry font style cue (the appearance profile
                    // combo's rule): BOLD for the initialized value,
                    // ITALIC for the built-in default — derived per row so no
                    // derived font leaks between the popup rows.
                    java.awt.Font baseFont = list != null ? list.getFont() : null;
                    if (baseFont == null) {
                        baseFont = javax.swing.UIManager.getFont("List.font");
                    }
                    if (baseFont != null) {
                        ((JComponent) c).setFont(baseFont.deriveFont(ConfigurationUtils.valueStateStyle(
                                sessionInit.isInitialized(loadedProfileName, prop.getName(), (String) value),
                                ((String) value).equals(getSafeDefault(prop)))));
                    }
                    // The entry's tooltip (the rendered-cell path — the popup
                    // list's hover goes through the ComboBoxItemToolTips
                    // supplier above): the shared value tooltip with the
                    // Default / Init baseline lines plus the entry's state.
                    ((JComponent) c).setToolTipText(
                            buildValueTooltip(prop.getName(), (String) value, getSafeDefault(prop), status));
                }
                return c;
            }
        };
    }

    private void addJdbcUrlProperty(JPanel panel, Prop<String> prop, String labelText) {
        // Label — with the exact property key rendered below the name
        // (unified key style, see SearchMatchLabel#setKeyText).
        PropertyRow row = new PropertyRow(prop, labelText, panel, currentAddingTabIndex);
        SearchMatchLabel label = new SearchMatchLabel(labelText);
        label.setKeyText(prop.getName());
        row.label = label;
        row.labelConstraints = "align label, aligny top";
        panel.add(label, row.labelConstraints);

        // The database-URL source selector (two stacked radio buttons:
        // "Linked Database Profile" / "Custom db.URL") — the row is
        // [selector][+][?] — when the "+" create-profile button and the
        // question-mark help icon follow the selector, all three must sit on
        // the SAME row, vertically centered on that row (their MigLayout
        // default center alignment). The editor row spans the columns (the
        // auto start/stop row lives INSIDE the editor, above the JDBC URL).
        JPanel wrapper = new JPanel(new MigLayout("insets 0, fillx, gap 2", "[grow][][]", "[]5[]"));
        wrapper.setOpaque(false);

        LinkedDbModeSelector useProfileCheck = new LinkedDbModeSelector();

        final boolean[] jdbcInitialized = { false };
        Runnable jdbcOnChange = () -> {
            if (jdbcInitialized[0]) {
                updateColor(wrapper, prop.getName(), defaultValues.get(prop.getName()));
                updateAutoDbCheckboxesState(); // the panel's engine may differ
                updateDirtyStatus();
            }
        };

        // The unified, mode-aware JDBC editor (manual + linked in one panel —
        // no CardLayout cards and no settle hacks: the panel sizes to its own
        // visible rows).
        JdbcConfigurationPanel jdbcPanel = new JdbcConfigurationPanel(confFolder, jdbcOnChange,
                this::onJdbcLinkChanged);
        jdbcPanel.setTwoStateMode(wizardMode);

        wrapper.add(useProfileCheck);

        // The discreet "+" — the profile-toolbar flat icon-button style (the same
        // look as the profile panel's New Profile button, the same order the install
        // wizard's link row uses): creates a new database profile for the engine the
        // editor currently shows — the editor's profile select is a plain
        // (non-editable) dropdown over existing profiles, so this button is the only
        // way to create one from the DB.Url row — and links it (prefilled with this
        // node profile's name).
        JButton createDbProfileBtn = new JButton() {
            /** Engine-specific tooltip (D1): MariaDB offers its own installer wizard. */
            @Override
            public String getToolTipText() {
                return ConfigurationUtils.profileTooltip(
                        createProfileTooltipLead(jdbcPanel.getEngine())
                                + " with the database-profile wizard (prefilled with this node "
                                + "profile's name), and use it as this node's database.");
            }
        };
        createDbProfileBtn.setFocusable(false);
        ConfigurationUtils.styleNewProfileButton(createDbProfileBtn);
        createDbProfileBtn.addActionListener(e -> onCreateDbProfileClick(jdbcPanel));
        wrapper.add(createDbProfileBtn);

        // The row's ? help icon lives in the checkbox row (NOT in the
        // separate help column): on a tall JDBC card the help column would
        // span the whole section and the ? could not be centered on the
        // checkbox row alone. Row model: row.help stays null (search view
        // and restore skip null parts) — the button travels inside the
        // wrapper with the row.
        JButton helpBtn = new HelpButton();
        helpBtn.addActionListener(e -> showHelp(prop, labelText));
        wrapper.add(helpBtn, "wrap");

        wrapper.add(jdbcPanel, "span 3, growx");

        // The panel is the single "card" of the row (the client-property
        // contract the auto-link integration test reads).
        final Component[] currentJdbcCard = { jdbcPanel };

        // Auto start/stop of the linked database (moved here from the former
        // "Linked Profiles" tab — the JDBC row now owns the link details).
        autoStartDbCheck = new JCheckBox("Auto Start Database");
        autoStopDbCheck = new JCheckBox("Auto Stop Database");
        autoStartDbCheck.setOpaque(false);
        autoStopDbCheck.setOpaque(false);
        ActionListener autoDbCheckListener = e -> {
            if (!isProgrammaticChange) {
                updateDirtyStatus();
            }
        };
        autoStartDbCheck.addActionListener(autoDbCheckListener);
        autoStopDbCheck.addActionListener(autoDbCheckListener);
        autoDbRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        autoDbRow.setOpaque(false);
        autoDbRow.add(autoStartDbCheck);
        autoDbRow.add(autoStopDbCheck);
        // The Auto Start/Stop row is anchored INSIDE the editor, directly above the
        // JDBC URL preview (not below the whole card), so it stays with the link details.
        jdbcPanel.addAutoDbRow(autoDbRow);

        // The host's database-URL source selector drives the panel's link
        // mode; the panel may auto-unlink itself (e.g. an unmaterializable
        // link at load) — onJdbcLinkChanged keeps the selector in sync.
        java.awt.event.ActionListener linkModeListener = e -> {
            if (isProgrammaticChange)
                return;
            jdbcPanel.requestLinkMode(useProfileCheck.isLinkedMode());
            updateAutoDbCheckboxesState(); // the panel's engine may differ
            updateDirtyStatus();
            refreshUIColors();
        };
        useProfileCheck.getLinkedRadio().addActionListener(linkModeListener);
        useProfileCheck.getCustomRadio().addActionListener(linkModeListener);

        // Client-property contract (the auto-link integration test reads
        // these): the JDBC panel is the single card of the row.
        wrapper.putClientProperty("profilePanel", jdbcPanel);
        wrapper.putClientProperty("useProfileCheck", useProfileCheck);
        wrapper.putClientProperty("currentJdbcCard", currentJdbcCard);

        // Populate valueSuppliers and propertyComponents for DB_URL, DB_USERNAME,
        // DB_PASSWORD early
        // to prevent NullPointerException when the initial load triggers the
        // onChange callback, which calls updateColor.
        valueSuppliers.put(Props.DB_USERNAME.getName(),
                () -> {
                    JdbcConfigurationPanel p = jdbcPanel();
                    return p != null ? p.getUsername() : "";
                });
        valueSuppliers.put(Props.DB_PASSWORD.getName(),
                () -> {
                    JdbcConfigurationPanel p = jdbcPanel();
                    return p != null ? p.getPassword() : "";
                });
        valueSuppliers.put(prop.getName(), // This is Props.DB_URL
                () -> {
                    JdbcConfigurationPanel p = jdbcPanel();
                    return p != null ? p.getJdbcUrl() : "";
                });

        // Register the editable credential components for search/highlight
        propertyComponents.put(Props.DB_USERNAME.getName(), (JComponent) jdbcPanel.getUserEditComponent());
        propertyComponents.put(Props.DB_PASSWORD.getName(), (JComponent) jdbcPanel.getPassField());

        String savedValue = editorProfile.getProperty(prop.getName(), getSafeDefault(prop));
        String savedUser = editorProfile.getProperty(Props.DB_USERNAME.getName(),
                getSafeDefault(Props.DB_USERNAME));
        String savedPass = editorProfile.getProperty(Props.DB_PASSWORD.getName(),
                getSafeDefault(Props.DB_PASSWORD));

        jdbcInitialized[0] = true;
        jdbcPanel.loadManual(savedValue, savedUser, savedPass);
        // The radios follow the editor's (just loaded manual) link mode — the
        // load pass never fires the link callback, so the selector is synced
        // here (the former check box was unchecked by default).
        isProgrammaticChange = true;
        try {
            useProfileCheck.setLinkedMode(jdbcPanel.isLinkedMode());
        } finally {
            isProgrammaticChange = false;
        }

        defaultValues.put(prop.getName(), getSafeDefault(prop));
        defaultValues.put(Props.DB_USERNAME.getName(), getSafeDefault(Props.DB_USERNAME));
        defaultValues.put(Props.DB_PASSWORD.getName(), getSafeDefault(Props.DB_PASSWORD));

        row.input = wrapper;
        // The trailing "wrap" is load-bearing: this row has NO help button
        // in the OUTER grid (the ? travels inside the wrapper's checkbox
        // row), so the help column is still free on the input row — without
        // the wrap, the next component (the row separator, "span") would
        // land in that free column (a short line to the RIGHT of the JDBC
        // card, beside "Path:") instead of dropping to its own full-width
        // row under the "JDBC URL:" preview.
        row.inputConstraints = "split 2, growx, wrap";
        panel.add(wrapper, row.inputConstraints);
        propertyComponents.put(prop.getName(), wrapper);
        // Initial enablement of the auto start/stop boxes follows the current
        // (manual card's) engine.
        updateAutoDbCheckboxesState();

        row.separator = createPropertySeparator();
        row.separatorConstraints = ConfigurationUtils.PROPERTY_SEPARATOR_CONSTRAINTS;
        panel.add(row.separator, row.separatorConstraints);
        addPropertyRow(row);
        updateColor(wrapper, prop.getName(), defaultValues.get(prop.getName()));
    }

    private void addPasswordProperty(JPanel panel, Prop<String> prop, String labelText) {
        // Label — with the exact property key rendered below the name
        // (unified key style, see SearchMatchLabel#setKeyText).
        PropertyRow row = new PropertyRow(prop, labelText, panel, currentAddingTabIndex);
        SearchMatchLabel label = new SearchMatchLabel(labelText);
        label.setKeyText(prop.getName());
        row.label = label;
        row.labelConstraints = "align label";
        panel.add(label, row.labelConstraints);

        // Input Component
        String savedValue = editorProfile.getProperty(prop.getName());
        if (savedValue == null) {
            savedValue = getSafeDefault(prop);
        }
        defaultValues.put(prop.getName(), getSafeDefault(prop));
        JPasswordField passwordField = new JPasswordField(savedValue);
        passwordField.setColumns(20);
        ConfigurationUtils.styleInputComponent(passwordField);

        // Fix dimensions to match standard text fields (consistent with addProperty)
        ConfigurationUtils.fixComponentSize(passwordField);
        if (!wizardMode) {
            Dimension cp = passwordField.getPreferredSize();
            passwordField.setPreferredSize(new Dimension(80, cp.height));
        }

        passwordField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                if (isProgrammaticChange)
                    return;
                SwingUtilities.invokeLater(() -> {
                    updateColor(passwordField, prop.getName(), getSafeDefault(prop));
                    updateDirtyStatus();
                });
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                if (isProgrammaticChange)
                    return;
                SwingUtilities.invokeLater(() -> {
                    updateColor(passwordField, prop.getName(), getSafeDefault(prop));
                    updateDirtyStatus();
                });
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                if (isProgrammaticChange)
                    return;
                SwingUtilities.invokeLater(() -> {
                    updateColor(passwordField, prop.getName(), getSafeDefault(prop));
                    updateDirtyStatus();
                });
            }
        });
        updateColor(passwordField, prop.getName(), getSafeDefault(prop));
        row.inputConstraints = wizardMode ? "split 2, growx, height pref!" : "growx, height pref!";
        panel.add(passwordField, row.inputConstraints);

        // Help Button
        JButton helpBtn = new HelpButton();
        helpBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        helpBtn.setToolTipText("Click for more info");
        helpBtn.addActionListener(e -> showHelp(prop, labelText));
        row.help = helpBtn;
        row.helpConstraints = "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP + ", wrap";
        panel.add(helpBtn, row.helpConstraints);

        row.separator = createPropertySeparator();
        row.separatorConstraints = ConfigurationUtils.PROPERTY_SEPARATOR_CONSTRAINTS;
        panel.add(row.separator, row.separatorConstraints);

        valueSuppliers.put(prop.getName(), () -> new String(passwordField.getPassword()));
        propertyComponents.put(prop.getName(), passwordField);

        row.input = passwordField;
        addPropertyRow(row);
    }

    /**
     * The node's <b>database</b> profile link, read from the JDBC row's
     * "Linked Database Profile" control: {@code "Engine:Profile"} when the
     * checkbox is selected and a profile is chosen, else the empty string
     * (manual mode / no link).
     */
    public String getLinkedDbProfile() {
        JdbcConfigurationPanel p = jdbcPanel();
        return p != null ? p.getLink() : "";
    }

    /**
     * The node's <b>logging</b> profile assignment, read from the SSOT
     * ({@link LoggingAssignmentStore}) — the assignment is managed on the
     * Logging tab. Kept for hosts (e.g. the legacy main-window panel) that
     * still display the link.
     */
    public String getLinkedLoggingProfile() {
        try {
            if (loadedProfileName == null) {
                return "";
            }
            Map<String, String> assignments = new LoggingAssignmentStore(confFolder).getAssignment(loadedProfileName);
            String linked = assignments.get(ModuleIds.NODE);
            return linked != null ? linked : "";
        } catch (Exception e) {
            return "";
        }
    }

    public void setLinkedDbProfile(String value) {
        JdbcConfigurationPanel p = jdbcPanel();
        if (p == null) {
            return;
        }
        p.applyLink(value, p.getJdbcUrl(), p.getUsername());
        saveDatabaseAssignment(loadedProfileName);
    }

    public void setLinkedLoggingProfile(String value) {
        try {
            new LoggingAssignmentStore(confFolder).setAssignmentForModule(loadedProfileName, ModuleIds.NODE, value);
        } catch (Exception e) {
            nodeContextLogger().error("Error setting linked logging profile", e);
        }
    }

    private void addListProperty(JPanel panel, Prop<?> prop, String labelText) {
        addListProperty(panel, prop, labelText, false);
    }

    /**
     * A list property whose items are SECRETS (the API admin key, the
     * mining passphrases): identical to {@link #addListProperty} except the
     * per-item dropdowns mask every entry by default and give each one its
     * own eye toggle to reveal / hide the value before selecting it.
     */
    private void addSecretListProperty(JPanel panel, Prop<?> prop, String labelText) {
        addListProperty(panel, prop, labelText, true);
    }

    private void addListProperty(JPanel panel, Prop<?> prop, String labelText, boolean secretItems) {
        // Label — with the exact property key rendered below the name
        // (unified key style, see SearchMatchLabel#setKeyText).
        PropertyRow row = new PropertyRow(prop, labelText, panel, currentAddingTabIndex);
        SearchMatchLabel label = new SearchMatchLabel(labelText);
        label.setKeyText(prop.getName());
        row.label = label;
        row.labelConstraints = "align label, aligny top";
        panel.add(label, row.labelConstraints);

        String savedValue = editorProfile.getProperty(prop.getName());
        if (savedValue == null) {
            savedValue = getSafeDefault(prop);
        }
        defaultValues.put(prop.getName(), serializeListValue(getSafeDefault(prop), prop.getName()));
        // Per-item editor: one editable COMBO per stored item, stacked one below
        // the other (each with a trash icon; the dropdown offers the item's
        // baseline values from the saved / applied sets), plus a final "add" row
        // (editable combo + flat '+' button styled like the new-profile toolbar
        // button). Emptying an item input removes that item. Every item is
        // colored by its own state (unsaved/saved/applied) and the row reads
        // DIRTY whenever the item set differs from saved.
        ListEditor editor = new ListEditor(prop.getName(), secretItems);
        listEditors.put(prop.getName(), editor);
        editor.onChange = () -> {
            updateColor(editor, prop.getName(), getSafeDefault(prop));
            updateDirtyStatus();
        };
        editor.setItems(splitList(savedValue));
        updateColor(editor, prop.getName(), getSafeDefault(prop));

        boolean isPkCheck = Props.NODE_PK_CHECKS.getName().equals(prop.getName());
        JComponent valueComponent;
        if (isPkCheck) {
            JPanel wrapper = new JPanel(new BorderLayout());
            wrapper.setOpaque(false);
            wrapper.add(editor, BorderLayout.CENTER);

            JButton convertBtn = new JButton(
                    IconFontCache.buildIcon(FontAwesome.MAGIC, GuiConstants.getHelpIconSize(),
                            GuiColors.getHelpIcon()));
            convertBtn.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
            convertBtn.setContentAreaFilled(false);
            convertBtn.setFocusPainted(false);
            convertBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            convertBtn.setToolTipText("Analyze/Convert Public Keys");
            convertBtn.addActionListener(e -> showPkConversionDialog(editor));

            JPanel btnContainer = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            btnContainer.setOpaque(false);
            btnContainer.add(convertBtn);
            wrapper.add(btnContainer, BorderLayout.SOUTH);

            valueComponent = wrapper;
            // exempt from the one-line height pin in updateUI() — see multilineInputs
            multilineInputs.add(wrapper);
        } else {
            valueComponent = editor;
        }
        // No growx: unlike the single-value inputs, the list editor must
        // occupy only as much horizontal space as it needs (its widest row)
        // instead of stretching to the column width. The wmin keeps an EMPTY
        // list from collapsing to a stub, and the height pref! (the regular
        // inputs' own constraint) pins the row to the editor's own preferred
        // height — an empty list must not leave a blank strip above the add
        // row (the former hmin 80 floor). The trailing "wrap" is load-bearing
        // (no help button in the OUTER grid): without it the next component
        // (the "span" row separator) would land in the still-free help
        // column — a short line to the RIGHT of the editor — instead of
        // dropping to its own full-width row.
        panel.add(valueComponent, "split 2, wmin 280, height pref!, align left, wrap");
        propertyComponents.put(prop.getName(), valueComponent);
        row.inputConstraints = "split 2, wmin 280, height pref!, align left, wrap";

        // The "?" info icon travels INSIDE the editor's FIRST item row (right
        // of that row's trash icon, the uniform gap) — its row.help stays
        // null (the search-results view and the row restore never see a
        // separate help column for list rows).
        editor.helpAction = () -> showHelp(prop, labelText);
        row.separator = createPropertySeparator();
        row.separatorConstraints = ConfigurationUtils.PROPERTY_SEPARATOR_CONSTRAINTS;
        panel.add(row.separator, row.separatorConstraints);

        row.input = valueComponent;
        addPropertyRow(row);

        valueSuppliers.put(prop.getName(), () -> serializeListValue(editor.getJoinedValue(), prop.getName()));
    }

    private void showPkConversionDialog(ListEditor editor) {
        JPanel panel = new JPanel(new MigLayout("fill, insets 5", "[grow]", "[][][grow]"));

        // --- Header with help text ---
        String helpText = "<html><body style='width: 650px;'>"
                + "<b>PK Checks Manager</b><br>"
                + "<p>This tool helps manage the <b>node.pkChecks</b> account freeze list. This is a security feature used to prevent specific accounts from sending transactions when the PK_FREEZE network feature is active.</p>"
                + "<b>How to Use:</b><ul>"
                + "<li><b>Analysis:</b> The text area below analyzes the current configuration, showing the decoded Account ID and RS Address for each 16-character hex entry.</li>"
                + "<li><b>Convert & Add:</b><ol>"
                + "<li>Enter an account identifier (Numeric ID, RS Address, or a 16-char Hex ID) into the input field.</li>"
                + "<li>Click 'Convert'. The tool will generate the correct 16-character Little Endian hexadecimal string required for the configuration.</li>"
                + "<li>A dialog will then prompt you to add the generated hex string to the main configuration list.</li>"
                + "</ol></li></ul>"
                + "</body></html>";
        JLabel helpLabel = new JLabel(helpText);
        helpLabel.setBorder(new EmptyBorder(5, 5, 5, 5));
        panel.add(helpLabel, "wrap, growx, gaptop 5");

        // Input Panel
        JPanel inputPanel = new JPanel(new MigLayout("insets 0, fillx", "[][grow][]", "[]"));

        JTextField inputField = new JTextField();
        inputField.setToolTipText("Enter Account ID (Numeric), RS Address, or 16-char Hex");
        JButton convertButton = new JButton("Convert");

        inputPanel.add(new JLabel("Account:"), "gapright 5");
        inputPanel.add(inputField, "growx");
        inputPanel.add(convertButton, "gapleft 5");
        panel.add(inputPanel, "wrap, growx");

        // Result Area
        JTextArea resultArea = new JTextArea();
        resultArea.setEditable(false);
        resultArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane scroll = new JScrollPane(resultArea);

        panel.add(scroll, "grow");

        // Analyze current config
        StringBuilder analysis = new StringBuilder("--- Current Configuration Analysis ---\n");
        String content = editor.getJoinedValue();
        String[] lines = content.split("\n");
        Pattern pkPattern = Pattern.compile("[0-9a-fA-F]{16}");

        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty())
                continue;

            Matcher m = pkPattern.matcher(line);
            if (m.find()) {
                String hexId = m.group();
                try {
                    long accountId = getAccountIdFromHex(hexId);
                    String rs = Crypto.rsEncode(accountId);

                    analysis.append(
                            String.format("Hex: %s -> ID: %s (%s)\n", hexId, Convert.toUnsignedLong(accountId), rs));
                } catch (Exception e) {
                    analysis.append("Error processing line: ").append(line).append("\n");
                }
            } else {
                analysis.append("Ignored: ").append(line).append("\n");
            }
        }
        resultArea.setText(analysis.toString());

        // Logic
        convertButton.addActionListener(e -> {
            String input = inputField.getText().trim();
            if (input.isEmpty())
                return;

            try {
                long accountId;
                String hex;
                String type;

                if (input.matches("[0-9a-fA-F]{16}")) {
                    type = "Hex";
                    hex = input;
                    accountId = getAccountIdFromHex(hex);
                } else {
                    try {
                        // Try RS
                        accountId = Crypto.rsDecode(input);
                        type = "RS Address";
                    } catch (Exception ex) {
                        // Try Numeric
                        try {
                            accountId = Convert.parseUnsignedLong(input);
                            type = "Numeric ID";
                        } catch (Exception ex2) {
                            throw new IllegalArgumentException("Invalid Account ID or RS Address");
                        }
                    }
                    hex = getHexFromAccountId(accountId);
                }

                String numeric = Convert.toUnsignedLong(accountId);
                String rs = Crypto.rsEncode(accountId);

                String resultMsg = String.format(
                        "Conversion Result (%s):\n" +
                                "--------------------------------------------------\n" +
                                "Hex (for config): %s\n" +
                                "Account ID:       %s\n" +
                                "RS Address:       %s\n" +
                                "--------------------------------------------------\n\n",
                        type, hex, numeric, rs);

                resultArea.insert(resultMsg, 0);
                resultArea.setCaretPosition(0);

                int choice = JOptionPane.showConfirmDialog(panel,
                        "Conversion successful!\n\nHex: " + hex + "\nAccount: " + rs
                                + "\n\nAdd this to the configuration list?",
                        "Add to Configuration", JOptionPane.YES_NO_OPTION);

                if (choice == JOptionPane.YES_OPTION) {
                    editor.addItem(hex);
                }

            } catch (Exception ex) {
                JOptionPane.showMessageDialog(panel, "Could not parse input: " + ex.getMessage(), "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
        });

        JOptionPane.showMessageDialog(this, panel, "PK Checks Manager", JOptionPane.PLAIN_MESSAGE);
    }

    private long getAccountIdFromHex(String hexId) {
        byte[] bytes = Convert.parseHexString(hexId);
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        buffer.order(ByteOrder.LITTLE_ENDIAN);
        return buffer.getLong();
    }

    private String getHexFromAccountId(long accountId) {
        ByteBuffer buffer = ByteBuffer.allocate(8);
        buffer.order(ByteOrder.LITTLE_ENDIAN);
        buffer.putLong(accountId);
        return Convert.toHexString(buffer.array());
    }

    /**
     * The effective "Default" baseline of a property: the hardcoded L0 default —
     * the SSOT is {@link EffectiveNodeProps#baselineValue}. Every row state, the
     * reset-to-defaults action and the Save As diff run against this baseline,
     * so a profile file only ever needs to store the overrides.
     */
    private String getSafeDefault(Prop<?> prop) {
        return EffectiveNodeProps.baselineValue(prop.getName(), prop.getDefaultValue());
    }

    /**
     * The four value-level states that drive the row color coding and the
     * search-panel visibility checkboxes. The state of a value is the relation
     * between the THREE values the profile editor tracks for every input —
     * current (the editor value), saved (the profile file or accepted virtual
     * profile) and applied (the init-loaded baseline; all three identical at
     * initialization) — and the derivation's SSOT is the headless
     * {@link ProfileValueState} (2×2 matrix over saved/applied agreement).
     */
    private enum ValueStatus {
        UNSAVED, UNSAVED_APPLIED, SAVED, SAVED_APPLIED;

        String displayName() {
            return switch (this) {
                case UNSAVED -> "Unsaved";
                case UNSAVED_APPLIED -> "Unsaved Applied";
                case SAVED -> "Saved";
                case SAVED_APPLIED -> "Saved Applied";
            };
        }

        String tooltip() {
            return "Status: " + displayName();
        }

        /**
         * The palette color of this state — read LIVE from the palette on
         * every call (never cached): the state colors are theme-dependent
         * GUI color constants, so a theme / appearance change must refresh
         * them to the new palette values while the font and the computed
         * state itself are left untouched.
         */
        public Color color() {
            return switch (this) {
                case UNSAVED -> GuiColors.getUnsaved();
                case UNSAVED_APPLIED -> GuiColors.getUnsavedApplied();
                case SAVED -> GuiColors.getSaved();
                case SAVED_APPLIED -> GuiColors.getApplied();
            };
        }

        /** @param state the headless resolved state (same names) */
        static ValueStatus fromState(ProfileValueState.State state) {
            return ValueStatus.valueOf(state.name());
        }
    }

    /**
     * JDK-25-safe copy of a {@link Properties}: the
     * {@code Properties(Properties)} constructor NO LONGER copies entries in
     * JDK 25 (Properties now backs itself with a {@code ConcurrentHashMap}
     * and that constructor treats the argument as a *defaults* fallback
     * chain, leaving the new instance EMPTY), so copy via an explicit
     * {@code putAll} instead.
     *
     * @param source the properties to copy (may be null)
     * @return an independent copy of {@code source} (empty when null)
     */
    private static Properties copyProperties(Properties source) {
        Properties copy = new Properties();
        if (source != null)
            copy.putAll(source);
        return copy;
    }

    /**
     * Resolves the value-level state of a configuration value against the
     * saved (profile-on-disk) and applied (the init-loaded baseline the node
     * runs with) values — the 2×2 matrix (current vs. saved, current vs.
     * applied), delegated to the headless {@link ProfileValueState} SSOT:
     * {@link ValueStatus#UNSAVED} (normal text color) when the value differs
     * from BOTH baselines, {@link ValueStatus#UNSAVED_APPLIED} (gray) when it
     * differs from the saved file but matches the applied baseline,
     * {@link ValueStatus#SAVED} (yellow) when it equals the saved file but
     * differs from the applied baseline, otherwise
     * {@link ValueStatus#SAVED_APPLIED} (green). A dirty edit is never
     * "saved" even when the runtime happens to match it. Boolean properties
     * compare parsed booleans, all other values compare as trimmed strings —
     * the exact rules the color coding uses.
     */
    private static ValueStatus valueStatus(boolean isCheckbox, String value, String saved, String applied) {
        return ValueStatus.fromState(ProfileValueState.resolve(isCheckbox, value, saved, applied));
    }

    private ValueStatus presentationStatus(ValueStatus status) {
        if (!wizardMode) {
            return status;
        }
        return switch (status) {
            case SAVED, SAVED_APPLIED -> ValueStatus.SAVED;
            case UNSAVED, UNSAVED_APPLIED -> ValueStatus.UNSAVED;
        };
    }

    private static ValueStatus propertyValueStatus(Prop<?> prop, String value, String saved, String applied) {
        if (!Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(prop.getName())) {
            return valueStatus(false, value, saved, applied);
        }
        boolean matchesSaved = Objects.equals(value, saved);
        boolean matchesApplied = Objects.equals(value, applied);
        if (matchesSaved && matchesApplied) {
            return ValueStatus.SAVED_APPLIED;
        }
        if (matchesSaved) {
            return ValueStatus.SAVED;
        }
        if (matchesApplied) {
            return ValueStatus.UNSAVED_APPLIED;
        }
        return ValueStatus.UNSAVED;
    }

    private static List<String> propertyDropdownBaselines(Prop<?> prop, String current,
            String saved, String applied) {
        if (!Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(prop.getName())) {
            return ProfileValueState.dropdownBaselines(false, current, saved, applied);
        }
        return switch (propertyValueStatus(prop, current, saved, applied)) {
            case SAVED -> List.of(saved, applied).stream().distinct().toList();
            case UNSAVED_APPLIED -> List.of(saved);
            case UNSAVED -> List.of(saved, applied).stream().distinct().toList();
            case SAVED_APPLIED -> List.of();
        };
    }

    private static ValueStatus propertyItemStatus(Prop<?> prop, String item, String current,
            String saved, String applied) {
        if (!Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(prop.getName())) {
            return ValueStatus.fromState(ProfileValueState.itemState(false, item,
                    ProfileValueState.resolve(false, current, saved, applied), current, saved, applied));
        }
        if (item.equals(current)) {
            return propertyValueStatus(prop, current, saved, applied);
        }
        boolean matchesSaved = item.equals(saved);
        boolean matchesApplied = item.equals(applied);
        if (matchesSaved && matchesApplied) {
            return ValueStatus.SAVED_APPLIED;
        }
        if (matchesSaved) {
            return ValueStatus.SAVED;
        }
        if (matchesApplied) {
            return ValueStatus.UNSAVED_APPLIED;
        }
        return ValueStatus.UNSAVED;
    }

    /**
     * The display state of one select dropdown item for the value coloring:
     * every item displays the state of its OWN value — the item equal to the
     * row's current value displays the row's own state (making the gray
     * UNSAVED_APPLIED state visible in the dropdown), an applied value green
     * only when it is also saved (otherwise gray unsaved-applied), a saved
     * value yellow, everything else unsaved (normal) — see
     * {@link ProfileValueState#itemState}.
     */
    private static ValueStatus itemStatus(String item, String current, String saved, String applied) {
        return ValueStatus.fromState(ProfileValueState.itemState(false, item,
                ProfileValueState.resolve(false, current, saved, applied), current, saved, applied));
    }

    /**
     * The saved (profile-on-disk) JDBC tuple: (link, url, username, password).
     */
    private JdbcConfigurationPanel.JdbcState savedJdbcState() {
        return new JdbcConfigurationPanel.JdbcState(savedLinkedDb,
                savedProfile.getProperty(Props.DB_URL.getName(), getSafeDefault(Props.DB_URL)),
                savedProfile.getProperty(Props.DB_USERNAME.getName(), getSafeDefault(Props.DB_USERNAME)),
                savedProfile.getProperty(Props.DB_PASSWORD.getName(), getSafeDefault(Props.DB_PASSWORD)));
    }

    /**
     * The applied (the loaded baseline the node runs with) JDBC tuple:
     * (link, url, username, password).
     */
    private JdbcConfigurationPanel.JdbcState appliedJdbcState() {
        return new JdbcConfigurationPanel.JdbcState(appliedLinkedDb,
                appliedProfile.getProperty(Props.DB_URL.getName(), getSafeDefault(Props.DB_URL)),
                appliedProfile.getProperty(Props.DB_USERNAME.getName(), getSafeDefault(Props.DB_USERNAME)),
                appliedProfile.getProperty(Props.DB_PASSWORD.getName(), getSafeDefault(Props.DB_PASSWORD)));
    }

    /**
     * Whether the JDBC row's effective values (URL / username / password)
     * differ from the saved ones — the row-level (not link) dirty signal.
     */
    private boolean jdbcValuesDirty() {
        JdbcConfigurationPanel p = jdbcPanel();
        if (p == null) {
            return false;
        }
        JdbcConfigurationPanel.JdbcState current = p.getState();
        JdbcConfigurationPanel.JdbcState saved = editingJdbcState();
        return !current.url().equals(saved.url()) || !current.username().equals(saved.username())
                || !current.password().equals(saved.password());
    }

    /**
     * The accepted editor/session JDBC tuple, used to detect edits within the
     * current Advanced Settings session rather than the profile-file baseline.
     */
    private JdbcConfigurationPanel.JdbcState editingJdbcState() {
        return new JdbcConfigurationPanel.JdbcState(editorLinkedDb,
                editorProfile.getProperty(Props.DB_URL.getName(), getSafeDefault(Props.DB_URL)),
                editorProfile.getProperty(Props.DB_USERNAME.getName(), getSafeDefault(Props.DB_USERNAME)),
                editorProfile.getProperty(Props.DB_PASSWORD.getName(), getSafeDefault(Props.DB_PASSWORD)));
    }

    /**
     * The value status of the JDBC row's effective values against the saved
     * and applied baselines (url/username/password — the link element is the
     * Profile row's own comparison), with the same 2×2 matrix as
     * {@link #valueStatus} (matching the row's own per-value color coding).
     */
    private ValueStatus jdbcRowStatus() {
        JdbcConfigurationPanel p = jdbcPanel();
        if (p == null) {
            return ValueStatus.UNSAVED;
        }
        JdbcConfigurationPanel.JdbcState current = p.getState();
        JdbcConfigurationPanel.JdbcState saved = savedJdbcState();
        JdbcConfigurationPanel.JdbcState applied = appliedJdbcState();
        JdbcConfigurationPanel.JdbcState curVals = new JdbcConfigurationPanel.JdbcState("", current.url(),
                current.username(), current.password());
        JdbcConfigurationPanel.JdbcState savedVals = new JdbcConfigurationPanel.JdbcState("", saved.url(),
                saved.username(), saved.password());
        JdbcConfigurationPanel.JdbcState appliedVals = new JdbcConfigurationPanel.JdbcState("", applied.url(),
                applied.username(), applied.password());
        boolean eqSaved = curVals.equals(savedVals);
        boolean eqApplied = curVals.equals(appliedVals);
        if (wizardMode) {
            return eqSaved ? ValueStatus.SAVED : ValueStatus.UNSAVED;
        }
        if (eqSaved && eqApplied) {
            return ValueStatus.SAVED_APPLIED;
        }
        if (eqSaved) {
            return ValueStatus.SAVED;
        }
        if (eqApplied) {
            return ValueStatus.UNSAVED_APPLIED;
        }
        return ValueStatus.UNSAVED;
    }

    /**
     * Resolves the value-level state ({@link ValueStatus}) of the given row's
     * component, mirroring the value resolution and comparison that
     * {@link #updateColor} performs for the color coding — so the search-panel
     * visibility checkboxes and the row colors can never disagree.
     */
    private ValueStatus rowStatus(PropertyRow row) {
        if (row == null || row.prop == null || row.input == null) {
            return ValueStatus.UNSAVED;
        }
        JComponent comp = row.input;
        String key = row.prop.getName();
        String defaultValue = defaultValues.get(key);

        // The JDBC row uses the tuple value-state model (JdbcState) — the same
        // model its color coding uses, so the search filter never disagrees.
        if (comp instanceof JPanel && Props.DB_URL.getName().equals(key)) {
            return jdbcRowStatus();
        }

        // List properties compare as item sets (order-insensitive, de-duplicated).
        ListEditor editor = listEditors.get(key);
        if (editor != null) {
            String cur = normalizeListValue(editor.getJoinedValue(), "\n");
            String saved = normalizeListValue(savedProfile.getProperty(key, defaultValue), ";");
            String applied = normalizeListValue(appliedProfile.getProperty(key, defaultValue), ";");
            return presentationStatus(valueStatus(false, cur, saved, applied));
        }

        JComponent target = comp;
        String value = "";
        if (comp instanceof JPanel && Props.DB_URL.getName().equals(key)) {
            Supplier<String> supplier = valueSuppliers.get(key);
            String supplierVal = supplier != null ? supplier.get() : "";
            value = supplierVal != null ? supplierVal.trim() : "";
        } else if (comp instanceof JCheckBox) {
            value = String.valueOf(((JCheckBox) comp).isSelected());
        } else if (comp instanceof JComboBox) {
            JComboBox<?> comboBox = (JComboBox<?>) comp;
            if (comboBox.isEditable()) {
                // State-aware editable select: the CURRENT value is the editor
                // text (typed or picked), not the selected model item.
                value = stateAwareCombos.containsKey(comboBox)
                        ? ConfigurationUtils.propertyValueFromEditing(
                                propertyComboText(row.prop, (JComboBox<String>) comboBox))
                        : String.valueOf(comboBox.getSelectedItem());
            } else {
                Object item = comboBox.getSelectedItem();
                value = item == null ? "" : item.toString();
            }
        } else if (target instanceof javax.swing.text.JTextComponent) {
            value = ((javax.swing.text.JTextComponent) target).getText().trim();
        }
        String savedValue = savedProfile.getProperty(key, defaultValue);
        String applied = appliedProfile.getProperty(key, defaultValue);
        if (savedValue == null)
            savedValue = "";
        if (applied == null)
            applied = "";
        if (!Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(key)) {
            savedValue = savedValue.trim();
            applied = applied.trim();
        }
        return presentationStatus(propertyValueStatus(row.prop, value, savedValue, applied));
    }

    /** @return true when the row's value state is still selected by its search-panel checkbox */
    private boolean isRowStatusVisible(PropertyRow row) {
        switch (rowStatus(row)) {
            case UNSAVED:
                return showUnsavedBox.isSelected();
            case UNSAVED_APPLIED:
                return showUnsavedAppliedBox.isSelected();
            case SAVED:
                return showSavedBox.isSelected();
            case SAVED_APPLIED:
            default:
                return showAppliedBox.isSelected();
        }
    }

    private void updateColor(JComponent comp, String propName, String defaultValue) {
        // List properties are colored per-item (each item field by its own state).
        ListEditor editor = listEditors.get(propName);
        if (editor != null) {
            colorListEditor(propName, defaultValue, editor);
            return;
        }

        String value = "";
        JComponent target = comp;

        if (comp instanceof JPanel && Props.DB_URL.getName().equals(propName)) {
            // The JDBC row is colored by the panel's tuple value-state model
            // (JdbcState baselines) — the URL-segment comparison is gone.
            JdbcConfigurationPanel p = jdbcPanel();
            if (p != null) {
                p.setBaselines(savedJdbcState(), appliedJdbcState());
                p.refreshColors();
            }
            Supplier<String> supplier = valueSuppliers.get(propName);
            String supplierVal = supplier != null ? supplier.get() : "";
            value = supplierVal != null ? supplierVal.trim() : "";
        }

        String savedValue = savedProfile.getProperty(propName, defaultValue);
        String applied = appliedProfile.getProperty(propName, defaultValue);

        if (savedValue == null)
            savedValue = "";
        if (applied == null)
            applied = "";
        if (!Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(propName)) {
            savedValue = savedValue.trim();
            applied = applied.trim();
        }

        if (comp instanceof JCheckBox) {
            value = String.valueOf(((JCheckBox) comp).isSelected());
        } else if (comp instanceof JComboBox) {
            JComboBox<?> comboBox = (JComboBox<?>) comp;
            // During an L&F update (updateUI) the editor is briefly NULL — guard it so
            // this cannot NPE; with no editor, `target` stays the combo itself and the
            // value falls back to the selected item.
            if (comboBox.isEditable() && comboBox.getEditor() != null) {
                // State-aware editable select: the CURRENT value is the editor
                // text (typed or picked), not the selected model item.
                target = (JComponent) comboBox.getEditor().getEditorComponent();
                value = stateAwareCombos.containsKey(comboBox)
                        ? ConfigurationUtils.propertyValueFromEditing(
                                propertyComboText(stateAwareCombos.get(comboBox).prop(),
                                        (JComboBox<String>) comboBox))
                        : String.valueOf(comboBox.getSelectedItem());
            } else {
                Object item = comboBox.getSelectedItem();
                value = item == null ? "" : item.toString();
            }
        } else if (target instanceof javax.swing.text.JTextComponent) {
            value = ((javax.swing.text.JTextComponent) target).getText().trim();
            if (!Props.NODE_DEBUG_TRACE_SEPARATOR.getName().equals(propName)) {
                savedValue = savedValue.trim();
                applied = applied.trim();
            }
        }

        Prop<?> prop = stateAwareCombos.containsKey(comp)
                ? stateAwareCombos.get(comp).prop()
                : allPropertyRows.stream()
                        .filter(row -> row.prop != null && propName.equals(row.prop.getName()))
                        .map(row -> row.prop)
                        .findFirst()
                        .orElse(null);
        ValueStatus status = presentationStatus(prop == null
                ? valueStatus(comp instanceof JCheckBox, value, savedValue, applied)
                : propertyValueStatus(prop, value, savedValue, applied));
        Color color = status.color();
        // The "Selected" blue cue (SHOW_SELECTED_COMBO_COLOR): a NON-editable
        // select must paint its CLOSED value the same blue its dropdown
        // (stateAwareItemRenderer) paints on the selected unsaved value —
        // otherwise the cue is only visible while the popup is open. It is a
        // VALUE cue, so the row label keeps the state color and only the value
        // (the combo's closed text) is recolored; editable selects and every
        // other input keep the plain state color.
        Color valueColor = color;
        if (comp instanceof JComboBox<?> comboBox && !comboBox.isEditable()) {
            valueColor = ConfigurationUtils.selectedComboColor(
                    comboBox, comboBox.getSelectedItem(), color, status != ValueStatus.UNSAVED);
        }
        String tooltip = buildValueTooltip(propName, value, defaultValue, status);
        // The state-aware select's dropdown follows the state: rebuild its
        // selectable baseline entries (saved / applied) after every
        // re-resolution so they can never disagree with the row color.
        if (comp instanceof JComboBox<?> comboBox && stateAwareCombos.containsKey(comboBox)) {
            StateAwareCombo info = stateAwareCombos.get(comboBox);
            if (info != null) {
                rebuildStateAwareComboModel((JComboBox<String>) comboBox, info.prop(), savedValue);
            }
        }

        PropertyRow row = allPropertyRows.stream()
                .filter(r -> r.prop != null && r.prop.getName().equals(propName))
                .findFirst()
                .orElse(null);
        if (row != null && row.label != null) {
            boolean isDirty;
            if (comp instanceof JCheckBox) {
                boolean savedBool = "true".equalsIgnoreCase(savedValue) || "yes".equalsIgnoreCase(savedValue)
                        || "1".equals(savedValue) || "on".equalsIgnoreCase(savedValue);
                boolean valBool = "true".equalsIgnoreCase(value);
                isDirty = (valBool != savedBool);
            } else if (comp instanceof JPanel && Props.DB_URL.getName().equals(propName)) {
                isDirty = jdbcValuesDirty();
            } else {
                isDirty = !value.equals(savedValue);
            }
            row.label.setText(isDirty ? row.labelText + " *" : row.labelText);
            // The key label shares the row's state color (the logging-profile
            // panels' label/value pattern) — same state, same call site.
            row.label.setForeground(color);
            // The label tooltip: the property key, the init value, the default
            // value, and the row's state — the same content the logging profile
            // panels' label tooltip shows (unsavedTooltip).
            row.label.setToolTipText(buildLabelTooltip(propName, defaultValue, status));
        }

        target.setForeground(valueColor);
        comp.setToolTipText(tooltip);
        if (comp instanceof JComboBox<?> comboBox && comboBox.isEditable()) {
            JComponent editorComponent = (JComponent) comboBox.getEditor().getEditorComponent();
            editorComponent.setToolTipText(tooltip);
            javax.swing.text.JTextComponent currentEditorText = findEditorText(editorComponent);
            if (currentEditorText != null) {
                currentEditorText.setForeground(color);
                currentEditorText.setToolTipText(tooltip);
                // BOLD/ITALIC cue on the collapsed (closed) editor text: the
                // BOLD marks the session-initialized value, the ITALIC marks the
                // built-in default — the same per-value rule the dropdown
                // (stateAwareItemRenderer) and the logging panels apply.
                // deriveFont(style) REPLACES the style bits, so a value that
                // loses its cue reverts to plain on every restyle; the font is
                // set only when a cue is active or a stale style must be
                // cleared — rows without a cue never touch the font at all.
                boolean isInit = sessionInit.isInitialized(loadedProfileName, propName, value);
                boolean isDefault = defaultValue != null && !defaultValue.isBlank()
                        && value != null && value.equals(defaultValue);
                int valueStyle = ConfigurationUtils.valueStateStyle(isInit, isDefault);
                if (valueStyle != 0 || currentEditorText.getFont().getStyle() != Font.PLAIN) {
                    currentEditorText.setFont(currentEditorText.getFont().deriveFont(valueStyle));
                }
            }
        } else if (comp instanceof JComboBox<?> comboBox) {
            // Non-editable combo: the closed value is painted with the combo's
            // own font (FlatLaf's paintCurrentValue copies it onto the value
            // cell), so the BOLD/ITALIC cue is applied to the combo's font —
            // the L&F default as base, so a stale style never leaks across an
            // L&F change.
            boolean isInit = sessionInit.isInitialized(loadedProfileName, propName, value);
            boolean isDefault = defaultValue != null && !defaultValue.isBlank()
                    && value != null && value.equals(defaultValue);
            int valueStyle = ConfigurationUtils.valueStateStyle(isInit, isDefault);
            if (valueStyle != 0 || comboBox.getFont().getStyle() != Font.PLAIN) {
                Font comboBase = UIManager.getFont("ComboBox.font");
                if (comboBase == null) {
                    comboBase = comboBox.getFont();
                }
                comboBox.setFont(comboBase.deriveFont(valueStyle));
            }
            if (target != comp) {
                target.setToolTipText(tooltip);
            }
        } else if (target != comp) {
            target.setToolTipText(tooltip);
        }
    }

    /**
     * Builds the value tooltip shared by the row's editor / combo (the closed
     * display) and its dropdown entries (the {@code stateAwareItemRenderer}
     * cells and their {@code ComboBoxItemToolTips} supplier): when the
     * described value matches the built-in default it lists "Default value: X",
     * when it matches the session-initialized value it lists "Init value: X"
     * (each gated by its feature flag), and always ends with the value's state
     * ("Status: ...") — the same content and order the logging profile
     * panels' {@code valueTooltip} uses. The initialized value is read from
     * the session-stable snapshot ({@link SessionValueInitialization}); the
     * default is the panel's per-property L0 default (the {@code defaultValue}
     * parameter; for dropdown entries {@link #getSafeDefault(Prop)}).
     *
     * @param propName     the property name (the key into the session snapshot)
     * @param value        the value being described (the current editor value
     *                     or one dropdown entry)
     * @param defaultValue the built-in default for this property (may be null)
     * @param status       the described value's resolved {@link ValueStatus}
     * @return the HTML tooltip string
     */
    private String buildValueTooltip(String propName, String value, String defaultValue, ValueStatus status) {
        StringBuilder sb = new StringBuilder("<html>");
        boolean first = true;
        if (ConfigurationUtils.SHOW_DEFAULT_CUE && value != null && defaultValue != null
                && !defaultValue.isBlank() && value.equals(defaultValue)) {
            sb.append("Default value: ").append(defaultValue);
            first = false;
        }
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String initValue = sessionInit.initializedValue(loadedProfileName, propName);
            if (value != null && initValue != null && !initValue.isBlank() && value.equals(initValue)) {
                if (!first)
                    sb.append("<br>");
                sb.append("Init value: ").append(initValue);
                first = false;
            }
        }
        if (status != null) {
            if (!first)
                sb.append("<br>");
            sb.append(status.tooltip());
        }
        return sb.append("</html>").toString();
    }

    /**
     * Builds the label tooltip shown on the row's key label (the property name
     * on the left): the property key, the init value, the default value, and
     * the row's state — the same content order the logging profile panels'
     * {@code unsavedTooltip} uses. Unlike the value tooltip (which is
     * conditional on the current value matching the baselines), the label
     * tooltip always lists both baselines when they exist, so the user can
     * see the reference values regardless of the current editor content.
     *
     * @param propName     the property name (the key into the session snapshot)
     * @param defaultValue the built-in default for this property (may be null)
     * @param status       the row's resolved {@link ValueStatus}
     * @return the HTML tooltip string
     */
    private String buildLabelTooltip(String propName, String defaultValue, ValueStatus status) {
        StringBuilder sb = new StringBuilder("<html>");
        sb.append(propName);
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String initValue = sessionInit.initializedValue(loadedProfileName, propName);
            if (initValue != null && !initValue.isBlank()) {
                sb.append("<br>Init value: ").append(initValue);
            }
        }
        if (ConfigurationUtils.SHOW_DEFAULT_CUE && defaultValue != null && !defaultValue.isBlank()) {
            sb.append("<br>Default value: ").append(defaultValue);
        }
        if (status != null) {
            sb.append("<br>Status: ").append(status.displayName());
        }
        return sb.append("</html>").toString();
    }

    /**
     * Recolors a list property: the row label gets the DIRTY asterisk when the
     * current item set differs from the saved one, and every item field is
     * colored by its own state (the 2×2 saved/applied matrix of
     * {@link ValueStatus}), not a single uniform color for the whole list.
     */
    private void colorListEditor(String propName, String defaultValue, ListEditor editor) {
        String savedValue = savedProfile.getProperty(propName, defaultValue);
        String applied = appliedProfile.getProperty(propName, defaultValue);
        String value = normalizeListValue(editor.getJoinedValue(), "\n");
        String savedNorm = normalizeListValue(savedValue, ";");

        PropertyRow row = allPropertyRows.stream()
                .filter(r -> r.prop != null && r.prop.getName().equals(propName))
                .findFirst()
                .orElse(null);
        if (row != null && row.label != null) {
            boolean isDirty = !value.equals(savedNorm);
            row.label.setText(isDirty ? row.labelText + " *" : row.labelText);
            // Multi-item row: the label is "saved" only when every item matches; otherwise unsaved.
            String appliedNorm = normalizeListValue(applied, ";");
            row.label.setForeground(presentationStatus(valueStatus(false, value, savedNorm, appliedNorm)).color());
        }

        // The ordered (profile-order) saved / applied item lists back the
        // per-item dropdown baselines (row i pairs with the i-th saved and
        // the i-th applied item) — a membership-only set would lose the
        // order the pairing needs.
        editor.refreshItemColors(splitList(savedValue), wizardMode ? List.of() : splitList(applied));
    }

    private void showColorLegendHelp() {
        List<HelpDialog.LegendItem> legend = new ArrayList<>();
        if (wizardMode) {
            legend.add(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                    "Differs from the accepted virtual profile. The row label has a trailing <b>*</b>."));
            legend.add(new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                    "Matches the accepted virtual profile."));
        } else {
            legend.add(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                    "Differs from the saved profile and applied baseline. The row label has a trailing <b>*</b>."));
            legend.add(new HelpDialog.LegendItem(GuiColors.getUnsavedApplied(), "Unsaved Applied",
                    "Matches the applied baseline but differs from the saved profile."));
            legend.add(new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                    "Matches the saved profile but is not yet applied."));
            legend.add(new HelpDialog.LegendItem(GuiColors.getApplied(), "Saved Applied",
                    "Matches the saved profile and applied baseline."));
        }
        if (ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR) {
            legend.add(new HelpDialog.LegendItem(GuiColors.getSelected(), "Selected",
                    "Blue marks the selected unsaved value in supported dropdowns."));
        }
        HelpDialog.showValues(this,
                wizardMode ? "Choose which row states to show. Values are compared against the accepted virtual profile."
                        : "Choose which row states to show. Values are compared against the saved profile and applied baseline.",
                legend);
    }

    private void showHelp(Prop<?> prop, String labelText) {
        showPropertyInfo(this, prop, labelText);
    }

    /**
     * Shows the same property-information dialog used by the profile editor.
     * Also used by the setup wizard so its rows share the editor's help text
     * source instead of maintaining a second set of descriptions.
     */
    public static void showPropertyInfo(Component parent, Prop<?> prop, String labelText) {
        showPropertyInfo(parent, prop.getName(), prop.getDefaultValue(), labelText);
    }

    public static void showPropertyInfo(Component parent, String propertyName, Object defaultValue,
            String labelText) {
        initHelpTexts();
        String description = helpTexts.getOrDefault(propertyName, "No detailed description available.");
        String message = "<html><body style='width: 300px'>" +
                "<h2>" + labelText + "</h2>" +
                "<p><b>Property Key:</b> " + propertyName + "</p>" +
                "<p><b>Default Value:</b> " + defaultValue + "</p>" +
                "<hr>" +
                "<p>" + description.replace("\n", "<br>") + "</p>" +
                "</body></html>";

        JOptionPane.showMessageDialog(parent, message, "Property Information", JOptionPane.INFORMATION_MESSAGE);
    }

    private void performSave() {
        if ("node-default".equals(loadedProfileName))
            return;

        JdbcConfigurationPanel jdbc = jdbcPanel();
        if (jdbc != null && jdbc.getValidationError() != null) {
            JOptionPane.showMessageDialog(this, jdbc.getValidationError(), "Invalid Database File",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        Properties propsToSave = getPropertiesFromUI();
        Path targetFile = ConfigurationUtils.resolveNodeProfilePath(loadedProfileName);

        try {
            ConfigurationUtils.savePropertiesPreservingFormat(targetFile, propsToSave, propertyComponents.keySet());
            // After saving, update savedProfile to reflect the new saved state
            savedProfile.setProperties(propsToSave);
            editorProfile.setProperties(copyProperties(propsToSave));
            updateDirtyStatus();
            refreshUIColors();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Error saving properties: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Canonical comparison form of a list value (order-insensitive, de-duplicated):
     * items joined by ';'. The parse is robust to every list delimiter (comma,
     * semicolon, newline) — the {@code delimiter} argument is kept for signature
     * compatibility and no longer controls the split.
     */
    private String normalizeListValue(String value, String delimiter) {
        return String.join(";", listItems(value));
    }

    /**
     * The list properties whose on-disk value is a comma-separated list (the Jetty
     * DoS IP whitelists, Jetty's format). Every other list property is
     * semicolon-separated (the {@code getStringList} format).
     */
    private static boolean isCommaListProperty(String propName) {
        return Props.JETTY_API_DOS_FILTER_IP_WHITELIST.getName().equals(propName)
                || Props.JETTY_P2P_DOS_FILTER_IP_WHITELIST.getName().equals(propName);
    }

    /**
     * Parses a list value into trimmed, de-duplicated, sorted items. Robust to any
     * of the list delimiters (comma, semicolon, newline), so the same items compare
     * equal regardless of which delimiter stored or edits them.
     */
    private static List<String> listItems(String value) {
        if (value == null || value.isEmpty()) {
            return new ArrayList<>();
        }
        return Arrays.stream(value.split("[,;\\n]"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .sorted()
                .collect(Collectors.toList());
    }

    /**
     * Ordered parse of a list value into its items (trimmed, non-empty), preserving
     * the stored order and duplicates — used to populate the per-item editor fields
     * so they read exactly as saved. Robust to any list delimiter (comma, semicolon,
     * newline). Unlike {@link #listItems} it does not sort or de-duplicate.
     */
    private static List<String> splitList(String value) {
        if (value == null || value.isEmpty()) {
            return new ArrayList<>();
        }
        return Arrays.stream(value.split("[,;\\n]"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
    }

    /**
     * Serialized form of a list value for SAVING: items joined by the property's
     * on-disk delimiter (',' for the Jetty DoS whitelists, ';' otherwise), so the
     * stored value keeps the exact format the runtime (Jetty / getStringList) expects.
     */
    private String serializeListValue(String value, String propName) {
        return String.join(isCommaListProperty(propName) ? "," : ";", listItems(value));
    }

    private static synchronized void initHelpTexts() {
        if (helpTextsInitialized) {
            return;
        }
        // API
        helpTexts.put(Props.API_SERVER.getName(),
                "Enables the HTTP API server. Required for wallets and local tools to communicate with the node.");

        helpTexts.put(Props.API_PORT.getName(),
                "The TCP port number on which the API server listens for incoming HTTP/HTTPS requests."
                        + "<br>Ensure this port is not blocked by firewalls if you intend to access the node from other devices.");

        helpTexts.put(Props.API_LISTEN.getName(),
                "The API listener binds to a single interface IP address or hostname. "
                        + "Multiple interfaces are not supported."
                        + "<br><br><b>Examples:</b>"
                        + "<ul>"
                        + "<li>0.0.0.0: Listen on all IPv4 interfaces.</li>"
                        + "<li>::: Listen on all IPv6 interfaces.</li>"
                        + "<li>127.0.0.1: Listen on local IPv4 loopback only.</li>"
                        + "<li>::1: Listen on local IPv6 loopback only.</li>"
                        + "<li>localhost: Listen on local loopback (resolves to IP).</li>"
                        + "</ul>");

        helpTexts.put(Props.API_ALLOWED.getName(),
                "List of allowed IP addresses, hostnames, or subnets to access the API."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file."
                        + "<br><br><b>Examples:</b>"
                        + "<ul>"
                        + "<li>*: Allows all IP addresses. <b>Warning:</b> Use with caution on public nodes.</li>"
                        + "<li>127.0.0.1: A specific IPv4 address.</li>"
                        + "<li>localhost: The local machine.</li>"
                        + "<li>[::1]: The IPv6 loopback address.</li>"
                        + "<li>192.168.1.0/24: An IPv4 subnet in CIDR notation.</li>"
                        + "</ul>");

        helpTexts.put(Props.API_ADMIN_KEY_LIST.getName(),
                "List of passwords (API Keys) required to authorize administrative API operations."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>These keys are required for the following sensitive actions:"
                        + "<ul>"
                        + "<li><b>Full Reset</b>: Resets the node and forces a resync.</li>"
                        + "<li><b>Backup Database</b>: Dumps the database to a file.</li>"
                        + "<li><b>Clear Unconfirmed Transactions</b>: Prunes unconfirmed transactions.</li>"
                        + "<li><b>Pop Off</b>: Removes recent blocks from the database.</li>"
                        + "<li><b>Get State (Extended)</b>: Retrieves extended blockchain info (with counts).</li>"
                        + "</ul>"
                        + "<b>Security Note:</b> If this field is left empty, administrative API functions are completely disabled.");

        helpTexts.put(Props.API_SSL.getName(),
                "Enables SSL (HTTPS) for the API server."
                        + "<br><br><b>To enable SSL, you have two options:</b>"
                        + "<br><br><b>1. Manual Keystore (e.g., JKS or PKCS12):</b>"
                        + "<ul>"
                        + "<li>Set this property to true.</li>"
                        + "<li>Set SSL KeyStore Path to the path of your keystore file.</li>"
                        + "<li>Set SSL KeyStore Password to the password for your keystore.</li>"
                        + "</ul>"
                        + "<b>2. Automatic Conversion from Let's Encrypt (PEM):</b>"
                        + "<ul>"
                        + "<li>Set this property to true.</li>"
                        + "<li>Set SSL LetsEncrypt Path to the directory containing your privkey.pem and fullchain.pem files (e.g., /etc/letsencrypt/live/your.domain.com).</li>"
                        + "<li>Set SSL KeyStore Path to the desired location for the auto-generated PKCS12 keystore file (e.g., conf/keystore.p12).</li>"
                        + "<li>Set SSL KeyStore Password to a password for the new keystore. The node will create and manage this file.</li>"
                        + "</ul>"
                        + "After enabling, the API will be accessible via https:// on the configured API port.");

        helpTexts.put(Props.API_DOC_MODE.getName(),
                "Controls the built-in API documentation."
                        + "<br><br><b>Available Modes:</b>"
                        + "<ul>"
                        + "<li>modern: Enables the new, interactive Swagger UI documentation. Recommended for better experience.</li>"
                        + "<li>legacy: Enables the old, servlet-based documentation. Use this if you have compatibility issues with the modern UI.</li>"
                        + "<li>off: Disables the API documentation completely.</li>"
                        + "</ul>");

        helpTexts.put(Props.API_UI_DIR.getName(),
                "Specifies the local directory containing the static web files (HTML, JS, CSS) for the node's user interface (e.g., Phoenix Wallet)."
                        + "<br>These files are served at the root URL (e.g. http://localhost:8125/)."
                        + "<br>If left empty, no UI will be served from the root path.");

        helpTexts.put(Props.API_WEBSOCKET_ENABLE.getName(),
                "Enables the WebSocket server for real-time event notifications."
                        + "<br><br><b>Why enable it?</b>"
                        + "<br>WebSockets allow applications (wallets, explorers) to receive immediate updates without inefficient polling."
                        + "<br><br><b>If Enabled:</b>"
                        + "<br>The node pushes events (e.g., new blocks, transactions, balance changes) to connected clients instantly."
                        + "<br><br><b>If Disabled:</b>"
                        + "<br>Applications must repeatedly request data (poll) to detect changes, resulting in higher latency and load.");

        helpTexts.put(Props.API_WEBSOCKET_PORT.getName(),
                "The TCP port dedicated to the WebSocket server."
                        + "<br>This port is separate from the main HTTP API port and is used for real-time event streams."
                        + "<br><br><b>Details:</b>"
                        + "<ul>"
                        + "<li><b>Function:</b> Clients connect here to receive push notifications (blocks, transactions).</li>"
                        + "<li><b>Single Port:</b> Only one port can be configured.</li>"
                        + "<li><b>Firewall:</b> Must be open/forwarded for external access.</li>"
                        + "</ul>");

        helpTexts.put(Props.API_WEBSOCKET_HEARTBEAT_INTERVAL.getName(),
                "The interval in seconds for WebSocket heartbeat messages."
                        + "<br>This setting controls how often the server sends a 'ping' or heartbeat message to connected clients."
                        + "<br><br><b>Details:</b>"
                        + "<ul>"
                        + "<li><b>Unit:</b> Seconds.</li>"
                        + "<li><b>Purpose:</b> Keeps the connection alive through proxies, load balancers, and firewalls that might drop idle connections.</li>"
                        + "<li><b>Role:</b> Ensures both server and client know the connection is still active.</li>"
                        + "</ul>");

        helpTexts.put(Props.API_ALLOWED_ORIGINS.getName(),
                "Configures Cross-Origin Resource Sharing (CORS) allowed origins."
                        + "<br>This setting determines which websites are allowed to access the node's API from a browser."
                        + "<br><br><b>Details:</b>"
                        + "<ul>"
                        + "<li><b>Purpose:</b> Allows web applications (like wallets) hosted on other domains to interact with this node.</li>"
                        + "<li><b>Role:</b> Acts as a security filter for browser-based API requests.</li>"
                        + "</ul>"
                        + "<b>Configuration Options:</b>"
                        + "<ul>"
                        + "<li>*: <b>Wildcard</b>. Allows access from <b>any</b> website. Recommended for public nodes.</li>"
                        + "<li><b>Specific Origin</b>: e.g., https://wallet.signum.network. Restricts access to a specific domain.</li>"
                        + "<li><b>List</b>: Multiple origins can be specified. In this field, you can list entries on new lines, or on a single line separated by semicolons (;).</li>"
                        + "</ul>"
                        + "The configuration is stored as a single semicolon-separated list in the node.properties file.");

        helpTexts.put(Props.API_ACCEPT_SURPLUS_PARAMS.getName(),
                "Controls how the API server handles requests containing unexpected or surplus parameters."
                        + "<br><br><b>If false (default and recommended):</b>"
                        + "<br>The server strictly validates all parameters. If a request includes a parameter not defined for that API call, the request is rejected with an 'incorrect parameter' error. This is the most secure setting."
                        + "<br><br><b>If true:</b>"
                        + "<br>The server will ignore any unknown parameters and process the request using only the recognized ones."
                        + "<br>This may be required for compatibility with older or poorly-written clients that send extra data."
                        + "<br><br><b>Security Note:</b> It is recommended to keep this disabled (false) unless explicitly needed.");

        helpTexts.put(Props.API_SERVER_ENFORCE_POST.getName(),
                "Controls whether the API server enforces the use of HTTP POST method for sensitive or state-changing requests."
                        + "<br><br><b>Why is this important?</b>"
                        + "<ul>"
                        + "<li><b>Security:</b> GET requests include parameters in the URL, which are often logged in server/proxy logs and browser history. This risks exposing sensitive data (like secret phrases). POST requests send data in the request body, which is not logged by default.</li>"
                        + "<li><b>Best Practice:</b> HTTP standards dictate that GET should be used for retrieving data, while POST should be used for actions that modify state (e.g., sending transactions).</li>"
                        + "</ul>"
                        + "<b>Configuration:</b>"
                        + "<ul>"
                        + "<li>true (Recommended): Enforces POST for state-changing API calls. GET requests for these calls will be rejected.</li>"
                        + "<li>false: Allows both GET and POST. <b>Warning:</b> Less secure. Use only for testing or legacy compatibility.</li>"
                        + "</ul>");

        helpTexts.put(Props.API_SERVER_IDLE_TIMEOUT.getName(),
                "The maximum time in milliseconds that an HTTP API connection can remain idle before the server closes it."
                        + "<br><br><b>Details:</b>"
                        + "<ul>"
                        + "<li><b>Unit:</b> Milliseconds.</li>"
                        + "<li><b>Purpose:</b> Frees up server resources by closing inactive connections.</li>"
                        + "<li><b>Impact:</b> Higher values allow for slower clients or long-polling, but consume more resources. Lower values save resources but might disconnect slow clients.</li>"
                        + "</ul>");

        helpTexts.put(Props.API_SSL_KEY_STORE_PATH.getName(),
                "The path to your SSL keystore file (e.g., a .jks or .p12 file)."
                        + "<br>Required if SSL is enabled.");

        helpTexts.put(Props.API_SSL_KEY_STORE_PASSWORD.getName(),
                "The password for your SSL keystore file."
                        + "<br>Required if SSL is enabled.");

        helpTexts.put(Props.API_SSL_LETSENCRYPT_PATH.getName(),
                "The path to your Let's Encrypt live directory (e.g., /etc/letsencrypt/live/your.domain.com)."
                        + "<br>If set, the node will automatically convert the PEM files to a PKCS12 keystore.");

        // Database
        helpTexts.put(Props.DB_URL.getName(),
                "The JDBC connection URL. Examples:"
                        + "<br>SQLite: jdbc:sqlite:file:../database/SQLite/sqlite/signum.sqlite.db"
                        + "<br>MariaDB: jdbc:mariadb://localhost:3306/signum"
                        + "<br>Postgres: jdbc:postgresql://localhost:5432/signum"
                        + "<br><br><b>Linked Database Profile:</b> the node reuses an"
                        + "<br><b>existing</b> database profile (the Profile select lists database"
                        + "<br>profiles that already exist only). Create a new database profile with"
                        + "<br>the <b>+</b> button (the engine's database-profile wizard, prefilled"
                        + "<br>with this node profile's name) and it is linked automatically; without"
                        + "<br>a single existing profile the linked mode cannot be selected."
                        + "<br><b>Custom db.URL:</b> the node keeps its own (dedicated) database URL /"
                        + "<br>connection settings.");

        helpTexts.put(Props.DB_USERNAME.getName(),
                "The username for the database connection. Required for MariaDB and PostgreSQL.");

        helpTexts.put(Props.DB_PASSWORD.getName(),
                "The password for the database connection. Required for MariaDB and PostgreSQL.");

        helpTexts.put(Props.DB_SKIP_CHECK.getName(),
                "If enabled, skips the database integrity check on startup."
                        + "<br><b>Warning:</b> This can speed up startup but is risky. Use only if you are sure the database is consistent.");

        helpTexts.put(Props.DB_CONNECTION_RETRY_ENABLED.getName(),
                "When the database is unavailable at startup, retry the connection (with a delay) instead of failing immediately."
                        + "<br>Useful for portable/embedded database setups where the DB engine may still be coming up.");

        helpTexts.put(Props.DB_CONNECTION_RETRY_MAX_ATTEMPTS.getName(),
                "The maximum number of database connection attempts during startup (only used when connection retry is enabled).");

        helpTexts.put(Props.DB_CONNECTION_RETRY_INTERVAL_MS.getName(),
                "The delay between database connection attempts at startup, in milliseconds (only used when connection retry is enabled).");

        helpTexts.put(Props.DB_INSERT_BATCH_MAX_SIZE.getName(),
                "The maximum number of rows to insert in a single database batch operation."
                        + "<br>A larger batch size can improve performance during sync but may use more memory.");

        helpTexts.put(Props.DB_CONNECTIONS.getName(),
                "The maximum number of simultaneous connections in the database connection pool.");

        helpTexts.put(Props.DB_ARCHIVAL_MODE.getName(),
                "Sets the database maintenance and history mode:<br/>"
                        + "<ul>"
                        + "<li><b>ARCHIVE:</b> Full database, no trimming or pruning. Keeps every piece of history and derived data. Uses the most disk space.</li>"
                        + "<li><b>TRIM:</b> (Default) Periodically prunes derived tables (like account balances history) to save space, but <b>keeps all blocks and transactions</b>. The node remains archival.</li>"
                        + "<li><b>PRUNE:</b> Trims derived tables AND physically deletes old blocks and transactions beyond the safe rollback limit ("
                        + Constants.MAX_ROLLBACK
                        + " blocks). ⚠️ The node becomes non-archival and cannot serve old history to peers.</li>"
                        + "</ul>");

        helpTexts.put(Props.DB_OPTIMIZE.getName(),
                "If enabled, the node performs database optimization (e.g., VACUUM for SQLite) during startup or shutdown."
                        + "<br>This helps reduce file size and improve performance but may increase startup/shutdown time.");

        helpTexts.put(Props.DB_SQLITE_JOURNAL_MODE.getName(),
                "SQLite journaling mode. WAL (Write-Ahead Logging) is recommended for performance and concurrency.");

        helpTexts.put(Props.DB_SQLITE_SYNCHRONOUS.getName(),
                "Controls the SQLite synchronization mode."
                        + "<ul>"
                        + "<li><b>NORMAL</b>: Good balance between safety and performance.</li>"
                        + "<li><b>FULL</b>: Safest but slower.</li>"
                        + "<li><b>OFF</b>: Fastest but risky (data corruption on power loss).</li>"
                        + "</ul>");

        helpTexts.put(Props.DB_SQLITE_CACHE_SIZE.getName(),
                "Memory allocated for SQLite cache."
                        + "<br><br><b>Positive Value (N):</b> Sets the number of pages."
                        + "<br>Total Cache Size = N * Page Size (default 4096 bytes)."
                        + "<br><i>Example:</i> 32768 pages * 4KB = ~128 MB."
                        + "<br><br><b>Negative Value (-N):</b> Sets the memory usage in KiB."
                        + "<br>Total Cache Size = abs(N) * 1024 bytes."
                        + "<br><i>Example:</i> -131072 (KiB) = 128 MB."
                        + "<br><br><b>Recommendation:</b> Use negative values for a definitive RAM limit.");

        helpTexts.put(Props.NODE_BLOCK_CACHE_MB.getName(),
                "The size of the in-memory cache for blocks in Megabytes."
                        + "<br>Speeds up block retrieval during syncing and API requests.");

        // P2P
        helpTexts.put(Props.P2P_PORT.getName(),
                "The TCP port used for peer-to-peer communication."
                        + "<br>This port must be open and forwarded to allow other peers to connect to your node.");

        helpTexts.put(Props.P2P_LISTEN.getName(),
                "The P2P listener binds to a single interface IP address or hostname. "
                        + "Multiple interfaces are not supported."
                        + "<br><br><b>Examples:</b>"
                        + "<ul>"
                        + "<li>0.0.0.0: Listen on all IPv4 interfaces.</li>"
                        + "<li>::: Listen on all IPv6 interfaces.</li>"
                        + "<li>127.0.0.1: Listen on local IPv4 loopback only.</li>"
                        + "<li>::1: Listen on local IPv6 loopback only.</li>"
                        + "<li>localhost: Listen on local loopback (resolves to IP).</li>"
                        + "</ul>");

        helpTexts.put(Props.P2P_UPNP.getName(),
                "Attempts to automatically configure port forwarding on your router using UPnP (Universal Plug and Play)."
                        + "<br>Recommended for home users behind a NAT router to make the node reachable from the internet."
                        + "<br>Should be disabled on servers or when port forwarding is configured manually.");

        helpTexts.put(Props.P2P_MY_PLATFORM.getName(),
                "A string identifying your node's platform to peers."
                        + "<br>Useful for network statistics."
                        + "<br>You can enter your Signum address here to be eligible for SNR (Signum Network Reward) awards.");

        helpTexts.put(Props.P2P_MY_ADDRESS.getName(),
                "The externally visible IP address or hostname of this node."
                        + "<br>This is the address that will be announced to other peers.");

        helpTexts.put(Props.P2P_SHARE_MY_ADDRESS.getName(),
                "Whether to announce this node's address to other peers."
                        + "<br>If disabled, your node will not be discoverable by others.");

        helpTexts.put(Props.P2P_BOOTSTRAP_PEERS.getName(),
                "A list of initial peers to connect to when the node starts."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file."
                        + "<br>This helps the node to quickly find other peers and join the network.");

        helpTexts.put(Props.P2P_REBROADCAST_TO.getName(),
                "A list of peers to which this node will always rebroadcast transactions."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file."
                        + "<br>Useful for ensuring transactions reach specific nodes (e.g., pools or exchanges).");

        helpTexts.put(Props.P2P_NUM_BOOTSTRAP_CONNECTIONS.getName(),
                "The number of bootstrap peers to connect to when the node starts."
                        + "<br>Increasing this may help with initial connectivity but increases startup load.");

        helpTexts.put(Props.P2P_BLACKLISTED_PEERS.getName(),
                "A list of peer addresses that are permanently banned from connecting to your node."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file.");

        helpTexts.put(Props.P2P_MAX_CONNECTIONS.getName(),
                "The maximum number of active peer connections the node will maintain."
                        + "<br>Higher values allow more connectivity but consume more resources.");

        helpTexts.put(Props.P2P_MAX_BLOCKS.getName(),
                "The maximum number of blocks to send to a peer in a single request."
                        + "<br>Controls the bandwidth usage for block synchronization.");

        helpTexts.put(Props.P2P_TIMEOUT_CONNECT_MS.getName(),
                "The timeout in milliseconds for establishing a connection to a peer.");

        helpTexts.put(Props.P2P_TIMEOUT_READ_MS.getName(),
                "The timeout in milliseconds for reading data from a peer.");

        helpTexts.put(Props.P2P_TIMEOUT_IDLE_MS.getName(),
                "The timeout in milliseconds after which an idle peer connection is closed.");

        helpTexts.put(Props.P2P_BLACKLISTING_TIME_MS.getName(),
                "The duration in milliseconds for which a peer is blacklisted after misbehavior.");

        helpTexts.put(Props.P2P_ENABLE_TX_REBROADCAST.getName(),
                "Enables the rebroadcasting of new transactions to other peers."
                        + "<br>This helps propagate transactions across the network.");

        helpTexts.put(Props.P2P_USE_PEERS_DB.getName(),
                "Whether to use the database to store and retrieve known peers."
                        + "<br>If disabled, the node will only use bootstrap peers.");

        helpTexts.put(Props.P2P_SAVE_PEERS.getName(),
                "Whether to save discovered peers to the database for future use.");

        helpTexts.put(Props.P2P_GET_MORE_PEERS.getName(),
                "Whether to request lists of known peers from connected peers."
                        + "<br>This helps discover new nodes in the network.");

        helpTexts.put(Props.P2P_GET_MORE_PEERS_THRESHOLD.getName(),
                "The threshold of known peers below which the node will actively request more peers from others.");

        helpTexts.put(Props.P2P_SEND_TO_LIMIT.getName(),
                "The maximum number of peers to which a single transaction will be broadcasted.");

        helpTexts.put(Props.P2P_MAX_UNCONFIRMED_TRANSACTIONS.getName(),
                "The maximum number of unconfirmed transactions to keep in memory."
                        + "<br>Prevents memory exhaustion during high network activity.");

        helpTexts.put(Props.P2P_MAX_PERCENTAGE_UNCONFIRMED_TRANSACTIONS_FULL_HASH_REFERENCE.getName(),
                "The maximum percentage of unconfirmed transactions in memory that can reference another unconfirmed transaction by its full hash."
                        + "<br>This is a memory management setting to prevent complex chains of unconfirmed transactions from consuming too much memory.");

        helpTexts.put(Props.P2P_MAX_UNCONFIRMED_TRANSACTIONS_RAW_SIZE_BYTES_TO_SEND.getName(),
                "The maximum total size (in bytes) of raw unconfirmed transaction data to send to a peer in a single batch."
                        + "<br>This limit helps to prevent network flooding and manage bandwidth usage.");

        // Mining
        helpTexts.put(Props.GPU_ACCELERATION.getName(),
                "Enables GPU acceleration for mining verification."
                        + "<br>This can significantly improve performance when verifying nonces.");

        helpTexts.put(Props.GPU_AUTODETECT.getName(),
                "Automatically detects available GPU devices for acceleration."
                        + "<br>If disabled, you must manually specify the platform and device indices.");

        helpTexts.put(Props.GPU_PLATFORM_IDX.getName(),
                "The index of the OpenCL platform to use for GPU acceleration."
                        + "<br>Only used if auto-detection is disabled.");

        helpTexts.put(Props.GPU_DEVICE_IDX.getName(),
                "The index of the OpenCL device to use for GPU acceleration."
                        + "<br>Only used if auto-detection is disabled.");

        helpTexts.put(Props.GPU_MEM_PERCENT.getName(),
                "The percentage of GPU memory to allocate for mining verification.");

        helpTexts.put(Props.GPU_UNVERIFIED_QUEUE.getName(),
                "The size of the queue for unverified transactions/blocks waiting for GPU processing.");

        helpTexts.put(Props.GPU_DYNAMIC_HASHES_PER_BATCH.getName(),
                "Dynamically adjusts the number of hashes processed per GPU batch based on load.");

        helpTexts.put(Props.GPU_HASHES_PER_BATCH.getName(),
                "The fixed number of hashes to process in a single GPU batch."
                        + "<br>Only used if dynamic adjustment is disabled.");

        helpTexts.put(Props.SOLO_MINING_PASSPHRASES.getName(),
                "A list of secret phrases for accounts that are solo mining on this node."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file."
                        + "<br>This allows miners to use the 'submitNonce' API without sending their secret phrase over the network."
                        + "<br><b>Security Warning:</b> Do not use on public-facing nodes or nodes accessible by others, as it stores secret phrases in the configuration file.");

        helpTexts.put(Props.REWARD_RECIPIENT_PASSPHRASES.getName(),
                "A list of passphrases for reward recipient accounts, used in pool mining."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file."
                        + "<br>Format: miner_account_id:reward_recipient_secret_phrase"
                        + "<br>This allows the node to automatically claim mining rewards on behalf of the pool miners.");

        helpTexts.put(Props.ALLOW_OTHER_SOLO_MINERS.getName(),
                "Allows other accounts (not listed in Solo Mining Passphrases) to solo mine using this node."
                        + "<br>If enabled, anyone can submit nonces to this node.");

        // System
        helpTexts.put(Props.APPLICATION.getName(),
                "The name of the application (e.g. BRS). Used for peer identification.");
        helpTexts.put(Props.VERSION.getName(),
                "The version of the node software. Used for peer identification and protocol compatibility.");

        helpTexts.put(Props.NODE_AUTOSTART.getName(),
                "When enabled, this node profile starts automatically when the application launches."
                        + "<br>Read by the boot autostart arbitration (NodeModule) at startup.");

        helpTexts.put(Props.NETWORK_NAME.getName(),
                "The name of the network this node is connected to (e.g., Signum, Testnet).");

        helpTexts.put(Props.CPU_NUM_CORES.getName(),
                "The number of CPU cores to use for processing."
                        + "<br>Set to 0 or negative to use all available cores.");

        helpTexts.put(Props.BLOCK_PROCESS_THREAD_DELAY.getName(),
                "The delay in milliseconds between block processing threads."
                        + "<br>Can be adjusted to manage CPU usage.");

        helpTexts.put(Props.MAX_INDIRECTS_PER_BLOCK.getName(),
                "The maximum number of indirect payments (e.g., from multi-out transactions) allowed per block.");

        helpTexts.put(Props.EXPERIMENTAL.getName(),
                "Enables experimental features that are not yet stable."
                        + "<br>Use with caution."
                        + "<br><br><b>Enabled Features:</b>"
                        + "<ul>"
                        + "<li><b>Time Tracking:</b> Displays <b>Total Time</b> (time since node start) and <b>Sync In Progress</b> (time spent actively syncing blocks) in the footer.</li>"
                        + "</ul>");

        helpTexts.put(Props.MEASUREMENT_ACTIVE.getName(),
                "Enables performance measurement and logging to CSV files in the 'measurement' directory.");

        helpTexts.put(Props.MEASUREMENT_DIR.getName(),
                "The directory where measurement logs are stored.");

        helpTexts.put(Props.SETTINGS_DIR.getName(),
                "The directory where application settings are stored.");

        helpTexts.put(Props.ICON_LOCATION.getName(),
                "The path to the application icon file.");

        helpTexts.put(Props.AUTO_POP_OFF_ENABLED.getName(),
                "Enables automatic block pop-off when a fork is detected."
                        + "<br>Helps the node stay on the correct chain.");

        helpTexts.put(Props.INITIAL_POP_OFF_ENABLED.getName(),
                "If enabled, the node will pop off the last block on every startup as a safety measure against "
                        + "partially committed data from an unclean shutdown. "
                        + "Disabling this saves 1 block of re-sync but is not recommended for production nodes.");

        helpTexts.put(Props.POP_OFF_SKIP_DB_CHECK.getName(),
                "If enabled, skips the database consistency check after each block is removed during a manual pop-off operation."
                        + "<br><b>Enabling this significantly speeds up large pop-offs</b> because the node won't re-calculate the entire database state for every single block removed."
                        + "<br><br><b>Warning:</b> This risks leaving the database in an inconsistent state if an error occurs during the process.");

        helpTexts.put(Props.AUTO_CONSISTENCY_RESOLVE_ENABLED.getName(),
                "Enables automatic resolution of database inconsistencies at startup.");

        helpTexts.put(Props.INDIRECT_INCOMING_SERVICE_ENABLE.getName(),
                "Enables the service to track indirect incoming payments (e.g., from multi-out transactions).");

        helpTexts.put(Props.NODE_AT_PROCESSOR_CACHE_BLOCK_COUNT.getName(),
                "The number of blocks to cache for the Automated Transaction (AT) processor."
                        + "<br>A larger cache can improve AT execution performance but uses more memory.");

        helpTexts.put(Props.NODE_SHUTDOWN_TIMEOUT.getName(),
                "The maximum time in seconds to wait for a graceful shutdown before forcing exit.");

        helpTexts.put(Props.NODE_CHECKPOINT_HEIGHT.getName(),
                "The block height of a known valid checkpoint. Used to verify chain integrity during sync."
                        + "<br>Set to -1 to disable checkpoint verification and check the entire chain from genesis.");

        helpTexts.put(Props.NODE_CHECKPOINT_HASH.getName(),
                "The hash of the checkpoint block.");

        helpTexts.put(Props.NODE_PK_CHECKS.getName(),
                "<b>Public Key Checks (Account Freeze List)</b>"
                        + "<br>This setting allows freezing specific accounts by preventing their public keys from being verified or used."
                        + "<br>This is a security measure used in conjunction with the PK_FREEZE network constant."
                        + "<br><br><b>Format:</b>"
                        + "<br>The list contains 16-character hexadecimal strings. Each string represents an Account ID encoded in Little Endian byte order."
                        + "<br><br><b>How to use:</b>"
                        + "<br>Use the <b>Magic Wand</b> icon next to this field to open the conversion tool. You can enter Account IDs or RS Addresses, and the tool will generate the correct hex code for this list."
                        + "<br><br><b>Effect:</b>"
                        + "<br>If an account ID is in this list and PK_FREEZE is active, the account cannot send transactions.");

        helpTexts.put(Props.ENABLE_AT_DEBUG_LOG.getName(),
                "Enables debug logging for Automated Transactions (ATs).");

        helpTexts.put(Props.CASH_BACK_ID.getName(),
                "The Account ID that receives a cashback for a percentage of the fees from transactions created by this node."
                        + "<br>The percentage is defined by 'Cash Back Factor'.");

        helpTexts.put(Props.CASH_BACK_FACTOR.getName(),
                "The percentage of transaction fees to return as cashback to the Cash Back ID.");

        helpTexts.put(Props.ALIAS_RENEWAL_FREQUENCY.getName(),
                "The frequency at which aliases should be renewed.");

        // Dev
        helpTexts.put(Props.DEV_OFFLINE.getName(),
                "Runs the node in offline mode, disabling P2P networking.");

        helpTexts.put(Props.DEV_TIMEWARP.getName(),
                "Enables time warping for testing purposes."
                        + "<br>Allows simulating future time.");

        helpTexts.put(Props.DEV_MOCK_MINING.getName(),
                "Enables mock mining for testing purposes."
                        + "<br>Simulates mining without actual PoC verification.");

        helpTexts.put(Props.DEV_MOCK_MINING_DEADLINE.getName(),
                "The deadline value to use for mock mining.");

        helpTexts.put(Props.NODE_TEST_UNCONFIRMED_TRANSACTIONS.getName(),
                "Developer setting to test unconfirmed transaction handling."
                        + "<br>Should not be enabled for normal operation.");

        helpTexts.put(Props.DEV_DUMP_PEERS_VERSION.getName(),
                "Dumps the versions of connected peers to the log on exit.");

        helpTexts.put(Props.NODE_DEBUG_TRACE_ENABLED.getName(),
                "Enables debug tracing for detailed logging.");

        helpTexts.put(Props.NODE_DEBUG_TRACE_QUOTE.getName(),
                "The quote character used in debug trace logs.");

        helpTexts.put(Props.NODE_DEBUG_TRACE_SEPARATOR.getName(),
                "The separator character used in debug trace logs.");

        helpTexts.put(Props.NODE_DEBUG_LOG_CONFIRMED.getName(),
                "Logs confirmed transactions for debugging.");

        helpTexts.put(Props.NODE_DEBUG_TRACE_ACCOUNTS.getName(),
                "A list of account IDs to trace in debug logs."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file.");

        helpTexts.put(Props.NODE_DEBUG_TRACE_LOG.getName(),
                "The file path for the debug trace log.");

        helpTexts.put(Props.NODE_COMMUNICATION_LOGGING_MASK.getName(),
                "A bitmask controlling which P2P communication events are logged.");

        // Jetty
        helpTexts.put(Props.JETTY_API_GZIP_FILTER.getName(),
                "Enables GZIP compression for API server responses to reduce bandwidth usage.");

        helpTexts.put(Props.JETTY_API_GZIP_FILTER_MIN_GZIP_SIZE.getName(),
                "The minimum response size (in bytes) to be eligible for GZIP compression on the API server.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER.getName(),
                "Enables the Denial of Service (DoS) filter for the API server.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_MAX_REQUEST_PER_SEC.getName(),
                "DoS Filter: Maximum number of requests allowed from a single IP per second.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_THROTTLED_REQUESTS.getName(),
                "DoS Filter: Number of requests to throttle (queue) before rejecting.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_DELAY_MS.getName(),
                "DoS Filter: Delay in milliseconds applied to throttled requests.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_MAX_WAIT_MS.getName(),
                "DoS Filter: Maximum time in milliseconds a request will wait in the throttle queue.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_MAX_REQUEST_MS.getName(),
                "DoS Filter: Maximum time in milliseconds to process a request.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_THROTTLE_MS.getName(),
                "DoS Filter: Time in milliseconds to throttle a connection after it exceeds the rate limit.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_MAX_IDLE_TRACKER_MS.getName(),
                "DoS Filter: Maximum time in milliseconds to track an idle connection.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_TRACK_SESSIONS.getName(),
                "DoS Filter: Whether to track requests by session ID instead of IP address.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_INSERT_HEADERS.getName(),
                "DoS Filter: Whether to insert headers indicating the filter status.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_REMOTE_PORT.getName(),
                "DoS Filter: Whether to also track requests by remote port.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_IP_WHITELIST.getName(),
                "DoS Filter: A list of IPs that are exempt from rate limiting."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file.");

        helpTexts.put(Props.JETTY_API_DOS_FILTER_MANAGED_ATTR.getName(),
                "DoS Filter: Whether the filter is managed by a container attribute.");

        helpTexts.put(Props.JETTY_P2P_GZIP_FILTER.getName(),
                "Enables GZIP compression for P2P server responses to reduce bandwidth usage.");

        helpTexts.put(Props.JETTY_P2P_GZIP_FILTER_MIN_GZIP_SIZE.getName(),
                "The minimum response size (in bytes) to be eligible for GZIP compression on the P2P server.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER.getName(),
                "Enables the Denial of Service (DoS) filter for the P2P server.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_MAX_REQUESTS_PER_SEC.getName(),
                "DoS Filter: Maximum number of requests allowed from a single IP per second.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_THROTTLED_REQUESTS.getName(),
                "DoS Filter: Number of requests to throttle (queue) before rejecting.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_DELAY_MS.getName(),
                "DoS Filter: Delay in milliseconds applied to throttled requests.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_MAX_WAIT_MS.getName(),
                "DoS Filter: Maximum time in milliseconds a request will wait in the throttle queue.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_MAX_REQUEST_MS.getName(),
                "DoS Filter: Maximum time in milliseconds to process a request.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_THROTTLE_MS.getName(),
                "DoS Filter: Time in milliseconds to throttle a connection after it exceeds the rate limit.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_MAX_IDLE_TRACKER_MS.getName(),
                "DoS Filter: Maximum time in milliseconds to track an idle connection.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_TRACK_SESSIONS.getName(),
                "DoS Filter: Whether to track requests by session ID instead of IP address.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_INSERT_HEADERS.getName(),
                "DoS Filter: Whether to insert headers indicating the filter status.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_REMOTE_PORT.getName(),
                "DoS Filter: Whether to also track requests by remote port.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_IP_WHITELIST.getName(),
                "DoS Filter: A list of IPs that are exempt from rate limiting."
                        + "<br>In this field, you can list entries on new lines, or on a single line separated by semicolons (;)."
                        + "<br>The configuration is stored as a single semicolon-separated list in the configuration file.");

        helpTexts.put(Props.JETTY_P2P_DOS_FILTER_MANAGED_ATTR.getName(),
                "DoS Filter: Whether the filter is managed by a container attribute.");

        // Network Constants
        String networkWarning = "<br><br><b>Warning:</b> These are network-wide constants. Changing them will cause your node to be on a different network (fork) and is not recommended unless you are creating a custom network.";
        helpTexts.put(Props.BLOCK_TIME.getName(),
                "The target time in seconds between blocks." + networkWarning);

        helpTexts.put(Props.DECIMAL_PLACES.getName(),
                "The number of decimal places for the native currency." + networkWarning);

        helpTexts.put(Props.ONE_COIN_NQT.getName(),
                "The value of one coin in the smallest unit (NQT)." + networkWarning);

        helpTexts.put(Props.GENESIS_BLOCK_ID.getName(),
                "The unique ID of the first block (genesis block) of the blockchain." + networkWarning);

        helpTexts.put(Props.GENESIS_TIMESTAMP.getName(),
                "The epoch timestamp of the genesis block." + networkWarning);

        helpTexts.put(Props.ADDRESS_PREFIX.getName(),
                "The prefix used for addresses on this network (e.g., 'S' for Signum)." + networkWarning);

        helpTexts.put(Props.VALUE_SUFIX.getName(),
                "The suffix for the native currency (e.g., 'SIGNA')." + networkWarning);

        helpTexts.put(Props.BLOCK_REWARD_START.getName(),
                "The initial block reward amount in NQT." + networkWarning);

        helpTexts.put(Props.BLOCK_REWARD_CYCLE.getName(),
                "The number of blocks in a reward reduction cycle." + networkWarning);

        helpTexts.put(Props.BLOCK_REWARD_CYCLE_PERCENTAGE.getName(),
                "The percentage by which the block reward is reduced each cycle." + networkWarning);

        helpTexts.put(Props.BLOCK_REWARD_LIMIT_HEIGHT.getName(),
                "The block height at which the block reward reduction stops." + networkWarning);

        helpTexts.put(Props.BLOCK_REWARD_LIMIT_AMOUNT.getName(),
                "The minimum block reward amount after all reductions." + networkWarning);

        helpTexts.put(Props.NETWORK_PARAMETERS.getName(),
                "The Java class that defines all network parameters." + networkWarning);

        helpTexts.put(Props.REWARD_RECIPIENT_ENABLE_BLOCK_HEIGHT.getName(),
                "The block height at which reward recipient assignment becomes active." + networkWarning);

        helpTexts.put(Props.DIGITAL_GOODS_STORE_BLOCK_HEIGHT.getName(),
                "The block height at which the Digital Goods Store becomes active." + networkWarning);

        helpTexts.put(Props.AUTOMATED_TRANSACTION_BLOCK_HEIGHT.getName(),
                "The block height at which Automated Transactions (ATs) become active." + networkWarning);

        helpTexts.put(Props.AT_FIX_BLOCK_2_BLOCK_HEIGHT.getName(),
                "The block height for the 2nd AT fix." + networkWarning);

        helpTexts.put(Props.AT_FIX_BLOCK_3_BLOCK_HEIGHT.getName(),
                "The block height for the 3rd AT fix." + networkWarning);

        helpTexts.put(Props.AT_FIX_BLOCK_4_BLOCK_HEIGHT.getName(),
                "The block height for the 4th AT fix." + networkWarning);

        helpTexts.put(Props.AT_FIX_BLOCK_5_BLOCK_HEIGHT.getName(),
                "The block height for the 5th AT fix." + networkWarning);

        helpTexts.put(Props.PRE_POC2_BLOCK_HEIGHT.getName(),
                "The block height for the pre-PoC2 fork." + networkWarning);

        helpTexts.put(Props.POC2_BLOCK_HEIGHT.getName(),
                "The block height at which PoC2 becomes active." + networkWarning);

        helpTexts.put(Props.SODIUM_BLOCK_HEIGHT.getName(),
                "The block height for the Sodium hard fork." + networkWarning);

        helpTexts.put(Props.SIGNUM_HEIGHT.getName(),
                "The block height for the Signum hard fork." + networkWarning);

        helpTexts.put(Props.POC_PLUS_HEIGHT.getName(),
                "The block height at which PoC+ (Proof of Commitment) becomes active." + networkWarning);

        helpTexts.put(Props.SPEEDWAY_HEIGHT.getName(),
                "The block height for the Speedway hard fork." + networkWarning);

        helpTexts.put(Props.SMART_TOKEN_HEIGHT.getName(),
                "The block height at which Smart Tokens become active." + networkWarning);

        helpTexts.put(Props.SMART_FEES_HEIGHT.getName(),
                "The block height at which Smart Fees become active." + networkWarning);

        helpTexts.put(Props.SMART_ATS_HEIGHT.getName(),
                "The block height for the Smart ATs hard fork." + networkWarning);

        helpTexts.put(Props.DISTRIBUTION_FIX_BLOCK_HEIGHT.getName(),
                "The block height for the asset distribution fix." + networkWarning);

        helpTexts.put(Props.PK_BLOCK_HEIGHT.getName(),
                "The block height for the first Public Key announcement enforcement." + networkWarning);

        helpTexts.put(Props.PK2_BLOCK_HEIGHT.getName(),
                "The block height for the second Public Key announcement enforcement." + networkWarning);

        helpTexts.put(Props.PK_BLOCKS_PAST.getName(),
                "The number of blocks in the past to check for public key announcements." + networkWarning);

        helpTexts.put(Props.PK_API_BLOCK.getName(),
                "The block height at which the API enforces public key announcements." + networkWarning);

        helpTexts.put(Props.SMART_ALIASES_HEIGHT.getName(),
                "The block height at which Smart Aliases become active." + networkWarning);

        helpTexts.put(Props.DEV_NEXT_FORK_BLOCK_HEIGHT.getName(),
                "The block height for the next development fork." + networkWarning);
        helpTextsInitialized = true;
    }

    static class PropertyRow {
        final Prop<?> prop;
        final String labelText;
        /** The category panel this row's parts live in (they move to the flat
            search-results list while a search is active and come back on clear). */
        final JPanel originalParent;
        /** Index of the category tab this row belongs to (-1 when untracked). */
        final int tabIndex;

        JLabel label;
        String labelConstraints;

        JComponent input;
        String inputConstraints;

        JComponent extra; // optional extra component rendered after the row's input field
        String extraConstraints;

        JButton help;
        String helpConstraints;

        JComponent validation;
        String validationConstraints;

        JSeparator separator;
        String separatorConstraints;

        // Child indices inside originalParent (saved by addPropertyRow) so the
        // row can be re-inserted contiguously at its original position.
        int labelIndex = -1;
        int inputIndex = -1;
        int extraIndex = -1;
        int helpIndex = -1;
        int validationIndex = -1;
        int separatorIndex = -1;

        PropertyRow(Prop<?> prop, String labelText, JPanel originalParent, int tabIndex) {
            this.prop = prop;
            this.labelText = labelText;
            this.originalParent = originalParent;
            this.tabIndex = tabIndex;
        }
    }

    /**
     * Per-item editor for a list-typed property: one single-line field per stored
     * item (each with a trash icon) plus an "add" row (empty field + '+'). Emptying
     * an item's field removes that item; every item is colored by its own state and
     * the row is DIRTY when the item set differs from the saved one. For SECRET
     * lists (the API admin key, the mining passphrases) the editable inputs are
     * masked password fields (the L&F's own reveal eye) and the dropdown
     * entries are masked by default, each with its own eye toggle that reveals
     * / hides that one entry before it is selected (see
     * {@link #secretListItemRenderer}).
     */
    private final class ListEditor extends JPanel {
        private final String propName;
        /**
         * True when this list's items are secrets (API admin key, mining
         * passphrases): the per-item dropdowns then mask every entry and
         * carry the per-entry eye toggle (see
         * {@link #secretListItemRenderer}).
         */
        private final boolean secretItems;
        /** The echo character the secret list inputs mask with (dots). */
        private static final char SECRET_ECHO_CHAR = '\u2022';
        /**
         * The width in px of the painted eye's hit region at the right edge
         * of each secret row — the rendered icon label sits in exactly this
         * area, and a click inside it toggles the reveal instead of
         * selecting the row (see {@link #installSecretRowHooks}).
         */
        private static final int REVEAL_EYE_HIT_WIDTH = 26;
        private final JPanel itemsPanel;
        private final JComboBox<String> addField;
        private final FlatPlusButton addButton;
        private final List<JComboBox<String>> itemFields = new ArrayList<>();
        private int inputColumnWidth;

        /**
         * The row's "?" info button: it sits INSIDE the FIRST item row, right
         * of that row's trash icon (the uniform {@code INPUT_ACTION_GAP}),
         * instead of a separate help column — so it always shares the first
         * item row's line and alignment. The help action is registered by
         * the host row builder ({@link #helpAction}).
         */
        private final HelpButton helpBtn = new HelpButton();
        private Runnable helpAction;

        /**
         * The fixed width of the row's icon columns (the trash icons and the
         * add row's "+" share the SAME column, so every input field and every
         * icon lines up in columns across the item rows and the add row).
         */
        private final int iconColumnWidth;

        /** The item baselines feeding the per-item (and add-row) dropdowns —
         *  rebuilt on every recolor by {@link #refreshItemColors}. Ordered
         *  LISTS in profile order: an item row's dropdown offers the saved /
         *  applied items at THAT row's position (row i ↔ the i-th saved and
         *  i-th applied item) — never the whole lists. */
        private final List<String> savedItems = new ArrayList<>();
        private final List<String> appliedItems = new ArrayList<>();

        /** Invoked on every structural change (add/remove) and item edit. */
        private Runnable onChange;

        ListEditor(String propName, boolean secretItems) {
            super(new BorderLayout());
            this.propName = propName;
            this.secretItems = secretItems;
            setOpaque(false);

            // The "?" info button of the whole list row (it is added to the
            // FIRST item row, right of that row's trash icon).
            helpBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            helpBtn.setToolTipText("Click for more info");
            helpBtn.addActionListener(e -> {
                if (helpAction != null) {
                    helpAction.run();
                }
            });
            // The trash / plus action columns are fixed-width and shared by
            // every row. Their width includes the uniform input-to-action gap
            // plus the wider icon, so both icons line up without expanding
            // the input column when the first row also carries the help icon.
            // The prototypes mirror the REAL (flat, borderless) row buttons:
            // a trash icon with no margin and no border plus the flat "+",
            // so the measured width is exactly the glyphs' own width (the
            // icon column stays as narrow as the icons are).
            JButton trashProto = new FlatIconButton();
            trashProto.setIcon(IconFontCache.buildIcon(FontAwesome.TRASH,
                    GuiConstants.getHelpIconSize(), GuiColors.getContrastRed()));
            FlatPlusButton plusProto = new FlatPlusButton();
            iconColumnWidth = Math.max(trashProto.getPreferredSize().width,
                    Math.max(plusProto.getPreferredSize().width, helpBtn.getPreferredSize().width));
            int actionColumnWidth = iconColumnWidth + ConfigurationUtils.INPUT_ACTION_GAP;

            // All item and add-row controls share this one grid, so layout
            // rounding cannot move the plus away from the trash column.
            itemsPanel = new JPanel(new MigLayout("insets 0, fillx",
                    "[grow][" + actionColumnWidth + "px, grow 0]["
                            + actionColumnWidth + "px, grow 0]", "[]"));
            itemsPanel.setOpaque(false);
            add(itemsPanel, BorderLayout.CENTER);

            // The add row: the same editable, state-styled input as the item
            // rows (no plain text box) and a flat "+" that reads exactly like
            // the node-profile toolbar's "create a new profile" button (the
            // thin plus glyph + the rounded rollover highlight of
            // NodePanel#NewProfileButton).
            addField = new JComboBox<>(new String[0]);
            addField.setEditable(true);
            if (secretItems) {
                addField.setEditor(secretComboEditor());
            }
            addField.setPrototypeDisplayValue("Prototype");
            // same input styling (font / border / left margin) as the regular selects
            ConfigurationUtils.styleComboEditor(addField);
            if (secretItems) {
                reserveRevealButtonSpace(addField);
            }
            refreshInputWidths();
            // the baseline entries of the dropdown carry the same per-item
            // state coloring as the item rows' dropdowns (masked + per-entry
            // eye toggle for the secret lists)
            addField.setRenderer(secretItems ? secretListItemRenderer(addField)
                    : listItemRenderer());
            addField.setToolTipText("Type an item, then press '+' (or Enter) to add it");

            addButton = new FlatPlusButton();
            addButton.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addButton.setToolTipText("Add item");

            addButton.addActionListener(e -> addItem(stateAwareComboText(addField)));
            installAddEnterAction();
            rebuildItems();
        }

        private void installAddEnterAction() {
            javax.swing.text.JTextComponent addEditorText =
                    findEditorText((JComponent) addField.getEditor().getEditorComponent());
            if (addEditorText instanceof javax.swing.JTextField textField) {
                String enterAction = "addListItem";
                textField.getInputMap().put(javax.swing.KeyStroke.getKeyStroke("ENTER"), enterAction);
                textField.getActionMap().put(enterAction, new javax.swing.AbstractAction() {
                    @Override
                    public void actionPerformed(java.awt.event.ActionEvent e) {
                        addItem(stateAwareComboText(addField));
                    }
                });
            }
        }

        /** The current items (trimmed, non-empty), in display order. */
        List<String> getItems() {
            return itemFields.stream()
                    .map(NodeConfigurationPanel::stateAwareComboText)
                    .filter(s -> !s.isEmpty())
                    .toList();
        }

        /** Newline-joined form (a neutral separator; {@link #serializeListValue} re-normalizes). */
        String getJoinedValue() {
            return String.join("\n", getItems());
        }

        /** Bulk-load items (e.g. on profile load). Does not fire the change hook. */
        void setItems(List<String> values) {
            isProgrammaticChange = true;
            try {
                itemFields.clear();
                for (String v : values) {
                    itemFields.add(makeItemCombo(v));
                }
                rebuildItems();
            } finally {
                isProgrammaticChange = false;
            }
        }

        /** Append an item (from the "add" row or the PK-conversion dialog). No-op if empty. */
        void addItem(String raw) {
            String value = raw == null ? "" : raw.trim();
            if (value.isEmpty()) {
                return;
            }
            // Prevent duplicates: if the value already exists in the list, don't add it again.
            for (JComboBox<String> existing : itemFields) {
                if (value.equals(stateAwareComboText(existing))) {
                    JOptionPane.showMessageDialog(this,
                            "Item \"" + value + "\" already exists in the list.",
                            "Duplicate Item", JOptionPane.WARNING_MESSAGE);
                    addField.getEditor().setItem("");
                    return;
                }
            }
            isProgrammaticChange = true;
            try {
                itemFields.add(makeItemCombo(value));
                rebuildItems();
                addField.getEditor().setItem("");
            } finally {
                isProgrammaticChange = false;
            }
            fireChange();
        }

        /** Remove one item row. No-op if the field is not in the list. */
        void removeItem(JComboBox<String> field) {
            if (!itemFields.remove(field)) {
                return;
            }
            isProgrammaticChange = true;
            try {
                rebuildItems();
            } finally {
                isProgrammaticChange = false;
            }
            fireChange();
        }

        /** Recolors every item by its own state (the 2×2 saved/applied matrix)
         *  and rebuilds the per-item (and add-row) dropdown baselines. */
        void refreshItemColors(List<String> saved, List<String> applied) {
            this.savedItems.clear();
            this.savedItems.addAll(saved);
            this.appliedItems.clear();
            this.appliedItems.addAll(applied);
            isProgrammaticChange = true;
            try {
                for (JComboBox<String> combo : itemFields) {
                    rebuildItemComboModel(combo);
                    ValueStatus status = statusOf(stateAwareComboText(combo));
                    combo.setToolTipText(status.tooltip());
                    javax.swing.text.JTextComponent text =
                            findEditorText((JComponent) combo.getEditor().getEditorComponent());
                    if (text != null) {
                        text.setForeground(status.color());
                        text.setToolTipText(status.tooltip());
                    }
                }
                rebuildAddComboModel();
            } finally {
                isProgrammaticChange = false;
            }
        }

        /** The 2×2 membership state of one item line against the saved / applied sets. */
        private ValueStatus statusOf(String line) {
            if (line.isEmpty()) {
                return presentationStatus(ValueStatus.SAVED_APPLIED);
            }
            boolean inSaved = savedItems.contains(line);
            boolean inApplied = appliedItems.contains(line);
            if (inSaved && inApplied) {
                return presentationStatus(ValueStatus.SAVED_APPLIED);
            }
            if (inSaved) {
                return ValueStatus.SAVED;
            }
            if (inApplied) {
                return presentationStatus(ValueStatus.UNSAVED_APPLIED);
            }
            return ValueStatus.UNSAVED;
        }

        /**
         * One item row's EDITABLE combo: the editor text is the item's current
         * value (styled exactly like every other value input) and the dropdown
         * offers the item's OWN baseline values (the saved / applied items at
         * this row's position, colored by their state) so an edited item can
         * be reverted by selecting its baseline back.
         */
        private JComboBox<String> makeItemCombo(String value) {
            JComboBox<String> combo = new JComboBox<>(new String[0]);
            combo.setEditable(true);
            if (secretItems) {
                combo.setEditor(secretComboEditor());
            }
            combo.setPrototypeDisplayValue("Prototype");
            combo.getEditor().setItem(value);
            JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
            // same input styling (font / border / left margin) as the regular selects
            ConfigurationUtils.styleComboEditor(combo);
            if (secretItems) {
                reserveRevealButtonSpace(combo);
            }
            combo.setRenderer(secretItems ? secretListItemRenderer(combo)
                    : listItemRenderer());
            // The editor text IS the value — track its changes through a
            // DocumentListener (the L&F alone is not reliable, the same quirk
            // as the state-aware value combos — see createStateAwareValueCombo).
            javax.swing.text.JTextComponent editorText = findEditorText(editorComponent);
            if (editorText != null) {
                editorText.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                    public void insertUpdate(javax.swing.event.DocumentEvent e) {
                        onItemComboChange(combo);
                    }

                    public void removeUpdate(javax.swing.event.DocumentEvent e) {
                        onItemComboChange(combo);
                    }

                    public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    }
                });
            }
            combo.addActionListener(e -> {
                if (isProgrammaticChange) {
                    return;
                }
                fireChange();
            });
            rebuildItemComboModel(combo);
            setInputWidth(combo);
            return combo;
        }

        private void refreshInputWidths() {
            JComboBox<String> prototype = new JComboBox<>(new String[0]);
            prototype.setEditable(true);
            prototype.setPrototypeDisplayValue("Prototype");
            ConfigurationUtils.styleComboEditor(prototype);
            inputColumnWidth = prototype.getPreferredSize().width;
            setInputWidth(addField);
            itemFields.forEach(this::setInputWidth);
        }

        private void setInputWidth(JComboBox<String> combo) {
            java.awt.Dimension preferred = combo.getPreferredSize();
            java.awt.Dimension minimum = combo.getMinimumSize();
            combo.setPreferredSize(new java.awt.Dimension(inputColumnWidth, preferred.height));
            combo.setMinimumSize(new java.awt.Dimension(inputColumnWidth, minimum.height));
        }

        /**
         * Rebuilds one item combo's dropdown: the item's current value (when
         * non-empty) plus the item's OWN baseline values — the saved item
         * and the applied item the profiles list at this row's position
         * (each kept when it differs from the current one, so an edited
         * item can be reverted by selecting its baseline back).
         */
        private void rebuildItemComboModel(JComboBox<String> combo) {
            if (rebuildingCombos.contains(combo)) {
                return;
            }
            rebuildingCombos.add(combo);
            try {
                String current = stateAwareComboText(combo);
                LinkedHashSet<String> items = new LinkedHashSet<>();
                if (!current.isEmpty()) {
                    items.add(current);
                }
                // ONLY this row's own baseline values: the saved and the
                // applied item listed at this row's POSITION in the profiles
                // (row i ↔ the i-th saved / applied item) — the other rows'
                // items are not this row's baseline (they used to pollute
                // every dropdown with the whole lists).
                int position = itemFields.indexOf(combo);
                addOwnBaseline(items, position, savedItems, current);
                addOwnBaseline(items, position, appliedItems, current);
                // Flagged like the value combos' rebuild: the swap and the
                // restore below touch the editor text, and their document
                // events must not fire the item's change handler (a spurious
                // "cleared input" would delete the row — see
                // rebuildStateAwareComboModel).
                boolean prevFlag = isProgrammaticChange;
                isProgrammaticChange = true;
                try {
                    // Keep the (typed) current value as the editor item before
                    // swapping the model; when it is not among the entries the
                    // selection drops (the editor text stays as typed).
                    String typed = combo.getEditor().getItem() instanceof String s ? s : "";
                    if (!typed.isEmpty()) {
                        combo.setSelectedItem(typed);
                    } else {
                        combo.setSelectedIndex(-1);
                    }
                    combo.setModel(new DefaultComboBoxModel<>(items.toArray(new String[0])));
                    // The model swap makes the L&F reconfigure the editor to
                    // the new model's first entry (a model change selects
                    // index 0) — restore the typed text the swap clobbered.
                    if (!typed.equals(stateAwareComboText(combo))) {
                        combo.getEditor().setItem(typed);
                    }
                } finally {
                    isProgrammaticChange = prevFlag;
                }
            } finally {
                rebuildingCombos.remove(combo);
            }
        }

        /**
         * Adds the row's own baseline at one position (the i-th saved /
         * applied item) when it exists and differs from the current value.
         */
        private void addOwnBaseline(LinkedHashSet<String> items, int position, List<String> baselines, String current) {
            if (position >= 0 && position < baselines.size() && !baselines.get(position).equals(current)) {
                items.add(baselines.get(position));
            }
        }

        /**
         * The add row's dropdown: the baseline items (the saved / applied
         * sets) — a removed item can be re-added by selecting it instead of
         * retyping it.
         */
        private void rebuildAddComboModel() {
            if (rebuildingCombos.contains(addField)) {
                return;
            }
            rebuildingCombos.add(addField);
            try {
                LinkedHashSet<String> items = new LinkedHashSet<>();
                items.addAll(savedItems);
                items.addAll(appliedItems);
                // Flagged like the value combos' rebuild: the swap and the
                // restore below touch the editor text, and their events must
                // not fire the add-row's action (would ADD the clobbered text).
                boolean prevFlag = isProgrammaticChange;
                isProgrammaticChange = true;
                try {
                    // Keep the (typed) text before the swap — the L&F
                    // reconfigures the editor on every model change (would
                    // overwrite the text).
                    String typed = addField.getEditor().getItem() instanceof String s ? s : "";
                    addField.setModel(new DefaultComboBoxModel<>(items.toArray(new String[0])));
                    // The model swap makes the L&F reconfigure the editor to
                    // the new model's first entry (a model change selects
                    // index 0) — restore the typed text the swap clobbered.
                    // If the typed text was empty, ensure the field stays
                    // empty and no item is selected (the add field should
                    // start clean, not pre-filled with the first entry).
                    if (!typed.isEmpty()) {
                        addField.setSelectedItem(typed);
                    } else {
                        addField.setSelectedIndex(-1);
                        addField.getEditor().setItem("");
                    }
                } finally {
                    isProgrammaticChange = prevFlag;
                }
            } finally {
                rebuildingCombos.remove(addField);
            }
        }

        /**
         * The per-item dropdown renderer (shared by the item rows' and the
         * add row's combos): EVERY entry is colored by the state of its OWN
         * value — the same 2×2 membership state ({@link #statusOf}) the item
         * editor text uses, so the two can never disagree: in both sets
         * applied (green), in the saved set only saved (yellow), in the
         * applied set only unsaved-applied (gray), in neither unsaved (normal
         * text color).
         */
        private DefaultListCellRenderer listItemRenderer() {
            return new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                        boolean isSelected, boolean cellHasFocus) {
                    if (list != null && index >= 0) {
                        ComboBoxItemToolTips.install(list, item -> item instanceof String text
                                ? statusOf(text).tooltip()
                                : null);
                    }
                    Component c = super.getListCellRendererComponent(
                            list == null ? RENDERER_FALLBACK_LIST : list, value, index,
                            isSelected, cellHasFocus);
                    if (value instanceof String s) {
                        ValueStatus status = statusOf(s);
                        c.setForeground(status.color());
                        ((JComponent) c).setToolTipText(status.tooltip());
                    }
                    return c;
                }
            };
        }

        /**
         * The per-item dropdown renderer for SECRET list editors (the API
         * admin key, the mining passphrases): every entry is MASKED (one
         * echo dot per character) by default, and each row carries its own
         * flat eye icon at its right that reveals / hides THAT ONE entry —
         * the user can read and compare the stored values and pick one, all
         * before selecting anything and WITHOUT the dropdown closing.
         *
         * <p>JDK 25's {@link JList} PAINTS its renderer cells instead of
         * hosting them as child components, so the eye is a painted icon,
         * not an interactive component: the list-level hook (see
         * {@link #installSecretRowHooks}) hit-tests the icon's area and
         * handles clicks there — the eye toggles only the reveal (no row
         * selection, no popup close), while clicking the ROW itself
         * selects the entry as usual. On selection the owning combo's
         * editor mirrors the entry's revealed state at that moment: an
         * entry selected while revealed stays readable, one selected while
         * masked stays hidden (see {@link #syncEditorRevealWithSelection}).
         * Revealing is per entry and is dropped when the popup closes, so
         * a reopened dropdown is masked again.
         */
        private ListCellRenderer<Object> secretListItemRenderer(final JComboBox<String> owner) {
            // The entries revealed in THIS dropdown's rows (per value).
            // Cleared when the popup closes, so a reopened dropdown is
            // masked again.
            final Set<String> revealed = new LinkedHashSet<>();
            final boolean[] hooksInstalled = { false };
            return (list, value, index, isSelected, cellHasFocus) -> {
                if (list != null && index >= 0) {
                    ComboBoxItemToolTips.install(list, item -> item instanceof String text
                            ? statusOf(text).tooltip()
                            : null);
                    // Install the hooks once, on the first render from the
                    // LIVE list (the popup is the list's ancestor;
                    // JComboBox has no public accessor to it).
                    if (!hooksInstalled[0]) {
                        installSecretRowHooks(list, owner, revealed, hooksInstalled);
                    }
                }
                String text = value instanceof String s ? s : String.valueOf(value);
                boolean revealedNow = value instanceof String && revealed.contains(text);
                JPanel cell = new JPanel(new BorderLayout());
                cell.setOpaque(true);
                if (list != null) {
                    cell.setBackground(isSelected
                            ? list.getSelectionBackground()
                            : list.getBackground());
                }
                JLabel label = new JLabel(revealedNow ? text : maskSecret(text));
                label.setBorder(new EmptyBorder(0, 2, 0, 0));
                if (value instanceof String s) {
                    ValueStatus status = statusOf(s);
                    label.setForeground(status.color());
                    label.setToolTipText(status.tooltip());
                }
                cell.add(label, BorderLayout.CENTER);
                // The eye icon at the row's right edge: painted, not a
                // button (the list's hit-tested hook handles its clicks —
                // see installSecretRowHooks and the method javadoc).
                JLabel eye = new JLabel();
                eye.setBorder(new EmptyBorder(0, 2, 0, 6));
                applyRevealEyeState(eye, revealedNow);
                cell.add(eye, BorderLayout.EAST);
                return cell;
            };
        }

        /**
         * The list-level input hook for the secret rows' painted eyes.
         * JDK 25's JList paints the renderer's cells instead of hosting
         * them as child components, so EVERY click on a row — the eye
         * included — is received by the LIST itself. This hook wraps the
         * list's existing (UI-installed) mouse listeners so it runs FIRST:
         * a click inside the eye icon's area toggles the reveal of that
         * one entry only (no row selection, no popup close), while every
         * other click is delegated to the original handler unchanged
         * (normal row selection). It also records the revealed state of
         * the entry selected while the popup is open: when the popup
         * closes, the owning combo's editor mirrors it.
         */
        private void installSecretRowHooks(final JList<?> list, final JComboBox<String> owner,
                                           final Set<String> revealed, final boolean[] hooksInstalled) {
            // Shared per-list state, on the list itself, so the row mouse
            // hook and the popup close hook always agree on one instance
            // even if the renderer (re)installs while the popup is not yet
            // attached.
            list.putClientProperty("secretRowRevealed", revealed);
            list.putClientProperty("secretRowOwner", owner);
            if (list.getClientProperty("secretRowSelChanged") == null) {
                list.putClientProperty("secretRowSelChanged", new boolean[] { false });
                list.putClientProperty("secretRowSelRevealed", new boolean[] { false });
            }
            // The mouse hook wraps the list's UI listener exactly once.
            if (!Boolean.TRUE.equals(list.getClientProperty("secretRowMouseHook"))
                    && list.getMouseListeners().length > 0) {
                list.putClientProperty("secretRowMouseHook", Boolean.TRUE);
                MouseListener[] originals = list.getMouseListeners();
                for (MouseListener original : originals) {
                    list.removeMouseListener(original);
                }
                // A single hook wraps every original listener: an eye click
                // toggles the reveal once and skips them all, while any other
                // click is delegated to all of them (normal row selection).
                list.addMouseListener(secretRowMouseHook(list, originals));
                // Hand cursor over the eye's area, the default cursor over
                // the row's text.
                list.addMouseMotionListener(new MouseMotionAdapter() {
                    @Override
                    public void mouseMoved(MouseEvent e) {
                        list.setCursor(secretRowEyeAt(list, e.getPoint()) >= 0
                                ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                                : Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
                    }
                });
            }
            // The re-mask-on-close hook + editor mirroring: the popup is
            // the list's ancestor (JComboBox has no public accessor to
            // it), so install it from the first live render.
            java.awt.Container ancestor =
                    SwingUtilities.getAncestorOfClass(JPopupMenu.class, list);
            if (ancestor instanceof JPopupMenu popup) {
                if (!Boolean.TRUE.equals(popup.getClientProperty("secretRowPopupHook"))) {
                    popup.putClientProperty("secretRowPopupHook", Boolean.TRUE);
                    popup.addPopupMenuListener(new PopupMenuListener() {
                        @Override
                        public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                            resetSecretRowSelection(list);
                        }

                        @Override
                        public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                            @SuppressWarnings("unchecked")
                            boolean[] selChanged = (boolean[]) list.getClientProperty("secretRowSelChanged");
                            @SuppressWarnings("unchecked")
                            boolean[] selRevealed = (boolean[]) list.getClientProperty("secretRowSelRevealed");
                            @SuppressWarnings("unchecked")
                            JComboBox<String> ow = (JComboBox<String>) list.getClientProperty("secretRowOwner");
                            @SuppressWarnings("unchecked")
                            Set<String> rev = (Set<String>) list.getClientProperty("secretRowRevealed");
                            if (selChanged != null && selRevealed != null && selChanged[0]) {
                                syncEditorRevealWithSelection(ow, selRevealed[0]);
                            }
                            resetSecretRowSelection(list);
                            // A closed dropdown re-masks everything, so the
                            // secrets are only visible while the popup is
                            // open.
                            if (rev != null) {
                                rev.clear();
                            }
                        }

                        @Override
                        public void popupMenuCanceled(PopupMenuEvent e) {
                            @SuppressWarnings("unchecked")
                            Set<String> rev = (Set<String>) list.getClientProperty("secretRowRevealed");
                            if (rev != null) {
                                rev.clear();
                            }
                        }
                    });
                }
                hooksInstalled[0] = true;
            }
        }

        /**
         * The row whose cell (in LIST coordinates) contains the point, or
         * -1. Cell-bounds hit-testing is used instead of
         * JList.locationToIndex: the latter mixes in the list's screen
         * position and needs a laid-out visible rect, while the cell bounds
         * are computed straight from the model — reliable for a posted or a
         * real click.
         */
        private static int secretRowIndex(JList<?> list, Point p) {
            int count = list.getModel().getSize();
            for (int i = 0; i < count; i++) {
                Rectangle b = list.getCellBounds(i, i);
                if (b != null && b.contains(p)) {
                    return i;
                }
            }
            return -1;
        }

        /** The row under the point when it is over that row's eye area, else -1. */
        private static int secretRowEyeAt(JList<?> list, Point p) {
            int idx = secretRowIndex(list, p);
            if (idx < 0) {
                return -1;
            }
            Rectangle b = list.getCellBounds(idx, idx);
            return b != null && p.x >= b.getMaxX() - REVEAL_EYE_HIT_WIDTH ? idx : -1;
        }

        private static void resetSecretRowSelection(JList<?> list) {
            @SuppressWarnings("unchecked")
            boolean[] selChanged = (boolean[]) list.getClientProperty("secretRowSelChanged");
            @SuppressWarnings("unchecked")
            boolean[] selRevealed = (boolean[]) list.getClientProperty("secretRowSelRevealed");
            if (selChanged != null) {
                selChanged[0] = false;
            }
            if (selRevealed != null) {
                selRevealed[0] = false;
            }
        }


        /**
         * Wraps the list's UI mouse listener so a press over a row's eye
         * toggles THAT entry only (no selection, no popup close) while any
         * other press falls through to the original listener unchanged.
         */
        private static MouseListener secretRowMouseHook(final JList<?> list, final MouseListener[] originals) {
            return new MouseListener() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (secretRowEyeAt(list, e.getPoint()) >= 0) {
                        // Toggle THIS entry only and repaint: the list
                        // re-renders its visible rows and the row's text and
                        // icon update. No selection, no close.
                        int idx = secretRowIndex(list, e.getPoint());
                        Object item = idx < 0 ? null : list.getModel().getElementAt(idx);
                        if (item instanceof String text) {
                            @SuppressWarnings("unchecked")
                            Set<String> revealed = (Set<String>) list.getClientProperty("secretRowRevealed");
                            if (revealed != null) {
                                if (!revealed.add(text)) {
                                    revealed.remove(text);
                                }
                                list.repaint();
                            }
                        }
                        return; // consume the press
                    }
                    // A regular row click: record the clicked entry's
                    // revealed state, then behave exactly as the UI would
                    // (select the row, close the popup, ...).
                    int idx = secretRowIndex(list, e.getPoint());
                    if (idx >= 0) {
                        Object item = list.getModel().getElementAt(idx);
                        @SuppressWarnings("unchecked")
                        Set<String> revealed = (Set<String>) list.getClientProperty("secretRowRevealed");
                        @SuppressWarnings("unchecked")
                        boolean[] selChanged = (boolean[]) list.getClientProperty("secretRowSelChanged");
                        @SuppressWarnings("unchecked")
                        boolean[] selRevealed = (boolean[]) list.getClientProperty("secretRowSelRevealed");
                        if (selChanged != null && selRevealed != null) {
                            selChanged[0] = true;
                            selRevealed[0] = revealed != null
                                    && item instanceof String s && revealed.contains(s);
                        }
                    }
                    for (MouseListener original : originals) {
                        original.mousePressed(e);
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (secretRowEyeAt(list, e.getPoint()) < 0) {
                        for (MouseListener original : originals) {
                            original.mouseReleased(e);
                        }
                    }
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (secretRowEyeAt(list, e.getPoint()) < 0) {
                        for (MouseListener original : originals) {
                            original.mouseClicked(e);
                        }
                    }
                }

                @Override
                public void mouseEntered(MouseEvent e) {
                    for (MouseListener original : originals) {
                        original.mouseEntered(e);
                    }
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    for (MouseListener original : originals) {
                        original.mouseExited(e);
                    }
                }
            };
        }


        /** The masked form of a secret: one echo dot per character (the length stays visible). */
        private static String maskSecret(String secret) {
            StringBuilder dots = new StringBuilder(secret.length());
            for (int i = 0; i < secret.length(); i++) {
                dots.append(SECRET_ECHO_CHAR);
            }
            return dots.toString();
        }

        /**
         * Mirrors the revealed state of the entry selected in the dropdown
         * into the owning combo's editor: an entry selected while REVEALED
         * stays readable in the editor, one selected while MASKED is masked
         * there (hidden by default). The L&F's built-in reveal button (a
         * JToggleButton child of the field, when present) is kept in step
         * with the echo state it was not told about.
         */
        private static void syncEditorRevealWithSelection(JComboBox<String> combo, boolean revealed) {
            JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
            if (!(editorComponent instanceof JPasswordField field)) {
                return;
            }
            field.setEchoChar(revealed ? 0 : SECRET_ECHO_CHAR);
            for (Component child : field.getComponents()) {
                if (child instanceof JToggleButton toggle) {
                    toggle.setSelected(revealed);
                }
            }
        }

        /** The eye's revealed / hidden face (icon + tooltip). */
        private static void applyRevealEyeState(JLabel eye, boolean revealed) {
            eye.setIcon(IconFontCache.buildIcon(
                    revealed ? FontAwesome.EYE_SLASH : FontAwesome.EYE,
                    GuiConstants.getHelpIconSize(), GuiColors.getHelpIcon()));
            eye.setToolTipText(revealed ? "Hide password" : "Show password");
        }

        /**
         * The EDITOR of one secret list input: a {@link JPasswordField}
         * wrapped as a combo editor. A password field is MASKED by its
         * nature (hidden by default, under every L&F), and the app's L&F
         * (FlatLaf, with the app-wide "PasswordField.showRevealButton"
         * property — see GuiManager#applyDefaultsAfterLaf) gives it its
         * OWN eye button: the very same reveal control every password
         * field of the app gets, so no custom eye is needed here. A
         * JPasswordField IS a JTextField (its subclass), so the shared
         * editor-styling and text-finding helpers keep working unchanged.
         */
        private ComboBoxEditor secretComboEditor() {
            JPasswordField field = new JPasswordField();
            final List<ActionListener> actionListeners = new ArrayList<>();
            // The combo registers action listeners on the editor (the
            // Enter-key action): forward the field's own action events to
            // them, the same way the standard editor does.
            field.addActionListener(e -> {
                for (ActionListener listener : List.copyOf(actionListeners)) {
                    listener.actionPerformed(e);
                }
            });
            return new ComboBoxEditor() {
                @Override
                public void setItem(Object anItem) {
                    field.setText(anItem == null ? "" : String.valueOf(anItem));
                }

                @Override
                public Object getItem() {
                    return field.getText();
                }

                @Override
                public Component getEditorComponent() {
                    return field;
                }

                @Override
                public void selectAll() {
                    field.selectAll();
                }

                @Override
                public void addActionListener(ActionListener listener) {
                    actionListeners.add(listener);
                }

                @Override
                public void removeActionListener(ActionListener listener) {
                    actionListeners.remove(listener);
                }
            };
        }

        /**
         * Gives a secret editor's field room on the RIGHT: the L&F's
         * built-in reveal button sits at the field's right edge, and the
         * shared editor styling (ConfigurationUtils.styleComboEditor)
         * leaves no space for it — widen the right inset so long values
         * never slide under the button (the right inset does not affect
         * the measured height).
         */
        private static void reserveRevealButtonSpace(JComboBox<String> combo) {
            JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
            if (!(editorComponent instanceof JTextField field)) {
                return;
            }
            Border border = field.getBorder();
            if (border instanceof EmptyBorder) {
                Insets insets = border.getBorderInsets(field);
                field.setBorder(BorderFactory.createEmptyBorder(
                        insets.top, insets.left, insets.bottom, insets.right + 28));
            }
        }

        private void onItemComboChange(JComboBox<String> combo) {
            if (isProgrammaticChange) {
                return;
            }
            // DEFERRED refresh: the listener runs inside a document-change
            // notification, and the recolor path touches the editor text (the
            // L&F reconfigures the editor on every model swap) — same rule as
            // onEditorTextChange (no mutating a document in its own
            // notification).
            SwingUtilities.invokeLater(() -> {
                if (stateAwareComboText(combo).isEmpty()) {
                    // "Clearing the string deletes it": an emptied item input is removed.
                    removeItem(combo);
                } else {
                    fireChange();
                }
            });
        }

        private void rebuildItems() {
            itemsPanel.removeAll();
            for (int i = 0; i < itemFields.size(); i++) {
                // "wrap" is mandatory: MigLayout's implicit flow is
                // HORIZONTAL — without it the item rows would sit side by
                // side (a reported regression) instead of stacking one under
                // the other (regression-asserted by the list-editor test).
                addItemRow(itemFields.get(i), i == 0);
            }
            itemsPanel.add(addField, "growx");
            itemsPanel.add(addButton, "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP
                    + ", w " + iconColumnWidth + "!, growx");
            itemsPanel.add(rowColumnSpacer(), "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP + ", wrap");
            itemsPanel.revalidate();
            itemsPanel.repaint();
        }

        private void addItemRow(JComboBox<String> combo, boolean firstRow) {
            itemsPanel.add(combo, "growx");
            FlatIconButton removeBtn = new FlatIconButton();
            removeBtn.setIcon(IconFontCache.buildIcon(FontAwesome.TRASH,
                    GuiConstants.getHelpIconSize(), GuiColors.getContrastRed()));
            removeBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            removeBtn.setToolTipText("Remove this item");
            removeBtn.addActionListener(e -> removeItem(combo));
            itemsPanel.add(removeBtn, "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP
                    + ", w " + iconColumnWidth + "!, growx");
            if (firstRow) {
                itemsPanel.add(helpBtn, "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP + ", wrap");
            } else {
                itemsPanel.add(rowColumnSpacer(), "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP + ", wrap");
            }
        }

        /**
         * The invisible 0×0 placeholder that reserves a fixed-width icon
         * column of the rows' shared 3-column grid on the rows that carry no
         * icon there (every item row but the first: the help icon column,
         * the add row: both icon columns but the "+" one). Without it the
         * column would collapse and the row's input would be WIDER than the
         * other rows' inputs, the icons would no longer line up in columns
         * and the input-to-icon gaps would no longer be uniform.
         */
        private JComponent rowColumnSpacer() {
            JPanel spacer = new JPanel(null);
            spacer.setOpaque(false);
            spacer.setPreferredSize(new java.awt.Dimension(0, 0));
            return spacer;
        }

        private void fireChange() {
            if (onChange != null) {
                onChange.run();
            }
        }
    }
}
