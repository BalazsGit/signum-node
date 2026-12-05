package application.module.logging.gui;

import application.module.appearance.AppearanceDefaults;
import application.module.logging.GlobalLoggingApplier;
import application.module.logging.LoggingProfileRepository;
import application.module.logging.SystemLoggingProfile;
import application.module.logging.SystemLoggingProvider;
import application.module.logging.SystemLoggingStateResolver;
import application.utils.config.ModuleIds;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.HelpDialog;
import application.utils.gui.IconFontCache;
import application.utils.gui.ProfileActionIcon;
import application.utils.logging.ModuleLoggingProvider;
import application.utils.logging.RowState;
import application.utils.logging.RowStateResolver;
import jiconfont.icons.font_awesome.FontAwesome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.DefaultListCellRenderer;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseEvent;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The SYSTEM (JVM-global) logging tab — a thin, system-specific adapter over the
 * generic {@link ModuleLoggingProfilePanel} that mirrors the node profile logging
 * tab's four-state value model, runtime (no-restart) Apply and check-icon
 * assignment, but for the <b>single</b> global (system) logging context.
 * <p>
 * The system context has no per-profile L2 set or node assignments. Its
 * startup assignment is stored in {@code conf/system/logging/profile.json} via
 * {@link LoggingProfileRepository}; its runtime-applied profile is tracked
 * independently in this panel after Apply. Apply reconfigures the shared global
 * {@code LoggerContext} in place
 * ({@link GlobalLoggingApplier#applyGlobal()}, no restart) — the global-context
 * analog of the node's {@code Signum#applyNodeLoggingConfiguration}.
 * </p>
 *
 * <h3>Row state model (the same four states as the node profile logging tab)</h3>
 * <p>
 * Like the node tab, this panel keeps NO initialization snapshot and derives each
 * row with {@link SystemLoggingStateResolver} (the same 2x2 matrix as the node
 * configuration panel's {@code ProfileValueState}):
 * </p>
 * <ul>
 *   <li><b>Unsaved</b> — the editor differs from the selected profile's saved content;</li>
 *   <li><b>Saved</b> — the editor matches the saved content and is not what the global context has;</li>
 *   <li><b>Unsaved applied</b> — the editor differs from the saved content but the global context has this value;</li>
 *   <li><b>Saved applied</b> — the editor matches the saved content and the global context has it.</li>
 * </ul>
 * <p>
 * The applied comparison baseline is the on-disk content of the system's effective
 * logging profile (the assigned profile, or the built-in L0 defaults while no
 * profile is assigned — the system has no reserved {@code default.properties} L1
 * file; the built-in L0 reference is the fallback). The saved baseline is always
 * the selected profile's current on-disk content (re-read on every profile
 * switch). The init-state rows and filter checkboxes of the core are hidden — the
 * init states are unreachable here.
 * </p>
 *
 * <h3>No-profile two-state model (dynamic)</h3>
 * <p>
 * The core is dynamic (see {@code ModuleLoggingProfilePanel#isNoProfileTwoStateMode}):
 * while the system module has <b>no</b> file-backed logging profile the panel
 * drops the four-state model and derives each row purely on the applied axis —
 * <b>Applied</b> (green, the editor matches the running global context) or
 * <b>Not applied</b> (yellow, it differs). The Apply button then performs the
 * <b>no-profile Apply</b>: it pushes the editor's current values to the running
 * global context at runtime (no restart) WITHOUT a profile file and WITHOUT
 * changing the system's logging assignment — a pure runtime push
 * ({@link GlobalLoggingApplier#applyGlobalWithOverrides(java.util.Properties)},
 * the overrides are never written to disk). The moment the first profile is
 * created the panel switches back to the four-state model above.
 * </p>
 *
 * <h3>Assignment (the check icon of the profile menu)</h3>
 * <p>
 * The profile menu renders an assignment check per profile: a green check means
 * the profile is selected for system startup (the SSOT stays
 * {@code conf/system/logging/profile.json} via {@link LoggingProfileRepository});
 * a gray circle means it is not. Clicking the icon zone toggles the assignment
 * (without changing the selection) and does NOT modify the applied values — the
 * running global context is not reconfigured and the applied comparison baseline
 * is left unchanged; the explicit Apply button is the only point that pushes
 * values to the running context. While no profile is assigned the system runs
 * with the built-in L0 defaults (there is no "Default" menu entry — the profile
 * menu lists only the created profiles).
 * </p>
 *
 * <p>Construct on the EDT.</p>
 *
 * @see ModuleLoggingProfilePanel
 * @see SystemLoggingStateResolver
 * @see GlobalLoggingApplier
 */
public final class SystemLoggingPanel extends ModuleLoggingProfilePanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(SystemLoggingPanel.class);

    /** The module id of the system logging tab. */
    private static final String MODULE_ID = SystemLoggingProfile.MODULE_ID;

    /** The check-icon press hook bound to the popup list (rebound on L&F changes). */
    private MouseListener boundAssignmentIconClickAdapter;

    /** The popup list {@link #boundAssignmentIconClickAdapter} is bound to (null while unbound). */
    private JList<?> boundAssignmentIconClickList;

    /**
     * The check-icon press hook bound to the COLLAPSED profile combo (so the
     * assignment can be toggled without opening the dropdown); it pairs with the
     * hand-cursor motion listener {@link #boundCollapsedComboToggleMotion}. Both
     * are re-bound on every popup show to survive an L&F recreation of the combo's
     * UI (which re-installs its own mouse listener).
     */
    private MouseListener boundCollapsedComboToggleHook;

    /** The hand-cursor motion listener {@link #boundCollapsedComboToggleHook} pairs with. */
    private MouseMotionListener boundCollapsedComboToggleMotion;

    /**
     * The combo-model listener that hides the profile selector while no logging
     * profiles exist (see {@link #bindProfileComboEmptyState}); null while unbound.
     */
    private ListDataListener profileComboEmptyStateListener;

    /**
     * The editor values pushed to the running global context by the last runtime
     * Apply (null while the system's effective profile still follows the
     * assignment). While set, {@link #refreshAppliedMarker()} keeps THIS as the
     * applied comparison baseline instead of re-resolving from the system's
     * assigned profile, so the four-state coloring reflects the live global
     * context (a saved row reads saved-applied, a dirty row reads unsaved-
     * applied). The check icon (the assignment toggle) does NOT clear or modify
     * this baseline — only an explicit Apply pushes values to the running
     * context.
     */
    private Properties runtimeAppliedValues;

    /** Profile whose values were most recently pushed to the global context. */
    private String runtimeAppliedProfileName;

    /**
     * The value the app LOADED WITH at startup (the system's effective logging
     * profile at panel construction, before any runtime Apply). Stable — profile
     * switches and runtime Apply never change it. The bold cue marks the value
     * equal to this startup value (the appearance module's launch-profile analog,
     * applied to values rather than profiles).
     */
    private Properties startupValues;

    /**
     * The profile the app started with (the system's effective logging profile at
     * construction) — the bold cue in the profile menu (the appearance module's
     * launch-profile analog). The reserved default name while unassigned.
     */
    private String startupProfileName;

    /**
     * The system tab's help content — the same structured {@code HelpDialog} family as the
     * core's default help and the appearance profile help: short plain-text rows, real
     * toolbar icons, profile-list cues, and the value
     * font cues (italic = the built-in default, bold = the startup value).
     */
    private JComponent buildSystemHelpContent() {
        Color iconColor = GuiColors.getButtonIcon();
        JComponent content = HelpDialog.content();
        content.add(HelpDialog.title("Logging Profile Help"));
        content.add(Box.createVerticalStrut(10));
        content.add(HelpDialog.paragraph(
                "This panel edits the system (JVM-global) logging profile. Each row is a "
                        + "<b>key/value entry</b> of the single global logging context: level rows "
                        + "are dropdowns, other rows accept text (e.g. the system console buffer). "
                        + "Changes here can affect every node profile; node-engine levels and node file "
                        + "logging are configured on the Node profile tab."));
        content.add(Box.createVerticalStrut(12));
        content.add(HelpDialog.heading("Toolbar actions"));
        content.add(HelpDialog.actionRow(FontAwesome.CHECK_CIRCLE, GuiColors.getApplied(), "Assignment",
                "The profile-menu check icon marks the profile selected for system startup. Clicking it "
                        + "assigns or clears that choice without changing the editor selection or reconfiguring "
                        + "the currently running system. With no profile assigned, the built-in defaults are used."));
        content.add(HelpDialog.actionRow(ProfileActionIcon.NEW_PROFILE.normal(GuiConstants.getButtonIconSize()),
                "New Profile",
                "Creates a new profile with the built-in default values."));
        content.add(HelpDialog.actionRow(FontAwesome.FLOPPY_O, GuiColors.getSaved(), "Save",
                "Saves the current values to the selected profile. "
                        + "Enabled while there are unsaved changes."));
        content.add(HelpDialog.actionRow(FontAwesome.CHECK_SQUARE_O, GuiColors.getApplied(), "Apply",
                "Applies the selected profile's current editor values to the running system logging "
                        + "context immediately (no restart), without saving or changing the startup assignment."));
        content.add(HelpDialog.actionRow(FontAwesome.PENCIL_SQUARE_O, iconColor, "Rename",
                "Renames the selected profile — the built-in " + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " cannot be renamed."));
        content.add(HelpDialog.actionRow(FontAwesome.UNDO, iconColor, "Reset to Default",
                "Restores the editor to the built-in default values (unsaved)."));
        content.add(HelpDialog.actionRow(FontAwesome.HDD_O, GuiColors.getSaved(), "Reset to Saved",
                "Restores the editor to the selected profile's saved values."));
        content.add(HelpDialog.actionRow(FontAwesome.DOWNLOAD, GuiColors.getApplied(), "Reset to Applied",
                "Restores the editor to the values the system is running with."));
        content.add(HelpDialog.actionRow(FontAwesome.CLIPBOARD, iconColor, "Copy Configuration",
                "Loads another profile's values into this editor (unsaved)."));
        content.add(HelpDialog.actionRow(FontAwesome.FILE_O, GuiColors.getSaved(), "Save As",
                "Saves the current values to a NEW profile."));
        content.add(HelpDialog.actionRow(FontAwesome.REFRESH, iconColor, "Refresh",
                "Re-reads the profiles and the selected profile from disk."));
        content.add(HelpDialog.actionRow(FontAwesome.TRASH_O, GuiColors.getContrastRed(), "Delete",
                "Permanently deletes the selected profile — the built-in " + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " cannot be deleted."));
        content.add(HelpDialog.actionRow(FontAwesome.QUESTION_CIRCLE, iconColor, "Help",
                "Opens this help."));
        content.add(Box.createVerticalStrut(12));
        content.add(HelpDialog.heading("Reading the profile list"));
        content.add(Box.createVerticalStrut(8));
        content.add(HelpDialog.heading("Color descriptions"));
        JLabel appliedSquare = new JLabel("\u25A0");
        appliedSquare.setForeground(GuiColors.getApplied());
        content.add(HelpDialog.cueRow(appliedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the profile whose values are currently applied to the global system context."));
        JLabel selectedSquare = new JLabel("\u25A0");
        selectedSquare.setForeground(GuiColors.getSelected());
        content.add(HelpDialog.cueRow(selectedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the profile selected in the editor when it is not the applied profile."));
        content.add(Box.createVerticalStrut(8));
        content.add(HelpDialog.heading("Sign descriptions"));
        content.add(HelpDialog.cueRow(new JLabel(IconFontCache.buildIcon(FontAwesome.CHECK_CIRCLE,
                GuiConstants.getHelpIconSize(), GuiColors.getApplied())), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; selected for system startup; Default is checked when there is no explicit assignment."));
        content.add(HelpDialog.cueRow(new JLabel(IconFontCache.buildIcon(FontAwesome.CIRCLE_O,
                GuiConstants.getHelpIconSize(), GuiColors.getUnsavedApplied())), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; not selected for system startup."));
        content.add(Box.createVerticalStrut(8));
        content.add(HelpDialog.heading("Text types"));
        content.add(HelpDialog.cueRow(new JLabel("<html><b>Bold</b></html>"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the profile the application started with."));
        content.add(HelpDialog.cueRow(new JLabel("<html><i>Italic</i></html>"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the " + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " profile."));
        content.add(HelpDialog.cueRow(new JLabel("*"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; unsaved profile changes."));
        content.add(Box.createVerticalStrut(12));
        content.add(HelpDialog.paragraph(
                "The <b>Search</b> box matches the row label, key or value. Value styling is independent "
                        + "of row color; dropdown options carry their own value cues."));
        return content;
    }

    /**
     * Creates the system logging tab (the default {@link SystemLoggingProvider}).
     */
    public SystemLoggingPanel() {
        this(new SystemLoggingProvider());
    }

    /**
     * Creates the system logging tab backed by the given provider.
     *
     * @param provider the system logging provider (usually {@link SystemLoggingProvider})
     */
    public SystemLoggingPanel(ModuleLoggingProvider provider) {
        super(provider);

        // The applied reference of the SYSTEM tab is the single system applied
        // marker (profile.json), NOT a per-node assignment: override the core's
        // applied resolution so the row-state "applied" baseline follows the
        // system's effective profile (the assigned profile, or the built-in L0
        // defaults while unassigned). (A concrete name is always resolved, so the
        // core never falls back to a stale marker.)
        setAppliedProfileNameSupplier(this::resolveSystemAppliedProfileName);
        // The base constructor read the applied marker BEFORE this supplier was
        // installed; re-read it now so the row-state "applied" baseline follows
        // the system's effective profile — the value the four-state coloring
        // compares the editor against.
        refreshAppliedMarker();

        // The system's four-state model keeps NO init snapshot: the init-state
        // filter checkboxes of the core are unreachable, so suppress them. A plain
        // setVisible(false) is undone the next time a Refresh re-runs the mode-based
        // filter layout — setInitFilterBoxesSuppressed keeps them hidden for good.
        setInitFilterBoxesSuppressed(true);

        // Apply → reconfigure the shared global (system) logging context in place
        // (no restart) WITHOUT saving and WITHOUT changing the system's logging
        // assignment, and set the applied baseline to the pushed values (the rows
        // re-color). The assignment itself is changed ONLY by the profile menu's
        // check icon. The Apply is a purely non-destructive, runtime-only push and
        // the button tooltip already states exactly what it does, so skip the
        // redundant confirmation dialog and apply directly.
        setApplyConfirmationDisabled(true);
        setApplyHook(this::applySystemLoggingProfile);

        // Enable the no-profile two-state model (plan §4.2): when no file-backed
        // profile exists, the rows derive the applied two-state (applied /
        // not-applied) and Apply pushes the editor values to the running global
        // context WITHOUT a profile (the no-profile Apply, plan §4.3). The disk
        // SSOT and the system's logging assignment are untouched — a pure
        // runtime push (plan §4.4 variation A).
        setNoProfileTwoStateEnabled(true);
        setApplyNoProfileHook(this::applySystemLoggingNoProfile);

        // System-scoped Apply tooltip: this tab reconfigures the shared global
        // context at runtime — without saving and without changing the system's
        // logging assignment. Assigning a profile is done with the check icon in
        // the profile menu, so the core's module-centric hover text is misleading.
        setApplyButtonTooltip(ConfigurationUtils.profileTooltip("Apply<br><br>Applies the current logging levels of the selected profile "
                + "to the running global (system) logging context at runtime - without saving and without changing the "
                + "system's logging assignment. The shared context is reconfigured in place (no restart). To assign a "
                + "profile to the system, use the check icon in the profile menu."));

        // Pre-select the applied profile in the menu: the system's applied marker;
        // while unassigned the system runs with the built-in L0 defaults.
        selectAppliedProfileByDefault();

        // Capture the value the app started with (the effective profile resolved
        // by refreshAppliedMarker above, before any runtime Apply). Stable for the
        // panel's lifetime — the bold cue marks the value equal to this startup
        // baseline.
        captureStartupValues();

        // The system's profile menu carries the assignment check icon (green = the
        // system's applied profile, gray = not); clicking the icon toggles the
        // assignment without changing the selection (it does NOT apply the profile
        // to the running context — the Apply button is the only explicit apply point).
        getProfileCombo().setRenderer(new SystemAssignmentCellRenderer());
        // The icon-carrying renderer widens the cell (icon zone + gap): re-pin the
        // selector's size AFTER the final renderer is in place so the width matches
        // the appearance panel's profile selector (the same icon + prototype).
        fixProfileComboSize();
        updateProfileComboCollapsedStyle();
        getProfileCombo().addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                bindAssignmentIconClickHandler(getProfileCombo());
                bindCollapsedComboIconToggle(getProfileCombo());
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
            }
        });
        bindAssignmentIconClickHandler(getProfileCombo());
        bindCollapsedComboIconToggle(getProfileCombo());

        // With no created profile the collapsed selector would show a blank entry;
        // hide it entirely (it reappears as soon as the first profile exists).
        bindProfileComboEmptyState(getProfileCombo());

        setHelpSupplier(this::buildSystemHelpContent);

        // Apply the initial "Show values" box visibility and the collapsed selector's
        // status color + cue font for the pre-selected profile.
        updateStatusFilterForMode();
        updateProfileComboStatusColor();

        LOGGER.debug("SystemLoggingPanel constructed (module: system)");
    }

    /** The underlying core panel (this panel IS the core panel). */
    public ModuleLoggingProfilePanel getCorePanel() {
        return this;
    }

    /**
     * The logging profile the system currently applies: the explicit system applied
     * marker ({@code conf/system/logging/profile.json} via
     * {@link LoggingProfileRepository}); when there is none (missing, blank or the
     * reserved name) the built-in default — an unassigned system runs with the
     * built-in L0 defaults (the system has no separate default file; the built-in
     * L0 reference is the fallback). Defensive: a read failure resolves to the
     * built-in default as well — the runtime-true answer, never a stale marker.
     */
    private String resolveSystemAppliedProfileName() {
        try {
            String name = new LoggingProfileRepository().getApplied(MODULE_ID);
            if (name != null && !name.isBlank() && !isDefaultEntry(name)) {
                return name;
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read the system applied logging profile: {}", e.getMessage());
        }
        return LoggingProfileRepository.RESERVED_PROFILE_NAME;
    }

    /**
     * Whether the given profile menu entry is this tab's "Default" entry. The system
     * has no virtual "Default" menu entry — the profile menu lists only the created
     * (file-backed) profiles, and the built-in L0 defaults are the effective profile
     * while no profile is assigned. The virtual
     * {@value ModuleLoggingProfilePanel#DEFAULT_PROFILE_ENTRY} string and the reserved
     * name are kept for compatibility with the core's code paths.
     *
     * @param name the profile menu entry
     * @return true for the reserved default profile (or the virtual Default string)
     */
    private static boolean isDefaultEntry(String name) {
        return name != null && (DEFAULT_PROFILE_ENTRY.equals(name)
                || LoggingProfileRepository.RESERVED_PROFILE_NAME.equals(name));
    }

    @Override
    protected boolean isAppliedProfile(String name) {
        if (runtimeAppliedProfileName == null) {
            return super.isAppliedProfile(name);
        }
        return isDefaultEntry(name)
                ? isDefaultEntry(runtimeAppliedProfileName)
                : runtimeAppliedProfileName.equals(name);
    }

    void markRuntimeAppliedProfile(String profileName) {
        runtimeAppliedProfileName = profileName;
        updateProfileComboStatusColor();
        getProfileCombo().repaint();
    }

    // ── The system's four-state row model (no init snapshot) ─────────────

    /**
     * The system tab's four-state model ({@link SystemLoggingStateResolver}, the
     * same matrix as the node profile logging tab): no init snapshot. The applied
     * reference is the disk-based effective profile (see the class Javadoc); when no
     * applied baseline is loaded at all it degrades to the two saved/unsaved states.
     */
    @Override
    protected RowState resolveRowState(String key, String editorValue, String savedValue, String initValue,
            String appliedValue, boolean selectedIsDefault) {
        if (appliedAxisFilterActive()) {
            // The virtual Default / no-profile case: the applied axis only (the
            // editor is judged against the running applied baseline).
            return RowStateResolver.resolveAppliedTwoState(editorValue, appliedValue);
        }
        return SystemLoggingStateResolver.resolve(editorValue, savedValue,
                hasAppliedBaseline() ? appliedValue : null);
    }

    /** The per-item dropdown coloring follows the same model (applied axis for the virtual Default). */
    @Override
    protected RowState valueState(String key, String value) {
        if (appliedAxisFilterActive()) {
            return RowStateResolver.resolveAppliedTwoState(value, appliedBaselineFor(key));
        }
        return SystemLoggingStateResolver.resolve(value, savedBaselineFor(key),
                hasAppliedBaseline() ? appliedBaselineFor(key) : null);
    }

    /**
     * The system tab's applied baseline is ALWAYS present: the system always runs
     * with an effective logging profile (the assigned profile, or the built-in L0
     * defaults while unassigned). The loaded on-disk baseline can still be empty
     * (the system has no reserved L1 file), but {@link #recomputeRowStates()}
     * already falls every key back to the built-in row default (the L0 value the
     * system actually starts with), so the four-state "applied" dimension must stay
     * active. Without this override an unassigned system could never show
     * saved-applied (green) even when the viewed profile equals the built-in
     * defaults, because {@code appliedValues} would be empty.
     */
    @Override
    protected boolean hasAppliedBaseline() {
        return true;
    }

    /**
     * Keeps the applied comparison baseline on the values pushed by the last
     * runtime Apply (see {@link #runtimeAppliedValues}) instead of re-resolving
     * from the system's assigned profile. The core re-reads the applied marker
     * after the apply hook returns, and for this system tab that re-resolution
     * must NOT clobber the live editor values just pushed to the global context.
     * Before the first Apply (and after the assignment changes via the check
     * icon) this defers to the core, which resolves the baseline from the system's
     * effective profile (the assigned profile, or the built-in L0 while unassigned).
     */
    @Override
    protected void refreshAppliedMarker() {
        if (runtimeAppliedValues != null) {
            overrideAppliedBaseline(runtimeAppliedValues);
            return;
        }
        super.refreshAppliedMarker();
    }

    /**
     * The system tab's four-state model keeps no init snapshot: the initially
     * loaded value is redundant with the editor value, so the row label omits
     * the generic panel's "(=value)" suffix.
     */
    @Override
    protected boolean showInitialValueInRowLabel() {
        return false;
    }

    // ── The bold / italic value + profile cues (the appearance-module analog) ──

    /**
     * Captures the value the app started with: the system's effective logging
     * profile resolved by {@link #refreshAppliedMarker()} at construction, before
     * any runtime Apply. Every row key is recorded (a missing key falls back to
     * the built-in L0 default, matching the applied baseline's own fallback), so
     * the bold cue below can judge any row against its startup value.
     */
    private void captureStartupValues() {
        recomputeRowStates();
        Properties snapshot = new Properties();
        for (String key : rowKeys()) {
            String value = appliedBaselineFor(key);
            snapshot.setProperty(key, value == null ? "" : value);
        }
        startupValues = snapshot;
        startupProfileName = resolveSystemAppliedProfileName();
    }

    /** @return the row's app-startup value (the captured effective value, default-fallbacked). */
    private String startupValue(String key) {
        String value = startupValues == null ? null : startupValues.getProperty(key);
        return value != null ? value : defaultRowValue(key);
    }

    /**
     * The bold / italic cue for a logging value (the appearance-module analog,
     * applied to values rather than profiles): the built-in (L0) <b>default</b>
     * value is rendered <i>italic</i> and the value the app <b>loaded with at
     * startup</b> is rendered <b>bold</b> (bold-italic when a value is both). The
     * comparison uses the state resolver's normalization, so the cue always
     * agrees with the row's state color.
     *
     * @param key   the row key
     * @param value the value to style (a row's editor value or a dropdown option)
     * @return the {@link Font} style bits (0 = plain, {@link Font#ITALIC}, {@link Font#BOLD}, or both)
     */
    @Override
    protected int valueEntryStyle(String key, String value) {
        int style = 0;
        if (valueEquals(value, defaultRowValue(key))) {
            style |= Font.ITALIC; // the built-in (L0) default value
        }
        if (valueEquals(value, startupValue(key))) {
            style |= Font.BOLD; // the value the app loaded with at startup
        }
        return style;
    }

    /** Normalized value equality (the state resolver's comparison: null reads as "", trimmed). */
    private static boolean valueEquals(String a, String b) {
        return RowStateResolver.normalize(a).equals(RowStateResolver.normalize(b));
    }

    /**
     * The system tab's extra dropdown entries: the built-in (L0) <b>default</b>
     * value (the italic cue) and the <b>app-startup</b> value (the bold cue).
     * The base offers the current / saved / (init) / applied values — the
     * system tab keeps no init snapshot, so the app-startup value is THIS tab's
     * "init" reference — and this tab's two font cues deserve a place in the
     * dropdown too: whenever the user edits a value away from them, the
     * default and the startup value remain selectable from the list (each
     * styled by its own cue, see {@link #valueEntryStyle}).
     *
     * @param key the row key
     * @return the row's L0 default and app-startup values (order: default, then startup)
     */
    @Override
    protected Set<String> additionalValueComboItems(String key) {
        LinkedHashSet<String> items = new LinkedHashSet<>();
        String def = defaultRowValue(key);
        if (def != null && !def.isBlank()) {
            items.add(def);
        }
        String startup = startupValue(key);
        if (startup != null && !startup.isBlank()) {
            items.add(startup);
        }
        return items;
    }

    /**
     * The system's "Show values" filter uses the applied axis in two cases: the
     * no-profile two-state mode (the base's case) and while the virtual Default is
     * selected. The virtual Default's saved and applied baselines share one source
     * (the built-in L0 defaults), so the applied axis (green "Applied" / yellow
     * "Not applied") is the only meaningful one — the rows derive the applied
     * two-state and the filter is relabeled to "Not applied" / "Applied". A real
     * profile keeps the four-state model.
     */
    @Override
    protected boolean appliedAxisFilterActive() {
        return isNoProfileTwoStateMode() || isDefaultSelection();
    }

    /** @return true while the virtual Default (or the reserved default name) is selected. */
    private boolean isDefaultSelection() {
        String selected = selectedProfileName();
        return selected == null || isDefaultEntry(selected);
    }

    /**
     * The system tab's profile-entry cue (the appearance-module analog, the
     * same mapping the {@link SystemAssignmentCellRenderer} paints in the
     * dropdown): the virtual Default is <i>italic</i> and the profile the app
     * <b>started with</b> is <b>bold</b> (bold-italic when both — an unassigned
     * system starts with the built-in default, so the (default) entry carries
     * both cues).
     *
     * @param name the profile menu entry
     * @return the {@link Font} style bits (0 = plain, {@link Font#ITALIC}, {@link Font#BOLD}, or both)
     */
    @Override
    protected int profileEntryStyle(String name) {
        int style = 0;
        if (name != null && isDefaultEntry(name)) {
            style |= Font.ITALIC;
        }
        boolean isStartup = name != null && (name.equals(startupProfileName)
                || (startupProfileName != null
                        && isDefaultEntry(name) && isDefaultEntry(startupProfileName)));
        if (isStartup) {
            style |= Font.BOLD;
        }
        return style;
    }

    /** Re-applies the selection-specific "Show values" box visibility and collapsed combo style on switch. */
    @Override
    protected void onProfileSwitched() {
        updateStatusFilterForMode();
        updateProfileComboStatusColor();
    }

    /**
     * Paints the COLLAPSED profile selector in the same status color its selected
     * entry carries in the open dropdown (the {@link SystemAssignmentCellRenderer}
     * mapping): the runtime-applied profile in green, any
     * other selected profile in the selected color. FlatLaf reads the closed
     * combo's text from the combo's own {@code foreground} (not the renderer), so the
     * color is set on the combo here; the popup list's foreground is reset to the L&F
     * default so the non-selected dropdown rows keep the renderer's default (not the
     * combo's) color. The entry's font cue (italic default / bold startup) is the
     * core's {@link ModuleLoggingProfilePanel#updateProfileComboCollapsedStyle()}.
     */
    private void updateProfileComboStatusColor() {
        updateProfileComboCollapsedStyle();
        JComboBox<String> combo = getProfileCombo();
        String selected = (String) combo.getSelectedItem();
        if (selected == null) {
            return;
        }
        combo.setForeground(isAppliedProfile(selected)
                ? GuiColors.getApplied()
                : GuiColors.getSelected());
        // FlatLaf syncs the popup list's foreground with the combo's own foreground;
        // reset it so the non-selected dropdown rows keep the renderer's default.
        if (boundAssignmentIconClickList != null) {
            boundAssignmentIconClickList.setForeground(UIManager.getColor("List.foreground"));
        }
    }

    // ── Apply (runtime, no restart) ──────────────────────────────────────

    /**
     * This tab's Apply action (the core's apply hook): push the selected profile's
     * CURRENT editor values (in whatever state — saved, unsaved, saved-applied or
     * unsaved-applied) to the running global (system) logging context at runtime,
     * WITHOUT saving to disk and WITHOUT changing the system's logging assignment.
     * The shared global context is reconfigured live, WITHOUT a restart
     * ({@link GlobalLoggingApplier#applyGlobal()}).
     * <p>
     * The applied comparison baseline is set to exactly the editor values just
     * pushed, so the four-state coloring immediately reflects the running global
     * context: a saved row reads saved-applied, a dirty row reads unsaved-applied.
     * The assignment (which profile the system uses) is changed ONLY by the profile
     * menu's check icon (see {@link #toggleAssignment}).
     * </p>
     *
     * @param profileName the selected profile whose current values are applied
     */
    void applySystemLoggingProfile(String profileName) {
        Properties applied = new Properties();
        for (String key : rowKeys()) {
            String value = editorValueOf(key);
            applied.setProperty(key, value == null ? "" : value);
        }
        overrideAppliedBaseline(applied);
        runtimeAppliedValues = applied;
        markRuntimeAppliedProfile(profileName);
        LOGGER.info("System logging values applied to the running global context (runtime only, no save, no assignment change)");
        try {
            GlobalLoggingApplier.applyGlobal();
        } catch (Throwable t) {
            LOGGER.warn("Failed to re-apply the system logging configuration to the global context: {}", t.getMessage());
        }
        reevaluateRowStates();
        getProfileCombo().repaint();
    }

    /**
     * This tab's no-profile Apply action (the core's no-profile hook, plan
     * §4.3): push the CURRENT editor values to the running global (system)
     * logging context at runtime, WITHOUT a profile file and WITHOUT changing
     * the system's logging assignment. The global context is reconfigured live
     * from a runtime override layer (no restart, no disk write — plan §4.4
     * variation A). The applied comparison baseline is set to exactly the
     * editor values just pushed, so the two-state coloring immediately reads
     * every row as applied.
     *
     * @param values the current editor values (the core's collectEditorProps)
     */
    void applySystemLoggingNoProfile(Properties values) {
        runtimeAppliedValues = values;
        overrideAppliedBaseline(values);
        LOGGER.info("System logging values applied to the running global context (no profile, runtime only, no disk write)");
        try {
            GlobalLoggingApplier.applyGlobalWithOverrides(values);
        } catch (Throwable t) {
            LOGGER.warn("Failed to re-apply the system logging configuration (no profile): {}", t.getMessage());
        }
        reevaluateRowStates();
        getProfileCombo().repaint();
    }

    // ── Assignment (the profile menu's check icon) ──────────────────────

    /**
     * Pre-selects the profile the system <b>applies</b> in the profile menu: the
     * system's applied marker ({@code conf/system/logging/profile.json} via
     * {@link LoggingProfileRepository}).
     * <p>
     * Without an explicit assignment the selection falls back to the first listed
     * profile: the system runs with the built-in L0 defaults (there is no "Default"
     * menu entry — the profile menu lists only the created profiles), and the core
     * constructor may have pre-selected the shared module marker, so the fallback is
     * explicit. When the assigned name is missing/unknown (e.g. the profile was
     * deleted since) the first listed profile stands. Defensive: a read failure must
     * never break construction.
     * </p>
     */
    private void selectAppliedProfileByDefault() {
        String name = null;
        try {
            name = new LoggingProfileRepository().getApplied(MODULE_ID);
        } catch (Exception e) {
            LOGGER.warn("Failed to read the system applied logging profile: {}", e.getMessage());
        }
        if (name == null || name.isBlank() || isDefaultEntry(name)) {
            // Nothing custom applied: the system runs with the built-in L0 defaults.
            if (getProfileCombo().getItemCount() > 0) {
                selectProfile((String) getProfileCombo().getItemAt(0));
            }
            return;
        }
        if (selectProfile(name)) {
            LOGGER.info("Pre-selected applied logging profile '" + name + "' in the profile menu (system)");
        } else if (getProfileCombo().getItemCount() > 0) {
            // Stale assignment (the profile was deleted since): the first listed profile stands.
            selectProfile((String) getProfileCombo().getItemAt(0));
        }
    }

    /**
     * Whether the given logging profile is currently the system's applied profile.
     * While no profile is assigned (the built-in L0 defaults are the effective
     * profile) no created profile is "assigned".
     *
     * @param name the profile name from the profile menu
     * @return true when the system's applied marker is the given profile
     */
    private boolean isAssignedProfile(String name) {
        if (name == null) {
            return false;
        }
        String assigned;
        try {
            assigned = new LoggingProfileRepository().getApplied(MODULE_ID);
        } catch (Exception e) {
            LOGGER.warn("Failed to read the system applied logging profile: {}", e.getMessage());
            return false;
        }
        if (isDefaultEntry(name)) {
            return assigned == null || assigned.isBlank();
        }
        return name.equals(assigned);
    }

    /**
     * Toggles the system's logging assignment on the profile menu's check icon
     * (WITHOUT changing the selection). The check icon ONLY sets the profile
     * assignment (which profile the system uses at startup); it does NOT modify
     * the applied values — the running global context is not reconfigured and the
     * applied comparison baseline (the four-state coloring's reference) is left
     * unchanged. The explicit Apply button is the only point that pushes values
     * to the running context.
     * <p>
     * The check is RADIO-like (exactly one row is checked at all times,
     * {@code (default)} is the fallback — the cross-module profile-selector
     * contract): clicking a not-assigned profile assigns it; clicking the
     * assigned profile clears the pointer (the check falls back to
     * {@code (default)}); clicking {@code (default)} while another profile is
     * assigned clears THAT assignment — the check moves onto {@code (default)};
     * clicking {@code (default)} while it is already the effective assignment is
     * a no-op (there is nothing else to fall back to).
     *
     * @param profileName the profile the icon was clicked on
     */
    private void toggleAssignment(String profileName) {
        if (isDefaultEntry(profileName) && isAssignedProfile(profileName)) {
            return; // (default) is already the effective assignment — nothing to clear
        }
        // Assigning (default) is the same as clearing the explicit pointer (the
        // logging convention: "default is assigned" = pointer absence).
        boolean clearPointer = isDefaultEntry(profileName) || isAssignedProfile(profileName);
        try {
            LoggingProfileRepository repo = new LoggingProfileRepository();
            if (clearPointer) {
                repo.setApplied(MODULE_ID, null);
                LOGGER.info("System logging assignment removed - the system runs with the built-in L0 defaults");
            } else {
                repo.setApplied(MODULE_ID, profileName);
                LOGGER.info("Logging profile '{}' assigned to the system", profileName);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to persist the system logging assignment: {}", e.getMessage());
            JOptionPane.showMessageDialog(this, "Failed to save the system logging assignment: " + e.getMessage());
            return;
        }
        // The check icon ONLY sets the profile assignment: the running global
        // context is not reconfigured and the applied comparison baseline is left
        // unchanged (the four-state coloring is untouched). The explicit Apply
        // button is the only point that pushes values to the running context.
        // Repaint so the toggled check icon (re-read from disk) shows in place.
        getProfileCombo().revalidate();
        getProfileCombo().repaint();
        updateProfileComboStatusColor();
    }

    /**
     * Wires the profile menu's check-icon click handling onto the popup's list: a
     * click inside the left icon zone toggles the system logging assignment of the
     * clicked row WITHOUT changing the profile selection (the press over the icon is
     * CONSUMED, so the basic list UI never selects the row and the popup stays open),
     * and a click on the row's name keeps the core's normal selection behavior. The
     * hook wraps the list's UI-installed mouse listener: an icon-zone press toggles
     * the assignment and swallows the press; any other press is delegated to the
     * original handler unchanged.
     * <p>
     * The handler must live on the popup list, NOT on the cell: the cell renderer is
     * one shared component for every row. The L&amp;F's UI delegate recreates the popup
     * on a runtime Look-and-Feel change, so this is invoked on every popup show (and
     * once from the constructor) and is a no-op while the bound list is unchanged.
     * Package-private so the tests can bind it without showing the popup (headless).
     * </p>
     *
     * @param combo the profile combo whose popup list carries the check icons
     */
    void bindAssignmentIconClickHandler(JComboBox<String> combo) {
        JList<?> list = popupList(combo);
        if (list == null) {
            LOGGER.warn("Could not reach the profile menu's popup list (L&F: {}) - the assignment check icon is display-only",
                    combo.getUI().getClass().getSimpleName());
            return;
        }
        if (list == boundAssignmentIconClickList) {
            return; // the popup survived (no L&F change) — already bound
        }
        MouseListener[] originals = list.getMouseListeners();
        for (MouseListener original : originals) {
            list.removeMouseListener(original);
        }
        MouseListener hook = new MouseListener() {
            @Override
            public void mousePressed(MouseEvent e) {
                int index = assignmentIconRowIndex(list, e);
                if (index < 0) {
                    for (MouseListener original : originals) {
                        original.mousePressed(e);
                    }
                    return; // the row's name — the core's normal selection behavior
                }
                Object element = list.getModel().getElementAt(index);
                if (!(element instanceof String name) || name.isBlank()) {
                    for (MouseListener original : originals) {
                        original.mousePressed(e);
                    }
                    return;
                }
                // Toggle the assignment of THIS row only and consume the press: no
                // selection, no popup close. toggleAssignment persists the assignment
                // only (it does NOT modify the applied values — the running context and
                // the applied baseline are unchanged); repaint shows the toggled check.
                toggleAssignment(name);
                list.repaint();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (assignmentIconRowIndex(list, e) < 0) {
                    for (MouseListener original : originals) {
                        original.mouseReleased(e);
                    }
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (assignmentIconRowIndex(list, e) < 0) {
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
        list.addMouseListener(hook);
        // Hand cursor over the icon zone, default over the row's name, and the
        // assignment tooltip on the icon zone. The shared cell tooltip is only a
        // fallback the L&F does not reliably show on hover — the list's own tooltip
        // is what the mouse actually reads while the popup is open.
        list.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int index = assignmentIconRowIndex(list, e);
                boolean overIcon = index >= 0;
                list.setCursor(overIcon
                        ? java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
                        : java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.DEFAULT_CURSOR));
                if (overIcon) {
                    Object element = list.getModel().getElementAt(index);
                    if (element instanceof String name) {
                        list.setToolTipText(assignmentTooltip(name));
                        return;
                    }
                }
                list.setToolTipText(null);
            }
        });
        boundAssignmentIconClickAdapter = hook;
        boundAssignmentIconClickList = list;
        // FlatLaf syncs the popup list's foreground with the (closed) combo's status
        // color; reset it so the non-selected dropdown rows keep the renderer's default.
        list.setForeground(UIManager.getColor("List.foreground"));
    }

    /**
     * The index of the profile menu row the point of the given event falls in, when
     * that point is over the row's left icon zone (the assignment check icon), else
     * -1. A point past the icon zone (the row's name) keeps the core's normal
     * selection behavior. This is the icon-zone check (a valid {@code locationToIndex}
     * row within the icon width of the list's left inset).
     *
     * @param list the profile menu's popup list
     * @param e    the mouse event (its point and x position in the list)
     * @return the row index under the point when it is over that row's icon, else -1
     */
    private static int assignmentIconRowIndex(JList<?> list, MouseEvent e) {
        int index = list.locationToIndex(e.getPoint());
        if (index < 0) {
            return -1;
        }
        return e.getX() - list.getInsets().left > SystemAssignmentCellRenderer.ICON_ZONE_WIDTH
                ? -1 : index;
    }

    /**
     * Whether the point of the given event is over the left icon zone of the
     * COLLAPSED profile combo (the assignment check icon painted on the selected
     * profile's row) — the same 20 px zone the popup rows use
     * ({@link #assignmentIconRowIndex}). A point past the icon zone keeps the combo's
     * normal open-dropdown behavior.
     *
     * @param combo the collapsed profile combo
     * @param e     the mouse event (its x position in the combo)
     * @return true when the point is over the combo's left icon zone
     */
    private static boolean isOverCollapsedIconZone(JComboBox<?> combo, MouseEvent e) {
        int x = e.getX() - combo.getInsets().left;
        return x >= 0 && x <= SystemAssignmentCellRenderer.ICON_ZONE_WIDTH;
    }

    /**
     * The popup list the check-icon click handler is currently bound to
     * (package-private for the tests; null while unbound).
     *
     * @return the bound popup list, or null
     */
    JList<?> getBoundAssignmentIconClickList() {
        return boundAssignmentIconClickList;
    }

    /**
     * The profile menu's popup list — the component the check icons are painted on.
     * The list is owned by the L&amp;F's UI delegate (the {@code ComboPopup} the
     * {@code BasicComboBoxUI} creates in its {@code installUI}) and has no direct
     * public access, so this reaches it through the UI delegate's accessible children
     * (child 0 is the popup) — the same route the JDK's own {@code JComboBox}
     * accessible context uses.
     *
     * @param combo the profile combo
     * @return the popup's list, or null when the L&amp;F does not expose a
     *         {@code ComboPopup} as its accessible popup child
     */
    private static JList<?> popupList(JComboBox<?> combo) {
        try {
            javax.accessibility.Accessible child = combo.getUI().getAccessibleChild(combo, 0);
            return (child instanceof javax.swing.plaf.basic.ComboPopup popup)
                    ? popup.getList() : null;
        } catch (RuntimeException e) {
            LOGGER.warn("Could not read the profile menu's popup list: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Makes the assignment check icon on the COLLAPSED profile combo clickable: a
     * press over the left icon zone toggles the selected profile's assignment
     * (check on / off) WITHOUT opening the dropdown, while any other press keeps the
     * combo's normal open-dropdown behavior. Mirrors the popup's
     * {@link #bindAssignmentIconClickHandler} but targets the combo itself.
     * <p>
     * The combo's UI mouse listener is wrapped (removed and re-invoked by the hook)
     * so the icon-zone press is consumed before the UI can open the dropdown. The
     * previously bound hook and motion listener are removed first (so nothing
     * accumulates), and this is re-invoked on every popup show to survive an L&amp;F
     * recreation of the combo's UI (which re-installs its own mouse listener).
     * Package-private so the tests can bind it without showing the popup (headless).
     * </p>
     *
     * @param combo the profile combo whose collapsed icon zone toggles the assignment
     */
    void bindCollapsedComboIconToggle(JComboBox<String> combo) {
        if (boundCollapsedComboToggleHook != null) {
            combo.removeMouseListener(boundCollapsedComboToggleHook);
        }
        if (boundCollapsedComboToggleMotion != null) {
            combo.removeMouseMotionListener(boundCollapsedComboToggleMotion);
        }
        MouseListener[] originals = combo.getMouseListeners();
        for (MouseListener original : originals) {
            combo.removeMouseListener(original);
        }
        // Capture the combo's current UI so the hook can detect a later Look-and-Feel
        // change: re-installing the combo's UI disposes the old combo popup, so the
        // captured `originals` (the old UI's mouse listener) become stale — re-invoking
        // one of them reaches the disposed popup's getDisplaySize, whose comboBox is null.
        final javax.swing.plaf.ComponentUI uiAtBind = combo.getUI();
        MouseListener hook = new MouseListener() {
            /** Whether the combo still carries the UI captured at bind time (no L&F change). */
            private boolean uiUnchanged() {
                return combo.getUI() == uiAtBind;
            }

            @Override
            public void mousePressed(MouseEvent e) {
                if (isOverCollapsedIconZone(combo, e)) {
                    String selected = selectedProfileName();
                    if (selected != null && !selected.isBlank()) {
                        toggleAssignment(selected);
                        combo.repaint();
                    }
                    return; // consume the press: the dropdown stays closed
                }
                // After an L&F change the captured `originals` are the disposed old UI's
                // mouse listener — re-invoking them NPEs. Do nothing instead: the
                // combo's current UI mouse listener (in the event multicaster) opens the
                // dropdown on its own.
                if (!uiUnchanged()) {
                    return;
                }
                for (MouseListener original : originals) {
                    original.mousePressed(e);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (!isOverCollapsedIconZone(combo, e) && uiUnchanged()) {
                    for (MouseListener original : originals) {
                        original.mouseReleased(e);
                    }
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (!isOverCollapsedIconZone(combo, e) && uiUnchanged()) {
                    for (MouseListener original : originals) {
                        original.mouseClicked(e);
                    }
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                if (!uiUnchanged()) {
                    return;
                }
                for (MouseListener original : originals) {
                    original.mouseEntered(e);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (!uiUnchanged()) {
                    return;
                }
                for (MouseListener original : originals) {
                    original.mouseExited(e);
                }
            }
        };
        combo.addMouseListener(hook);
        // Hand cursor over the icon zone, default elsewhere, and the assignment
        // tooltip on the icon zone (the collapsed combo's own tooltip — the shared
        // cell tooltip is only a fallback the L&F does not reliably show).
        MouseMotionListener motion = new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                boolean overIcon = isOverCollapsedIconZone(combo, e);
                combo.setCursor(overIcon
                        ? java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
                        : java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.DEFAULT_CURSOR));
                if (overIcon) {
                    String selected = selectedProfileName();
                    combo.setToolTipText(selected != null && !selected.isBlank()
                            ? assignmentTooltip(selected) : null);
                    return;
                }
                combo.setToolTipText(null);
            }
        };
        combo.addMouseMotionListener(motion);
        boundCollapsedComboToggleHook = hook;
        boundCollapsedComboToggleMotion = motion;
    }

    /**
     * Hides the profile selector while no logging profiles exist: with an empty menu the
     * collapsed selector would show a blank entry (no meaningful selection), so it is
     * hidden entirely and reappears as soon as the first profile is created. The base
     * clears and repopulates the combo in one go on every refresh, so the visibility is
     * deferred ({@link SwingUtilities#invokeLater}) to avoid a visible/hidden flicker.
     * The previously bound listener is removed first (so nothing accumulates).
     *
     * @param combo the profile selector
     */
    void bindProfileComboEmptyState(JComboBox<String> combo) {
        if (profileComboEmptyStateListener != null) {
            combo.getModel().removeListDataListener(profileComboEmptyStateListener);
        }
        Runnable update = () -> SwingUtilities.invokeLater(
                () -> combo.setVisible(combo.getItemCount() > 0));
        ListDataListener listener = new ListDataListener() {
            @Override
            public void intervalAdded(ListDataEvent e) {
                update.run();
            }

            @Override
            public void intervalRemoved(ListDataEvent e) {
                update.run();
            }

            @Override
            public void contentsChanged(ListDataEvent e) {
                update.run();
            }
        };
        combo.getModel().addListDataListener(listener);
        profileComboEmptyStateListener = listener;
        update.run(); // apply the initial state
    }

    /**
     * The tooltip of the assignment check icon for the given profile — the single source
     * of truth shared by the cell renderer (the cell tooltip, an L&F fallback) and the
     * motion listeners (the popup list's / collapsed combo's tooltip, shown on hover).
     *
     * @param name the profile name from the profile menu
     * @return the assignment (assign / remove) tooltip text
     */
    private String assignmentTooltip(String name) {
        if (isDefaultEntry(name)) {
            return isAssignedProfile(name)
                    ? "The built-in defaults are selected for system startup; no profile is explicitly assigned."
                    : "Click to clear the startup assignment and use the built-in system logging defaults.";
        }
        return isAssignedProfile(name)
                ? "Assigned for system startup. Click to remove this assignment; the running system's "
                + "logging settings are unchanged."
                : "Click to select this logging profile for system startup. This does not change the "
                + "currently running system; use Apply to apply its values.";
    }

    /**
     * The system tab's profile menu cell: an assignment check per profile
     * (green check = selected for system startup, gray circle = not) followed by
     * the profile name (with the core's dirty star). The Default entry is checked
     * when no explicit assignment exists. Text color independently marks the
     * runtime-applied profile (green) and the selected editor profile (blue).
     * The status colors stay visible even while the item is highlighted by the mouse in the open
     * dropdown (the database/Sqlite profile combo convention): only the background
     * follows the selection state. (The icon-zone click itself is handled on the
     * popup's list — see {@link #bindAssignmentIconClickHandler} — because this
     * renderer is a single shared component for every row.)
     */
    private final class SystemAssignmentCellRenderer extends DefaultListCellRenderer {

        /** The width of the clickable icon zone (the icon plus its padding). */
        static final int ICON_ZONE_WIDTH = 20;

        private final Icon assignedIcon = IconFontCache.buildIcon(FontAwesome.CHECK_CIRCLE,
                GuiConstants.getHelpIconSize(), GuiColors.getApplied());
        private final Icon unassignedIcon = IconFontCache.buildIcon(FontAwesome.CIRCLE_O,
                GuiConstants.getHelpIconSize(), GuiColors.getUnsavedApplied());

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                boolean isSelected, boolean cellHasFocus) {
            JLabel cell = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            String name = (String) value;
            boolean assigned = isAssignedProfile(name);
            cell.setIcon(assigned ? assignedIcon : unassignedIcon);
            cell.setIconTextGap(6);
            cell.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
            cell.setText(name + (hasDirtyProfileEdits(name) ? " *" : ""));
            // Font style (the appearance-module cue): the virtual Default is
            // italic and the profile the app started with is bold (bold-italic
            // when both) — the shared {@link #profileEntryStyle(String)} mapping
            // (the collapsed selector's cue font uses the same hook), derived
            // from the list's font so the style never leaks.
            Font baseFont = list.getFont() != null ? list.getFont() : cell.getFont();
            cell.setFont(baseFont.deriveFont(profileEntryStyle(name)));
            // The assignment icon and runtime-applied text color are independent.
            // Applied (green) and selected (blue) remain visible while highlighted;
            // only the background follows the selection state.
            boolean selected = name != null && name.equals(selectedProfileName());
            cell.setForeground(isAppliedProfile(name)
                    ? GuiColors.getApplied()
                    : (selected ? GuiColors.getSelected()
                            : (isSelected ? list.getSelectionForeground() : list.getForeground())));
            cell.setBackground(isSelected ? list.getSelectionBackground() : list.getBackground());
            cell.setToolTipText(assignmentTooltip(name));
            return cell;
        }
    }
}