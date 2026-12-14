package application.module.logging.gui;

import application.module.appearance.AppearanceDefaults;
import application.api.ModuleContext;
import application.module.logging.GlobalLoggingApplier;
import application.module.logging.LoggingProfileRepository;
import application.utils.config.ModuleIds;
import application.utils.config.ReservedNames;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.SessionValueInitialization;
import application.utils.gui.DialogUtils;
import application.utils.gui.ComboBoxItemToolTips;
import application.utils.gui.ComboSearchHighlightRenderer;
import application.utils.gui.FilteredComboBoxModel;
import application.utils.gui.FlatIconButton;
import application.utils.gui.FlatPlusButton;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.IconFontCache;
import application.utils.gui.NewProfileNameDialog;
import application.utils.gui.ProfileActionIcon;
import application.utils.gui.ProfileCopyDialog;
import application.utils.gui.ResponsiveToolbarScrollPane;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchNavigator;
import application.utils.gui.SearchMatchPanel;
import application.utils.gui.SearchValueHighlight;
import application.utils.logging.LoggingKeyCatalog;
import application.utils.logging.ModuleLoggingProvider;
import application.utils.logging.RowState;
import application.utils.logging.RowStateResolver;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.miginfocom.swing.MigLayout;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JViewport;
import javax.swing.DefaultListCellRenderer;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.KeyboardFocusManager;
import java.awt.LayoutManager2;
import java.awt.Point;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import javax.swing.text.JTextComponent;

/**
 * Generic per-module logging profile panel.
 * <p>
 * Instantiated once per registered logging provider (Node, Database, …) and shown as a tab in
 * the {@link LoggingPanel}. The layout (top to bottom): the icon-only CRUD toolbar
 * (New / Save / Apply / Rename / Delete / Refresh / Reset / Help — the Refresh is the
 * merged reload + refresh action; the Apply button is absent in the two-state module mode),
 * the search row
 * (the "Show values" row-state filter — the Unsaved / Saved / Applied visibility
 * checkboxes plus the color-legend help button — the profile selector at its natural
 * width DIRECTLY TO THE LEFT of the live row search box, and the reserved host strip),
 * and the "Logging Levels" frame — the configured level rows followed by an
 * add-key section (key input on the left; initial-value input and a right-aligned
 * "log level" checkbox below it in the right column, with the flat "+" — the
 * node configuration list editors' plus — beside the input).
 * The log-level rows use a CLASSIC — non-editable — combo over the
 * predefined level list, every other row an EDITABLE combo whose dropdown offers
 * only the row's state-based baselines, every value painted by its own row state).
 * </p>
 * <p>
 * <h3>Construction modes</h3>
 * The panel runs in one of two modes, selected at construction:
 * </p>
 * <ul>
 * <li><b>Full mode</b> (the default, the {@code (context, provider)} constructors):
 *     the six-state {@link RowState} model (see {@link RowStateResolver}) with the
 *     applied comparison baseline (the module's applied marker / a host-provided
 *     per-node effective profile) and the per-profile initialization snapshot,
 *     the Apply toolbar button, and the applied check in the profile menu.
 *     Node-hosted panels (e.g. {@code NodeLoggingPanel}) use this mode.</li>
 * <li><b>Two-state module mode</b> (the {@code (context, provider, true)}
 *     constructor — used by the {@link LoggingPanel} module tabs): the profile
 *     is only a DEFINITION (a properties file), so it has no Apply concept —
 *     no Apply button, no applied marker read or write, no applied check in
 *     the profile menu, no initialization snapshot — and every row carries
 *     only the {@link RowState#UNSAVED} / {@link RowState#SAVED} states
 *     ({@link RowStateResolver#resolveTwoState}): unsaved = the editor differs
 *     from the selected profile's saved content, saved = it matches it. The
 *     "Show values" filter shows only the two matching checkboxes, and the
 *     default selection is the first listed profile (there is no applied
 *     pre-selection).</li>
 * </ul>
 * <p>
 * <h3>Row states (full mode)</h3>
 * Every row carries a derived {@link RowState} with the shared four-state
 * model plus the logging-only Unsaved Init and Saved Init states (see
 * {@link RowStateResolver}): <b>unsaved</b>
 * (differs from saved, applied and init), <b>unsaved applied</b> (differs from
 * saved but matches applied), <b>unsaved init</b> (differs from saved and
 * applied but matches init), <b>saved</b>
 * (equals saved but not init or applied), <b>saved init</b> (equals saved and
 * init but not the applied comparison value) and <b>saved applied</b> (equals
 * saved and applied). The state colors the row
 * (label + editor), feeds the "Show values" visibility filter (one checkbox
 * per state), and — for the dirty states — adds the trailing {@code " *"}
 * star to the label. The
 * live search (enabled by default) matches the label, the key and the
 * displayed value (match bands + chevron/Enter navigation — the node
 * configuration panel's behavior).
 * </p>
 *
 * <h3>Backend</h3>
 * All CRUD operations delegate to the headless {@link LoggingProfileRepository}.
 * This panel has no direct file I/O.
 *
 * @see LoggingPanel
 * @see LoggingProfileRepository
 */
public class ModuleLoggingProfilePanel extends JPanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModuleLoggingProfilePanel.class);

    private static final String[] LOG_LEVELS =
            {"ERROR", "WARN", "INFO", "DEBUG", "TRACE", "OFF"};
    private static final int KEY_COMBO_MAX_VISIBLE_ROWS = 10;

    /**
     * The virtual {@code (default)} profile entry shown at the top of the
     * profile selector. Selecting it loads the application's built-in default
     * values (the hardcoded L0 baseline) into the editor — it is NOT an
     * on-disk profile file: nothing is written to disk for it, and the legacy
     * reserved on-disk names are not listed at all.
     */
    public static final String DEFAULT_PROFILE_ENTRY = AppearanceDefaults.DEFAULT_PROFILE_NAME;

    /**
     * The ONE uniform gap used between every element of a row (the toolbar
     * buttons, the Profile / Search / filter boxes). The search row carries
     * the node configuration panel's search-row margins (10px left, 5px
     * right, 4px top/bottom) around the strip; within the row the gap is
     * uniform.
     */
    static final int ROW_GAP = 4;

    private final ModuleContext context;
    private final ModuleLoggingProvider provider;
    private final LoggingProfileRepository repo;
    private final String moduleId;
    /**
     * The two-state module mode (see the class Javadoc): when true the panel
     * is a pure profile DEFINITION editor — no Apply or Reset to Applied button,
     * no applied marker read or write, no applied check in the profile menu, no
     * initialization snapshot, and only the UNSAVED / SAVED row states. Set
     * before any UI is built; immutable for the panel's lifetime.
     */
    private final boolean twoStateModuleMode;

    /**
     * Whether this host panel (System / Node) supports the no-profile two-state
     * model: when enabled and no file-backed profile exists, the rows derive
     * the applied two-state (applied / not-applied) instead of the full
     * four-state model, and the Apply button pushes the editor values to the
     * running context. The generic full-mode panel (and the two-state module
     * definition tabs) leave this disabled — they always use the saved-axis /
     * four-state model. Host panels enable it after construction — see
     * {@link #setNoProfileTwoStateEnabled}.
     */
    private boolean noProfileTwoStateEnabled;
    /**
     * The number of file-backed (on-disk) profiles for this module, kept as the
     * single source of truth for the dynamic 2↔4 mode decision (plan §4.2):
     * the panel is in the no-profile two-state mode exactly when this count is
     * zero (and the host no-profile flag is enabled and the static two-state
     * module mode is off). Re-read from the repository on every
     * {@link #refreshProfileList()} — never duplicated panel-locally.
     */
    private int fileProfileCount;
    /**
     * The host's no-profile Apply hook (plan F2/§4.3): receives the current
     * editor values and pushes them to the running logging context (the host's
     * own applier). Set via {@link #setApplyNoProfileHook}. A {@code null} hook
     * leaves the no-profile Apply a no-op (the generic full-mode panel never
     * reaches it). The core overrides the applied baseline with the pushed
     * values afterwards, so every row re-reads as applied (green).
     */
    private java.util.function.Consumer<java.util.Properties> applyNoProfileHook;

    private JComboBox<String> profileCombo;
    /** key → editor (a CLASSIC — non-editable — {@code JComboBox} over the fixed
     *  {@link #LOG_LEVELS} for log-level rows, an EDITABLE {@code JComboBox} whose
     *  dropdown offers the row's state-based baselines otherwise); insertion order preserved. */
    private final Map<String, JComponent> rowEditors = new LinkedHashMap<>();
    /** key → the human-readable label shown in the editor (may equal the key). */
    private final Map<String, String> rowLabels = new LinkedHashMap<>();
    /** key → the label component currently shown for the row (rebuilt on every full render). */
    private final Map<String, JLabel> rowLabelComponents = new LinkedHashMap<>();
    /** key → the document listener currently bound for the row (see {@link #rowListenerBindings}). */
    private final Map<String, DocumentListener> rowDocumentListeners = new LinkedHashMap<>();
    /** key → the text component the row's document listener is bound to (the editable combo's
     *  editor field, or the plain text field itself). An L&F walk ({@link #updateUI()})
     *  REPLACES an editable combo's editor text field, leaving the previous binding on a
     *  detached field — the maps let {@link #rebindRowDocumentListeners()} re-attach it. */
    private final Map<String, JTextField> rowListenerBindings = new LinkedHashMap<>();
    /** Row changes are processed after document updates finish, avoiding transient empty values. */
    private final Set<String> pendingEditorUpdates = new HashSet<>();
    /** key → the application default value of the row (also the value shown for the virtual "Default" profile). */
    private final Map<String, String> rowDefaults = new LinkedHashMap<>();
    /** key → the SAVED (on-disk) baseline value of the row (kept for the value combos' per-item dropdown coloring). */
    private final Map<String, String> rowSavedValues = new LinkedHashMap<>();
    /** key → the INIT snapshot value of the row (kept for per-item dropdown coloring). */
    private final Map<String, String> rowInitValues = new LinkedHashMap<>();
    /** key → the APPLIED comparison baseline value of the row (kept for per-item dropdown coloring). */
    private final Map<String, String> rowAppliedValues = new LinkedHashMap<>();
    /** The rows whose editor is a log-level combo (the fixed {@link #LOG_LEVELS} dropdown). */
    private final Set<String> levelRowKeys = new HashSet<>();
    /**
     * Guards programmatic editor / model updates (profile loads, baseline
     * model rebuilds): while set, the editor change handlers must NOT run —
     * the L&F fires the combo's own events on model swaps too.
     */
    private boolean isProgrammaticChange;
    /** Keys registered by the host via {@link #addExtraField} — built-in rows, not removable. */
    private final Set<String> hostExtraKeys = new HashSet<>();

    /** The editor row grid; held so rows can be re-rendered for search / dynamic add-key. */
    private RowTablePanel editorGrid;
    private JLabel legacyDatabaseLoggerWarning;
    /** The add-key row's key input (created ONCE, persistent across re-renders — typed text must survive). */
    private JTextField keyInput;
    /** The add-key row's value cell: holds the text input and the level combo (one visible at a time). */
    private JPanel keyValueCell;
    /** The add-key row's initial-value input (the plain text mode). */
    private JTextField keyValueInput;
    /** The add-key row's initial-value combo (the log-level mode — the classic non-editable level dropdown). */
    private JComboBox<String> keyLevelInput;
    /** The add-key row's value-type checkbox: selected = the added row's value is a log level, unselected = plain text. */
    private JCheckBox keyLevelTypeBox;
    /** The add-key row's flat "+" button (the node-configuration list editors' plus) — the ONE add button for both value kinds. */
    private FlatPlusButton addKeyButton;
    /** The fixed width of the rows' action-icon column (the trash icons and the add row's "+" share it). */
    private int actionColumnWidth;
    /** The "Add key" row's key dropdown (built only when {@link #keySuggestions} is non-empty). */
    private JComboBox<String> keyCombo;
    /** Kept stable while filtering so the open popup does not close/reopen on every keystroke. */
    private FilteredComboBoxModel<String> keyComboModel;
    private JTextField keyComboEditorBinding;
    private DocumentListener keyComboDocumentListener;
    private boolean keyComboFilterPending;
    private boolean keyComboFiltering;
    /**
     * The suggested logging keys for this module's "Add key" row, resolved from
     * {@link LoggingKeyCatalog} by the provider's module id. When non-empty, the key input is an
     * editable dropdown of these keys (selecting one auto-fills its default value and value-type)
     * and every row carries an info icon explaining its key. When empty (a module with no curated
     * keys), the key input is a plain text field and no info icons appear — the panel is unchanged.
     */
    private List<LoggingKeyCatalog.KeySuggestion> keySuggestions = List.of();
    /** Live row filter (unified search box); added to the search row by the constructor ({@link #enableSearch()}). */
    private SearchMatchPanel searchPanel;
    /** The search-row filter box: the "Show values" state filter; hosts may add extra controls. */
    private JPanel filterBox;
    /** The search-row box holding the live search box — sits directly LEFT of the profile selector. */
    private JPanel searchBoxHolder;
    /** The shared match-navigation state of the row search (chevron/Enter stepping). */
    private final SearchMatchNavigator searchNav = new SearchMatchNavigator();
    /**
     * The occurrences of the current query in the visible rows' name and value
     * (navigation order) — one entry per occurrence, so a row carrying the
     * query twice counts as two matches (the console search's counting model,
     * see {@code application.utils.gui.console.SearchHighlighter}).
     */
    private final List<RowSearchMatch> searchMatches = new java.util.ArrayList<>();

    /**
     * One occurrence of the search query in a row's visible text.
     *
     * @param key     the row's property key
     * @param inValue {@code true} when the occurrence is in the value text,
     *                {@code false} when it is in the row's name (label)
     * @param offset  the zero-based start offset of the occurrence in that text
     * @param length  the number of characters in the occurrence (the query length)
     */
    private record RowSearchMatch(String key, boolean inValue, int offset, int length) {
    }
    /**
     * The original cell renderers of the non-editable combos whose renderer
     * was swapped for a {@link ComboSearchHighlightRenderer} by the search —
     * restored by {@link #clearComboSearchBands()} when the search clears.
     */
    private final Map<JComboBox<?>, ListCellRenderer<?>> originalComboRenderers = new LinkedHashMap<>();
    /** key → the row's derived state (rebuilt by {@link #recomputeRowStates()}). */
    private final Map<String, RowState> rowStates = new LinkedHashMap<>();
    private boolean legacyAppliedSnapshotsCleaned;
    /** Per-profile immutable properties captured when this module editor initializes. */
    private final Map<String, Properties> initProfileValues = new LinkedHashMap<>();

    /**
     * The applied comparison baseline: key → the values associated with the
     * selected applied profile. In the generic module panel it is a dummy
     * comparison reference, not the live logging state of any node.
     */
    private final Map<String, String> appliedValues = new LinkedHashMap<>();

    /**
     * The per-profile in-memory editor state (the workspace): profile name →
     * the full editor dump (all rows, including empty values) held while the
     * user works on another profile. NOT persisted — it lives for the
     * panel's lifetime, so unsaved (dirty) edits survive a profile switch
     * and are restored on the switch back. The virtual "Default" entry is
     * never stored (its content is the immutable built-in defaults).
     */
    private final Map<String, Properties> profileWorkspace = new LinkedHashMap<>();

    /**
     * The profiles whose workspace dump differs from the disk (the dirty
     * set). Drives the profile combo's trailing {@code " *"} star and — on a
     * profile load — whether the workspace (not the disk) is the editor's
     * source. Always a subset of {@link #profileWorkspace}'s keys.
     */
    private final Set<String> dirtyProfiles = new HashSet<>();

    /**
     * The profile the editor currently shows (the last loaded selection;
     * null before the first load). A profile switch persists this
     * profile's dirty editor state into the workspace first.
     */
    protected String currentProfileName;
    /** The initialized (launch / startup) profile name — the BOLD cue in the profile menu.
     *  Single source of truth: captured once on first load; subclasses must NOT shadow it. */
    protected String initialProfileName;
    /** Session-stable, per-profile initialized-value snapshot (the BOLD value cue). */
    protected final SessionValueInitialization sessionInit = new SessionValueInitialization();

    /**
     * Guards the profile combo's action listener: programmatic selection
     * changes (refresh, rename, delete, create, {@link #selectProfile}) must
     * not trigger a user-style switch.
     */
    private boolean isProgrammaticSelection;

    /**
     * Optional host-provided override of the applied profile name (e.g. the
     * node tab passes its per-node effective profile — the shared module
     * marker is only the fallback). A null supplier (or a null/blank result)
     * falls back to the module marker.
     */
    private java.util.function.Supplier<String> appliedProfileNameSupplier;

    /**
     * The "Show values" state-visibility filter: one checkbox per
     * {@link RowState} plus the color-legend help button, all selected by
     * default (the shared {@link CheckboxGroupPanel} pattern — the same box
     * the node configuration panel's search row carries). Rendered on the
     * search row to the LEFT of the search box (the Search box sits to its
     * right, mirroring the node configuration panel's search row; see
     * {@link #buildStatusFilter()}).
     */
    private final CheckboxGroupPanel statusPanel = new CheckboxGroupPanel("Show values");
    private JCheckBox showUnsavedBox;
    private JCheckBox showUnsavedAppliedBox;
    private JCheckBox showUnsavedInitBox;
    private JCheckBox showSavedBox;
    private JCheckBox showSavedInitBox;
    private JCheckBox showAppliedBox;
    /**
     * When {@code true}, the init-state "Show values" checkboxes (Unsaved Init /
     * Saved Init) are suppressed: {@link #updateStatusFilterForMode()} keeps them
     * hidden even in the four-state mode. Host panels whose row-state model has no
     * init snapshot (the node / system four-state panels) set this at construction
     * so a Refresh (which re-runs the mode-based filter layout) does not resurrect
     * the unreachable init boxes the host hid.
     */
    private boolean initFilterBoxesSuppressed;
    /** The profile currently marked applied for this module (null = fall back to the built-in default). */
    private String appliedProfileName;

    /** Reserved strip for a host-provided control (e.g. the node "link to node profile" checkbox). */
    private JPanel linkStrip;
    /** Help button; created in the constructor, showing the core's structured default help (see {@link #buildDefaultHelpContent()}) until a host overrides it. */
    private JButton helpButton;
    private JButton toolbarNewButton;
    private JButton saveAsButton;
    private JButton toolbarRenameButton;
    private JButton toolbarCopyButton;
    /**
     * The "Reset to Default" toolbar button: copies this module's hardcoded
     * default (L0) logging values into the current editor (unsaved). It sits
     * next to the two baseline reset buttons (see {@link #resetSavedBtn} and
     * {@link #resetAppliedBtn}) and keeps the former standalone reset action.
     */
    private JButton resetToDefaultBtn;
    /**
     * The "Reset to Saved" toolbar button (plan F7): restores the editor rows
     * from the selected profile's SAVED baseline. Yellow (the Saved state
     * color) with the {@code FontAwesome.HDD_O} disk glyph — the icon signals
     * the baseline it loads. In the virtual (default) case the saved baseline
     * is the built-in L0 default, so the button is meaningful there too (it
     * resets the editor to the hardcoded defaults); it is inactive only while
     * nothing is selected.
     */
    private JButton resetSavedBtn;
    /**
     * The "Reset to Applied" toolbar button (plan F7): restores the editor
     * rows from the RUNNING applied baseline. Green (the Applied state color)
     * with the {@code FontAwesome.DOWNLOAD} glyph. Inactive while every row is
     * already applied (the editor matches the running context). In the
     * no-profile mode this is what restores the built-in L0 defaults / the last
     * Apply values.
     */
    private JButton resetAppliedBtn;
    private JButton toolbarRefreshButton;
    private JButton toolbarDeleteButton;

    /**
     * Save / Rename / Delete only make sense for an on-disk profile — the virtual
     * "Default" entry is the application's built-in configuration, so these three
     * buttons are disabled while it is selected (rather than staying active and
     * failing on click).
     */
    private JButton saveButton;
    private JButton applyButton;
    private JButton renameButton;
    private JButton deleteButton;

    // ── Host extension surface (see the set*/enable* methods) ──────────
    private java.util.function.Consumer<String> applyHook;
    /**
     * Optional host override of the Apply confirmation dialog message. The core default is
     * module-centric ("Apply profile 'X' for module 'M'?") — a host whose Apply targets a
     * specific entity (e.g. the node tab applies to a specific NODE PROFILE, and pressing Yes
     * restarts the node) registers a provider so the dialog names that entity and states
     * exactly what pressing Yes will do. {@code null} = the core default message.
     */
    private ApplyConfirmationProvider applyConfirmationProvider;
    /**
     * When {@code true}, the Apply action applies the profile directly WITHOUT the
     * confirmation dialog (and without the optional-restart checkbox). Hosts that own a
     * purely non-destructive, runtime-only Apply — no save, no assignment change, no
     * restart decision (e.g. the system tab, which reconfigures the shared global context
     * in place) — disable the redundant confirmation, because the Apply button tooltip
     * already states exactly what it does. The default {@code false} keeps the
     * confirmation for hosts that rely on it (including the optional-restart path).
     */
    private boolean applyConfirmationDisabled;
    /**
     * Help content shown by the Help button. {@code null} means the core shows its own
     * structured default help ({@link #buildDefaultHelpContent()}) in a compact
     * {@link HelpDialog}; a non-null supplier (registered via
     * {@link #setHelpSupplier(java.util.function.Supplier)}) overrides it with host-built
     * structured content (the same {@link HelpDialog} row components, so every help popup
     * reads identically).
     */
    private java.util.function.Supplier<JComponent> helpSupplier;

    /**
     * Creates a generic per-module logging profile editor WITHOUT a host {@link ModuleContext},
     * in FULL mode (the six-state model with the Apply button — see the class Javadoc). The
     * Apply action persists via the repository and then invokes the hook registered through
     * {@link #setApplyHook}; if none is set it only marks the profile applied and informs the user.
     * Use this constructor for host panels that own their own
     * restart/apply behaviour (e.g. the node tab).
     *
     * @param provider the module's logging provider (id, defaults); must not be null
     */
    public ModuleLoggingProfilePanel(ModuleLoggingProvider provider) {
        this(null, provider, false);
    }

    /**
     * Creates a generic per-module logging profile editor in FULL mode (the six-state model
     * with the Apply button — see the class Javadoc).
     *
     * @param context  the host module context (may be null for standalone hosts)
     * @param provider the module's logging provider (id, defaults); must not be null
     */
    public ModuleLoggingProfilePanel(ModuleContext context, ModuleLoggingProvider provider) {
        this(context, provider, false);
    }

    /**
     * Creates a generic per-module logging profile editor, selecting the construction mode
     * (see the class Javadoc, "Construction modes"):
     * <ul>
     * <li>{@code twoStateModuleMode = false} — full mode: the six-state model, the Apply
     *     button, the applied marker and the initialization snapshot (the default);</li>
     * <li>{@code twoStateModuleMode = true} — the two-state module mode used by the
     *     {@link LoggingPanel} module tabs: the profile is only a definition, so there is
     *     no Apply button, no applied marker read or write, no initialization snapshot,
     *     and the rows carry only the UNSAVED / SAVED states.</li>
     * </ul>
     *
     * @param context            the host module context (may be null for standalone hosts)
     * @param provider           the module's logging provider (id, defaults); must not be null
     * @param twoStateModuleMode true for the two-state module mode, false for full mode
     */
    public ModuleLoggingProfilePanel(ModuleContext context, ModuleLoggingProvider provider,
            boolean twoStateModuleMode) {
        // Defensive icon-font registration (the app registers it at startup in
        // AppearanceModule#init; this covers standalone/test construction).
        IconFontSwing.register(FontAwesome.getIconFont());
        // A 4px content gap matches the configuration tab's spacing between
        // its search row and category content.
        super(new BorderLayout(0, 4));
        this.context = context;
        this.provider = provider;
        this.moduleId = provider.getModuleId();
        this.repo = new LoggingProfileRepository();
        this.twoStateModuleMode = twoStateModuleMode;

        // No outer padding of its own (the node configuration panel has none
        // either): the margins are carried by the rows — the toolbar wrapper's
        // TOOLBAR_INSETS and the search row's border — so both tabs align.
        setBorder(new EmptyBorder(0, 0, 0, 0));
        // BorderLayout accepts exactly ONE component per side: PAGE_START maps
        // to NORTH and PAGE_END to SOUTH, so adding several components to the
        // same side would silently REPLACE each other (0×0, invisible). The
        // entire top area is therefore ONE wrapper, added to NORTH exactly
        // once; the level editor (the "Logging Levels" frame) takes CENTER.
        add(buildTopArea(), BorderLayout.NORTH);
        add(buildLevelEditor(), BorderLayout.CENTER);
        // The row search is a core feature: on by default (the method is
        // idempotent, so hosts may still call it for clarity).
        enableSearch();

        // refreshProfileList() also re-reads the applied marker, so the default
        // selection is the module's APPLIED profile (the profile the user applied
        // last) — the applied state is visible the moment the panel opens. With no
        // applied profile (or a stale marker), the virtual "Default" entry (the
        // first combo item) stays selected. (Two-state module mode: the virtual
        // (default) entry is a reference baseline only — while file-backed
        // profiles exist, the FIRST LISTED PROFILE is the default selection; with
        // none, the (default) entry stands in.)
        // The same box-height unification the node configuration panel's search
        // row applies (ConfigurationUtils#unifyTitledBoxHeights — the standard
        // combo height, measured with all search children shown): the two
        // titled boxes of the search row (Search / Show values) stay even when
        // the font / L&F changes. The profile combo lives on the toolbar row
        // (its standard combo height is the same value).
        ConfigurationUtils.unifyTitledBoxHeights(searchPanel, statusPanel);
        refreshProfileList();
        if (profileCombo.getItemCount() > 0 && !preselectModuleAppliedProfile()) {
            int initial = (twoStateModuleMode && fileProfileCount > 0) ? 1 : 0;
            selectSilently(initial);
            switchProfile();
        }
    }

    /**
     * The panel's entire top area, as ONE wrapper (BorderLayout keeps a single
     * component per side — see the constructor): the icon-only profile action
     * toolbar on the very top (the node/profile/configuration pattern — it
     * replaced the former provider title/description text) with the profile
     * selector combo at its RIGHT end (after the buttons), and directly below
     * it the search row: the "Show values" filter, the live search box, and
     * the reserved host strip.
     */
    private JComponent buildTopArea() {
        // The 5px vgap mirrors the node configuration panel's top area (its
        // north panel is a BorderLayout(0, 5) with the toolbar NORTH and the
        // search row CENTER), so both tabs keep identical toolbar/search
        // row positions.
        JPanel top = new JPanel(new BorderLayout(0, 5));
        top.setOpaque(false);
        top.add(buildActionToolbar(), BorderLayout.NORTH);
        top.add(buildSearchRow(), BorderLayout.CENTER);
        return top;
    }

    /**
     * The search row: ["Show values" filter + live search box + extra
     * filters] [reserved host strip] — ONE left-aligned strip: every box
     * separated by the SAME uniform gap ({@link #ROW_GAP}), every box
     * stretched to the SAME height. The strip carries the node configuration
     * panel's search-row margins (10px left, 5px right, 4px top/bottom), so it sits 10px right of the "Logging Levels" frame (the node configuration
     * panel's tab area runs flush, like the rows of its property tabs).
     */
    private JComponent buildSearchRow() {
        // The EXACT structure of the node configuration panel's search row:
        // a left-flow strip of boxes inside the same responsive toolbar
        // scroll wrapper — the wrapper's content insets (0, 10, 0, 5) plus
        // its 4px top/bottom border are the SAME margins the row always had
        // (10px left, 5px right, 4px top/bottom), and when the window narrows
        // past the strip's content width a horizontal scrollbar appears below
        // it (instead of a plain panel clipping the overflow).
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        JPanel strip = new JPanel(new LeftFlow(ROW_GAP));
        strip.setOpaque(false);

        // The row order: the "Show values" state-visibility filter FIRST
        // (buildStatusFilter) and the live search box SECOND (added to its
        // holder by enableSearch). The profile selector is NOT on this row
        // anymore — it sits at the RIGHT end of the toolbar row above
        // (buildActionToolbar), matching the appearance panel's profile row.
        filterBox = new JPanel(new LeftFlow(ROW_GAP));
        filterBox.setOpaque(false);
        strip.add(filterBox);
        buildStatusFilter();

        searchBoxHolder = new JPanel(new LeftFlow(ROW_GAP));
        searchBoxHolder.setOpaque(false);
        strip.add(searchBoxHolder);

        // Reserved host strip (e.g. the node "link to node profile" checkbox).
        linkStrip = new JPanel(new LeftFlow(ROW_GAP));
        linkStrip.setOpaque(false);
        strip.add(linkStrip);
        // The same responsive toolbar scroll wrapper the configuration panel's
        // search row (and the profile toolbar rows) use.
        JScrollPane rowScroll = new ResponsiveToolbarScrollPane(strip, new Insets(0, 10, 0, 5), false);
        rowScroll.setBorder(new EmptyBorder(4, 0, 4, 0));
        row.add(rowScroll, BorderLayout.CENTER);
        return row;
    }

    /**
     * Builds the "Show values" state-visibility filter (rendered on the
     * search row, to the LEFT of the search box — the Search box sits to
     * its right, mirroring the node configuration panel's search row). Each
     * checkbox toggles the visibility of rows in the corresponding
     * {@link RowState}; toggling re-renders the rows.
     */
    private void buildStatusFilter() {
        statusPanel.setChangeListener(button -> reevaluateRowStates());
        // The four shared states use the node configuration panel's model;
        // logging profiles also distinguish both init-matching states.
        showUnsavedBox = statusPanel.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        showUnsavedBox.setToolTipText(
                "Show / hide dirty values that differ from the selected profile's saved content, applied "
                        + "baseline, and initialization snapshot.");
        showUnsavedAppliedBox = statusPanel.addCheckbox("Unsaved Applied",
                GuiColors.getUnsavedApplied(), true);
        showUnsavedAppliedBox.setToolTipText(
                "Show / hide the values that differ from the selected profile's saved content but match "
                        + "this view's applied baseline.");
        // The init-matching states carry no palette color of their own — they
        // are painted in the color of their saved-axis sibling and marked
        // BOLD (stateFontStyle), so the boxes use the same two cues.
        showUnsavedInitBox = statusPanel.addCheckbox("Unsaved Init", GuiColors.getUnsaved(), true);
        showUnsavedInitBox.setToolTipText(
                "Show / hide values that match the profile's initialization snapshot but differ from both "
                        + "the saved profile and this view's applied baseline.");
        showUnsavedInitBox.setFont(showUnsavedInitBox.getFont().deriveFont(Font.BOLD));
        showSavedBox = statusPanel.addCheckbox("Saved", GuiColors.getSaved(), true);
        showSavedBox.setToolTipText(
                "Show / hide values saved since module initialization that differ from both the init "
                        + "snapshot and the comparison-only applied baseline.");
        showSavedInitBox = statusPanel.addCheckbox("Saved Init", GuiColors.getSaved(), true);
        showSavedInitBox.setToolTipText(
                "Show / hide values that match the saved profile and its initialization snapshot, "
                        + "but differ from this view's applied baseline.");
        showSavedInitBox.setFont(showSavedInitBox.getFont().deriveFont(Font.BOLD));
        showAppliedBox = statusPanel.addCheckbox("Saved Applied", GuiColors.getApplied(), true);
        showAppliedBox.setToolTipText(
                "Show / hide the values that are saved in the selected profile AND match exactly the "
                        + "applied baseline.");
        // The two-state module mode has no applied reference and no init
        // snapshot: only the Unsaved / Saved states are reachable, so the
        // other four checkboxes are hidden (the node-hosted panels hide their
        // unreachable init boxes the same way, via the getters).
        if (twoStateModuleMode) {
            showUnsavedAppliedBox.setVisible(false);
            showUnsavedInitBox.setVisible(false);
            showSavedInitBox.setVisible(false);
            showAppliedBox.setVisible(false);
        }
        // Keep row-state explanations in the Show values help, not the general profile help.
        JButton colorHelpBtn = new HelpButton();
        colorHelpBtn.setToolTipText("Show values information");
        colorHelpBtn.addActionListener(e -> showColorLegendHelp());
        statusPanel.add(colorHelpBtn);
        filterBox.add(statusPanel);
        // Apply the initial mode-specific labels / visibility (the no-profile
        // two-state mode relabels to the applied axis; the four-state and the
        // two-state module modes keep the defaults set above).
        updateStatusFilterForMode();
    }

    /**
     * Relabels and re-arranges the "Show values" filter for the current row-state
     * model (plan F2/§4.2). In the no-profile two-state mode the rows derive
     * only the applied two-state, so the filter shows the two APPLIED-axis
     * states — "Applied" (the editor matches the running baseline) and "Not
     * applied" (it diverges) — reusing the two reachable state boxes
     * ({@code showAppliedBox} for applied, {@code showUnsavedBox} for not
     * applied) and hiding the four saved-axis / init boxes. In every other mode
     * the standard labels / visibility are restored (the two-state module mode
     * then re-hides its unreachable init boxes as in {@link #buildStatusFilter()}).
     * <p>
     * Called from {@link #setNoProfileTwoStateEnabled(boolean)} and
     * {@link #refreshProfileList()} — the two points where the mode can switch
     * (the host flag toggles, or the file-backed profile count crosses zero).
     * </p>
     */
    protected void updateStatusFilterForMode() {
        if (showUnsavedBox == null || showAppliedBox == null) {
            return; // filter not built yet
        }
        if (appliedAxisFilterActive()) {
            showUnsavedBox.setText("Not applied");
            showUnsavedBox.setToolTipText(
                    "Show / hide the values that differ from this view's running applied baseline.");
            showAppliedBox.setText("Applied");
            showAppliedBox.setToolTipText(
                    "Show / hide the values that match exactly this view's running applied baseline.");
            showUnsavedAppliedBox.setVisible(false);
            showUnsavedInitBox.setVisible(false);
            showSavedBox.setVisible(false);
            showSavedInitBox.setVisible(false);
        } else {
            showUnsavedBox.setText("Unsaved");
            showUnsavedBox.setToolTipText(
                    "Show / hide dirty values that differ from the selected profile's saved content, applied "
                            + "baseline, and initialization snapshot.");
            showAppliedBox.setText("Saved Applied");
            showAppliedBox.setToolTipText(
                    "Show / hide the values that are saved in the selected profile AND match exactly the "
                            + "applied baseline.");
            // The applied-axis boxes (Unsaved Applied / Saved) are hidden when the
            // selected profile makes them unreachable — the system tab hides them
            // for the virtual Default (saved and applied share the built-in L0
            // source there); the base keeps them visible in every profile mode.
            showUnsavedAppliedBox.setVisible(!appliedAxisBoxesSuppressed());
            showUnsavedInitBox.setVisible(!initFilterBoxesSuppressed);
            showSavedBox.setVisible(!appliedAxisBoxesSuppressed());
            showSavedInitBox.setVisible(!initFilterBoxesSuppressed);
            if (twoStateModuleMode) {
                // The two-state module mode has no applied reference and no init
                // snapshot: only the Unsaved / Saved states are reachable.
                showUnsavedBox.setToolTipText(
                        "Show / hide values that differ from the selected profile's saved content.");
                showSavedBox.setToolTipText(
                        "Show / hide values that match the selected profile's saved content.");
                showUnsavedAppliedBox.setVisible(false);
                showUnsavedInitBox.setVisible(false);
                showSavedInitBox.setVisible(false);
                showAppliedBox.setVisible(false);
            }
        }
        statusPanel.revalidate();
    }

    /**
     * Whether the applied-axis "Show values" boxes (Unsaved Applied / Saved)
     * should be hidden for the current selection in the standard (four-state)
     * layout. The base keeps them visible in every profile mode. (The system
     * tab's virtual Default no longer suppresses them here — it switches to the
     * applied axis outright, see {@link #appliedAxisFilterActive()}.)
     *
     * @return true to hide the two applied-axis boxes
     */
    protected boolean appliedAxisBoxesSuppressed() {
        return false;
    }

    /**
     * Whether the "Show values" filter uses the applied axis: the rows derive
     * only the applied two-state (green "Applied" / yellow "Not applied") and the
     * filter is relabeled to "Not applied" / "Applied" (see
     * {@link #updateStatusFilterForMode()}). The base enables it only in the
     * no-profile two-state mode; the system tab also enables it for the virtual
     * Default (whose saved and applied baselines share the built-in L0 source, so
     * the applied axis is the only meaningful one there).
     *
     * @return true to relabel the filter to the applied axis and derive the
     *         applied two-state row states
     */
    protected boolean appliedAxisFilterActive() {
        return isNoProfileTwoStateMode();
    }

    /**
     * The "Show values" box's color-legend help — the same structured
     * {@link HelpDialog} family as the main help: one legend row per VISIBLE
     * state box (driven by the filter's own boxes, so names, colors and the
     * state set always match what the filter shows in the current mode).
     */
    private void showColorLegendHelp() {
        List<HelpDialog.LegendItem> items = new ArrayList<>();
        for (JCheckBox box : new JCheckBox[]{
                showUnsavedBox, showUnsavedAppliedBox, showUnsavedInitBox,
                showSavedBox, showSavedInitBox, showAppliedBox}) {
            if (box != null && box.isVisible()) {
                items.add(new HelpDialog.LegendItem(
                        box.getForeground(), box.getText(), stateDescription(box)));
            }
        }
        String introduction = twoStateModuleMode
                ? "Choose which row states to show. Each color reflects whether the value matches "
                        + "the selected profile's saved content."
                : "Choose which row states to show. Each row has one state; the legend explains what "
                        + "that state means and how its color relates to the profile and running configuration.";
        HelpDialog.showValues(this, introduction, items);
    }

    /**
     * The profile selector combo — the RIGHT end of the profile action
     * toolbar row (the former "Profile" titled box with its "Active:" label
     * was removed): it uses the SAME sizing as the appearance panel's
     * profile combo (the same prototype display value plus the shared
     * size-fix), so the two profile selectors look identical — same width,
     * same height and the same uniform gap between the buttons and the
     * combo in both panels.
     */
    private JComboBox<String> buildProfileSelector() {
        profileCombo = new JComboBox<>();
        profileCombo.setRenderer(new ProfileCellRenderer());
        profileCombo.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXXXX");
        ConfigurationUtils.fixComponentSize(profileCombo);
        // The collapsed selector's font carries the profile cues (italic for the
        // virtual (default), subclass cues such as the system tab's bold startup
        // profile) and its size is pinned to the widest cue so switching profiles
        // never changes the selector's width (the appearance panel's convention).
        fixProfileComboSize();
        updateProfileComboCollapsedStyle();
        profileCombo.addActionListener(e -> {
            if (!isProgrammaticSelection) {
                switchProfile();
            }
        });
        return profileCombo;
    }

    /**
     * The font style of a profile menu entry — the appearance-module cue
     * (default / launch) carried onto the logging tabs: the virtual (default)
     * entry (the L0 built-in baseline) reads <i>italic</i>. A subclass may add
     * its own cues (the system tab bolds the profile the app started with). The
     * style drives both the popup cells ({@link ProfileCellRenderer}) and the
     * COLLAPSED selector's font ({@link #updateProfileComboCollapsedStyle()}).
     *
     * @param name the profile menu entry
     * @return the {@link Font} style bits (0 = plain)
     */
    protected int profileEntryStyle(String name) {
        int style = 0;
        // The bold (initialized) profile cue is not used in the generic logging
        // profile panel: the subclasses (System/Node) add their own bold cue.
        if (DEFAULT_PROFILE_ENTRY.equals(name)) {
            style |= Font.ITALIC;
        }
        return style;
    }

    /**
     * Styles the profile selector's COLLAPSED (closed) display font. FlatLaf
     * paints the closed combo's value with the combo's own font (see
     * {@code FlatComboBoxUI.paintCurrentValue}: it copies the combo's font onto
     * the value cell), so the {@link ProfileCellRenderer} font only drives the
     * open dropdown — the closed selector gets the cue here, from the combo's
     * own font. The font is always set from the L&F-standard base font (never
     * derived from the combo's current font), so a stale style never survives
     * a profile switch or an L&F change: a cue-less entry reverts to plain.
     * The width stays constant for every cue — see {@link #fixProfileComboSize()}.
     */
    protected void updateProfileComboCollapsedStyle() {
        String selected = (String) profileCombo.getSelectedItem();
        if (selected == null) {
            return;
        }
        Font baseFont = UIManager.getFont("ComboBox.font");
        if (baseFont == null) {
            baseFont = profileCombo.getFont();
        }
        int style = profileEntryStyle(selected);
        profileCombo.setFont(style == Font.PLAIN ? baseFont : baseFont.deriveFont(style));
        Color foreground = isAppliedProfile(selected)
                ? GuiColors.getApplied()
                : (selected.equals(currentProfileName)
                        ? GuiColors.getSelected()
                        : UIManager.getColor("ComboBox.foreground"));
        profileCombo.setForeground(foreground != null ? foreground : GuiColors.getUnsaved());
    }

    /**
     * Pins the profile selector's size so it NEVER changes with the selected
     * profile's cue. The collapsed display is styled by changing the combo's
     * OWN font (see {@link #updateProfileComboCollapsedStyle()}), and the
     * 18-char prototype display value is measured with the combo's font — so
     * a bold / italic selection would otherwise widen (or shrink) the selector
     * on every switch. The WIDEST style (bold-italic, both cues at once) is
     * measured once against the prototype and the combo's preferred, minimum
     * and maximum width are pinned to it — the selector then renders at that
     * width for every profile, and the logging and appearance profile
     * selectors (the same prototype) keep identical intrinsic sizes. Re-run on
     * every L&F change (font metrics may change) from {@link #updateUI()}.
     */
    protected void fixProfileComboSize() {
        Font baseFont = UIManager.getFont("ComboBox.font");
        if (baseFont == null) {
            baseFont = profileCombo.getFont();
        }
        Font previous = profileCombo.getFont();
        // Clear any previous pin FIRST: getPreferredSize() returns the explicitly
        // set preferred size (a stale pin) instead of measuring — a re-pin
        // (a subclass renderer swap, an L&F change) must measure the NATURAL
        // size of the current renderer + font.
        profileCombo.setPreferredSize(null);
        profileCombo.setMinimumSize(null);
        profileCombo.setMaximumSize(null);
        profileCombo.setFont(baseFont.deriveFont(Font.BOLD | Font.ITALIC));
        Dimension widest = profileCombo.getPreferredSize();
        profileCombo.setFont(previous);
        profileCombo.setPreferredSize(widest);
        profileCombo.setMinimumSize(widest);
        profileCombo.setMaximumSize(new Dimension(widest.width, Short.MAX_VALUE));
    }

    /**
     * Profile combo renderer: in full mode the profile currently marked
     * <b>applied</b> for this module is painted in the applied (green) color
     * with a leading check icon (the two-state module mode has no applied
     * profile — {@link #isAppliedProfile(String)} is always false there), and
     * the profile currently <b>loaded</b> into the editor (the combo's
     * selection) is painted in the selected color, so both are
     * recognizable at a glance. The virtual "Default" entry counts as applied
     * when no explicit profile (or the reserved sample config) is the applied
     * marker. The status colors (applied green / selected blue) stay visible
     * even while the item is highlighted by the mouse in the open dropdown —
     * the database/Sqlite profile combo convention (see
     * {@link ConfigurationUtils#createProfileComboBoxRenderer}): only the
     * background follows the selection state.
     * <p>
     * Extends {@link DefaultListCellRenderer} (the L&F-standard cell renderer)
     * rather than a plain {@link JLabel}: the combo measures its size through
     * this renderer, and only the standard renderer measures the L&F-standard
     * cell size — a plain label is a couple of pixels smaller, which would
     * make this combo a different size than the appearance panel's profile
     * selector (the two must look identical).
     */
    private final class ProfileCellRenderer extends DefaultListCellRenderer {
        private final Icon appliedIcon = IconFontCache.buildIcon(FontAwesome.CHECK,
                GuiConstants.getHelpIconSize(), GuiColors.getApplied());

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                int index, boolean isSelected, boolean cellHasFocus) {
            String name = (String) value;
            setIcon(null);
            setText(name);
            // A profile with unsaved (workspace) edits carries the trailing
            // star — the node configuration panel's convention.
            if (hasDirtyProfileEdits(name)) {
                setText(name + " *");
            }
            // The font style of the entry (the appearance-module cue): the
            // virtual (default) entry reads italic (it marks the L0 built-in
            // baseline / the "no assignment" state), a subclass may add its own
            // cues (the system tab bolds the startup profile). The list's font
            // is the stable base, and deriveFont(style) REPLACES the style, so
            // the shared renderer never leaks a cue onto other rows.
            Font baseFont = list.getFont();
            setFont(baseFont.deriveFont(profileEntryStyle(name)));
            if (name != null && isAppliedProfile(name)) {
                setIcon(appliedIcon);
                setIconTextGap(4);
                // The applied (green) status color is applied in BOTH the
                // selected and the unselected state — it stays visible even
                // while the item is highlighted in the open dropdown (only the
                // background follows the selection state).
                setForeground(GuiColors.getApplied());
            } else if (name != null && name.equals(currentProfileName)) {
                // The profile loaded into the editor is selected, not saved-state.
                setForeground(GuiColors.getSelected());
            } else {
                Color listForeground = UIManager.getColor("List.foreground");
                setForeground(isSelected ? list.getSelectionForeground()
                        : (listForeground != null ? listForeground : GuiColors.getUnsaved()));
            }
            setBackground(isSelected ? list.getSelectionBackground() : list.getBackground());
            return this;
        }
    }

    /**
     * @return true when the given profile entry is the one currently applied
     *         for this module. In the two-state module mode there is no
     *         applied concept at all (the profile is a definition only), so
     *         this is always false.
     */
    protected boolean isAppliedProfile(String name) {
        if (twoStateModuleMode || name == null) {
            return false;
        }
        if (DEFAULT_PROFILE_ENTRY.equals(name)) {
            // A default marker (missing/blank, canonical "default" or the legacy
            // "logging-default") means the built-in Default is applied: all
            // these marker values are equivalent.
            return ReservedNames.isDefaultMarker(appliedProfileName);
        }
        return name.equals(appliedProfileName);
    }

    private JComponent buildLevelEditor() {
        // Build the row data model (value-typed: a log level → combo, anything else → text).
        Map<String, String> defaults = provider.getProfile().getDefaults();
        for (Map.Entry<String, String> entry : defaults.entrySet()) {
            addRow(entry.getKey(), entry.getKey(), entry.getValue());
        }
        // The grid is re-rendered by renderEditorRows(); the initial render happens here.
        editorGrid = new RowTablePanel(new AlignedColumnsLayout(4), 2, 0);
        editorGrid.setOpaque(false);
        editorGrid.setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 0));
        buildAddKeyControls();
        renderEditorRows();

        // The live search box lives on the search row ABOVE this frame (the
        // top area, see buildSearchRow) — NOT inside it. It is added to the
        // filter box by enableSearch() (called from the constructor): hiding
        // a panel inside a FlowLayout does not stick (FlowLayout force-shows
        // hidden children), so "enabled" = "present".
        // The row search behaves exactly like the node configuration panel's:
        // it highlights the matching parts, shows the "current/total" counter
        // and the chevron/Enter match navigation, and follows the active match
        // (a stronger band + scroll into view).
        searchPanel = new SearchMatchPanel(
                "Filter the logger rows by label, key, or value (live, case-insensitive, with match navigation)");
        searchPanel.setSearchTextListener(text -> {
            renderEditorRows();
            showActiveSearchMatch(); // a new query follows its first match
        });
        searchPanel.setSearchNavigationListener(this::navigateSearch);
        searchPanel.setEnterListener(() -> navigateSearch(true));
        searchPanel.setChevronsVisible(false);

        // The single outer titled border is the only frame; the frameless
        // scroll pane lets every row, including the add section, remain
        // reachable in a short window.
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(BorderFactory.createTitledBorder("Logging Levels"));
        if (ModuleIds.NODE.equals(moduleId)) {
            legacyDatabaseLoggerWarning = new JLabel("<html>Legacy Hikari, jOOQ or JDBC levels in this profile "
                    + "are ignored and preserved. Configure them under System logging.</html>");
            legacyDatabaseLoggerWarning.setVisible(false);
            wrap.add(legacyDatabaseLoggerWarning, BorderLayout.NORTH);
        }
        // Match the configuration category rows' 10px content inset after
        // accounting for the titled frame's own interior inset.
        JPanel gridWrap = new JPanel(new MigLayout("insets 0 5 0 5, fillx", "[grow]", "[]8[]"));
        gridWrap.setOpaque(false);
        gridWrap.add(editorGrid.createLayer(), "growx, top, wrap");
        gridWrap.add(buildAddKeyRowCell(), "growx, top");
        JScrollPane scroll = new JScrollPane(gridWrap);
        // An explicit EMPTY border (not null): the L&F walk of every theme
        // change reinstalls the scroll pane's UI and replaces the border only
        // when it is null (or a UIResource). A null border would therefore get
        // the L&F's default scroll border (a second, inner frame inside the
        // titled panel) on the FIRST theme switch and keep it even after
        // switching back — the borderless state is never restored. The empty
        // border is preserved on every switch, in both directions.
        scroll.setBorder(BorderFactory.createEmptyBorder());
        // Horizontal overflow scrolls like the other configuration surfaces:
        // narrowing the window surfaces a horizontal scrollbar instead of
        // clipping the value combos at the right edge.
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        editorGrid.trackViewport(scroll.getViewport());
        wrap.add(scroll, BorderLayout.CENTER);
        return wrap;
    }

    /**
     * Creates the add-key row's controls ONCE (persistent across re-renders —
     * typed text must survive a row re-render): the key input, the initial
     * VALUE input (a plain text field or, while the "log level" checkbox is
     * selected, the non-editable level combo) and the flat "+" button — the
     * node-configuration list editors' plus (no text label, no leading
     * "+" character). The ONE "+" button adds the key with the value kind
     * the checkbox selected.
     */
    private void buildAddKeyControls() {
        // The module's suggested logging keys (see LoggingKeyCatalog) decide the key input's
        // kind: a curated scope (system / node) gets an editable dropdown
        // of its keys (selecting one auto-fills its default value + type); a module with no
        // curated keys (e.g. a test module) keeps the plain text field and no info icons.
        keySuggestions = LoggingKeyCatalog.suggestionsForModule(provider.getModuleId());
        if (keySuggestions.isEmpty()) {
            keyInput = buildKeyTextField();
        } else {
            keyCombo = buildKeyCombo();
            bindKeyComboSearchListener();
        }

        // The key's INITIAL VALUE: two editors share one cell — the plain
        // text input (the default) or, while the "log level" checkbox is
        // selected, the classic non-editable level combo (the same dropdown
        // the log-level rows use).
        keyValueInput = new ConfigurationUtils.StandardHeightTextField();
        ConfigurationUtils.styleInputComponent(keyValueInput);
        keyValueInput.setToolTipText("The key's initial value (plain text)");
        keyValueInput.addActionListener(e -> addKeyButton.doClick()); // Enter key
        keyLevelInput = new ConfigurationUtils.StandardHeightComboBox<>(LOG_LEVELS);
        keyLevelInput.setSelectedItem("INFO");
        keyLevelInput.setToolTipText("The key's initial log level");
        // The JDK this project builds against has NO javax.swing.CardLayout,
        // so the cell sizes its single VISIBLE editor to the whole cell
        // itself (CardLayout semantics, hand-rolled below).
        keyValueCell = new JPanel(null) {
            /**
             * The cell reports the VISIBLE editor's preferred size (the MAX of
             * both would let a taller hidden level combo inflate the row).
             * The visible editor fills the cell (see doLayout), so it renders
             * at exactly the cell's bounds — the same width and height as the
             * level rows' editors beside it.
             */
            @Override
            public Dimension getPreferredSize() {
                return (keyValueInput.isVisible() ? keyValueInput : keyLevelInput).getPreferredSize();
            }

            @Override
            public void doLayout() {
                for (Component child : getComponents()) {
                    if (child.isVisible()) {
                        child.setBounds(0, 0, getWidth(), getHeight());
                    }
                }
            }
        };
        keyValueCell.setOpaque(false);
        // One editor visible at a time; the visible one fills the WHOLE cell,
        // so both states render the editor at exactly the same geometry —
        // the same box the level rows' editors fill.
        keyValueCell.add(keyValueInput);
        keyValueCell.add(keyLevelInput);
        keyValueInput.setVisible(true);
        keyLevelInput.setVisible(false);

        keyLevelTypeBox = new JCheckBox("log level");
        keyLevelTypeBox.setToolTipText(
                "Log level value<br><br>Selected: the key's value is a predefined log level (INFO, FINE, ...); "
                        + "unselected: a plain text value.");
        keyLevelTypeBox.addActionListener(e -> showKeyValueEditor(keyLevelTypeBox.isSelected()));

        addKeyButton = new FlatPlusButton();
        addKeyButton.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addKeyButton.setToolTipText("Add key");
        addKeyButton.addActionListener(e -> addKeyFromRow());
    }

    /** Shows the value editor of the add-key row the "log level" checkbox selected. */
    private void showKeyValueEditor(boolean level) {
        if (keyValueCell != null) {
            keyValueInput.setVisible(!level);
            keyLevelInput.setVisible(level);
            keyValueCell.revalidate();
            keyValueCell.repaint();
        }
    }

    /**
     * The plain-text "key" input (the module has no curated keys, so the add-key row offers no
     * dropdown and no info icons). The SAME unified input metrics as the value fields — the height
     * live-tracks the standard control height, so it stays in line with its combo siblings under
     * every appearance font.
     */
    private JTextField buildKeyTextField() {
        JTextField field = new ConfigurationUtils.StandardHeightTextField();
        ConfigurationUtils.styleInputComponent(field);
        field.setToolTipText("Type a key (e.g. com.example.MyApp.level), then press '+' (or Enter) to add it");
        field.addActionListener(e -> addKeyButton.doClick()); // Enter key
        return field;
    }

    /**
     * The editable "key" dropdown (the module has curated keys): the list holds the module's
     * suggested keys that are not already rows (recomputed on add/remove via
     * {@link #refreshKeyComboModel}). Selecting a key auto-fills its default value and value-type
     * (see {@link #applyKeySelection}); typing a key outside the list is allowed (editable) and
     * leaves the value for the user to set.
     */
    private JComboBox<String> buildKeyCombo() {
        keyComboModel = new FilteredComboBoxModel<>(
                keyOptions(), FilteredComboBoxModel.MatchMode.CONTAINS);
        JComboBox<String> combo = new ConfigurationUtils.StandardHeightComboBox<>();
        combo.setModel(keyComboModel);
        combo.setEditable(true);
        combo.setPrototypeDisplayValue("com.example.logger.level");
        combo.setMaximumRowCount(Math.min(KEY_COMBO_MAX_VISIBLE_ROWS, Math.max(1, keyComboModel.getSize())));
        ConfigurationUtils.styleComboEditor(combo);
        // Start empty (like the plain field): the constructor selects the first option, but the
        // "Add key" row should begin blank — the user picks a key (or types one).
        combo.setSelectedItem(null);
        JComponent editor = (JComponent) combo.getEditor().getEditorComponent();
        if (editor instanceof JTextField textField) {
            textField.setText("");
        }
        combo.setToolTipText("Pick a key from the list (or type your own), then press '+' to add it. "
                + "Picking a suggested key auto-fills its default value.");
        // Selecting a suggested key (from the list, or by committing a typed match) auto-fills its
        // default value + type. Adding stays the explicit "+" action — the combo's action fires on
        // selection, so it must NOT also add (it would add the pre-selection value).
        combo.addActionListener(e -> {
            Object selected = combo.getSelectedItem();
            if (selected != null && !isProgrammaticChange) {
                applyKeySelection((String) selected);
            }
        });
        return combo;
    }

    /** Rebinds the key-search listener after construction or an L&F editor replacement. */
    private void bindKeyComboSearchListener() {
        if (keyComboEditorBinding != null && keyComboDocumentListener != null) {
            keyComboEditorBinding.getDocument().removeDocumentListener(keyComboDocumentListener);
        }
        keyComboEditorBinding = null;
        keyComboDocumentListener = null;
        if (keyCombo == null || !keyCombo.isEditable()) {
            return;
        }
        JComponent editorComponent = (JComponent) keyCombo.getEditor().getEditorComponent();
        JTextField field = editorTextField(editorComponent);
        if (field == null) {
            return;
        }
        DocumentListener listener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                scheduleKeyComboFiltering();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                scheduleKeyComboFiltering();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                scheduleKeyComboFiltering();
            }
        };
        field.getDocument().addDocumentListener(listener);
        keyComboEditorBinding = field;
        keyComboDocumentListener = listener;
    }

    /** Debounces model changes until the current key-document update has completed. */
    private void scheduleKeyComboFiltering() {
        if (keyComboFiltering) {
            return;
        }
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::scheduleKeyComboFiltering);
            return;
        }
        if (keyComboFilterPending) {
            return;
        }
        keyComboFilterPending = true;
        SwingUtilities.invokeLater(() -> {
            keyComboFilterPending = false;
            refreshFilteredKeyComboModel();
        });
    }

    /** Filters the suggested keys by the current text while preserving the editor text and caret. */
    private void refreshFilteredKeyComboModel() {
        if (keyCombo == null) {
            return;
        }
        JComponent editorComponent = (JComponent) keyCombo.getEditor().getEditorComponent();
        JTextField field = editorTextField(editorComponent);
        String query = field == null ? "" : field.getText();
        int caret = field == null ? 0 : field.getCaretPosition();
        boolean popupWasVisible = keyCombo.isPopupVisible();
        boolean clearingFilter = !keyComboModel.getFilter().isEmpty() && query.isEmpty();
        String normalizedQuery = query.toLowerCase(Locale.ROOT);
        boolean previousProgrammaticChange = isProgrammaticChange;
        keyComboFiltering = true;
        isProgrammaticChange = true;
        try {
            keyComboModel.setFilter(normalizedQuery);
            keyCombo.setSelectedItem(query.isEmpty() ? null : query);
            keyCombo.setMaximumRowCount(
                    Math.min(KEY_COMBO_MAX_VISIBLE_ROWS, Math.max(1, keyComboModel.getSize())));

            editorComponent = (JComponent) keyCombo.getEditor().getEditorComponent();
            field = editorTextField(editorComponent);
            if (field != null) {
                if (!query.equals(field.getText())) {
                    field.setText(query);
                }
                field.setCaretPosition(Math.min(caret, query.length()));
            }
        } finally {
            isProgrammaticChange = previousProgrammaticChange;
            keyComboFiltering = false;
        }

        LoggingKeyCatalog.KeySuggestion exactMatch = findSuggestion(query);
        if (exactMatch != null) {
            applyKeySelection(exactMatch.key());
        }
        if (keyComboModel.getSize() == 0) {
            if (keyCombo.isPopupVisible()) {
                keyCombo.hidePopup();
            }
        } else if (keyCombo.isShowing()
                && (popupWasVisible || ((clearingFilter || !query.isEmpty()) && field != null && field.hasFocus()))
                && !keyCombo.isPopupVisible()) {
            keyCombo.showPopup();
        }
    }

    /** The module's suggested keys that are not already editor rows (the dropdown options). */
    private List<String> keyOptions() {
        List<String> options = new ArrayList<>();
        for (LoggingKeyCatalog.KeySuggestion suggestion : keySuggestions) {
            if (!rowEditors.containsKey(suggestion.key())) {
                options.add(suggestion.key());
            }
        }
        return options;
    }

    /**
     * Auto-fills the add-key row for a curated key: a log-level default selects the "log level"
     * checkbox and pre-fills the level combo, any other default pre-fills the plain value field.
     * A key outside the catalog is ignored (the user controls its value and type).
     */
    private void applyKeySelection(String key) {
        LoggingKeyCatalog.KeySuggestion suggestion = findSuggestion(key);
        if (suggestion == null) {
            return;
        }
        boolean level = isLogLevel(suggestion.defaultValue());
        isProgrammaticChange = true;
        try {
            keyLevelTypeBox.setSelected(level);
            showKeyValueEditor(level);
            if (level) {
                keyLevelInput.setSelectedItem(suggestion.defaultValue());
            } else {
                keyValueInput.setText(suggestion.defaultValue());
            }
        } finally {
            isProgrammaticChange = false;
        }
    }

    /**
     * The add-key row's current key: the typed text (plain field) or the combo's editor text (the
     * selected key or a typed one).
     */
    private String keyText() {
        if (keyInput != null) {
            return keyInput.getText().trim();
        }
        if (keyCombo != null) {
            String text = editableComboText(keyCombo);
            return text == null ? "" : text.trim();
        }
        return "";
    }

    /** Clears the add-key row's key input (the field or the combo's editor + selection). */
    private void clearKeyInput() {
        if (keyInput != null) {
            keyInput.setText("");
        } else if (keyCombo != null) {
            keyCombo.setSelectedItem(null);
            JComponent editor = (JComponent) keyCombo.getEditor().getEditorComponent();
            if (editor instanceof JTextField textField) {
                textField.setText("");
            }
        }
    }

    /**
     * Rebuilds the key dropdown's options after a row was added or removed (the module's
     * suggested keys minus the current rows). Guarded: setting the model fires the combo's own
     * item events, which must not re-trigger the auto-fill.
     */
    private void refreshKeyComboModel() {
        if (keyCombo == null) {
            return;
        }
        keyComboModel.setItems(keyOptions());
        refreshFilteredKeyComboModel();
    }

    /** The curated suggestion for a key, or {@code null} when the key is outside the catalog. */
    private LoggingKeyCatalog.KeySuggestion findSuggestion(String key) {
        for (LoggingKeyCatalog.KeySuggestion suggestion : keySuggestions) {
            if (suggestion.key().equals(key)) {
                return suggestion;
            }
        }
        return null;
    }

    /**
     * The row-end info icon (the flat {@code QUESTION_CIRCLE} in the palette's help-icon color,
     * the same glyph the appearance "help" buttons use). Clicking it shows the key's description
     * from {@link LoggingKeyCatalog} in the structured {@link HelpDialog}. {@code keySupplier}
     * yields the key at click time — a data row passes its fixed key, the add-key row passes the
     * currently typed/selected key ({@link #keyText}).
     */
    private JButton buildInfoButton(java.util.function.Supplier<String> keySupplier) {
        FlatIconButton info = new FlatIconButton();
        info.setIcon(IconFontCache.buildIcon(FontAwesome.QUESTION_CIRCLE,
                GuiConstants.getHelpIconSize(), GuiColors.getHelpIcon()));
        info.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        info.setToolTipText("What this key controls (click for details)");
        info.addActionListener(e -> showKeyInfoDialog(keySupplier.get()));
        return info;
    }

    /**
     * Shows the "what does this key do" popup: the key as the title and its user-facing
     * description (from {@link LoggingKeyCatalog}) as the body — the same structured
     * {@link HelpDialog} family as the panel's help. A key outside the catalog (a user-typed one)
     * gets a generic description instead.
     */
    private void showKeyInfoDialog(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        String description = LoggingKeyCatalog.descriptionFor(key);
        JPanel content = HelpDialog.content();
        content.add(HelpDialog.title(key));
        content.add(Box.createVerticalStrut(8));
        content.add(HelpDialog.paragraph(description != null ? description
                : "Custom logging key. Set its value (a log level such as INFO, or any text) and "
                        + "press &quot;+&quot; to add it."));
        HelpDialog.show(this, "Logging key", content);
    }

    /**
     * Adds the key from the add-key row: the initial value is the level
     * combo's selection while the "log level" checkbox is selected, the
     * typed plain text otherwise. The row's editor kind follows the value
     * itself ({@link #makeEditor}: a level value gets the non-editable
     * level combo, anything else the editable text combo). After adding the
     * key and value inputs reset; the checkbox keeps its state (the mode
     * applies to the next add as well).
     */
    private void addKeyFromRow() {
        String key = keyText();
        if (key.isEmpty() || rowEditors.containsKey(key)) {
            return;
        }
        if (ModuleIds.NODE.equals(moduleId) && LoggingKeyCatalog.isSharedDatabaseLoggerKey(key)) {
            JOptionPane.showMessageDialog(this, "Hikari, jOOQ and JDBC driver levels are shared across "
                    + "profiles. Configure this key under System logging.", "System logging",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String value = keyLevelTypeBox.isSelected()
                ? String.valueOf(keyLevelInput.getSelectedItem())
                : keyValueInput.getText().trim();
        addRow(key, key, value);
        clearKeyInput();
        keyValueInput.setText("");
        keyLevelInput.setSelectedItem("INFO");
        refreshKeyComboModel();
        // A new key changes the profile's dirty state (a value absent from the
        // saved profile is unsaved) — recompute/re-render so the new row's star is
        // correct, then sync the profile combo's dirty star immediately.
        reevaluateRowStates();
        syncWorkspaceForSelectedProfile();
    }

    /**
     * The add-key section shares the configured rows' aligned columns.
     * The key input is on the left; the initial value and its value-type
     * checkbox are on the right, with the checkbox right-aligned below the
     * input and the add action beside it.
     */
    private JComponent buildAddKeyRowCell() {
        JPanel addSection = new JPanel(new AlignedColumnsLayout(0));
        addSection.setOpaque(false);

        JPanel keyInputCell = new JPanel(new BorderLayout());
        keyInputCell.setOpaque(false);
        keyInputCell.add(keyInput != null ? keyInput : keyCombo, BorderLayout.NORTH);

        boolean catalog = !keySuggestions.isEmpty();
        // The value column: the initial-value cell and the "+" — and, for a curated module, the
        // row's info icon at the very end (the same rightmost icon column as the logger rows).
        String valueCols = catalog
                ? "[grow][" + actionColumnWidth() + "px, grow 0][" + actionColumnWidth() + "px, grow 0]"
                : "[grow][" + actionColumnWidth() + "px, grow 0]";
        JPanel valueColumn = new JPanel(new MigLayout("insets 0, fillx, aligny top", valueCols, "[]2[]"));
        valueColumn.setOpaque(false);
        valueColumn.add(keyValueCell, "growx");
        valueColumn.add(addKeyButton, "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP
                + ", w " + actionColumnWidth() + "!, growx" + (catalog ? "" : ", wrap"));
        if (catalog) {
            valueColumn.add(buildInfoButton(this::keyText), "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP
                    + ", w " + actionColumnWidth() + "!, growx, wrap");
        }
        valueColumn.add(keyLevelTypeBox, "alignx right");

        addSection.add(keyInputCell);
        addSection.add(valueColumn);
        return addSection;
    }

    private int minimumLabelColumnWidth() {
        int width = keyCombo != null ? keyCombo.getMinimumSize().width
                : keyInput != null ? keyInput.getMinimumSize().width : 0;
        for (JLabel label : rowLabelComponents.values()) {
            width = Math.max(width, label.getPreferredSize().width);
        }
        return width;
    }

    /** Keeps both grids aligned while allowing the value column to shrink independently. */
    private final class AlignedColumnsLayout extends GridLayout {
        private AlignedColumnsLayout(int verticalGap) {
            super(0, 2, GuiConstants.KEY_VALUE_GAP, verticalGap);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            Dimension size = super.minimumLayoutSize(parent);
            int valueWidth = 0;
            for (int i = 1; i < parent.getComponentCount(); i += 2) {
                valueWidth = Math.max(valueWidth, parent.getComponent(i).getMinimumSize().width);
            }
            Insets insets = parent.getInsets();
            size.width = insets.left + insets.right + minimumLabelColumnWidth() + getHgap() + valueWidth;
            return size;
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Dimension size = super.preferredLayoutSize(parent);
            size.width = minimumLayoutSize(parent).width;
            return size;
        }

        @Override
        public void layoutContainer(Container parent) {
            super.layoutContainer(parent);
            Insets insets = parent.getInsets();
            int available = parent.getWidth() - insets.left - insets.right - getHgap();
            int labelWidth = minimumLabelColumnWidth();
            int valueWidth = Math.max(0, available - labelWidth);
            for (int i = 0; i < parent.getComponentCount(); i++) {
                Component child = parent.getComponent(i);
                boolean labelColumn = i % 2 == 0;
                child.setBounds(labelColumn ? insets.left : insets.left + labelWidth + getHgap(),
                        child.getY(), labelColumn ? labelWidth : valueWidth, child.getHeight());
            }
        }
    }

    /**
     * The fixed width of the rows' action-icon column: the WIDER of the
     * (flat, borderless) trash icon button and the flat "+" (measured once,
     * from prototypes that mirror the real buttons' exact footprint). Every
     * row shares the column, so the input-to-icon margin is identical on the
     * add row and the level rows and the icons line up in a column.
     */
    private int actionColumnWidth() {
        if (actionColumnWidth == 0) {
            JButton protoTrash = new FlatIconButton();
            protoTrash.setIcon(IconFontCache.buildIcon(FontAwesome.TRASH,
                    GuiConstants.getHelpIconSize(), GuiColors.getContrastRed()));
            JButton protoInfo = new FlatIconButton();
            protoInfo.setIcon(IconFontCache.buildIcon(FontAwesome.QUESTION_CIRCLE,
                    GuiConstants.getHelpIconSize(), GuiColors.getHelpIcon()));
            FlatPlusButton protoPlus = new FlatPlusButton();
            actionColumnWidth = Math.max(protoTrash.getPreferredSize().width,
                    Math.max(protoInfo.getPreferredSize().width, protoPlus.getPreferredSize().width));
        }
        return actionColumnWidth;
    }

    private void addRow(String label, String key, String defaultValue) {
        String display = (label != null && !label.isBlank()) ? label : key;
        JComponent editor = makeEditor(key, defaultValue);
        rowEditors.put(key, editor);
        rowLabels.put(key, display);
        rowDefaults.put(key, defaultValue == null ? "" : defaultValue);
        if (isLogLevel(defaultValue)) {
            levelRowKeys.add(key);
        }
        addEditorChangeListener(key, editor);
        renderEditorRows();
    }

    /** Registers the "editor changed → re-evaluate derived row state" listener. */
    private void addEditorChangeListener(String key, JComponent editor) {
        // The combo's action listener lives on the combo itself (the L&F walk
        // keeps it), so it is attached exactly once.
        if (editor instanceof JComboBox<?> combo) {
            combo.addActionListener(e -> {
                if (isProgrammaticChange) {
                    return;
                }
                handleEditorValueChange(key);
            });
        }
        bindRowDocumentListener(key, editor);
    }

    /**
     * (Re-)binds the row's document listener onto the row's CURRENT text
     * component, detaching any previous binding first. The editable combo's
     * editor text IS the row's value — plain typing changes the editor item
     * without firing the combo's action, so its changes are tracked through
     * the editor field's document. (An L&F walk replaces that field — this
     * is what {@link #rebindRowDocumentListeners()} re-runs.)
     */
    private void bindRowDocumentListener(String key, JComponent editor) {
        DocumentListener previous = rowDocumentListeners.remove(key);
        JTextField previousField = rowListenerBindings.remove(key);
        if (previous != null && previousField != null) {
            previousField.getDocument().removeDocumentListener(previous);
        }
        JTextField target = rowTextField(editor);
        if (target == null) {
            return;
        }
        DocumentListener listener;
        if (editor instanceof JComboBox<?>) {
            // Editable combos: the programmatic-change guard applies (profile
            // loads / baseline model rebuilds set the editor text directly).
            listener = new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    if (!isProgrammaticChange) {
                        scheduleEditorValueChange(key);
                    }
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    if (!isProgrammaticChange) {
                        scheduleEditorValueChange(key);
                    }
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                }
            };
        } else {
            // Plain text fields: every document change is a user edit.
            listener = new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    scheduleEditorValueChange(key);
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    scheduleEditorValueChange(key);
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    scheduleEditorValueChange(key);
                }
            };
        }
        target.getDocument().addDocumentListener(listener);
        rowDocumentListeners.put(key, listener);
        rowListenerBindings.put(key, target);
    }

    /** Coalesces document events and evaluates the final value on the next EDT turn. */
    private void scheduleEditorValueChange(String key) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> scheduleEditorValueChange(key));
            return;
        }
        if (!pendingEditorUpdates.add(key)) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            pendingEditorUpdates.remove(key);
            if (rowEditors.containsKey(key)) {
                handleEditorValueChange(key);
            }
        });
    }

    /**
     * Re-binds every row's document listener onto the row's CURRENT text
     * component — run after the L&F walk (an editable combo's
     * {@code updateUI()} replaces its editor text field, leaving the previous
     * listener on the detached field: typing would then silently stop
     * refreshing the row state until the rows are rebuilt). Rows whose binding
     * is still on the live field are skipped.
     */
    private void rebindRowDocumentListeners() {
        for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
            JTextField bound = rowListenerBindings.get(entry.getKey());
            JTextField current = rowTextField(entry.getValue());
            if (bound == current) {
                continue;
            }
            bindRowDocumentListener(entry.getKey(), entry.getValue());
        }
    }

    /**
     * The text component a row's value flows through: the editable combo's
     * editor text field, the plain text field itself, or null for a
     * non-editable (log-level) combo (whose value is the model selection).
     */
    private static JTextField rowTextField(JComponent editor) {
        if (editor instanceof JComboBox<?> combo && combo.isEditable()) {
            JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
            return editorTextField(editorComponent);
        }
        return editor instanceof JTextField textField ? textField : null;
    }

    /**
     * Recomputes the {@link RowState} of every row (no UI updates — the
     * caller re-renders or restyles) with the shared four-state model and
     * the two logging-profile initialization comparisons:
     * <ul>
     * <li><b>Unsaved</b> — the editor value differs from BOTH the selected
     *     profile's saved (on-disk) content and the applied
     *     baseline: a dirty, not yet saved edit (while the virtual Default
     *     entry is selected, anything deviating from the built-in default,
     *     since Default cannot be saved).</li>
     * <li><b>Unsaved Applied</b> — the editor value differs from the saved
     *     content but matches the applied baseline: a dirty edit matching
     *     the current applied reference.</li>
     * <li><b>Unsaved Init</b> — the editor value differs from saved and
     *     applied but still matches the initialization snapshot.</li>
     * <li><b>Saved</b> — the editor value matches the saved content but
     * differs from both the init snapshot and applied baseline.</li>
     * <li><b>Saved Init</b> — the editor value matches saved and the init
     *     snapshot but differs from the applied baseline.</li>
     * <li><b>Saved Applied</b> — the value matches both the saved content
     *     and the applied baseline.</li>
     * </ul>
     * A key the profile does not define falls back to the built-in default
     * for saved, init, and applied references. For the virtual Default entry
     * the saved and init baselines share the reserved default file's content
     * (the same source), so the init comparison adds nothing and the entry
     * keeps the original four-state resolver. Invoked on every editor value
     * change and before every full re-render.
     */
    protected void recomputeRowStates() {
        rowStates.clear();
        rowSavedValues.clear();
        rowInitValues.clear();
        rowAppliedValues.clear();
        String selected = selectedProfileName();
        boolean selectedIsDefault = selected == null || DEFAULT_PROFILE_ENTRY.equals(selected);
        // When no profile is selected (or the reserved "Default" name is
        // selected), the saved (and init) content is the on-disk default file
        // (the runtime truth an unassigned owner starts with) — a key the
        // file does not define falls back to the built-in row default below.
        Properties selectedProps = selectedIsDefault
                ? loadProfilePropsSafely(LoggingProfileRepository.RESERVED_PROFILE_NAME)
                : loadProfilePropsSafely(selected);
        // The two-state module mode keeps no initialization snapshot: the init
        // baseline shares the saved source (the init dimension is unused there —
        // the rows derive UNSAVED / SAVED only, see resolveRowState).
        Properties selectedInitProps = (twoStateModuleMode || selectedIsDefault)
                ? selectedProps
                : initSnapshotFor(selected);

        for (String key : rowKeys()) {
            String value = editorValueOf(key);
            if (value == null) {
                value = "";
            }
            String def = defaultRowValue(key);

            // The saved (on-disk) baseline: the selected profile's content
            // (a key the profile does not define falls back to the built-in
            // default as the reference). For the virtual Default entry the
            // saved content IS the reserved default file's content.
            String inProfile = selectedProps.getProperty(key);
            String saved = inProfile != null ? inProfile : def;

            String fromInit = selectedInitProps.getProperty(key);
            String init = fromInit != null ? fromInit : def;

            // In the generic module panel this is a comparison-only
            // reference. Node-hosted panels use their per-node baseline.
            String applied = appliedValues.get(key);
            if (applied == null) {
                applied = def;
            }

            RowState state = resolveRowState(key, value, saved, init, applied, selectedIsDefault);
            rowStates.put(key, state);
            // The baselines stay available for the value combos' per-item
            // dropdown coloring (each entry is judged against THIS row's
            // saved / applied value).
            rowSavedValues.put(key, saved);
            rowInitValues.put(key, init);
            rowAppliedValues.put(key, applied);
        }
    }

    /**
     * Derives the per-row state from the editor value and the row's reference
     * baselines (all already default-fallbacked: a key the selected profile
     * does not define reads its built-in default here). The two-state module
     * mode uses {@link RowStateResolver#resolveTwoState} (the profile is a
     * definition only — no applied baseline, no init snapshot). In full mode
     * the generic module panel uses the full six-state model
     * ({@link RowStateResolver}); the virtual Default entry keeps the original
     * four-state resolver (its saved and init baselines share one source, so
     * the init comparison adds nothing).
     * <p>
     * Node-hosted panels override this with their own state model (e.g. the
     * node profile logging panel's four-state matrix, which keeps no init
     * snapshot). Whether an applied baseline exists at all is reported by
     * {@link #hasAppliedBaseline()}.
     * </p>
     *
     * @param key               the row key
     * @param editorValue       the value currently in the row's editor
     * @param savedValue        the selected profile's saved (on-disk) value (never null, default-fallbacked)
     * @param initValue         the value captured when the profile editor initialized (never null, default-fallbacked)
     * @param appliedValue      the applied comparison value (never null, default-fallbacked when the loaded baseline lacks the key)
     * @param selectedIsDefault whether the virtual Default entry is selected
     * @return the row's derived {@link RowState}
     */
    protected RowState resolveRowState(String key, String editorValue, String savedValue, String initValue,
            String appliedValue, boolean selectedIsDefault) {
        if (isNoProfileTwoStateMode()) {
            // No file-backed profile: derive the applied two-state only (the
            // editor is judged against the running applied baseline) — the
            // saved / init axes have no on-disk source to compare against.
            return RowStateResolver.resolveAppliedTwoState(editorValue, appliedValue);
        }
        if (twoStateModuleMode) {
            return RowStateResolver.resolveTwoState(editorValue, savedValue);
        }
        return selectedIsDefault
                ? RowStateResolver.resolve(editorValue, savedValue, appliedValue)
                : RowStateResolver.resolve(editorValue, savedValue, appliedValue, initValue);
    }

    /**
     * Whether this panel is in the no-profile two-state mode (plan §4.2): the
     * host no-profile flag is enabled, the static module-definition two-state
     * mode is off, and the module has NO file-backed profiles (the repository
     * is the single source of truth for the profile count). In this mode the
     * rows derive the applied two-state (applied / not-applied) and the Apply
     * button performs the no-profile Apply (pushing the editor values to the
     * running context). The generic full-mode panel and the two-state module
     * definition tabs never enter it.
     *
     * @return true when the no-profile two-state model is active
     */
    protected boolean isNoProfileTwoStateMode() {
        return noProfileTwoStateEnabled && !twoStateModuleMode && fileProfileCount == 0;
    }

    /**
     * The number of file-backed (on-disk) profiles for this module — the single
     * source of truth for the dynamic 2↔4 mode decision (plan §4.2). Re-read
     * from the repository on every {@link #refreshProfileList()}; never
     * duplicated panel-locally.
     *
     * @return how many file-backed profiles the repository lists for the module
     */
    protected int profileCount() {
        return fileProfileCount;
    }

    /**
     * Enables or disables the no-profile two-state model on this host panel
     * (plan F2/§4.2). The generic full-mode panel and the two-state module
     * definition tabs leave this off (they always use the saved-axis / four-state
     * model); the System and Node host panels enable it after construction so
     * that, while the module has NO file-backed profiles, the rows derive the
     * applied two-state (applied / not-applied) and the Apply button pushes the
     * editor values to the running context.
     * <p>
     * Toggling the flag re-evaluates the {@link #isNoProfileTwoStateMode()}
     * outcome: the "Show values" filter relabels to the applied axis (or back)
     * and the row states / colors re-derive under the new mode. The applied
     * baseline is intentionally kept (R5) so the 4↔2 coloring stays consistent
     * against the running context across the switch.
     * </p>
     *
     * @param enabled true for the no-profile two-state model, false for the
     *                full four-state / saved-axis model
     */
    protected void setNoProfileTwoStateEnabled(boolean enabled) {
        boolean before = isNoProfileTwoStateMode();
        noProfileTwoStateEnabled = enabled;
        updateStatusFilterForMode();
        if (before != isNoProfileTwoStateMode()) {
            reevaluateRowStates();
        }
    }

    /**
     * Registers the host's no-profile Apply hook (plan F2/§4.3). When the panel
     * is in the no-profile two-state mode and the user presses Apply (with no
     * file-backed profile selected), the current editor values are handed to
     * this hook so the host can push them to its running logging context
     * (System / Node each use their own applier). The core then overrides the
     * applied baseline with those values so every row re-reads as applied
     * (green).
     *
     * @param hook the no-profile Apply hook, or null to clear it (a null hook
     *             leaves the no-profile Apply a no-op)
     */
    protected void setApplyNoProfileHook(java.util.function.Consumer<java.util.Properties> hook) {
        this.applyNoProfileHook = hook;
        updateProfileActionButtons();
    }

    /**
     * Recomputes the derived row states and re-renders the row grid. Use it for
     * <em>structural</em> changes only: profile selection, save/apply/rename/
     * delete/refresh, default reset, filter toggles. The
     * re-render removes and re-adds every row editor, so per-keystroke value
     * changes must go through {@link #handleEditorValueChange(String)} instead,
     * which updates the existing rows in place and keeps the keyboard focus.
     */
    protected void reevaluateRowStates() {
        recomputeRowStates();
        rebuildValueComboModels();
        renderEditorRows();
        updateProfileActionButtons();
    }

    /**
     * @return true when the row's current editor value differs from the
     *         selected profile's saved content — i.e. it has a
     *         pending (unsaved) change. The comparison is made DIRECTLY
     *         against the row's saved baseline ({@code rowSavedValues}), not
     *         against the derived {@link RowState}: in the applied-axis
     *         (virtual Default / no-profile) mode the derived state is the
     *         applied two-state ("differs from the RUNNING configuration"),
     *         which is a different axis from the "differs from the saved
     *         default" meaning the trailing {@code *} star carries. In every
     *         other mode the unsaved {@link RowState} values and this direct
     *         saved comparison agree, so behavior there is unchanged. Such
     *         rows are shown with a trailing {@code " *"} star on their label
     *         (the same convention the node configuration panel uses for its
     *         unsaved values).
     */
    protected boolean isRowUnsaved(String key) {
        String saved = rowSavedValues.get(key);
        return saved != null
                && !RowStateResolver.normalize(editorValueOf(key))
                        .equals(RowStateResolver.normalize(saved));
    }

    /**
     * Whether the row label appends the initially loaded value in parentheses
     * ({@code " (=value)"}) as a standing reference. The generic module panel
     * (full mode) shows it; the two-state module mode and the node-hosted
     * panels hide it (they keep no init snapshot, so the loaded value is
     * redundant with the editor).
     *
     * @return true to append the initial value to the row label
     */
    protected boolean showInitialValueInRowLabel() {
        return !twoStateModuleMode;
    }

    /**
     * @return the row label text for the editor grid: the human-readable
     *         label, the initially loaded value in parentheses (always, as a
     *         standing reference of the value the profile loaded with — the
     *         current value stays visible in the editor), and the trailing
     *         unsaved star when the row has a pending change.
     */
    private String unsavedLabel(String key) {
        String label = rowLabels.getOrDefault(key, key);
        String text = label;
        // The row's initial value: the value the selected profile held when
        // this editor first loaded it. Always shown after the label in
        // parentheses as a standing reference of what was loaded (the matching
        // tooltip spells it out); when the user edits the value the current
        // value is visible in the editor while this keeps the loaded baseline
        // for comparison.
        String init = rowInitValues.get(key);
        if (showInitialValueInRowLabel() && init != null && !init.isBlank()) {
            text += " (=" + init + ")";
        }
        return isRowUnsaved(key) ? text + " *" : text;
    }

    /**
     * @return the row label tooltip: the raw property key, the init value,
     *         the default value, the row's state, and an unsaved-change note
     *         when the row's value is not yet saved.
     */
    private String unsavedTooltip(String key) {
        RowState state = rowStates.get(key);
        StringBuilder sb = new StringBuilder("<html>");
        sb.append(key);
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String init = rowInitValues.get(key);
            if (init != null && !init.isBlank()) {
                sb.append("<br>Init value: ").append(init);
            }
        }
        if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
            String def = defaultRowValue(key);
            if (def != null && !def.isBlank()) {
                sb.append("<br>Default value: ").append(def);
            }
        }
        if (state != null) {
            sb.append("<br>Status: ").append(stateDisplayName(state));
        }
        return sb.append("</html>").toString();
    }

    /**
     * Handles a single editor value change (per keystroke or combo selection).
     * Deliberately does NOT re-render the grid: removing and re-adding the
     * focused editor makes the follow-up focus request race the AWT focus
     * machinery (the re-added field may not be "showing" yet), and when it
     * loses that race the field silently loses the keyboard focus and every
     * further keystroke is lost. The derived state is therefore applied to the
     * existing row components in place; a full re-render only happens when the
     * structure changed or the row's visibility actually toggled (e.g. a
     * "Show values" filter now hides it).
     */
    private void handleEditorValueChange(String key) {
        recomputeRowStates();
        // Keep the selected profile's workspace/status display in sync with the
        // live editor. The virtual default uses its saved L0 baseline directly
        // instead of the workspace map, so refresh its collapsed style as well.
        syncWorkspaceForSelectedProfile();
        updateProfileComboCollapsedStyle();
        profileCombo.repaint();
        updateProfileActionButtons(); // Save / Apply availability follows the row states
        JComponent editor = rowEditors.get(key);
        JLabel label = rowLabelComponents.get(key);
        if (editor == null || label == null || label.getParent() == null) {
            reevaluateRowStates();
            return; // structure changed; a full render is needed anyway
        }
        styleRow(key, label, editor);
        // The value change may add or remove the unsaved star — update the
        // visible label in place (no re-render: the grid rebuild would drop
        // the keyboard focus the user is typing into).
        label.setText(unsavedLabel(key));
        label.setToolTipText(unsavedTooltip(key));
        if (!isRowVisible(key)) {
            reevaluateRowStates();
            return; // the row just became hidden by the state filters
        }
        // The value edit can change the match set (a row matching by value
        // appears or drops out) — refresh it in place (no re-render: the
        // grid rebuild would drop the keyboard focus the user is typing in).
        updateSearchMatches(false);
    }

    /**
     * @return true when the row's {@link RowState} is currently shown by the
     *         "Show values" checkboxes (a row without a computed state passes).
     */
    protected boolean isRowVisible(String key) {
        RowState state = rowStates.get(key);
        if (state == null) {
            return true;
        }
        return switch (state) {
            case UNSAVED -> showUnsavedBox.isSelected();
            case UNSAVED_APPLIED -> showUnsavedAppliedBox.isSelected();
            case UNSAVED_INIT -> showUnsavedInitBox.isSelected();
            case SAVED -> showSavedBox.isSelected();
            case SAVED_INIT -> showSavedInitBox.isSelected();
            case SAVED_APPLIED -> showAppliedBox.isSelected();
        };
    }

    /**
     * Colors the row's label and editor with the row state's color (a row
     * without a computed state keeps its default colors). For the editable
     * value combos the EDITOR TEXT is colored as well — a font / L&F change
     * replaces the editor's UI delegate (resetting its foreground to the
     * plain text color), so the state color must be re-applied to the text
     * on every restyle (updateUI → re-render → here).
     */
    protected void styleRow(String key, JLabel label, JComponent editor) {
        RowState state = rowStates.get(key);
        if (state == null) {
            return;
        }
        Color color = stateColor(state);
        label.setForeground(color);
        editor.setForeground(color);
        // The init states are told apart from their saved-axis siblings by BOLD
        // text (they carry no palette color of their own). Derived against the
        // L&F base font (contract A5): deriveFont(style) REPLACES the style
        // bits, so a row leaving the init state reverts to plain on every
        // restyle — the cue never lingers.
        int stateStyle = stateFontStyle(state);
        if (stateStyle != 0 || label.getFont().getStyle() != Font.PLAIN) {
            Font labelBase = UIManager.getFont("Label.font");
            if (labelBase == null) {
                labelBase = label.getFont();
            }
            label.setFont(labelBase.deriveFont(stateStyle));
        }
        String tooltip = valueTooltip(key, editorValueOf(key), state);
        editor.setToolTipText(tooltip);
        if (editor instanceof JComboBox<?> combo) {
            // The bold/italic cue of the CURRENT value (the appearance-module
            // analog) ORed with the state-level cue (the init states are bold
            // — they carry no palette color of their own): the dropdown cells
            // are painted by valueCellRenderer, but
            // the COLLAPSED (closed) display is not — it is painted from the
            // combo's own font (FlatLaf's FlatComboBoxUI.paintCurrentValue
            // copies it onto the value cell) or from the editable combo's editor
            // text field. deriveFont(style) REPLACES the style bits, so a value
            // that loses its cue (an edit away from the default/startup value,
            // or leaving an init state) reverts to plain on every restyle —
            // the cue never lingers. The base value hook returns 0 (plain), so
            // this is a no-op outside the system tab and the init states.
            int valueStyle = valueEntryStyle(key, editorValueOf(key)) | stateFontStyle(state);
            if (combo.isEditable()) {
                // The collapsed display IS the editor text field — the cue is
                // applied to the text field itself. The combo's OWN font is
                // deliberately NOT touched: FlatLaf re-derives the text field's
                // font from it, which would replace the shared input-field font
                // with the combo font's metrics (shifting the laid-out text).
                // The font is set only when a cue is active or a stale style
                // must be cleared — panels without a value cue (the base hook
                // returns 0) never touch the font at all.
                JTextField textField = editorTextField((JComponent) combo.getEditor().getEditorComponent());
                if (textField != null) {
                    textField.setForeground(color);
                    textField.setToolTipText(tooltip);
                    if (valueStyle != 0 || textField.getFont().getStyle() != Font.PLAIN) {
                        textField.setFont(textField.getFont().deriveFont(valueStyle));
                    }
                }
            } else {
                // The classic (non-editable) combo has no editor text field —
                // its closed value is painted with the combo's own font, so the
                // cue is applied to the combo's font (the L&F default as base,
                // so a stale style never leaks across an L&F change). Setting
                // the font changes the combo's preferred width, so it is done
                // only when a cue is active or a stale style must be cleared —
                // panels without a value cue (the base hook returns 0) never
                // touch the font at all.
                if (valueStyle != 0 || combo.getFont().getStyle() != Font.PLAIN) {
                    Font comboBase = UIManager.getFont("ComboBox.font");
                    if (comboBase == null) {
                        comboBase = combo.getFont();
                    }
                    combo.setFont(comboBase.deriveFont(valueStyle));
                }
            }
        }
    }

    /**
     * Builds the value tooltip: marks the value as <b>Default</b> or <b>Init</b>
     * when it matches those baselines, then shows the row state.
     *
     * @param key    the row key
     * @param value  the value being described (the current editor value or a dropdown item)
     * @param state  the row's derived {@link RowState}
     * @return the HTML tooltip string
     */
    private String valueTooltip(String key, String value, RowState state) {
        StringBuilder sb = new StringBuilder("<html>");
        boolean first = true;
        if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
            String def = defaultRowValue(key);
            if (value != null && def != null && !def.isBlank() && value.equals(def)) {
                sb.append("Default value: ").append(def);
                first = false;
            }
        }
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String init = rowInitValues.get(key);
            if (value != null && init != null && !init.isBlank() && value.equals(init)) {
                if (!first) sb.append("<br>");
                sb.append("Init value: ").append(init);
                first = false;
            }
        }
        if (state != null) {
            if (!first) sb.append("<br>");
            sb.append("Status: ").append(stateDisplayName(state));
        }
        return sb.append("</html>").toString();
    }

    /**
     * The human-readable name of a row state, read on the APPLIED axis whenever
     * the applied-axis filter is active (the no-profile two-state mode, plan
     * F2/§4.2, and the system tab's virtual Default): the two reachable states are
     * {@link RowState#SAVED_APPLIED} ("Applied" — the editor matches the running
     * baseline) and {@link RowState#UNSAVED} ("Not applied" — it diverges from it).
     * In every other mode the standard saved-axis / four-state names are used.
     *
     * @param state the row's derived {@link RowState}
     * @return the state's display name (applied-axis-aware)
     */
    private String stateDisplayName(RowState state) {
        if (appliedAxisFilterActive()) {
            return switch (state) {
                case SAVED_APPLIED -> "Applied";
                case UNSAVED -> "Not applied";
                default -> fullStateDisplayName(state);
            };
        }
        return fullStateDisplayName(state);
    }

    private static String fullStateDisplayName(RowState state) {
        return switch (state) {
            case UNSAVED -> "Unsaved";
            case UNSAVED_APPLIED -> "Unsaved Applied";
            case UNSAVED_INIT -> "Unsaved Init";
            case SAVED -> "Saved";
            case SAVED_INIT -> "Saved Init";
            case SAVED_APPLIED -> "Saved Applied";
        };
    }

    /** The (first) text field inside the given component tree (a combo's editor text, may be null). */
    private static JTextField editorTextField(JComponent component) {
        if (component instanceof JTextField textField) {
            return textField;
        }
        if (component instanceof Container) {
            for (Component child : component.getComponents()) {
                if (child instanceof JComponent) {
                    JTextField found = editorTextField((JComponent) child);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    /**
     * The legend color of a row state (the GUI mapping of the headless
     * {@link RowState} — the SAME palette mapping the node profile
     * configuration editor uses for its value states; the palette stays the
     * SSOT for the state colors, read live so a theme change refreshes them).
     * The two init-matching states carry NO palette color of their own —
     * they are painted with the color of their saved-axis sibling
     * ({@link RowState#UNSAVED} / {@link RowState#SAVED}) and told apart by
     * the bold text of {@link #stateFontStyle(RowState)}.
     */
    private static Color stateColor(RowState state) {
        return switch (state) {
            case UNSAVED -> GuiColors.getUnsaved();
            case UNSAVED_APPLIED -> GuiColors.getUnsavedApplied();
            case UNSAVED_INIT -> GuiColors.getUnsaved();
            case SAVED -> GuiColors.getSaved();
            case SAVED_INIT -> GuiColors.getSaved();
            case SAVED_APPLIED -> GuiColors.getApplied();
        };
    }

    /**
     * The font style of a row state beyond its state color: the two
     * init-matching states (the value still equals the one this editor opened
     * with) are marked BOLD — they carry no dedicated palette color (see
     * {@link #stateColor(RowState)}), so the bold cue is how the init states
     * are distinguished from their saved-axis siblings. Every other state is
     * plain (0). This is the STATE-level cue; the per-VALUE cue
     * ({@link #valueEntryStyle(String, String)}) is ORed on top of it.
     *
     * @param state the row's derived state
     * @return the {@link Font} style bits (0 = plain)
     */
    private static int stateFontStyle(RowState state) {
        return switch (state) {
            case UNSAVED_INIT, SAVED_INIT -> Font.BOLD;
            default -> 0;
        };
    }

    /**
     * The font style for a single value (a row's editor value or one dropdown
     * option) beyond its state color — the appearance-module bold/italic cue
     * carried onto the logging values. The base marks the row's initialized
     * value bold — the same value the row tooltips surface as "Init value"
     * ({@link #rowInitValues}): the profile's saved value, saved-at-open in full
     * mode and the current saved value in the two-state module mode — and the
     * built-in (L0) default value italic (the same value the row tooltips surface
     * as "Default value"); bold-italic when a value is both. A subclass (the
     * system tab) may add its own cues on top.
     *
     * @param key   the row key
     * @param value the value to style
     * @return the {@link java.awt.Font} style bits (0 = plain)
     */
    protected int valueEntryStyle(String key, String value) {
        int style = 0;
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String init = rowInitValues.get(key);
            if (init != null && !init.isBlank() && init.equals(value)) {
                style |= java.awt.Font.BOLD;
            }
        }
        if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
            String def = defaultRowValue(key);
            if (def != null && !def.isBlank() && def.equals(value)) {
                style |= java.awt.Font.ITALIC;
            }
        }
        return style;
    }

    /**
     * The extra reference values the editable value combo's dropdown offers
     * beyond the row's current / saved / init / applied values (a subclass may
     * surface its own reference values — the system tab adds its built-in (L0)
     * default and the app-startup value, so both cues can be selected back from
     * the dropdown). Blank items are skipped and duplicates of the current
     * value are not re-added; every item is painted by the state of its OWN
     * value ({@link #valueCellRenderer(String)}).
     *
     * @param key the row key
     * @return the additional dropdown items (never null; empty in the base)
     */
    protected Set<String> additionalValueComboItems(String key) {
        return Set.of();
    }

    /**
     * Re-applies the value-state color coding after an appearance change —
     * the requirement: changing the font size, font family or any other
     * appearance setting must never affect the coloring derived from the
     * computed row state. A font / L&F change replaces the UI delegates of
     * every component (and any recreated editor would lose the state
     * foreground), so the row states are re-computed and re-applied with
     * the CURRENT palette colors: when only the font changed the state
     * colors come back untouched, and when the theme changed the state
     * colors are refreshed to the new theme's palette values (the state
     * mapping itself is never lost).
     * <p>
     * (Guarded: this method also runs from the super constructor, before
     * the profile machinery is ready.)
     */
    @Override
    public void updateUI() {
        super.updateUI();
        if (helpButton != null) {
            updateProfileToolbarUI();
        }
        if (keyValueInput != null && (keyInput != null || keyCombo != null)) {
            // The L&F walk visits the add-key inputs AFTER this panel, so
            // re-style them once the walk has passed (next EDT pump): their
            // padding was measured at construction, and after a font / theme
            // change it must be recomputed against the CURRENT standard
            // control height — otherwise the text inputs keep the old
            // height while the level combos grow, and the Initial value box
            // would no longer match the Key box's size.
            SwingUtilities.invokeLater(() -> {
                bindKeyComboSearchListener();
                if (keyInput != null) {
                    ConfigurationUtils.styleInputComponent(keyInput);
                } else {
                    ConfigurationUtils.styleComboEditor(keyCombo);
                }
                ConfigurationUtils.styleInputComponent(keyValueInput);
            });
        }
        if (profileCombo != null && editorGrid != null && !rowEditors.isEmpty()) {
            reevaluateRowStates();
            refreshStatusFilterColors();
            // An L&F change re-derives the combo's font (the cue is lost) and
            // may change the font metrics (the pinned width goes stale):
            // re-apply both.
            fixProfileComboSize();
            updateProfileComboCollapsedStyle();
            // The L&F walk visits the row editors AFTER this panel, and an
            // editable combo's updateUI() REPLACES its editor text field —
            // the state color / status tooltip applied above lands on the
            // old (now detached) field, so the fresh field would paint the
            // plain text color and show no status tooltip on hover (the
            // editable dropdowns of the profile logging tab). Re-apply the
            // row styling once the walk has passed the rows (next EDT pump).
            // The replaced editor fields also drop the rows' document
            // listeners: re-bind them in the same pump, BEFORE the
            // re-evaluation, so typing refreshes the row state again. Reinstall
            // the editable-combo popup behavior on each fresh text field too.
            SwingUtilities.invokeLater(() -> {
                for (JComponent editor : rowEditors.values()) {
                    if (editor instanceof JComboBox<?> combo && combo.isEditable()) {
                        ConfigurationUtils.installEditableComboPopupDismissal(combo);
                    }
                }
                rebindRowDocumentListeners();
                reevaluateRowStates();
            });
        }
    }

    /**
     * Re-sets the "Show values" checkbox colors from the CURRENT palette —
     * the state colors are theme-dependent palette values, so a theme
     * change must refresh them (a font-only change is a no-op). The two init
     * boxes' BOLD font is re-derived from the FRESH L&F font the updateUI
     * walk just set (contract A5: never from a previously styled font).
     */
    private void refreshStatusFilterColors() {
        if (showUnsavedBox != null) {
            showUnsavedBox.setForeground(GuiColors.getUnsaved());
            showUnsavedAppliedBox.setForeground(GuiColors.getUnsavedApplied());
            showUnsavedInitBox.setForeground(GuiColors.getUnsaved());
            showSavedBox.setForeground(GuiColors.getSaved());
            showSavedInitBox.setForeground(GuiColors.getSaved());
            showAppliedBox.setForeground(GuiColors.getApplied());
            showUnsavedInitBox.setFont(showUnsavedInitBox.getFont().deriveFont(Font.BOLD));
            showSavedInitBox.setFont(showSavedInitBox.getFont().deriveFont(Font.BOLD));
        }
    }

    protected void renderEditorRows() {
        if (editorGrid == null) {
            return; // construction in progress
        }
        // The re-render removes and re-adds every row editor. If the currently
        // focused editor (e.g. a text field being typed into) is detached, AWT
        // drops the keyboard focus and every following keystroke is lost —
        // "only the first character lands, then nothing" — so capture the
        // focused text component now and restore it (with its caret) after
        // the re-render.
        final Component focusOwner =
                KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        final JTextComponent focusedText =
                (focusOwner instanceof JTextComponent text && editorGrid.isAncestorOf(text))
                        ? text : null;
        final int caretPosition = focusedText == null ? -1 : focusedText.getCaretPosition();

        String filter = currentFilter();
        editorGrid.removeAll();
        rowLabelComponents.clear();
        for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
            String key = entry.getKey();
            String label = rowLabels.getOrDefault(key, key);
            if (!filter.isEmpty() && !rowMatchesQuery(key, label, filter)) {
                continue;
            }
            if (!isRowVisible(key)) {
                continue;
            }
            // The row shows the (human-readable) label only; the raw property
            // key stays available via the tooltip. (The bracketed <key> text
            // used to be painted after the label — in this narrow two-column
            // grid it read like a stray, broken line, e.g.
            // "<java.util.logging.FileHandler.level>".)
            SearchMatchLabel lbl = new SearchMatchLabel(unsavedLabel(key));
            lbl.setToolTipText(unsavedTooltip(key));
            styleRow(key, lbl, entry.getValue());
            rowLabelComponents.put(key, lbl);
            editorGrid.add(lbl);
            // The value cell: the editor plus the per-row "Remove key" trash
            // icon (the key-specific tooltip says what the icon does; built-in
            // rows carry a disabled icon) and, for a curated module, the row's
            // info icon at the very end (the same rightmost icon column as the
            // add row). The SAME fixed-width icon columns + uniform gap as the
            // add row, so every input field and icon lines up in columns from
            // the add row down through the level rows.
            boolean catalog = !keySuggestions.isEmpty();
            String rowCols = catalog
                    ? "[grow][" + actionColumnWidth() + "px, grow 0][" + actionColumnWidth() + "px, grow 0]"
                    : "[grow][" + actionColumnWidth() + "px, grow 0]";
            JPanel valueCell = new JPanel(new MigLayout("insets 0, fillx", rowCols, "[]"));
            valueCell.setOpaque(false);
            valueCell.add(entry.getValue(), "growx");
            valueCell.add(buildRemoveKeyButton(key), "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP
                    + ", w " + actionColumnWidth() + "!, growx");
            if (catalog) {
                valueCell.add(buildInfoButton(() -> key), "gapleft " + ConfigurationUtils.INPUT_ACTION_GAP
                        + ", w " + actionColumnWidth() + "!, growx");
            }
            editorGrid.add(valueCell);
        }
        editorGrid.revalidate();
        editorGrid.repaint();

        if (focusedText != null) {
            focusedText.requestFocusInWindow();
            focusedText.setCaretPosition(caretPosition);
        }
        updateSearchMatches(false);
    }

    /**
     * The per-row "Remove key" trash icon (the same flat, content-less red
     * glyph the node/logger configuration panels use for their remove
     * buttons). It is ENABLED for removable rows (the common-logger template
     * rows and the user-added "Add key" rows) and DISABLED for built-in rows
     * (the provider's default template keys and the host-registered extra
     * fields) — the tooltip says which is which.
     */
    private JButton buildRemoveKeyButton(String key) {
        boolean removable = isKeyRemovable(key);
        FlatIconButton removeBtn = new FlatIconButton();
        removeBtn.setIcon(IconFontCache.buildIcon(FontAwesome.TRASH,
                GuiConstants.getHelpIconSize(), GuiColors.getContrastRed()));
        removeBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        removeBtn.setEnabled(removable);
        removeBtn.setToolTipText(removable
                ? "Remove key '" + key + "'<br><br>Removes this logger entry from the editor (unsaved until you Save)."
                : "Built-in row<br><br>This key is part of the module/host template and cannot be removed.");
        removeBtn.addActionListener(e -> removeKeyRow(key));
        return removeBtn;
    }

    /**
     * A row is removable while its key is NOT part of the provider's default
     * template nor a host-registered extra field: the common-logger template
     * rows (Hikari/jOOQ) and the user-added ("Add key") rows can be removed,
     * the built-in rows cannot.
     */
    private boolean isKeyRemovable(String key) {
        return !provider.getProfile().getDefaults().containsKey(key)
                && !hostExtraKeys.contains(key);
    }

    /**
     * Removes an editor row (its key, label, default and current editor) from
     * the panel. The removal takes effect in the editor immediately and is
     * persisted with the next Save (the key is simply absent from the saved
     * profile's properties). Use it for structural changes only.
     */
    private void removeKeyRow(String key) {
        rowEditors.remove(key);
        rowLabels.remove(key);
        rowDefaults.remove(key);
        rowLabelComponents.remove(key);
        // Release the row's document listener binding (the editor is detached
        // from the grid; the maps must not keep the listener alive).
        DocumentListener listener = rowDocumentListeners.remove(key);
        JTextField field = rowListenerBindings.remove(key);
        if (listener != null && field != null) {
            field.getDocument().removeDocumentListener(listener);
        }
        refreshKeyComboModel();
        reevaluateRowStates();
        // Removing the only dirty row can make the profile clean — sync the
        // profile combo's dirty star immediately.
        syncWorkspaceForSelectedProfile();
    }

    /**
     * Recomputes the live row-search state for the current query — the
     * console search's counting model (see
     * {@code application.utils.gui.console.SearchHighlighter}): every
     * <b>occurrence</b> of the query is a match, so a row carrying the query
     * twice counts as two:
     * <ul>
     *  <li>{@link #renderEditorRows()} still shows the (host-state-filtered)
     *      rows whose name, key, or value contains the query (case-
     *      insensitive) while the query is not empty;</li>
     *  <li>the match set is every occurrence of the query in the visible
     *      rows' name and value (navigation order); each occurrence gets its
     *      highlight band (name via the {@link SearchMatchLabel}, the value
     *      via its document highlighter, and — for a non-editable combo — the
     *      selected value via the swapped {@link
     *      ComboSearchHighlightRenderer}); the ACTIVE occurrence uses the
     *      strong palette color, the others the soft one;</li>
     *  <li>the "current/total" counter and the chevron navigation are shown
     *      while the query has a match (hidden otherwise — an empty query
     *      is a plain list, not a search);</li>
     *  <li>when {@code scrollToActive} is true the active match is also
     *      brought into view (follow). A refresh caused by the user editing
     *      a value must NOT yank the scroll around, so it passes false.</li>
     * </ul>
     * Must run on the EDT.
     */
    private void updateSearchMatches(boolean scrollToActive) {
        if (searchPanel == null) {
            return;
        }
        String query = currentFilter();
        clearValueHighlights();
        clearComboSearchBands();
        if (query.isEmpty()) {
            searchMatches.clear();
            searchNav.setMatchCount(0);
            searchPanel.setChevronsVisible(false);
            searchPanel.setMatchIndicatorText(null);
            return;
        }
        // Match set (occurrence order): every occurrence of the query in the
        // visible rows' name and value — the console search's counting model,
        // so a row carrying the query twice counts as two matches.
        searchMatches.clear();
        for (String key : rowEditors.keySet()) {
            if (!isRowVisible(key)) {
                continue;
            }
            for (int offset : findOccurrences(rowLabels.getOrDefault(key, key), query)) {
                searchMatches.add(new RowSearchMatch(key, false, offset, query.length()));
            }
            for (int offset : findOccurrences(rowValueText(key), query)) {
                searchMatches.add(new RowSearchMatch(key, true, offset, query.length()));
            }
        }
        searchNav.setMatchCount(searchMatches.size());
        searchPanel.setChevronsVisible(searchNav.hasMatches());
        String indicator = searchNav.indicator();
        searchPanel.setMatchIndicatorText(indicator.isEmpty() ? null : indicator);
        // Every occurrence gets its band (the active one in strong, the rest soft).
        paintAllSearchMatches();
        if (scrollToActive && searchNav.hasMatches()) {
            showActiveSearchMatch();
        }
    }

    /**
     * @return true when the query is in the row's visible text: the label,
     *         the key, the value of a text field, or the displayed value of
     *         a combo (its editor text when editable, its selection
     *         otherwise). Non-text inputs without a displayed value
     *         are deliberately NOT searched — only what the user can see
     *         can be a match.
     */
    private boolean rowMatchesQuery(String key, String label, String lowerQuery) {
        if (label.toLowerCase(Locale.ROOT).contains(lowerQuery)
                || key.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        JComponent editor = rowEditors.get(key);
        if (editor instanceof JTextField textField) {
            return textField.getText().toLowerCase(Locale.ROOT).contains(lowerQuery);
        }
        if (editor instanceof JComboBox<?> comboBox) {
            String text = comboBox.isEditable()
                    ? editableComboText(comboBox)
                    : (comboBox.getSelectedItem() == null ? "" : comboBox.getSelectedItem().toString());
            return text.toLowerCase(Locale.ROOT).contains(lowerQuery);
        }
        return false;
    }

    /**
     * All (non-overlapping) start offsets of {@code lowerQuery} in {@code text}
     * (case-insensitive), in document order — the same scan the console
     * {@code SearchHighlighter} uses, so the row search counts every
     * occurrence rather than one per row.
     *
     * @param text       the text to scan (null treated as empty)
     * @param lowerQuery the lower-cased query (empty yields no offsets)
     * @return the start offsets of every occurrence, in document order
     */
    private static List<Integer> findOccurrences(String text, String lowerQuery) {
        List<Integer> offsets = new java.util.ArrayList<>();
        if (text == null || lowerQuery == null || lowerQuery.isEmpty()) {
            return offsets;
        }
        String haystack = text.toLowerCase(Locale.ROOT);
        int from = 0;
        while (from <= haystack.length() - lowerQuery.length()) {
            int idx = haystack.indexOf(lowerQuery, from);
            if (idx < 0) {
                break;
            }
            offsets.add(idx);
            from = idx + lowerQuery.length();
        }
        return offsets;
    }

    /**
     * The visible value text of a row: a text field's text, an editable
     * combo's editor text, or a non-editable combo's selected item. Empty for
     * non-text inputs (they have no displayed value to match).
     *
     * @param key the row's property key
     * @return the value text (never null)
     */
    private String rowValueText(String key) {
        JComponent editor = rowEditors.get(key);
        if (editor instanceof JTextField textField) {
            return textField.getText();
        }
        if (editor instanceof JComboBox<?> comboBox) {
            return comboBox.isEditable()
                    ? editableComboText(comboBox)
                    : (comboBox.getSelectedItem() == null ? "" : comboBox.getSelectedItem().toString());
        }
        return "";
    }

    /** The displayed text of an editable combo (its editor text field, the row's actual value). */
    private static String editableComboText(JComboBox<?> combo) {
        JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
        JTextField textField = editorTextField(editorComponent);
        return textField == null ? "" : textField.getText();
    }

    /**
     * Paints every occurrence of the current query (the active one in the
     * strong palette color, the rest in the soft one) — the console search's
     * "highlight every match" model. A row can carry several occurrences; the
     * chevron navigation steps between them.
     */
    private void paintAllSearchMatches() {
        int activeIndex = searchNav.hasMatches() ? searchNav.activeIndex() : -1;
        Set<String> keys = new LinkedHashSet<>();
        for (RowSearchMatch match : searchMatches) {
            keys.add(match.key());
        }
        for (String key : keys) {
            paintRowSearchMatches(key, activeIndex);
        }
    }

    /**
     * Paints every occurrence of the query in one row: all the name bands
     * (soft, strong for the active match) and all the value bands (a
     * non-editable combo carries a single first-occurrence band via its
     * swapped renderer).
     */
    private void paintRowSearchMatches(String key, int activeIndex) {
        List<SearchMatchLabel.HighlightBand> nameBands = new java.util.ArrayList<>();
        for (int i = 0; i < searchMatches.size(); i++) {
            RowSearchMatch match = searchMatches.get(i);
            if (!match.key().equals(key) || match.inValue()) {
                continue;
            }
            Color color = i == activeIndex
                    ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch();
            nameBands.add(new SearchMatchLabel.HighlightBand(match.offset(), match.length(), color));
        }
        JLabel labelComponent = rowLabelComponents.get(key);
        if (labelComponent instanceof SearchMatchLabel searchLabel) {
            searchLabel.setHighlightBands(nameBands);
            searchLabel.clearKeyHighlight();
        }
        JComponent editor = rowEditors.get(key);
        // The value band lives in the row's visible text: a plain text field,
        // or the EDITOR TEXT of an editable value combo.
        JTextField valueField = null;
        if (editor instanceof JTextField textField) {
            valueField = textField;
        } else if (editor instanceof JComboBox<?> combo && combo.isEditable()) {
            valueField = editorTextField((JComponent) combo.getEditor().getEditorComponent());
        }
        if (valueField != null) {
            for (int i = 0; i < searchMatches.size(); i++) {
                RowSearchMatch match = searchMatches.get(i);
                if (!match.key().equals(key) || !match.inValue()) {
                    continue;
                }
                try {
                    valueField.getHighlighter().addHighlight(match.offset(), match.offset() + match.length(),
                            i == activeIndex ? SearchValueHighlight.PAINTER_ACTIVE : SearchValueHighlight.PAINTER);
                } catch (BadLocationException ignored) {
                    // the value changed between the lookup and the paint — nothing to band
                }
            }
        } else if (editor instanceof JComboBox<?> comboBox && !comboBox.isEditable()) {
            // A non-editable combo has no document to highlight — the band is
            // painted by the swapped renderer (a single first-occurrence band,
            // strong when this row's active match is a value occurrence).
            boolean activeInValue = activeIndex >= 0
                    && searchMatches.get(activeIndex).key().equals(key)
                    && searchMatches.get(activeIndex).inValue();
            highlightComboValueMatch(comboBox, currentFilter(),
                    activeInValue ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch());
        }
    }

    /**
     * Shows the search-match band behind the selected value of the row's
     * non-editable combo box (a non-editable combo has no text component a
     * document highlight could live in, so its renderer is swapped for a
     * {@link ComboSearchHighlightRenderer} that paints the band) — the same
     * behavior as the node configuration panel's select-value search. Only
     * called when the query matches the selected value; the original
     * renderer is remembered and restored by {@link #clearComboSearchBands()}.
     */
    private void highlightComboValueMatch(JComboBox<?> comboBox, String lowerQuery, Color color) {
        Object selected = comboBox.getSelectedItem();
        if (selected == null) {
            return;
        }
        int idx = selected.toString().toLowerCase(Locale.ROOT).indexOf(lowerQuery);
        if (idx < 0) {
            return;
        }
        if (!originalComboRenderers.containsKey(comboBox)) {
            originalComboRenderers.put(comboBox, comboBox.getRenderer());
        }
        ComboSearchHighlightRenderer bandRenderer;
        if (comboBox.getRenderer() instanceof ComboSearchHighlightRenderer existing) {
            bandRenderer = existing;
        } else {
            bandRenderer = new ComboSearchHighlightRenderer();
            bandRenderer.setDelegateRenderer(comboBox.getRenderer());
            comboBox.setRenderer(bandRenderer);
        }
        bandRenderer.setBand(lowerQuery, color);
        comboBox.repaint();
    }

    /** Restores the original renderer of every combo box that carries a search band. */
    private void clearComboSearchBands() {
        for (Map.Entry<JComboBox<?>, ListCellRenderer<?>> entry : originalComboRenderers.entrySet()) {
            if (entry.getKey().getRenderer() instanceof ComboSearchHighlightRenderer) {
                // The captured wildcard of JComboBox<?> does not line up with
                // setRenderer's bound — the renderer is re-erased at runtime.
                @SuppressWarnings({"unchecked", "rawtypes"})
                ListCellRenderer<Object> original = (ListCellRenderer) entry.getValue();
                entry.getKey().setRenderer(original);
                entry.getKey().repaint();
            }
        }
        originalComboRenderers.clear();
    }

    /** Removes the value-text match bands from every row's value input. */
    private void clearValueHighlights() {
        for (JComponent editor : rowEditors.values()) {
            if (editor instanceof JTextField textField) {
                textField.getHighlighter().removeAllHighlights();
            } else if (editor instanceof JComboBox<?> combo && combo.isEditable()) {
                JTextField textField = editorTextField((JComponent) combo.getEditor().getEditorComponent());
                if (textField != null) {
                    textField.getHighlighter().removeAllHighlights();
                }
            }
        }
    }

    /**
     * Moves the active (strong) highlight to the next/previous occurrence
     * (wrapping) and follows it — the chevron behavior of the console search.
     * Only a real (non-empty) search supports navigation; an empty query is a
     * no-op.
     */
    private void navigateSearch(boolean next) {
        String query = currentFilter();
        if (query.isEmpty() || !searchNav.hasMatches() || searchMatches.isEmpty()) {
            return;
        }
        searchNav.navigate(next);
        clearValueHighlights();
        paintAllSearchMatches();
        searchPanel.setMatchIndicatorText(searchNav.indicator());
        showActiveSearchMatch();
    }

    /**
     * Brings the active match into view (follow): the row's label is
     * scrolled into the grid's viewport — retried for a few event ticks,
     * the same way the node configuration panel does it (after a
     * re-render the viewport gets its size only on the next layout pass).
     */
    private void showActiveSearchMatch() {
        if (!searchNav.hasMatches() || searchMatches.isEmpty()) {
            return;
        }
        JLabel label = rowLabelComponents.get(searchMatches.get(searchNav.activeIndex()).key());
        if (label == null || label.getParent() == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> revealActiveMatchRow(label, 10));
    }

    /**
     * Scrolls the given row label into the enclosing viewport with the
     * explicit clamp arithmetic (not {@code JViewport#scrollRectToVisible},
     * which can silently do nothing for an unsized/invalid viewport).
     */
    private void revealActiveMatchRow(JComponent rowComponent, int attemptsLeft) {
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
                SwingUtilities.invokeLater(() -> revealActiveMatchRow(rowComponent, attemptsLeft - 1));
            }
            return;
        }
        java.awt.Rectangle bounds = rowComponent.getBounds();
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
    }

    /**
     * The row's editor. A CLASSIC (non-editable) combo wherever the value is
     * chosen from a PREDEFINED list — the log-level rows carry the fixed
     * {@link #LOG_LEVELS} dropdown — and an EDITABLE combo only where there
     * is no predefined value: the editor text is the current value and the
     * dropdown offers only the row's state-based baseline values (the current
     * value + the saved + init + applied values, rebuilt on every state
     * recomputation — see {@link #rebuildValueComboModels()}), exactly the
     * node configuration panel's value-input semantics. EVERY dropdown entry
     * is painted by the state of its OWN value ({@link #valueCellRenderer(String)}).
     */
    private JComponent makeEditor(String key, String defaultValue) {
        String value = defaultValue == null ? "" : defaultValue;
        if (isLogLevel(value)) {
            // The value is chosen from the predefined LOG_LEVELS list — a
            // classic, NON-editable dropdown (no free text entry). The
            // standard-height subclass keeps it in the same line as the
            // editable siblings under every appearance font.
            JComboBox<String> combo = new ConfigurationUtils.StandardHeightComboBox<>(LOG_LEVELS);
            combo.setSelectedItem(canonicalLogLevel(value));
            combo.setRenderer(valueCellRenderer(key));
            return combo;
        }
        // No predefined value list: editable combo, the editor text IS the value.
        JComboBox<String> combo = new ConfigurationUtils.StandardHeightComboBox<>(new String[0]);
        combo.setEditable(true);
        combo.getEditor().setItem(value);
        // the same input styling (font / border / left margin) as every other value input
        ConfigurationUtils.styleComboEditor(combo);
        combo.setRenderer(valueCellRenderer(key));
        return combo;
    }

    /** The canonical (predefined, uppercase) form of a log level for the fixed
     *  {@link #LOG_LEVELS} dropdown's selection (case-insensitive match; the
     *  value itself when no predefined level matches). */
    private static String canonicalLogLevel(String value) {
        for (String level : LOG_LEVELS) {
            if (level.equalsIgnoreCase(value)) {
                return level;
            }
        }
        return value;
    }

    /**
     * The row's dropdown renderer: EVERY entry is painted by the state of
     * ITS OWN value against this row's saved / init / applied baselines.
     * Each state color is applied to the text while preserving the normal
     * dropdown background.
     */
    private ListCellRenderer<String> valueCellRenderer(String key) {
        return (list, value, index, isSelected, cellHasFocus) -> {
            if (list != null && index >= 0) {
                ComboBoxItemToolTips.install(list, item -> item instanceof String text
                        ? valueTooltip(key, text, valueState(key, text))
                        : null);
            }
            String text = value == null ? "" : value;
            JLabel cell = new JLabel(text);
            cell.setOpaque(true);
            cell.setBackground(isSelected ? list.getSelectionBackground() : list.getBackground());
            RowState state = valueState(key, text);
            cell.setForeground(stateColor(state));
            cell.setToolTipText(valueTooltip(key, text, state));
            // The bold/italic cue (the appearance-module analog) ORed with the
            // state-level cue (the init states are bold — they carry no palette
            // color of their own) is applied on top of the state color; the
            // base value hook returns plain (0), so this is a no-op outside the
            // system tab and the init states.
            int style = valueEntryStyle(key, text) | stateFontStyle(state);
            if (style != 0) {
                Font baseFont = list != null && list.getFont() != null ? list.getFont() : cell.getFont();
                cell.setFont(baseFont.deriveFont(style));
            }
            return cell;
        };
    }

    /**
     * Derives the {@link RowState} of a single dropdown ITEM (each entry of a
     * value combo is judged against THIS row's saved / applied baselines) for
     * the per-item dropdown coloring. The two-state module mode uses
     * {@link RowStateResolver#resolveTwoState}; in full mode the generic module
     * panel uses the same six-state model as {@link #recomputeRowStates()};
     * node-hosted panels override this with their own state model.
     *
     * @param key   the row key
     * @param value the dropdown item value
     * @return the item's derived {@link RowState}
     */
    protected RowState valueState(String key, String value) {
        if (twoStateModuleMode) {
            return RowStateResolver.resolveTwoState(value, rowSavedValues.getOrDefault(key, ""));
        }
        String selected = selectedProfileName();
        return selected == null || DEFAULT_PROFILE_ENTRY.equals(selected)
                ? RowStateResolver.resolve(value,
                        rowSavedValues.getOrDefault(key, ""),
                        rowAppliedValues.getOrDefault(key, ""))
                : RowStateResolver.resolve(value,
                        rowSavedValues.getOrDefault(key, ""),
                        rowAppliedValues.getOrDefault(key, ""),
                        rowInitValues.getOrDefault(key, ""));
    }

    /**
     * Rebuilds the dropdown baselines of the NON-level editable combos (the
     * level rows keep the fixed LOG_LEVELS model): the current value plus
     * the row's saved, init, and applied baselines — an edited value can be
     * reverted by selecting its baseline back. Guarded: the model swap
     * touches the editor text, and its document events must not fire the
     * row's change handler.
     */
    private void rebuildValueComboModels() {
        for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
            if (!levelRowKeys.contains(entry.getKey())
                    && entry.getValue() instanceof JComboBox<?> combo && combo.isEditable()) {
                @SuppressWarnings("unchecked")
                JComboBox<String> valueCombo = (JComboBox<String>) combo;
                rebuildValueComboModel(valueCombo, entry.getKey());
            }
        }
    }

    private void rebuildValueComboModel(JComboBox<String> combo, String key) {
        String current = editorValueOf(key);
        if (current == null) {
            current = "";
        }
        LinkedHashSet<String> items = new LinkedHashSet<>();
        if (!current.isBlank()) {
            items.add(current);
        }
        String saved = rowSavedValues.getOrDefault(key, "");
        String init = rowInitValues.getOrDefault(key, "");
        String applied = rowAppliedValues.getOrDefault(key, "");
        if (!saved.isBlank() && !saved.equals(current)) {
            items.add(saved);
        }
        // The two-state module mode has no init snapshot and no applied
        // baseline: only the saved baseline is offered for revert.
        String selected = selectedProfileName();
        if (ConfigurationUtils.SHOW_INIT_CUE && !twoStateModuleMode && selected != null
                && !DEFAULT_PROFILE_ENTRY.equals(selected)
                && !init.isBlank() && !init.equals(current)) {
            items.add(init);
        }
        if (!twoStateModuleMode && !applied.isBlank() && !applied.equals(current)) {
            items.add(applied);
        }
        // The subclass's reference values (the system tab's built-in default
        // and app-startup value): always offered so both cues can be selected
        // back, styled by their own bold/italic cue in the dropdown. Each
        // reference value is gated by the default-cue feature flag.
        if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
            for (String extra : additionalValueComboItems(key)) {
                if (extra != null && !extra.isBlank() && !extra.equals(current)) {
                    items.add(extra);
                }
            }
        }
        boolean prevFlag = isProgrammaticChange;
        isProgrammaticChange = true;
        try {
            // Keep the (typed) text before the swap — the L&F reconfigures
            // the editor on every model change (would overwrite the text).
            JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
            JTextField textField = editorTextField(editorComponent);
            String typed = textField == null ? "" : textField.getText();
            if (!typed.isEmpty()) {
                combo.setSelectedItem(typed);
            } else {
                combo.setSelectedIndex(-1);
            }
            combo.setModel(new DefaultComboBoxModel<>(items.toArray(new String[0])));
            if (textField != null && !typed.equals(textField.getText())) {
                textField.setText(typed);
            }
        } finally {
            isProgrammaticChange = prevFlag;
        }
    }

    private String currentFilter() {
        return searchPanel == null ? "" : searchPanel.getSearchText().trim().toLowerCase();
    }

    /**
     * The icon-only profile action toolbar (the node/profile/configuration
     * pattern): one glyph per function — no text labels, the tooltip (shown on
     * hover) is the single source of information about each action. The
     * profile selector combo sits at the row's RIGHT end, after the last
     * button (no titled box of its own — see {@link #buildProfileSelector()}).
     */
    private JComponent buildActionToolbar() {
        // The shared profile-action toolbar row (the node/profile/configuration
        // pattern): one glyph per action, the uniform gap and the standard
        // responsive wrapper — identical button size / spacing / margins to
        // the node configuration panel and the node profile toolbar.
        JPanel panel = ConfigurationUtils.createProfileToolbarRow();

        // Icon-only: the tooltip carries the function description (on hover).
        toolbarNewButton = new JButton();
        toolbarNewButton.setToolTipText(ConfigurationUtils.profileTooltip("New Profile<br><br>Creates a new logging profile initialized "
                + "with the application default values for this module's logger settings."));
        toolbarNewButton.addActionListener(e -> createNewProfile());
        panel.add(toolbarNewButton);

        toolbarCopyButton = new JButton();
        toolbarCopyButton.setToolTipText(ConfigurationUtils.profileTooltip("Copy Configuration<br><br>Selects another "
                + "logging profile and loads its values into this editor as unsaved changes. Existing unsaved "
                + "changes are discarded."));
        toolbarCopyButton.addActionListener(e -> copyConfiguration());
        panel.add(toolbarCopyButton);

        resetToDefaultBtn = new JButton();
        resetToDefaultBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Default<br><br>Copies this module's hardcoded default logging "
                        + "values into the current editor (unsaved). Press Save to persist."));
        resetToDefaultBtn.addActionListener(e -> resetToDefaults());
        panel.add(resetToDefaultBtn);

        // The baseline reset buttons sit next to the "Reset to Default" one:
        // each restores the editor rows from one specific
        // baseline (saved on-disk / running applied) — the icon + color
        // deliberately matches that baseline's state color so the glyph alone
        // signals which baseline it loads.
        resetSavedBtn = new JButton();
        resetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Restores the editor values from the selected profile's "
                        + "saved baseline. On the virtual " + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML
                        + " entry that baseline is the "
                        + "built-in L0 default, so it resets the editor to the hardcoded "
                        + "defaults. Does not save or apply — only resets the editor. Inactive "
                        + "only while nothing is selected."));
        resetSavedBtn.addActionListener(e -> resetFromSaved());
        panel.add(resetSavedBtn);

        if (!twoStateModuleMode) {
            resetAppliedBtn = new JButton();
            resetAppliedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                    "Reset to Applied<br><br>Restores the editor values from the running applied "
                            + "baseline. Does not save or apply — only resets the editor. In the "
                            + "no-profile mode this restores the built-in L0 defaults / the last "
                            + "Apply values. Inactive while every row is already applied."));
            resetAppliedBtn.addActionListener(e -> resetFromApplied());
            panel.add(resetAppliedBtn);
        }

        toolbarRenameButton = new JButton();
        toolbarRenameButton.setToolTipText(ConfigurationUtils.profileTooltip("Rename Profile<br><br>Changes the name of the selected logging profile."));
        toolbarRenameButton.addActionListener(e -> renameProfile());
        panel.add(toolbarRenameButton);

        JButton saveBtn = new JButton();
        saveBtn.setToolTipText(ConfigurationUtils.profileTooltip("Save<br><br>Saves the current editor state to the selected profile.<br>"
                + "Active only while there are unsaved changes."));
        saveBtn.addActionListener(e -> saveCurrentProfile());
        panel.add(saveBtn);

        // Save As (the former "Clone Configuration"): saves the editor's current
        // values to a NEW profile. Grouped immediately after Save (both are
        // save-family actions; Save is the primary). The FILE_O (new document)
        // glyph (vs Save's floppy) + saved color signal "save to a new destination".
        saveAsButton = new JButton();
        saveAsButton.setToolTipText(ConfigurationUtils.profileTooltip("Save As<br><br>Saves the selected editor's current "
                + "values to a NEW logging profile, including unsaved changes. The source "
                + "profile is left untouched."));
        saveAsButton.addActionListener(e -> saveAsProfile());
        panel.add(saveAsButton);

        // The two-state module mode has no Apply concept (the profile is a
        // definition only): the button is not created at all, and the
        // applyButton reference stays null (the state-dependent enablement is
        // guarded for it).
        if (!twoStateModuleMode) {
            JButton applyBtn = new JButton();
            applyBtn.setToolTipText(ConfigurationUtils.profileTooltip("Apply<br><br>Marks the selected profile as applied.<br><br>Sets "
                    + "this profile's initial values as the module's applied reference (the cross-profile comparison baseline) and "
                    + "makes it the default for newly created node profiles."));
            applyBtn.addActionListener(e -> applyProfile());
            panel.add(applyBtn);
            this.applyButton = applyBtn;
        }

        // The MERGED Reload + Refresh action: it re-scans the profiles on
        // disk AND re-reads the selected profile from disk (the standalone
        // Reload button was merged into this one).
        toolbarRefreshButton = new JButton();
        toolbarRefreshButton.setToolTipText(ConfigurationUtils.profileTooltip("Refresh<br><br>Re-scans the logging profiles on disk and "
                + "re-reads the selected profile<br>"
                + "(discards unsaved edits)."));
        toolbarRefreshButton.addActionListener(e -> {
            refreshProfileList();
            discardAndReload();
        });
        panel.add(toolbarRefreshButton);

        toolbarDeleteButton = new JButton();
        toolbarDeleteButton.setToolTipText(ConfigurationUtils.profileTooltip("Delete<br><br>Permanently deletes the selected logging profile."));
        toolbarDeleteButton.addActionListener(e -> deleteProfile());
        panel.add(toolbarDeleteButton);

        helpButton = new JButton();
        helpButton.setToolTipText(ConfigurationUtils.profileTooltip(
                "Help<br><br>Explains logging profiles, profile-list cues, and the actions available in this toolbar."));
        // Enabled out of the box: the core shows its own structured default help
        // (buildDefaultHelpContent); a host overrides the content via setHelpSupplier.
        helpButton.addActionListener(e -> showHelp());
        panel.add(helpButton);

        // The profile selector at the row's RIGHT end (after the buttons):
        // the former "Profile" titled box was removed — the combo sits at
        // the row's uniform gap (ConfigurationUtils.PROFILE_TOOLBAR_GAP),
        // the SAME geometry the appearance panel's profile selector uses.
        panel.add(buildProfileSelector());

        // Keep references to the buttons whose validity depends on the SELECTED
        // profile / the current row states. (applyButton was already kept above
        // — it is null in the two-state module mode.)
        this.saveButton = saveBtn;
        this.renameButton = toolbarRenameButton;
        this.deleteButton = toolbarDeleteButton;

        // Icon toolbar (same look as the node configuration panel): one glyph
        // per action, sized consistently. (No Reload button: its function is
        // merged into the Refresh one.)
        updateProfileToolbarUI();

        return ConfigurationUtils.wrapProfileToolbarRow(panel);
    }

    private void updateProfileToolbarUI() {
        // The "Reset to Default" button (the 8th argument) is styled through
        // the shared profile-action toolbar; the two baseline reset buttons
        // (plan F7) are styled with their own state-color glyphs below.
        ConfigurationUtils.configureProfileToolbar(toolbarNewButton, saveButton, applyButton, toolbarRenameButton,
                toolbarDeleteButton, null, toolbarRefreshButton, resetToDefaultBtn, toolbarCopyButton,
                saveAsButton);
        float iconSize = GuiConstants.getToolBarIconSize();
        ConfigurationUtils.styleProfileIconButton(saveButton, FontAwesome.FLOPPY_O, GuiColors.getSaved(), iconSize);
        ConfigurationUtils.styleProfileIconButton(applyButton, FontAwesome.CHECK_SQUARE_O, GuiColors.getApplied(),
                iconSize);
        // The two baseline reset buttons: each carries the state color of the
        // baseline it restores (saved yellow / applied green) — the disk glyph
        // for the saved baseline, the download glyph for the running applied
        // baseline.
        ConfigurationUtils.styleProfileIconButton(resetSavedBtn, FontAwesome.HDD_O, GuiColors.getSaved(),
                iconSize);
        ConfigurationUtils.styleProfileIconButton(resetAppliedBtn, FontAwesome.DOWNLOAD, GuiColors.getApplied(),
                iconSize);
        ConfigurationUtils.styleProfileIconButton(toolbarRefreshButton, FontAwesome.REFRESH,
                GuiColors.getButtonIcon(), iconSize);
        ConfigurationUtils.styleProfileIconButton(helpButton, FontAwesome.QUESTION_CIRCLE,
                GuiColors.getButtonIcon(), iconSize);
    }

    // ── Data loading / saving ──────────────────────────────────────────

    private void refreshProfileList() {
        String selected = (String) profileCombo.getSelectedItem();
        List<String> profiles;
        try {
            profiles = repo.listProfiles(moduleId);
        } catch (Exception e) {
            LOGGER.warn("Failed to list profiles for '{}': {}", moduleId, e.getMessage());
            profiles = List.of();
        }
        updateInitSnapshots(profiles);
        // The file-backed profile count is the single source of truth for the
        // dynamic 2↔4 mode (plan §4.2): creating the first profile or deleting
        // the last one crosses the zero boundary and can switch the panel
        // between the no-profile two-state mode and the full four-state mode.
        boolean wasNoProfile = isNoProfileTwoStateMode();
        fileProfileCount = profiles.size();

        // The model rebuild must not trigger the action listener (the
        // guarded, explicit switch happens afterwards, in the caller).
        isProgrammaticSelection = true;
        try {
            // The combo lists the virtual "(default)" entry (the L0 built-in
            // baseline — the "no assignment" marker) FIRST, followed by every
            // file-backed profile discovered on disk. The virtual entry is a
            // code-only sentinel (the appearance panel's (default) convention):
            // selecting it loads the built-in defaults into the editor, and it
            // is never written to disk. (Two-state module mode keeps no init
            // snapshot, but the (default) reference entry is still listed so
            // the L0 baseline is always reachable.)
            profileCombo.removeAllItems();
            profileCombo.addItem(DEFAULT_PROFILE_ENTRY);
            for (String name : profiles) {
                profileCombo.addItem(name);
            }
            if (selected != null) {
                for (int i = 0; i < profileCombo.getItemCount(); i++) {
                    if (selected.equals(profileCombo.getItemAt(i))) {
                        profileCombo.setSelectedIndex(i);
                        break;
                    }
                }
            }
        } finally {
            isProgrammaticSelection = false;
        }

        refreshAppliedMarker();
        // The profile count just changed: re-derive the "Show values" filter
        // labels / visibility for the (possibly new) mode, and re-derive the
        // row states / colors when the mode actually crossed the zero boundary
        // (4↔2 switch — the applied baseline is kept, so the coloring stays
        // consistent against the running context, plan §4.2 / R5).
        updateStatusFilterForMode();
        if (wasNoProfile != isNoProfileTwoStateMode()) {
            reevaluateRowStates();
        }
        // Robust even when the selection did not change (the combo's action
        // listener may not fire for a no-op re-selection).
        updateProfileActionButtons();
        // The selection may have moved (a profile deleted, the first entry
        // standing in) — keep the collapsed selector's cue font in sync.
        updateProfileComboCollapsedStyle();
    }

    private void updateInitSnapshots(List<String> profiles) {
        if (twoStateModuleMode) {
            return; // no initialization snapshot in the two-state module mode
        }
        Set<String> availableProfiles = new HashSet<>(profiles);
        initProfileValues.keySet().retainAll(availableProfiles);
        for (String name : profiles) {
            if (!initProfileValues.containsKey(name)) {
                initProfileValues.put(name, copyProperties(repo.loadProps(moduleId, name)));
            }
        }
    }

    private Properties initSnapshotFor(String profileName) {
        Properties snapshot = initProfileValues.get(profileName);
        if (snapshot == null) {
            snapshot = copyProperties(repo.loadProps(moduleId, profileName));
            initProfileValues.put(profileName, snapshot);
        }
        return copyProperties(snapshot);
    }

    private static Properties copyProperties(Properties properties) {
        Properties copy = new Properties();
        if (properties != null) {
            copy.putAll(properties);
        }
        return copy;
    }

    /**
     * Enables / disables the state-dependent toolbar buttons:
     * <ul>
     *   <li><b>Save</b> — only for an on-disk profile AND while there are
     *       unsaved (dirty) row changes;</li>
     *   <li><b>Apply</b> — for "Default" it restores the built-in defaults
     *       (always meaningful); for an on-disk profile it is usable while
     *       the profile is NOT the applied one (assign it), while there are
     *       saved changes differ from the init/applied comparison references,
     *       or while the editor holds unsaved changes (which Apply does not
     *       save); in the no-profile two-state mode it is usable while any
     *       row diverges from the running baseline (there is a value to
     *       push);</li>
     *   <li><b>Rename</b> / <b>Delete</b> — impossible for the virtual
     *       "Default" entry (no file to act on).</li>
     *   <li><b>Reset to Saved</b> — only while there is a file-backed profile
     *       to load the editor from (the profile list is non-empty, plan F7);</li>
     *   <li><b>Reset to Applied</b> — only while at least one row diverges
     *       from the running applied baseline (there is a baseline to restore,
     *       plan F7).</li>
     * </ul>
     * New Profile, Copy, Save As, Reset to Default and Refresh (re-scan) stay
     * enabled — they are all meaningful with no selection.
     */
    private void updateProfileActionButtons() {
        if (saveButton == null) {
            return; // toolbar not built yet
        }
        Object selected = profileCombo.getSelectedItem();
        boolean hasSelection = selected != null;
        // The virtual (default) entry is the built-in baseline: it has no
        // on-disk file, so Save / Rename / Delete are impossible for it (the
        // appearance panel's (default) convention). "Reset to Saved" is still
        // meaningful there — its saved baseline is the built-in L0 default, so
        // it simply resets the editor to the hardcoded defaults.
        boolean selectedIsDefault = !hasSelection || DEFAULT_PROFILE_ENTRY.equals(selected);
        saveButton.setEnabled(hasSelection && !selectedIsDefault && hasUnsavedRows());
        // Apply is meaningful when the selected profile is not the applied
        // one (assign it — including the "nothing applied yet" case), when
        // saved changes wait for activation, or when the editor holds unsaved
        // changes — Apply then acts as Save and Apply (the editor content is
        // persisted to the selected profile before it is applied). (The
        // two-state module mode has no Apply button — applyButton is null.)
        if (applyButton != null) {
            boolean selectedIsApplied = hasSelection
                    && selected.toString().equals(appliedProfileName);
            if (isNoProfileTwoStateMode()) {
                // No file-backed profile: Apply pushes the editor values to the
                // running context — meaningful exactly while a row diverges
                // from the running baseline (a "not applied" row).
                applyButton.setEnabled(hasNonAppliedRows());
            } else {
                applyButton.setEnabled(!selectedIsApplied || hasUnsavedRows() || hasSavedNotAppliedRows());
            }
        }
        renameButton.setEnabled(hasSelection && !selectedIsDefault);
        deleteButton.setEnabled(hasSelection && !selectedIsDefault);
        // The two baseline reset buttons (plan F7): Reset to Saved restores
        // from the selected profile's saved baseline — in the virtual (default)
        // case that baseline is the built-in L0 default, so it is meaningful
        // there too (it resets the editor to the hardcoded defaults). Reset to
        // Applied needs a non-applied row to restore from the running baseline.
        // (Reset to Default stays enabled — it is always meaningful.)
        if (resetSavedBtn != null) {
            resetSavedBtn.setEnabled(hasSelection);
        }
        if (resetAppliedBtn != null) {
            resetAppliedBtn.setEnabled(hasNonAppliedRows());
        }
    }

    /**
     * @return {@code true} when at least one row diverges from the running
     *         applied baseline — i.e. it is NOT applied on the applied axis
     *         (plan F7/§4.5). In the no-profile two-state mode this is the
     *         "Not applied" row ({@link RowState#UNSAVED}); in the four-state
     *         model it is any row whose value is not represented by the
     *         applied baseline ({@link RowState#UNSAVED},
     *         {@link RowState#UNSAVED_APPLIED}, {@link RowState#SAVED} and
     *         {@link RowState#SAVED_INIT}). A {@code null} state (no computed
     *         state yet) counts as non-applied.
     */
    private boolean hasNonAppliedRows() {
        for (RowState state : rowStates.values()) {
            if (state == null || state != RowState.SAVED_APPLIED) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return {@code true} when at least one row has an unsaved (dirty)
     *         change — the value differs from the selected profile's
     *         saved content (the UNSAVED, UNSAVED_APPLIED, and UNSAVED_INIT states of the
     *         shared four-state model).
     */
    private boolean hasUnsavedRows() {
        for (RowState state : rowStates.values()) {
            if (state == RowState.UNSAVED || state == RowState.UNSAVED_APPLIED
                    || state == RowState.UNSAVED_INIT) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return {@code true} when at least one row differs from the applied
     *         baseline — a saved (SAVED / SAVED_INIT) or dirty (UNSAVED_APPLIED) value
     *         whose applied state is not represented by the current baseline.
     */
    private boolean hasSavedNotAppliedRows() {
        for (RowState state : rowStates.values()) {
            if (state == RowState.SAVED || state == RowState.SAVED_INIT
                    || state == RowState.UNSAVED_APPLIED) {
                return true;
            }
        }
        return false;
    }

    private void loadProfileIntoEditor() {
        String name = (String) profileCombo.getSelectedItem();
        if (name == null) {
            if (legacyDatabaseLoggerWarning != null) {
                legacyDatabaseLoggerWarning.setVisible(false);
            }
            return;
        }
        // The editor's source: the profile's dirty workspace state (the
        // unsaved edits held while the user worked on another profile) wins
        // over the disk content. The virtual "Default" entry shows the
        // built-in L0 template content (reference-only, read from the
        // template/ subdirectory). A key the template does not define
        // falls back to the built-in row default below.
        // Nothing is ever written to the template file.
        Properties source;
        if (DEFAULT_PROFILE_ENTRY.equals(name)) {
            source = loadProfilePropsSafely(ReservedNames.LEGACY_DEFAULT_LOGGING_NAME);
        } else {
            Properties dirty = dirtyProfiles.contains(name) ? profileWorkspace.get(name) : null;
            if (dirty != null) {
                source = dirty;
            } else {
                try {
                    source = repo.loadProps(moduleId, name);
                } catch (Exception e) {
                    JOptionPane.showMessageDialog(this, "Failed to load profile '" + name + "': " + e.getMessage(),
                            "Error", JOptionPane.ERROR_MESSAGE);
                    return;
                }
            }
        }
        if (legacyDatabaseLoggerWarning != null) {
            Properties saved = DEFAULT_PROFILE_ENTRY.equals(name) ? source : repo.loadProps(moduleId, name);
            legacyDatabaseLoggerWarning.setVisible(saved != null && saved.stringPropertyNames().stream()
                    .anyMatch(LoggingKeyCatalog::isSharedDatabaseLoggerKey));
        }
        // EVERY row gets a value: the source's value when present, otherwise
        // the built-in default — no stale value may survive from another
        // profile (or a previous editor session).
        for (String key : rowKeys()) {
            String value = source == null ? null : source.getProperty(key);
            setEditorValue(rowEditors.get(key), value != null ? value : defaultRowValue(key));
        }
        // Session-stable initialized-value snapshot for the loaded profile:
        // initialized = saved at open time; the BOLD cue stays on that value
        // for the whole session even if the saved value changes later.
        for (String key : rowKeys()) {
            String value = source == null ? null : source.getProperty(key);
            sessionInit.capture(name, key, value);
        }
        // The applied baseline is module-level — loading a different profile
        // into the editor does not
        // change it.
        reevaluateRowStates();
        profileCombo.repaint();
    }

    /**
     * Switches the editor to the combo's current selection, persisting the
     * previous selection's unsaved (dirty) editor state into the per-profile
     * workspace first (so it is restored on the switch back). Runs on the EDT.
     */
    private void switchProfile() {
        persistWorkspaceFor(currentProfileName);
        currentProfileName = selectedProfileName();
        if (initialProfileName == null) {
            initialProfileName = currentProfileName;
        }
        loadProfileIntoEditor();
        updateProfileComboCollapsedStyle();
        onProfileSwitched();
    }

    /**
     * Hook for subclasses after a profile switch has completed (a no-op in the
     * base). The system tab uses it to re-apply its selection-specific "Show
     * values" box visibility (two boxes while the virtual Default is selected).
     */
    protected void onProfileSwitched() {
    }

    /**
     * Records the given profile's current editor state in the workspace when
     * it carries unsaved changes (and marks it dirty), or clears both when it
     * is clean. A null or virtual-Default profile is a no-op.
     */
    private void persistWorkspaceFor(String profileName) {
        if (profileName == null || DEFAULT_PROFILE_ENTRY.equals(profileName)) {
            return;
        }
        if (hasUnsavedRows()) {
            profileWorkspace.put(profileName, dumpEditorState());
            dirtyProfiles.add(profileName);
        } else {
            profileWorkspace.remove(profileName);
            dirtyProfiles.remove(profileName);
        }
        profileCombo.repaint();
    }

    /**
     * Like {@link #persistWorkspaceFor(String)} for the currently selected
     * profile (used after in-editor bulk changes: Copy Configuration, Reset).
     */
    private void syncWorkspaceForSelectedProfile() {
        persistWorkspaceFor(selectedProfileName());
    }

    /**
     * Full dump of the editor (all rows, including empty values) — the
     * workspace's storage format. Unlike {@link #collectEditorProps()} (the
     * Save format, which omits empty values), empty values are kept so a
     * cleared row survives a profile switch.
     */
    private Properties dumpEditorState() {
        Properties props = new Properties();
        for (String key : rowEditors.keySet()) {
            String value = editorValueOf(key);
            props.setProperty(key, value == null ? "" : value);
        }
        return props;
    }

    /**
     * Selects the given combo index without triggering the action listener
     * (the guarded switch happens explicitly, in the caller).
     */
    private void selectSilently(int index) {
        isProgrammaticSelection = true;
        try {
            profileCombo.setSelectedIndex(index);
        } finally {
            isProgrammaticSelection = false;
        }
    }

    /** Selects the given combo entry (a no-op when the entry is not in the model). */
    private void selectSilently(String entry) {
        for (int i = 0; i < profileCombo.getItemCount(); i++) {
            if (entry.equals(profileCombo.getItemAt(i))) {
                selectSilently(i);
                return;
            }
        }
    }

    /**
     * Discards the currently shown profile's in-memory (unsaved) editor state
     * and re-reads it from disk — the Reload / Refresh behavior (explicit
     * user-initiated discard, unlike a profile switch, which preserves it).
     */
    private void discardAndReload() {
        String name = currentProfileName;
        if (name != null && !DEFAULT_PROFILE_ENTRY.equals(name)) {
            profileWorkspace.remove(name);
            dirtyProfiles.remove(name);
        }
        loadProfileIntoEditor();
        profileCombo.repaint();
    }

    /**
     * Re-reads the applied profile (never throws): the host-provided override
     * (e.g. the node tab's per-node effective profile) wins, otherwise the
     * shared module marker from the repository. Then re-reads the applied
     * baseline for the resolved profile.
     * <p>
     * The two-state module mode has no applied concept: this keeps no applied
     * profile name and no applied baseline (the module marker is neither read
     * nor written by that mode), so the call is a light reset there.
     * </p>
     * <p>
     * Node-hosted panels may override this to customize the applied baseline
     * resolution.
     * </p>
     */
    protected void refreshAppliedMarker() {
        if (twoStateModuleMode) {
            appliedProfileName = null;
            appliedValues.clear();
            return;
        }
        if (!legacyAppliedSnapshotsCleaned) {
            repo.cleanupLegacyAppliedSnapshots(moduleId);
            legacyAppliedSnapshotsCleaned = true;
        }
        String overridden = null;
        if (appliedProfileNameSupplier != null) {
            try {
                overridden = appliedProfileNameSupplier.get();
            } catch (Exception e) {
                LOGGER.warn("The applied-profile supplier failed for module '{}': {}", moduleId, e.getMessage());
            }
        }
        if (overridden != null && !overridden.isBlank()) {
            appliedProfileName = overridden;
        } else {
            try {
                appliedProfileName = repo.getApplied(moduleId);
            } catch (Exception e) {
                LOGGER.warn("Failed to read the applied marker for module '{}': {}", moduleId, e.getMessage());
                appliedProfileName = null;
            }
        }
        refreshAppliedBaseline();
    }

    /**
     * Overrides the applied comparison baseline with the given values, replacing
     * whatever {@link #refreshAppliedMarker()} had resolved. Used by node-hosted
     * panels whose runtime "applied" reference is not a disk profile: after a
     * runtime Apply (which pushes the current editor values to the running node
     * without saving or changing the assignment), the applied baseline is exactly
     * the editor values that were pushed, so the four-state coloring reflects the
     * running node (saved rows read saved-applied, dirty rows read
     * unsaved-applied). Call {@link #reevaluateRowStates()} afterwards so the rows
     * re-color against the new baseline.
     *
     * @param values the new applied baseline (key -\u003e value); empty to clear it
     */
    protected void overrideAppliedBaseline(Properties values) {
        appliedValues.clear();
        if (values != null) {
            for (String key : values.stringPropertyNames()) {
                String value = values.getProperty(key);
                if (value != null) {
                    appliedValues.put(key, value);
                }
            }
        }
    }

    /**
     * Re-reads the applied comparison baseline. A host-provided profile name
     * represents a per-owner assignment (e.g. one node profile), so its own
     * saved profile values are the baseline. The generic module panel uses
     * the selected profile's immutable init values when module-level Apply is
     * used; after startup, its saved values seed the comparison reference.
     * With no applied marker the built-in default IS the applied reference
     * (the profile menu marks the virtual "Default" entry as applied) — its
     * on-disk content is the comparison baseline. Missing keys fall back to
     * built-in defaults.
     */
    private void refreshAppliedBaseline() {
        appliedValues.clear();
        try {
            Properties baseline;
            if (appliedProfileNameSupplier != null) {
                if (appliedProfileName == null || appliedProfileName.isBlank()) {
                    return; // a host supplier resolves a concrete name (never blank)
                }
                baseline = repo.loadProps(moduleId, appliedProfileName);
            } else if (appliedProfileName == null || appliedProfileName.isBlank()) {
                // No applied marker: the built-in default is the applied
                // reference — compare against its on-disk content (the
                // runtime truth an unassigned owner starts with).
                baseline = repo.loadProps(moduleId, LoggingProfileRepository.RESERVED_PROFILE_NAME);
            } else {
                baseline = repo.loadAppliedBaseline(moduleId, appliedProfileName);
            }
            for (String key : baseline.stringPropertyNames()) {
                String value = baseline.getProperty(key);
                if (value != null) {
                    appliedValues.put(key, value);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read the applied values for '{}': {}", appliedProfileName, e.getMessage());
        }
    }

    /**
     * @return true when an applied comparison baseline is currently loaded (the
     *         rows can derive applied states); false when no baseline exists at
     *         all (only saved/unsaved states are reachable)
     */
    protected boolean hasAppliedBaseline() {
        return !appliedValues.isEmpty();
    }

    /**
     * @param key the row key
     * @return the row's saved (on-disk) baseline value recorded by the last
     *         {@link #recomputeRowStates()} (default-fallbacked, never null),
     *         or the empty string when the row is unknown
     */
    protected String savedBaselineFor(String key) {
        return rowSavedValues.getOrDefault(key, "");
    }

    /**
     * @param key the row key
     * @return the row's applied comparison value recorded by the last
     *         {@link #recomputeRowStates()} (default-fallbacked when the
     *         loaded baseline lacks the key, never null), or the empty string
     *         when the row is unknown
     */
    protected String appliedBaselineFor(String key) {
        return rowAppliedValues.getOrDefault(key, "");
    }

    /**
     * @param profileName the profile name (may be null)
     * @return true when the profile has unsaved editor edits (the dirty star
     *         shown next to it in the profile menu)
     */
    protected boolean hasDirtyProfileEdits(String profileName) {
        if (profileName == null) {
            return false;
        }
        if (DEFAULT_PROFILE_ENTRY.equals(profileName)) {
            return profileName.equals(currentProfileName) && hasUnsavedSavedValues();
        }
        return dirtyProfiles.contains(profileName)
                || (profileName.equals(currentProfileName) && hasUnsavedSavedValues());
    }

    private boolean hasUnsavedSavedValues() {
        for (String key : rowKeys()) {
            if (isRowUnsaved(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Suppresses the init-state "Show values" checkboxes (Unsaved Init / Saved
     * Init) so that {@link #updateStatusFilterForMode()} keeps them hidden —
     * including on a Refresh, which re-runs the mode-based filter layout and
     * would otherwise re-show them. Host panels whose row-state model has no init
     * snapshot (the node / system four-state panels) call this at construction in
     * place of a plain {@code setVisible(false)} (which a later layout pass undoes).
     *
     * @param suppressed {@code true} to keep the init boxes hidden across mode/layout
     *                   passes; {@code false} to let the mode-based layout control them
     */
    public void setInitFilterBoxesSuppressed(boolean suppressed) {
        this.initFilterBoxesSuppressed = suppressed;
        if (showUnsavedInitBox != null && showSavedInitBox != null) {
            showUnsavedInitBox.setVisible(!suppressed);
            showSavedInitBox.setVisible(!suppressed);
        }
    }

    /**
     * @return the "Saved Init" show-values filter checkbox (node-hosted panels
     *         hide it — the init states are unreachable in their state model)
     */
    protected JCheckBox getSavedInitFilterCheckbox() {
        return showSavedInitBox;
    }

    /**
     * @return the "Unsaved Init" show-values filter checkbox (node-hosted
     *         panels hide it — the init states are unreachable in their state
     *         model)
     */
    protected JCheckBox getUnsavedInitFilterCheckbox() {
        return showUnsavedInitBox;
    }

    private Properties collectEditorProps() {
        Properties props = new Properties();
        for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
            String value = editorValue(entry.getValue());
            if (value != null && !value.isEmpty()) {
                props.setProperty(entry.getKey(), value);
            }
        }
        return props;
    }

    // ── CRUD actions ───────────────────────────────────────────────────

    private void createNewProfile() {
        String input = NewProfileNameDialog.show(this, "my-profile");
        if (input == null) {
            return;
        }
        String name = input.trim();
        if (name.isEmpty() || LoggingProfileRepository.RESERVED_PROFILE_NAME.equals(name)) {
            return;
        }
        // The name already exists: confirm overwriting it (the Appearance module's
        // Save-As convention, Overwrite/Cancel) before persisting the default values
        // on top of it, instead of failing with a "Failed to create profile" error.
        if (repo.hasProfile(moduleId, name) && !confirmProfileOverwrite(name, "New Empty Profile")) {
            return;
        }
        createProfileFromDefaults(name);
    }

    /**
     * Creates a new profile initialized with the module's default values (a
     * truly "empty" profile — the current editor state is NOT carried over). When
     * the name already exists the existing profile is OVERWRITTEN (the caller, e.g.
     * New Empty Profile, gates this with an overwrite confirmation). Package-private
     * so tests can drive it without the modal dialogs.
     */
    void createProfileFromDefaults(String name) {
        try {
            Properties defaults = new Properties();
            for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
                String d = rowDefaults.get(entry.getKey());
                if (d != null) {
                    defaults.setProperty(entry.getKey(), d);
                }
            }
            // Overwrite an existing profile (the caller's confirmation already gated
            // this); otherwise create it. saveProps is the create-or-overwrite path.
            if (repo.hasProfile(moduleId, name)) {
                preserveLegacyDatabaseLevels(name, defaults);
                repo.saveProps(moduleId, name, defaults);
            } else {
                repo.create(moduleId, name, defaults);
            }
            refreshProfileList();
            selectSilently(name);
            switchProfile();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Failed to save profile: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Save As toolbar action (the former "Clone Configuration"): creates a new
     * profile from the current (unsaved, editor) effective state; the source
     * profile is left untouched.
     */
    private void saveAsProfile() {
        Object input = JOptionPane.showInputDialog(this, "New profile name:", "Save As",
                JOptionPane.PLAIN_MESSAGE, null, null, "my-profile");
        if (input == null) {
            return;
        }
        String name = input.toString().trim();
        if (name.isEmpty() || LoggingProfileRepository.RESERVED_PROFILE_NAME.equals(name)) {
            return;
        }
        // The name already exists: confirm overwriting it (the Appearance module's
        // Save-As convention, Overwrite/Cancel) before persisting the current editor
        // state on top of it, instead of failing with a "Failed to create profile" error.
        if (repo.hasProfile(moduleId, name) && !confirmProfileOverwrite(name, "Save As")) {
            return;
        }
        createProfileFromCurrentState(name);
    }

    /**
     * The Appearance module's Save-As overwrite confirmation: asks whether to
     * overwrite an existing profile (Overwrite/Cancel) before persisting on top of
     * it, so the logging tabs behave identically to the appearance module instead
     * of failing with a "Failed to save profile" error.
     *
     * @param name  the existing profile name
     * @param title the dialog title (the action name, e.g. "Save As")
     * @return true when the user confirms the overwrite
     */
    private boolean confirmProfileOverwrite(String name, String title) {
        return DialogUtils.confirmTwoButtons(this,
                DialogUtils.actionIcon(FontAwesome.FILE_O, GuiColors.getSaved()),
                title,
                "Profile '" + name + "' already exists. Do you want to overwrite it?",
                "Overwrite", "Cancel");
    }

    /**
     * Copy Configuration toolbar action: opens the modal copy dialog to pick a
     * profile (or the virtual "Default" entry, which resets the editor to the
     * module's default values) and applies it to the CURRENT editor as unsaved
     * changes. Unsaved changes in the editor are discarded (with confirmation).
     */
    private void copyConfiguration() {
        List<String> profiles;
        try {
            profiles = repo.listProfiles(moduleId);
        } catch (Exception e) {
            LOGGER.warn("Failed to list profiles for '{}': {}", moduleId, e.getMessage());
            profiles = List.of();
        }
        // No profiles to copy from: the button should have been disabled,
        // but guard defensively (e.g. called from a keyboard shortcut).
        if (profiles.isEmpty()) {
            return;
        }
        // "Copy from profile" and the reset-to-default action live in the
        // same modal dialog: a real profile copies its values, while the
        // virtual "Default" entry (or the dialog's Reset to Defaults button)
        // resets the editor.
        if (hasUnsavedRows()) {
            int confirm = DialogUtils.confirm(this,
                    DialogUtils.actionIcon(FontAwesome.CLIPBOARD, GuiColors.getButtonIcon()),
                    "Copy Configuration",
                    "The editor has unsaved changes that will be replaced by the copied values. Continue?",
                    JOptionPane.YES_NO_OPTION, null, null);
            if (confirm != JOptionPane.YES_OPTION) {
                return;
            }
        }
        String current = (String) profileCombo.getSelectedItem();
        String sel = ProfileCopyDialog.show(this, profiles, current);
        if (sel == null) {
            return;
        }
        try {
            Properties props = repo.loadProps(moduleId, sel);
            for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
                String value = props.getProperty(entry.getKey());
                if (value != null) {
                    setEditorValue(entry.getValue(), value);
                }
            }
            reevaluateRowStates();
            syncWorkspaceForSelectedProfile();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Failed to copy profile: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Creates a new profile seeded with the editor's CURRENT state — every row's
     * currently set value becomes the new profile's value. When the name already
     * exists the existing profile is OVERWRITTEN (the caller, e.g. Save As, gates
     * this with an overwrite confirmation). Package-private so tests can drive it
     * without the modal name dialog.
     */
    void createProfileFromCurrentState(String name) {
        try {
            Properties props = collectEditorProps();
            // Overwrite an existing profile (the caller's confirmation already gated
            // this); otherwise create it. saveProps is the create-or-overwrite path.
            if (repo.hasProfile(moduleId, name)) {
                preserveLegacyDatabaseLevels(name, props);
                repo.saveProps(moduleId, name, props);
            } else {
                repo.create(moduleId, name, props);
            }
            refreshProfileList();
            selectSilently(name);
            switchProfile();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Failed to save profile: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveCurrentProfile() {
        String name = (String) profileCombo.getSelectedItem();
        if (name == null) {
            return;
        }
        try {
            Properties props = collectEditorProps();
            preserveLegacyDatabaseLevels(name, props);
            repo.saveProps(moduleId, name, props);
            LOGGER.info("Saved profile '{}' for module '{}'", name, moduleId);
            // The editor now matches the disk: the profile is clean again.
            profileWorkspace.remove(name);
            dirtyProfiles.remove(name);
            reevaluateRowStates();
            profileCombo.repaint();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Failed to save profile: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void preserveLegacyDatabaseLevels(String name, Properties props) throws java.io.IOException {
        if (!ModuleIds.NODE.equals(moduleId)) {
            return;
        }
        Properties saved = repo.loadPropsStrict(moduleId, name);
        for (String key : saved.stringPropertyNames()) {
            if (LoggingKeyCatalog.isSharedDatabaseLoggerKey(key)) {
                props.setProperty(key, saved.getProperty(key));
            }
        }
    }

    private void applyProfile() {
        String name = (String) profileCombo.getSelectedItem();
        if (name == null) {
            // No file-backed profile is selected: in the no-profile two-state
            // mode (host panels) the Apply pushes the editor values to the
            // running context instead of assigning a profile (plan §4.3). The
            // generic full-mode panel (no no-profile hook) has nothing to do.
            applyNoProfile();
            return;
        }
        boolean isDefault = DEFAULT_PROFILE_ENTRY.equals(name);
        boolean optionalRestart = appliedProfileNameSupplier == null && applyHook == null && context != null;
        JCheckBox restartOption = new JCheckBox("Restart application after applying", false);
        if (!applyConfirmationDisabled) {
            String message = applyConfirmationProvider != null
                    ? applyConfirmationProvider.message(name, isDefault)
                    : defaultApplyMessage(name, isDefault);
            Object confirmationContent = optionalRestart
                    ? createApplyConfirmationContent(message, restartOption)
                    : message;
            int result = DialogUtils.confirm(this,
                    DialogUtils.actionIcon(FontAwesome.CHECK_SQUARE_O, GuiColors.getApplied()),
                    "Apply Profile", confirmationContent, JOptionPane.YES_NO_OPTION, null, null);
            if (result != JOptionPane.YES_OPTION) {
                return;
            }
        }
        try {
            if (isDefault) {
                // Clearing the marker makes the module fall back to the built-in
                // defaults — no profile file is read or written. The node tab
                // (a host with an applied-profile override) records its
                // per-node choice in the apply hook instead.
                if (appliedProfileNameSupplier == null) {
                    repo.setApplied(moduleId, null);
                }
            } else {
                // If restarted, Apply uses the profile's SAVED (on-disk)
                // configuration — it must NOT persist the dirty editor state:
                // Save is what persists, and a dirty value stays UNSAVED after
                // Apply (mirroring the node configuration's apply, which marks
                // the saved values as applied and restarts without saving the
                // dirty editor).
                // The shared module marker is only the GENERIC tab's applied
                // state: the node tab (a host with an applied-profile override)
                // records its per-node assignment in the apply hook, so the
                // marker must not leak across node tabs (the shared green
                // marker defect).
                if (appliedProfileNameSupplier == null) {
                    repo.setApplied(moduleId, name);
                }
                // A host override represents an owner-specific assignment
                // (e.g. one node profile), which must not overwrite the shared
                // module-level comparison reference. The generic module
                // Apply uses the profile's init values, never its later saved
                // values, as that reference.
                if (appliedProfileNameSupplier == null) {
                    repo.rememberAppliedBaseline(moduleId, name, initSnapshotFor(name));
                }
            }
            refreshAppliedMarker();
            reevaluateRowStates();
            if (applyHook != null) {
                applyHook.accept(name);
                // The hook may have persisted the host's applied state (e.g.
                // the node tab's per-node assignment): re-resolve so the
                // marker and the row states reflect it immediately.
                refreshAppliedMarker();
                reevaluateRowStates();
            } else if (context != null) {
                requestRestartAfterApply(optionalRestart, restartOption.isSelected());
            } else if (context == null && applyHook == null) {
                JOptionPane.showMessageDialog(this, "Profile '" + name + "' marked as applied.\n"
                                + "This is the default for newly created node profiles; existing profiles are unchanged.",
                        "Applied", JOptionPane.INFORMATION_MESSAGE);
            }
            // P2.4: live re-apply to the isolated logging contexts — the old
            // "Apply requires a restart" limitation is gone. The global context is
            // reconfigured from the generated global file and every RUNNING node
            // re-resolves the fresh layers into its own context (plan §9.2
            // propagation); stopped nodes pick the change up at their next start.
            // The applier is defensive (never throws, never breaks a node), but
            // the try-catch makes it bulletproof against the Apply itself.
            if (application.utils.config.ModuleIds.NODE.equals(moduleId)) {
                try {
                    GlobalLoggingApplier.applyGlobal();
                } catch (Throwable t) {
                    LOGGER.warn("Failed to re-apply the logging configuration to the running "
                            + "logging contexts: {}", t.getMessage());
                }
            }
            // The applied marker may have moved (the hook above persists the
            // host's applied state): repaint the CLOSED combo so its selected
            // entry picks up the applied check/color at once — the dropdown
            // re-renders on click, the closed selection does not.
            profileCombo.repaint();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Failed to apply profile: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * The no-profile Apply path (plan F2/§4.3): with no file-backed profile
     * selected (the profile combo is empty) the editor values are pushed to the
     * running logging context via the host's no-profile hook — no profile is
     * written, no assignment changes. The applied baseline is then overridden
     * with the pushed values, so every row re-derives as applied (green)
     * against the running context.
     * <p>
     * A no-op when the host has not registered a no-profile hook (the generic
     * full-mode panel and the two-state module definition tabs never reach a
     * meaningful no-profile Apply).
     * </p>
     */
    private void applyNoProfile() {
        if (applyNoProfileHook == null) {
            return;
        }
        try {
            // The current editor values are the source pushed to the running
            // context (the host's own applier, see the hook's Javadoc).
            Properties values = collectEditorProps();
            applyNoProfileHook.accept(values);
            // The applied baseline IS the pushed value: the rows read applied
            // against the running context after the push.
            overrideAppliedBaseline(values);
            reevaluateRowStates();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Failed to apply the logging settings: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    JComponent createApplyConfirmationContent(String message, JCheckBox restartOption) {
        return DialogUtils.composeMessageArea(message, restartOption);
    }

    void requestRestartAfterApply(boolean restartOptionShown, boolean restartSelected) {
        if (context != null && (!restartOptionShown || restartSelected)) {
            context.requestRestart();
        }
    }

    /**
     * The core (module-scoped) Apply confirmation message — a compact, unambiguous
     * three-part statement (the node tab overrides this with a node-centric message):
     * <b>what happens</b> (the profile's initial values become the module's applied
     * reference — the cross-profile comparison baseline — and no running node's logging
     * changes), <b>the effect on node profiles</b> (only <i>newly created</i> profiles are
     * linked to the applied one by default, or left unassigned when "Default" is applied;
     * <i>existing</i> profiles are entirely untouched), and <b>when saved changes take
     * effect</b> (only for newly created nodes, or after a node/application restart, loading
     * them as initial values).
     *
     * @param profileName the profile name being applied (the virtual Default entry included)
     * @param isDefault   whether the virtual {@link #DEFAULT_PROFILE_ENTRY} entry is applied
     * @return the confirmation dialog message
     */
    String defaultApplyMessage(String profileName, boolean isDefault) {
        // The user-facing name of the built-in profile is the dropdown entry
        // ("Default") — not the on-disk template file name.
        String defaultName = DEFAULT_PROFILE_ENTRY;
        String what = isDefault
                ? "Resets the module's applied reference to the built-in '" + defaultName + "' profile (its "
                        + "initial values become the cross-profile comparison baseline)."
                : "Sets this profile's initial values as the module's applied reference (the cross-profile "
                        + "comparison baseline).";
        String nodes = isDefault
                ? "Newly created node profiles will have no logging assignment."
                : "Newly created node profiles will be linked to the applied logging profile.";
        String effect = "Saved logging-profile changes take effect only for newly created nodes, or after a "
                + "node/application restart, with the saved changes loaded as initial values.";
        return "Applying the logging profile '" + (isDefault ? defaultName : profileName) + "':\n\n"
                + "  • " + what + "\n"
                + "  • " + nodes + "\n"
                + "  • " + effect + "\n\n"
                + "Would you like to proceed?";
    }

    private void renameProfile() {
        String oldName = (String) profileCombo.getSelectedItem();
        if (oldName == null) {
            JOptionPane.showMessageDialog(this, "No profile selected.",
                    "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        Object input = JOptionPane.showInputDialog(this, "New name for '" + oldName + "':", "Rename Profile",
                JOptionPane.PLAIN_MESSAGE, null, null, oldName);
        if (input == null) {
            return;
        }
        String newName = input.toString().trim();
        if (newName.isEmpty()) {
            return;
        }
        try {
            // The editor content belongs to the renamed profile from now on:
            // drop the old key from the workspace before the file moves (the
            // switch below re-records the dirty state under the new name).
            repo.rename(moduleId, oldName, newName);
            profileWorkspace.remove(oldName);
            dirtyProfiles.remove(oldName);
            currentProfileName = newName;
            Properties initSnapshot = initProfileValues.remove(oldName);
            if (initSnapshot != null) {
                initProfileValues.put(newName, initSnapshot);
            }
            // refreshProfileList() re-reads the applied marker (the repository
            // follows the rename) before re-loading the editor.
            refreshProfileList();
            selectSilently(newName);
            switchProfile();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Failed to rename profile: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void deleteProfile() {
        String name = (String) profileCombo.getSelectedItem();
        if (name == null || DEFAULT_PROFILE_ENTRY.equals(name)) {
            JOptionPane.showMessageDialog(this, "The \"Default\" profile cannot be deleted.",
                    "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        int result = DialogUtils.confirm(this,
                DialogUtils.actionIcon(FontAwesome.TRASH_O, GuiColors.getContrastRed()),
                "Delete Profile",
                "Delete profile '" + name + "' for module '" + moduleId + "'?",
                JOptionPane.YES_NO_OPTION, null, null);
        if (result != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            // The deleted profile's in-memory (unsaved) state is gone with the file.
            repo.delete(moduleId, name);
            profileWorkspace.remove(name);
            dirtyProfiles.remove(name);
            initProfileValues.remove(name);
            refreshProfileList();
            if (profileCombo.getItemCount() > 0) {
                selectSilently(0);
                switchProfile();
            } else {
                currentProfileName = null;
            }
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Failed to delete profile: " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ── Reset / Help helpers ─────────────────────────────────────────────

    private void resetToDefaults() {
        // rowDefaults covers every row (provider defaults, common loggers and
        // host-added extra fields such as the node FileHandler keys).
        for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
            String d = rowDefaults.get(entry.getKey());
            if (d != null) {
                setEditorValue(entry.getValue(), d);
            }
        }
        reevaluateRowStates();
        // Reset may have made the profile clean (or left it dirty): keep the
        // workspace (dirty set) in sync with the editor state.
        syncWorkspaceForSelectedProfile();
    }

    /**
     * The "Reset to Saved" action (plan F7): restores every editor row to the
     * selected profile's SAVED baseline value (in the virtual (default) case
     * the built-in L0 default), then re-derives the row states / colors and
     * the button enablement. It only touches the editor — it does NOT save,
     * apply, or change the applied assignment.
     */
    private void resetFromSaved() {
        for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
            setEditorValue(entry.getValue(), savedBaselineFor(entry.getKey()));
        }
        reevaluateRowStates();
        syncWorkspaceForSelectedProfile();
    }

    /**
     * The "Reset to Applied" action (plan F7): restores every editor row to
     * the RUNNING applied baseline value, then re-derives the row states /
     * colors and the button enablement. It only touches the editor — it does
     * NOT save, apply, or change the applied assignment. In the no-profile
     * two-state mode this is what restores the built-in L0 defaults / the last
     * Apply values (the applied baseline is kept across the 4↔2 switch,
     * plan §4.2 / R5). Disabled while every row is already applied.
     */
    private void resetFromApplied() {
        for (Map.Entry<String, JComponent> entry : rowEditors.entrySet()) {
            setEditorValue(entry.getValue(), appliedBaselineFor(entry.getKey()));
        }
        reevaluateRowStates();
        syncWorkspaceForSelectedProfile();
    }

    private void showHelp() {
        // One structured help family: the host's content (built from the same
        // HelpDialog row components) or the core's own default — the two-state
        // module mode shows its own variant (no Apply action, two-state legend).
        JComponent content = helpSupplier != null
                ? helpSupplier.get()
                : (twoStateModuleMode
                        ? buildTwoStateDefaultHelpContent()
                        : buildDefaultHelpContent());
        if (content == null) {
            return;
        }
        HelpDialog.show(this, "Logging Profile Help", content);
    }

    /**
     * Builds the core's structured default help content (shown by the Help button when a host
     * does not register its own via {@link #setHelpSupplier(java.util.function.Supplier)}).
     * One shared family of popups: the same {@link HelpDialog} row components the appearance
     * profile help uses — short plain-text rows and toolbar actions with their actual icons.
     */
    private JComponent buildDefaultHelpContent() {
        JComponent content = HelpDialog.profileContent("Logging Profile Help",
                "This panel edits the logging profile of the current module. Each row is a "
                        + "<b>key/value setting</b> of that module's logging configuration: level rows "
                        + "are dropdowns, other rows accept text.");
        javax.swing.JTabbedPane tabs = HelpDialog.tabs();
        tabs.addTab("Toolbar actions", HelpDialog.toolbarActionsTab(
                new HelpDialog.ActionItem(toolbarNewButton.getIcon(), "New Profile",
                        "Creates a new profile with this module's default values."),
                new HelpDialog.ActionItem(toolbarCopyButton.getIcon(), "Copy Configuration",
                        "Loads another profile's values into this editor (unsaved)."),
                new HelpDialog.ActionItem(resetToDefaultBtn.getIcon(), "Reset to Default",
                        "Restores the editor to the module's built-in default values (unsaved)."),
                new HelpDialog.ActionItem(resetSavedBtn.getIcon(), "Reset to Saved",
                        "Restores the editor to the selected profile's saved values."),
                new HelpDialog.ActionItem(resetAppliedBtn.getIcon(), "Reset to Applied",
                        "Restores the editor to the values the module is running with."),
                new HelpDialog.ActionItem(toolbarRenameButton.getIcon(), "Rename",
                        "Renames the selected profile — the built-in "
                                + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " cannot be renamed."),
                new HelpDialog.ActionItem(saveButton.getIcon(), "Save",
                        "Saves the current values to the selected profile. Enabled while there are unsaved changes."),
                new HelpDialog.ActionItem(saveAsButton.getIcon(), "Save As",
                        "Saves the current values to a NEW profile."),
                new HelpDialog.ActionItem(applyButton.getIcon(), "Apply",
                        "Applies the selected profile to the running module (no restart). "
                                + "Does not save unsaved changes."),
                new HelpDialog.ActionItem(toolbarRefreshButton.getIcon(), "Refresh",
                        "Re-reads the profiles and the selected profile from disk."),
                new HelpDialog.ActionItem(toolbarDeleteButton.getIcon(), "Delete",
                        "Permanently deletes the selected profile — the built-in "
                                + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " cannot be deleted.")));
        tabs.addTab("Reading the profile list", buildReadingProfileListTab());
        HelpDialog.addGap(content, 20);
        content.add(tabs);
        HelpDialog.addGap(content, 12);
        content.add(HelpDialog.paragraph(
                "The <b>Search</b> box matches the row label, key or value."));
        return content;
    }

    /** The short plain-text description of a state box (the legend's one-line explanation). */
    private String stateDescription(JCheckBox box) {
        if (box == showUnsavedBox) {
            return appliedAxisFilterActive()
                    ? "Differs from the running configuration. (The trailing <b>*</b> separately marks values that differ from the saved default.)"
                    : "Edited but not saved to the selected profile. Marked with a trailing <b>*</b>.";
        }
        if (box == showUnsavedAppliedBox) {
            return "Not saved to the selected profile, but the configuration is running with it.";
        }
        if (box == showUnsavedInitBox) {
            return "Not saved, but still equals the value this editor opened with. Shown in <b>bold</b>.";
        }
        if (box == showSavedBox) {
            return twoStateModuleMode
                    ? "Matches the selected profile's saved content."
                    : "Saved to the selected profile, but the configuration is not running with it yet.";
        }
        if (box == showSavedInitBox) {
            return "Saved, and still equals the value this editor opened with. Shown in <b>bold</b>.";
        }
        if (box == showAppliedBox) {
            return appliedAxisFilterActive()
                    ? "Matches the running configuration."
                    : "Saved, and the configuration is running with it.";
        }
        return "";
    }

    /**
     * Builds the two-state module mode's structured default help content (the
     * {@link LoggingPanel} module tabs): the same compact {@link HelpDialog}
     * family as {@link #buildDefaultHelpContent()} but without the Apply
     * concept — the profile is a definition only (no applied reference, no
     * initialization snapshot), so the legend carries only the two reachable
     * states (Unsaved / Saved) and the toolbar has no applied actions.
     */
    private JComponent buildTwoStateDefaultHelpContent() {
        JComponent content = HelpDialog.profileContent("Logging Profile Help",
                "This panel edits the logging profiles of the current module. Each row is a "
                        + "<b>key/value setting</b> of that module's logging configuration: level rows "
                        + "are dropdowns, other rows accept text. A profile is a definition only: "
                        + "every value is compared against the selected profile's saved content.");
        javax.swing.JTabbedPane tabs = HelpDialog.tabs();
        tabs.addTab("Toolbar actions", HelpDialog.toolbarActionsTab(
                new HelpDialog.ActionItem(toolbarNewButton.getIcon(), "New Profile",
                        "Creates a new profile with this module's default values."),
                new HelpDialog.ActionItem(toolbarCopyButton.getIcon(), "Copy Configuration",
                        "Loads another profile's values into this editor (unsaved)."),
                new HelpDialog.ActionItem(resetToDefaultBtn.getIcon(), "Reset to Default",
                        "Restores the editor to the module's built-in default values (unsaved)."),
                new HelpDialog.ActionItem(resetSavedBtn.getIcon(), "Reset to Saved",
                        "Restores the editor to the selected profile's saved values."),
                new HelpDialog.ActionItem(toolbarRenameButton.getIcon(), "Rename",
                        "Renames the selected profile — the built-in "
                                + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " cannot be renamed."),
                new HelpDialog.ActionItem(saveButton.getIcon(), "Save",
                        "Saves the current values to the selected profile. Enabled while there are unsaved changes."),
                new HelpDialog.ActionItem(saveAsButton.getIcon(), "Save As",
                        "Saves the current values to a NEW profile."),
                new HelpDialog.ActionItem(toolbarRefreshButton.getIcon(), "Refresh",
                        "Re-reads the profiles and the selected profile from disk."),
                new HelpDialog.ActionItem(toolbarDeleteButton.getIcon(), "Delete",
                        "Permanently deletes the selected profile — the built-in "
                                + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " cannot be deleted.")));
        tabs.addTab("Reading the profile list", buildReadingProfileListTab());
        HelpDialog.addGap(content, 20);
        content.add(tabs);
        HelpDialog.addGap(content, 12);
        content.add(HelpDialog.paragraph(
                "The <b>Search</b> box matches the row label, key or value."));
        return content;
    }

    /**
     * Builds the "Reading the profile list" tab for the logging profile help:
     * the applicable color cues (applied / selected) and the text-type
     * cues (italic for the default, trailing asterisk for unsaved changes).
     * The bold (initialized) cue is NOT included — it is not used in the
     * generic logging profile combo (see {@link #profileEntryStyle}).
     */
    private JComponent buildReadingProfileListTab() {
        JComponent tab = HelpDialog.tabContent();
        HelpDialog.addSubsection(tab, "Color descriptions");
        if (!twoStateModuleMode) {
            JLabel appliedSquare = new JLabel("\u25A0");
            appliedSquare.setForeground(GuiColors.getApplied());
            tab.add(HelpDialog.cueRow(appliedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                    "The profile currently applied to the running module."));
            HelpDialog.addRowGap(tab);
        }
        JLabel selectedSquare = new JLabel("\u25A0");
        selectedSquare.setForeground(GuiColors.getSelected());
        tab.add(HelpDialog.cueRow(selectedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "The profile loaded into the editor."));

        HelpDialog.addSubsection(tab, "Text types");
        tab.add(HelpDialog.cueRow(new JLabel("<html><i>Italic</i></html>"),
                HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "The built-in default profile (the L0 baseline)."));
        HelpDialog.addRowGap(tab);
        tab.add(HelpDialog.cueRow(new JLabel("*"),
                HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "A marker of unsaved changes."));
        return tab;
    }

    private void setEditorValue(JComponent editor, String value) {
        // Guarded: setting the value touches the editor (the editable combos'
        // document listeners would fire the row's change handler for a
        // programmatic load).
        boolean prev = isProgrammaticChange;
        isProgrammaticChange = true;
        try {
            if (editor instanceof JComboBox<?> combo) {
                combo.setSelectedItem(value);
                if (combo.isEditable()) {
                    // The model event only fires when the selection CHANGES —
                    // loading the already-selected value would leave a typed
                    // editor text untouched. Set the editor text DIRECTLY so
                    // the visible value always equals the loaded one.
                    JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
                    JTextField textField = editorTextField(editorComponent);
                    if (textField != null && !value.equals(textField.getText())) {
                        textField.setText(value);
                    }
                }
            } else if (editor instanceof JTextField textField) {
                textField.setText(value);
            }
        } finally {
            isProgrammaticChange = prev;
        }
    }

    private static String editorValue(JComponent editor) {
        if (editor instanceof JComboBox<?> combo) {
            // The row's value is what is DISPLAYED: for an editable combo the
            // (possibly typed) editor text — the model's selection may lag
            // behind (typed text is not a model entry, and a no-op
            // setSelectedItem leaves the text untouched).
            if (combo.isEditable()) {
                JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
                JTextField textField = editorTextField(editorComponent);
                return textField == null ? "" : textField.getText();
            }
            Object v = combo.getSelectedItem();
            return v == null ? null : v.toString();
        } else if (editor instanceof JTextField textField) {
            return textField.getText();
        }
        return null;
    }

    private static boolean isLogLevel(String value) {
        if (value == null) {
            return false;
        }
        for (String l : LOG_LEVELS) {
            if (l.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    // ── Host extension surface ─────────────────────────────────────────

    /**
     * Adds a configuration row for a key NOT already supplied by the provider's defaults nor
     * present in the selected profile. The row's control type is inferred from
     * {@code defaultValue} (a log level → combo, otherwise → text field). The value is persisted
     * under {@code key} in the profile's {@link java.util.Properties} on save and restored on load.
     *
     * <p><b>Threading:</b> must be called on the EDT.
     *
     * @param key          the {@code Properties} key (e.g. {@code java.util.logging.FileHandler.limit})
     * @param label        the human-readable row label (may be null → use {@code key})
     * @param defaultValue the value shown when the profile does not define the key
     * @return {@code this} for fluent chaining
     * @throws IllegalArgumentException if {@code key} is null/blank
     */
    public ModuleLoggingProfilePanel addExtraField(String key, String label, String defaultValue) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key must not be null/blank");
        }
        hostExtraKeys.add(key); // built-in row: the "Remove key" icon stays disabled
        if (!rowEditors.containsKey(key)) {
            addRow(label, key, defaultValue);
        }
        return this;
    }

    /**
     * Registers a callback invoked AFTER a profile is applied (persisted via the repository's
     * {@code setApplied}); receives the applied profile name. Hosts use it to trigger a restart
     * (e.g. node {@code restartNode}). If none is set, Apply falls back to
     * {@link ModuleContext#requestRestart()} when a context is present, otherwise it only marks
     * the profile applied and informs the user.
     *
     * @param applyHook the apply callback (may be null to clear)
     * @return {@code this} for fluent chaining
     */
    public ModuleLoggingProfilePanel setApplyHook(java.util.function.Consumer<String> applyHook) {
        this.applyHook = applyHook;
        return this;
    }

    /**
     * Overrides the Apply button's hover tooltip. The core text ("Marks the selected profile as
     * applied") is module-centric — hosts whose Apply targets something narrower (e.g. the node
     * tab, which links the profile to the node profile) should replace it with their own wording.
     *
     * <p><b>Threading:</b> must be called on the EDT.
     *
     * @param tooltip the already-wrapped tooltip (see {@link ConfigurationUtils#profileTooltip(String)})
     * @return {@code this} for fluent chaining
     */
    public ModuleLoggingProfilePanel setApplyButtonTooltip(String tooltip) {
        if (applyButton != null) {
            applyButton.setToolTipText(tooltip);
        }
        return this;
    }

    /**
     * A host override of the Apply confirmation dialog message. Called (on the EDT) with the
     * selected profile name and whether the virtual "Default" entry is selected, right before
     * the dialog is shown.
     */
    @FunctionalInterface
    public interface ApplyConfirmationProvider {
        String message(String profileName, boolean isDefault);
    }

    /**
     * Registers a host override for the Apply confirmation dialog message (see
     * {@link ApplyConfirmationProvider}). Use it when the core's module-centric default
     * ("Apply profile 'X' for module 'M'?") would be misleading — e.g. the node tab applies
     * to a specific node profile and pressing Yes restarts the node, which the message must
     * state explicitly.
     *
     * @param provider the message provider (may be null to restore the core default)
     * @return {@code this} for fluent chaining
     */
    public ModuleLoggingProfilePanel setApplyConfirmationProvider(ApplyConfirmationProvider provider) {
        this.applyConfirmationProvider = provider;
        return this;
    }

    /**
     * Disables the Apply confirmation dialog: the Apply action then applies the profile
     * directly (the host's apply hook, or the restart handling) without first asking, and
     * the optional-restart checkbox is suppressed. Intended for hosts whose Apply is a
     * purely non-destructive, runtime-only push — no save, no assignment change, no
     * restart decision — where the confirmation would be redundant because the Apply
     * button tooltip already states exactly what it does (e.g. the system tab). The
     * default is {@code false} (the confirmation is shown).
     *
     * @param disabled {@code true} to apply directly without confirmation
     * @return {@code this} for fluent chaining
     */
    public ModuleLoggingProfilePanel setApplyConfirmationDisabled(boolean disabled) {
        this.applyConfirmationDisabled = disabled;
        return this;
    }

    /**
     * @return {@code true} when the Apply confirmation dialog is disabled
     *         (the Apply action applies directly). Package-private — for tests.
     */
    boolean isApplyConfirmationDisabled() {
        return applyConfirmationDisabled;
    }

    /**
     * Registers an arbitrary host control rendered in a reserved strip near the toolbar (e.g. the
     * node "link to node profile" checkbox). The core does not inspect or modify the control.
     *
     * @param control the host control (may be null to clear)
     * @return {@code this} for fluent chaining
     */
    public ModuleLoggingProfilePanel setLinkControl(JComponent control) {
        if (linkStrip != null) {
            linkStrip.removeAll();
            if (control != null) {
                linkStrip.add(control);
            }
            linkStrip.revalidate();
            linkStrip.repaint();
        }
        return this;
    }

    /**
     * Registers a supplier of structured help content shown by the Help button (in the same
     * compact {@link HelpDialog} frame), overriding the core's structured default help. Build
     * the content with the {@link HelpDialog} row components (title / heading / paragraph /
     * legendRow / actionRow / separator) so the host's help reads identically to the core's.
     * Return {@code null} to hide the Help button for this host.
     *
     * @param helpSupplier the help-content supplier (may be null to hide Help)
     * @return {@code this} for fluent chaining
     */
    public ModuleLoggingProfilePanel setHelpSupplier(java.util.function.Supplier<JComponent> helpSupplier) {
        this.helpSupplier = helpSupplier;
        boolean has = helpSupplier == null ? false : helpSupplier.get() != null;
        if (helpButton != null) {
            helpButton.setEnabled(has);
            helpButton.setVisible(has);
        }
        return this;
    }

    /**
     * Overrides the applied profile name the core resolves from the shared
     * module marker (e.g. the node tab passes its per-node effective
     * profile, so the row-state "applied" baseline and the combo's applied
     * marker follow the node's own assignment). A null supplier (or a
     * null/blank result) falls back to the module marker. Saved Init remains
     * available in either scope; only the applied baseline differs.
     *
     * @param supplier the applied-profile name supplier (may be null)
     * @return {@code this} for fluent chaining
     */
    public ModuleLoggingProfilePanel setAppliedProfileNameSupplier(java.util.function.Supplier<String> supplier) {
        this.appliedProfileNameSupplier = supplier;
        if (showSavedInitBox != null) {
            showSavedBox.setToolTipText(supplier == null
                    ? "Show / hide values saved since module initialization that differ from both the init "
                            + "snapshot and the comparison-only applied baseline."
                    : "Show / hide values saved since this editor initialized that differ from this node profile's "
                            + "assigned logging baseline.");
            showSavedInitBox.setToolTipText(supplier == null
                    ? "Show / hide values that match the saved profile and its module-init snapshot, but differ "
                            + "from the module's comparison-only applied baseline."
                    : "Show / hide values that match the saved profile and this editor's initialization snapshot, "
                            + "but differ from this node profile's assigned logging baseline.");
            statusPanel.revalidate();
            statusPanel.repaint();
        }
        refreshAppliedMarker();
        if (editorGrid != null) {
            reevaluateRowStates();
        }
        return this;
    }

    /**
     * Enables the live, case-insensitive text filter over the key→value editor rows (matches
     * the label, the key and the displayed value, with match navigation). The row search is a
     * core feature: the constructor already calls this method, so every later call is a
     * no-op (kept for hosts that want to make the intent explicit). Clearing the filter
     * shows all rows again.
     *
     * @return {@code this} for fluent chaining
     */
    public ModuleLoggingProfilePanel enableSearch() {
        // Add the search box to the search row (FlowLayout/LeftFlow would
        // force-show a hidden child on the next layout pass, so "enabled" =
        // "present"). It lands in the search box holder — directly to the
        // LEFT of the profile selector (the selector sits at its right).
        if (searchPanel != null && searchPanel.getParent() == null && searchBoxHolder != null) {
            searchBoxHolder.add(searchPanel);
            searchBoxHolder.revalidate();
            searchBoxHolder.repaint();
        }
        return this;
    }

    // ── Subclass surface (protected accessors for hosts) ─────────────────────

    /** @return the currently selected profile entry (may be the virtual {@link #DEFAULT_PROFILE_ENTRY}). */
    protected String selectedProfileName() {
        return (String) profileCombo.getSelectedItem();
    }

    /** @return the profile name currently marked applied for this module (null = built-in default). */
    protected String appliedProfileName() {
        return appliedProfileName;
    }

    /**
     * Pre-selects the module's <b>applied</b> profile in the profile menu: when the
     * applied marker (the shared module marker in {@code conf/{module}/logging/} — or a
     * host-provided override, see {@code setAppliedProfileNameSupplier}) points to an
     * on-disk profile listed in the menu, that entry becomes the default selection,
     * so the applied profile is what the user sees loaded when the panel opens.
     * <p>
     * A missing, blank, default-marker ({@code default} / legacy
     * {@code logging-default}) or stale marker (the applied profile was
     * deleted since) selects nothing — the caller then falls back to the
     * virtual {@link #DEFAULT_PROFILE_ENTRY} entry.
     * </p>
     *
     * @return true when the applied profile was selected, false when the caller should
     *         keep the default ("Default") selection
     */
    protected boolean preselectModuleAppliedProfile() {
        String applied = appliedProfileName;
        if (DEFAULT_PROFILE_ENTRY.equals(applied) || ReservedNames.isDefaultMarker(applied)) {
            return false;
        }
        return selectProfile(applied);
    }

    /**
     * Programmatically selects the given profile entry and loads it into the
     * editor, preserving the previous selection's unsaved (dirty) state in
     * the per-profile workspace (the plain combo action listener is guarded
     * for programmatic changes, so the switch is explicit here). Used by
     * hosts (e.g. {@code NodeLoggingPanel}) to pre-select the applied
     * profile on construction.
     *
     * @param name the profile entry to select (an on-disk profile name present in the menu)
     * @return true when the entry was found, selected and loaded; false for a null/blank
     *         name or an entry that is not in the menu (the selection is left untouched)
     */
    protected boolean selectProfile(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        for (int i = 0; i < profileCombo.getItemCount(); i++) {
            if (name.equals(profileCombo.getItemAt(i))) {
                selectSilently(i);
                switchProfile();
                return true;
            }
        }
        return false;
    }

    /** @return the application default value of the given row key (never null). */
    protected String defaultRowValue(String key) {
        String d = rowDefaults.get(key);
        return d != null ? d : "";
    }

    /** @return the current editor value of the given row key (null if no such row). */
    protected String editorValueOf(String key) {
        JComponent editor = rowEditors.get(key);
        return editor == null ? null : editorValue(editor);
    }

    /** @return the keys of all editor rows (insertion order preserved). */
    protected java.util.Set<String> rowKeys() {
        return rowEditors.keySet();
    }

    /** Safely loads the given profile from disk (empty Properties for the virtual Default entry or on failure). */
    protected Properties loadProfilePropsSafely(String profileName) {
        if (profileName == null || DEFAULT_PROFILE_ENTRY.equals(profileName)) {
            return new Properties();
        }
        try {
            return repo.loadProps(moduleId, profileName);
        } catch (Exception e) {
            LOGGER.warn("Failed to load profile '{}' for module '{}': {}", profileName, moduleId, e.getMessage());
            return new Properties();
        }
    }

    /** @return the header filter box (hosts may add extra filter controls next to the search / "Show values" groups). */
    protected JPanel getFilterBox() {
        return filterBox;
    }

    /** @return the profile combo (read access for tests and hosts). */
    public JComboBox<String> getProfileCombo() {
        return profileCombo;
    }

    /**
     * The single left-to-right "strip" layout used by every row of this panel
     * (the action toolbar, the search row and its filter/host strips).
     * <p>
     * Every visible child keeps its preferred WIDTH, all children are stretched
     * to the SAME (tallest) height, the children are separated by one uniform
     * gap, and the strip starts at the container's left inset — so the row's
     * own x coordinate is 0 when the container carries no left margin of its own.
     * </p>
     * <p><h3>Thread Safety</h3>
     * All mutations must occur on the Swing EDT.</p>
     */
    private static final class LeftFlow implements LayoutManager2 {

        private final int gap;

        private LeftFlow(int gap) {
            this.gap = gap;
        }

        @Override
        public void addLayoutComponent(Component comp, Object constraints) {
            // no per-component state
        }

        @Override
        public void addLayoutComponent(String name, Component comp) {
            // no per-component state
        }

        @Override
        public void removeLayoutComponent(Component comp) {
            // no per-component state
        }

        /** The tallest preferred height among the visible children (0 when there are none). */
        private int stripHeight(Container parent) {
            int h = 0;
            for (Component child : parent.getComponents()) {
                if (child.isVisible()) {
                    h = Math.max(h, child.getPreferredSize().height);
                }
            }
            return h;
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets ins = parent.getInsets();
            // The row's content height is the strip's OWN preferred height
            // (the tallest box). The boxes of this row are height-unified
            // (ConfigurationUtils#unifyTitledBoxHeights), so stretching them
            // to a TALLER parent would distort them: the parent can be
            // transiently taller on the first layout pass, because the
            // responsive scroll wrapper's preferred size counts its
            // horizontal scrollbar before the first layout decides whether
            // it is needed (and with narrow-enough content it never is).
            // The strip is vertically centered in any extra space instead.
            int h = Math.max(0, stripHeight(parent));
            int y = ins.top + Math.max(0, (parent.getHeight() - ins.top - ins.bottom - h) / 2);
            int x = ins.left; // the strip starts at the container's left inset
            boolean first = true;
            for (Component child : parent.getComponents()) {
                if (!child.isVisible()) {
                    continue;
                }
                if (!first) {
                    x += gap;
                }
                Dimension pref = child.getPreferredSize();
                child.setBounds(x, y, pref.width, h);
                x += pref.width;
                first = false;
            }
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            int w = 0;
            int h = 0;
            boolean first = true;
            for (Component child : parent.getComponents()) {
                if (!child.isVisible()) {
                    continue;
                }
                if (!first) {
                    w += gap;
                }
                Dimension pref = child.getPreferredSize();
                w += pref.width;
                h = Math.max(h, pref.height);
                first = false;
            }
            Insets ins = parent.getInsets();
            return new Dimension(w + ins.left + ins.right, h + ins.top + ins.bottom);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return preferredLayoutSize(parent);
        }

        @Override
        public Dimension maximumLayoutSize(Container target) {
            // The strip never stretches beyond its preferred width — the row
            // stays left-aligned and the trailing space is left empty.
            return preferredLayoutSize(target);
        }

        @Override
        public float getLayoutAlignmentX(Container target) {
            return 0f;
        }

        @Override
        public float getLayoutAlignmentY(Container target) {
            return 0.5f;
        }

        @Override
        public void invalidateLayout(Container target) {
            // no cached state to invalidate
        }
    }
}