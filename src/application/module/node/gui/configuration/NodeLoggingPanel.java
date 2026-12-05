package application.module.node.gui.configuration;

import application.module.appearance.AppearanceDefaults;
import application.module.logging.gui.ModuleLoggingProfilePanel;
import application.module.logging.LoggingAssignmentStore;
import application.module.logging.LoggingProfileRepository;
import application.module.node.NodeModule;
import application.module.node.Signum;
import application.module.node.logging.NodeLoggingProvider;
import application.module.node.logging.NodeLoggingStateResolver;
import application.utils.config.ModuleIds;
import application.utils.gui.GuiConstants;
import application.utils.gui.HelpDialog;
import application.utils.gui.ProfileActionIcon;
import application.utils.logging.NodeLoggerRegistry;
import application.utils.logging.ProfileLogger;
import application.utils.logging.RowStateResolver;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.IconFontCache;
import application.utils.logging.RowState;
import jiconfont.icons.font_awesome.FontAwesome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.DefaultListCellRenderer;
import javax.swing.Icon;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseEvent;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Thin, node-specific adapter over the generic {@link ModuleLoggingProfilePanel}.
 *
 * <p>Owns ONLY the node concerns and delegates all generic logging-profile editing to the core
 * (including the live row search and the "Show values" logging row-state filter —
 * both core features of the {@link ModuleLoggingProfilePanel}): the File Handler rows, the
 * apply→live-reconfigure hook (P2.4: no restart), the optional "link to node profile"
 * control and the node help text.
 * All storage goes through the shared
 * {@code LoggingProfileRepository} (module {@code node}) at {@code ./conf/node/logging/}, exactly
 * where the legacy {@code LoggerConfigurationPanel} stored profiles.</p>
 *
 * <h3>Row state model (the node profile logging's own four states)</h3>
 * <p>
 * Unlike the generic module logging tab, this panel keeps no initialization
 * snapshot for row-state comparisons and derives each row with the node
 * configuration panel's four-state value model
 * ({@link NodeLoggingStateResolver}, the same matrix as {@code ProfileValueState}).
 * A separate startup snapshot supplies bold/italic presentation cues without
 * changing that four-state comparison:
 * </p>
 * <ul>
 *   <li><b>Unsaved</b> — the editor differs from the selected profile's saved content;</li>
 *   <li><b>Saved</b> — the editor matches the saved content and is not what the running node has;</li>
 *   <li><b>Unsaved applied</b> — the editor differs from the saved content but the running node has this value;</li>
 *   <li><b>Saved applied</b> — the editor matches the saved content and the running node has it.</li>
 * </ul>
 * <p>
 * The applied comparison baseline initially follows the node profile's
 * effective logging profile (the per-node assignment, or the built-in default
 * while unassigned). After runtime Apply it follows the values pushed to the
 * node until its assignment changes. The saved baseline is always the selected
 * profile's current on-disk content (re-read on every profile switch). The
 * init-state rows and filter checkboxes of the core are hidden — the init states
 * are unreachable here.
 * </p>
 *
 * <h3>Assignment (the check icon of the profile menu)</h3>
 * <p>
 * When bound to a node profile, the profile menu renders a check icon for its
 * logging assignment (the SSOT stays {@code conf/node/profiles.json} via
 * {@link LoggingAssignmentStore}). The profile-name color independently marks
 * the runtime-applied profile. Clicking the icon zone changes the assignment
 * without changing the selection; a running node immediately uses the new
 * effective settings, while a stopped node uses them at its next start.
 * </p>
 *
 * <p>Construct on the EDT (the host panels already do).</p>
 *
 * @see ModuleLoggingProfilePanel
 * @see NodeLoggingStateResolver
 * @see LoggerConfigurationPanel
 */
public final class NodeLoggingPanel extends ModuleLoggingProfilePanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(NodeLoggingPanel.class);

    /**
     * P8/F4: routes this panel's node-profile-relevant messages to the profile's own
     * {@link ProfileLogger} (node console + — via the P8/F1 forward — System Console)
     * instead of the static SLF4J logger (global "system" context).
     */
    private ProfileLogger nodeLogger() {
        return NodeLoggerRegistry.getOrCreate(ModuleIds.NODE, nodeProfileName);
    }

    /**
     * The node profile this tab is bound to (e.g. {@code "mainnet"}), or {@code null} when the
     * panel is used standalone (tests) and should not record a per-node assignment. When set,
     * <b>Apply</b> persists the selection to the per-node assignment SSOT
     * ({@code conf/node/profiles.json} via {@link LoggingAssignmentStore}) — NOT to the
     * shared module marker (the node tab never touches the module's applied state) —
     * so each node profile can use its own logging profile.
     */
    private final String nodeProfileName;

    /**
     * The host's live-apply action (no restart — reconfigures the running
     * node's logging context in place, normalizes a stopped node); may be
     * null when the panel is used standalone.
     */
    private final Runnable applyAction;
    private String initialProfileName;
    private Properties initialValues = new Properties();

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
     * The editor values pushed to the running node by the last runtime Apply
     * (null while the node's effective profile still follows the assignment).
     * While set, {@link #refreshAppliedMarker()} keeps THIS as the applied
     * comparison baseline instead of re-resolving from the node's assigned
     * profile, so the four-state coloring reflects the live node (a saved row
     * reads saved-applied, a dirty row reads unsaved-applied). Cleared when the
     * assignment changes via the check icon — the node then runs the newly
     * assigned profile again.
     */
    private Properties runtimeAppliedValues;

    /** Profile whose values were most recently applied to this node at runtime. */
    private String runtimeAppliedProfileName;

    /**
     * The node tab's help content — the same structured {@code HelpDialog} family as the
     * core's default help and the appearance profile help: short plain-text rows,
     * real toolbar icons, and profile-list cues.
     */
    private JComponent buildNodeHelpContent() {
        JComponent content = HelpDialog.profileContent("Logging Profile Help",
                "This panel edits the logging profile of the node. Each row is a "
                        + "<b>key/value entry</b> written to the node's profile-scoped logging configuration: level rows "
                        + "are dropdowns, other rows accept text (e.g. FileHandler limit/count).");
        HelpDialog.addToolbarActions(content,
                new HelpDialog.ActionItem(ProfileActionIcon.NEW_PROFILE.normal(GuiConstants.getButtonIconSize()),
                        "New Profile", "Creates a new profile with this module's default values."),
                HelpDialog.actionItem(FontAwesome.CLIPBOARD, GuiColors.getButtonIcon(), "Copy Configuration",
                        "Loads another profile's values into this editor (unsaved)."),
                HelpDialog.actionItem(FontAwesome.UNDO, GuiColors.getButtonIcon(), "Reset to Default",
                        "Restores the editor to the module's built-in default values (unsaved)."),
                HelpDialog.actionItem(FontAwesome.HDD_O, GuiColors.getSaved(), "Reset to Saved",
                        "Restores the editor to the selected profile's saved values."),
                HelpDialog.actionItem(FontAwesome.DOWNLOAD, GuiColors.getApplied(), "Reset to Applied",
                        "Restores the editor to the values the node is running with."),
                HelpDialog.actionItem(FontAwesome.PENCIL_SQUARE_O, GuiColors.getButtonIcon(), "Rename",
                        "Renames the selected profile — the built-in "
                                + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " cannot be renamed."),
                HelpDialog.actionItem(FontAwesome.FLOPPY_O, GuiColors.getSaved(), "Save",
                        "Saves the current values to the selected profile. Enabled while there are unsaved changes."),
                HelpDialog.actionItem(FontAwesome.FILE_O, GuiColors.getSaved(), "Save As",
                        "Saves the current values to a NEW profile."),
                HelpDialog.actionItem(FontAwesome.CHECK_SQUARE_O, GuiColors.getApplied(), "Apply",
                        "Applies the selected profile's current editor values to this node at runtime, without "
                                + "saving or changing its assignment. A running node is reconfigured at once; a "
                                + "stopped node uses the values at its next start."),
                HelpDialog.actionItem(FontAwesome.REFRESH, GuiColors.getButtonIcon(), "Refresh",
                        "Re-reads the profiles and the selected profile from disk."),
                HelpDialog.actionItem(FontAwesome.TRASH_O, GuiColors.getContrastRed(), "Delete",
                        "Permanently deletes the selected profile — the built-in "
                                + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " cannot be deleted."));
        HelpDialog.addSection(content, "Reading the profile list");
        HelpDialog.addSubsection(content, "Color descriptions");
        JLabel appliedSquare = new JLabel("\u25A0");
        appliedSquare.setForeground(GuiColors.getApplied());
        content.add(HelpDialog.cueRow(appliedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the profile whose values are currently applied to this node."));
        JLabel selectedSquare = new JLabel("\u25A0");
        selectedSquare.setForeground(GuiColors.getSelected());
        content.add(HelpDialog.cueRow(selectedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the profile selected in the editor when it is not the applied profile."));
        HelpDialog.addRowGap(content);
        HelpDialog.addSubsection(content, "Sign descriptions");
        content.add(HelpDialog.cueRow(new JLabel(IconFontCache.buildIcon(FontAwesome.CHECK_CIRCLE,
                GuiConstants.getHelpIconSize(), GuiColors.getApplied())), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; assigned to this node profile; Default is checked when there is no explicit assignment."));
        HelpDialog.addRowGap(content);
        content.add(HelpDialog.cueRow(new JLabel(IconFontCache.buildIcon(FontAwesome.CIRCLE_O,
                GuiConstants.getHelpIconSize(), GuiColors.getUnsavedApplied())), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; not assigned to this node profile."));
        HelpDialog.addSubsection(content, "Text types");
        content.add(HelpDialog.cueRow(new JLabel("<html><b>Bold</b></html>"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the profile selected when this panel opened."));
        HelpDialog.addRowGap(content);
        content.add(HelpDialog.cueRow(new JLabel("<html><i>Italic</i></html>"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the " + AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML + " profile."));
        HelpDialog.addRowGap(content);
        content.add(HelpDialog.cueRow(new JLabel("*"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; unsaved profile changes."));
        HelpDialog.addGap(content, 12);
        content.add(HelpDialog.paragraph(
                "The <b>Search</b> box matches the row label, key or value."));
        return content;
    }

    /**
     * Creates the node logging tab wired to the given apply action (used by the
     * {@code NodeProfilePanel} "Logging" tab, which has no link control).
     * <p>
     * This convenience overload does not bind a node profile, so Apply only marks the shared
     * module profile as applied (no per-node assignment is recorded).
     * </p>
     *
     * @param applyAction invoked (EDT) after a profile is applied, to apply the logging live (no restart); may be null
     */
    public NodeLoggingPanel(Runnable applyAction) {
        this(null, applyAction, null, null, null);
    }

    /**
     * Creates the node logging tab bound to a specific node profile, wired to the given apply
     * action (the {@code NodeProfilePanel} "Logging" tab has no link control).
     *
     * @param nodeProfileName the node profile this tab belongs to (for the per-node assignment)
     * @param applyAction     invoked (EDT) after a profile is applied, to apply the logging live (no restart); may be null
     */
    public NodeLoggingPanel(String nodeProfileName, Runnable applyAction) {
        this(nodeProfileName, applyAction, null, null, null);
    }

    /**
     * Creates the node logging tab with an optional "link to node profile" control,
     * without binding a node profile for per-node assignment.
     *
     * @param applyAction               invoked after Apply to apply the logging live (no restart); may be null
     * @param onLinkAction              invoked when the user picks a linked node profile; null to disable linking
     * @param activeNodeProfileSupplier current node profile name (for the link control); null to disable linking
     * @param linkedProfileSupplier     last selected linked profile (for the link control); null to disable linking
     */
    public NodeLoggingPanel(Runnable applyAction,
                            Consumer<String> onLinkAction,
                            Supplier<String> activeNodeProfileSupplier,
                            Supplier<String> linkedProfileSupplier) {
        this(null, applyAction, onLinkAction, activeNodeProfileSupplier, linkedProfileSupplier);
    }

    /**
     * Creates the node logging tab bound to a specific node profile.
     *
     * @param nodeProfileName           the node profile this tab belongs to (for the per-node
     *                                  assignment SSOT); null to skip recording the assignment
     * @param applyAction               invoked after Apply to apply the logging live (no restart); may be null
     * @param onLinkAction              invoked when the user picks a linked node profile; null to disable linking
     * @param activeNodeProfileSupplier current node profile name (for the link control); null to disable linking
     * @param linkedProfileSupplier     last selected linked profile (for the link control); null to disable linking
     */
    public NodeLoggingPanel(String nodeProfileName,
                            Runnable applyAction,
                            Consumer<String> onLinkAction,
                            Supplier<String> activeNodeProfileSupplier,
                            Supplier<String> linkedProfileSupplier) {
        super(new NodeLoggingProvider());
        this.nodeProfileName = nodeProfileName;
        this.applyAction = applyAction;

        // The applied reference of the NODE tab is the per-node assignment
        // (SSOT), not the shared module marker: override the core's applied
        // resolution so the row-state "applied" baseline follows this node's
        // own profile. (Without an assignment the built-in default profile is
        // the effective one — a concrete name is always resolved, so the core
        // never falls back to the module marker.)
        if (nodeProfileName != null && !nodeProfileName.isBlank()) {
            setAppliedProfileNameSupplier(this::resolveNodeAppliedProfileName);
            // The base constructor read the applied marker BEFORE this supplier was
            // installed (it resolved the shared module marker), and a profile switch
            // never re-reads it. Re-read it now so the row-state "applied" baseline
            // follows THIS node's effective profile (the per-node assignment, or the
            // built-in default while unassigned) — the value the four-state coloring
            // compares the editor against.
            refreshAppliedMarker();
        }

        // The node's four-state model keeps NO init snapshot: the init-state
        // filter checkboxes of the core are unreachable, so suppress them. A plain
        // setVisible(false) is undone the next time a Refresh re-runs the mode-based
        // filter layout — setInitFilterBoxesSuppressed keeps them hidden for good.
        setInitFilterBoxesSuppressed(true);

        // Apply → push the selected profile's CURRENT values to the running node
        // at runtime (no restart — the node context is reconfigured in place)
        // WITHOUT saving and WITHOUT changing the assignment, and set the applied
        // baseline to those pushed values (the rows re-color). The assignment itself
        // is changed ONLY by the profile menu's check icon.
        // (The core already showed the confirmation.)
        if (applyAction != null) {
            // The confirmation dialog must name the NODE PROFILE (not the module) and state
            // explicitly what pressing Yes will do — the core's module-centric default
            // message is misleading on this tab.
            setApplyConfirmationProvider((profileName, isDefault) -> nodeApplyMessage(profileName, isDefault));
            setApplyHook(this::applyLoggingProfile);
        }

        // Node-scoped Apply tooltip: this tab applies the selected profile's
        // CURRENT values to the running node at runtime — without saving and
        // without changing the node's logging assignment. A running node applies
        // the change immediately (its logging context is reconfigured in place,
        // no restart); a stopped node is not started. Assigning a profile to this
        // node profile is done with the check icon in the profile menu, so the
        // core's module-centric hover text is misleading here.
        setApplyButtonTooltip(ConfigurationUtils.profileTooltip("Apply<br><br>Applies the current logging levels of the selected profile "
                + "to the running node at runtime - without saving and without changing the node's logging "
                + "assignment. A running node applies the change immediately (no restart); a stopped node is "
                + "not started. To assign a profile to this node profile, use the check icon in the profile menu."));

        // Optional "link to node profile" control.
        if (onLinkAction != null) {
            setLinkControl(buildLinkControl(onLinkAction, linkedProfileSupplier));
        }

        // The FileHandler rows were registered AFTER the super-constructor's
        // initial profile load — reload the selected profile into the editor
        // so the new rows show the selected profile's values (for the reserved
        // 'default' entry: the default profile's on-disk content), not their
        // registration defaults; the row states (the unsaved/saved/applied
        // coloring and the "Show values" filters) are recomputed by the reload.
        String selectedEntry = selectedProfileName();
        if (selectedEntry == null) {
            reevaluateRowStates();
        } else {
            selectProfile(selectedEntry);
        }

        // The applied profile is the menu's default selection: the per-node
        // assignment (SSOT); without one, the reserved 'default' entry stands
        // (the node runs with the built-in default, and the shared module
        // marker is NOT this tab's applied state).
        selectAppliedProfileByDefault();
        captureInitialLoggingState();

        // Node-profile-bound: the profile menu carries the assignment check
        // (green = this node profile's logging assignment, gray = not) —
        // clicking the icon toggles the assignment without changing the
        // selection and auto-applies it.
        if (nodeProfileName != null && !nodeProfileName.isBlank()) {
            getProfileCombo().setRenderer(new NodeAssignmentCellRenderer());
            // The icon-carrying renderer widens the cell (icon zone + gap): re-pin
            // the selector's size AFTER the final renderer is in place (the base
            // pin was measured with the icon-less core renderer).
            fixProfileComboSize();
            updateProfileComboCollapsedStyle();
            // The popup (and its list) is owned by the L&F's UI delegate and
            // is recreated on a runtime Look-and-Feel change, so (re)bind the
            // click handler on every popup show as well.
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
            // Also make the check icon on the COLLAPSED combo clickable (toggle the
            // selected profile's assignment without opening the dropdown).
            bindCollapsedComboIconToggle(getProfileCombo());
        }

        // With no created profile the collapsed selector would show a blank entry;
        // hide it entirely (it reappears as soon as the first profile exists). This
        // applies to standalone (unbound) panels as well.
        bindProfileComboEmptyState(getProfileCombo());

        setHelpSupplier(this::buildNodeHelpContent);

        getProfileCombo().addActionListener(e -> updateCollapsedProfileStatusColor());
        updateProfileComboCollapsedStyle();
        LOGGER.debug("NodeLoggingPanel constructed (module: node)");
    }

    private void captureInitialLoggingState() {
        initialProfileName = selectedProfileName();
        Properties snapshot = new Properties();
        for (String key : rowKeys()) {
            snapshot.setProperty(key, appliedBaselineFor(key));
        }
        initialValues = snapshot;
        reevaluateRowStates();
    }

    /** The underlying core panel (this panel IS the core panel). */
    public ModuleLoggingProfilePanel getCorePanel() {
        return this;
    }

    /**
     * @return the node profile this tab is bound to (for the per-node assignment), or null
     */
    public String getNodeProfileName() {
        return nodeProfileName;
    }

    /**
     * The node-tab Apply confirmation message — the short form: it asks for confirmation
     * naming the profile and the target node profile, then states the apply outcome
     * (P2.4: a running node is reconfigured in place — no restart; a stopped node is NOT
     * started and picks the change up on its next start). The per-node scope details (other
     * node profiles untouched, the new-node default rule) live in the Apply button tooltip and
     * the node help text instead of bloating the dialog.
     *
     * @param profileName the profile name being applied (the default entry included)
     * @param isDefault   whether the default entry is applied; kept for
     *                    {@link ModuleLoggingProfilePanel.ApplyConfirmationProvider}
     *                    compatibility — the short message no longer special-cases it
     * @return the confirmation dialog message
     */
    String nodeApplyMessage(String profileName, boolean isDefault) {
        boolean bound = nodeProfileName != null && !nodeProfileName.isBlank();
        String target = bound ? "node profile '" + nodeProfileName + "'" : "the node";
        return "Apply the current values of logging profile '" + profileName + "' to " + target
                + " (runtime only - not saved, assignment unchanged)?\n\n"
                + (isBoundNodeRunning()
                        ? "The running node applies the change immediately — no restart is needed."
                        : "The node is not running, so it will not be started and the change will not "
                        + "take effect until the node is started.");
    }

    /**
     * Records the just-applied profile as the <b>per-node</b> assignment for the bound node
     * profile in the SSOT ({@code conf/node/profiles.json}). The default entry (the reserved
     * on-disk {@code default} profile or the virtual "Default" string — see
     * {@link #isDefaultEntry}) CLEARS this module's assignment for the node (so the runtime
     * falls back to the built-in defaults) instead of persisting the literal name. No-op
     * when this panel is not bound to a node profile. Package-private so tests can drive it
     * without the modal confirmation dialog. Defensive: never throws (a persistence
     * error must not break Apply).
     *
     * @param profileName the logging profile name just applied
     */
    void persistPerNodeAssignment(String profileName) {
        if (nodeProfileName == null || nodeProfileName.isBlank() || profileName == null || profileName.isBlank()) {
            return;
        }
        try {
            if (isDefaultEntry(profileName)) {
                new LoggingAssignmentStore().setAssignmentForModule(nodeProfileName, ModuleIds.NODE, null);
            } else {
                new LoggingAssignmentStore().setAssignmentForModule(nodeProfileName, ModuleIds.NODE, profileName);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to record per-node logging assignment for node profile '{}': {}",
                    nodeProfileName, e.getMessage());
        }
    }

    /**
     * The bound node profile's node, or {@code null} when not bound / unresolvable.
     * Read live when Apply is confirmed so the dialog can state exactly what pressing Yes
     * will do. Defensive: any failure (e.g. the node module is not initialized in tests)
     * yields {@code null}.
     */
    private Signum boundNode() {
        if (nodeProfileName == null || nodeProfileName.isBlank()) {
            return null;
        }
        try {
            return NodeModule.getInstance().get(nodeProfileName);
        } catch (Exception e) {
            LOGGER.debug("Could not resolve node profile '{}': {}", nodeProfileName, e.getMessage());
            return null;
        }
    }

    /** Whether the bound node is currently RUNNING. */
    private boolean isBoundNodeRunning() {
        Signum node = boundNode();
        return node != null && node.getState() == Signum.State.RUNNING;
    }

    /** Whether the bound node is currently paused by the user. */
    private boolean isBoundNodePaused() {
        Signum node = boundNode();
        return node != null && node.getOperatingState() == Signum.OperatingState.PAUSED_USER;
    }

    /**
     * The logging profile this node profile currently applies: the explicit
     * per-node assignment (the SSOT in {@code conf/node/profiles.json} via
     * {@link LoggingAssignmentStore}); when there is none (missing, blank or
     * the reserved name), the built-in {@code logging-default} profile — an
     * unassigned node profile runs with the built-in defaults, and the
     * shared module applied marker must NOT leak into the node tab (it is
     * the generic module tab's applied state only). Defensive: a read
     * failure resolves to the built-in default as well — the runtime-true
     * answer, never a stale marker.
     */
    private String resolveNodeAppliedProfileName() {
        try {
            String name = new LoggingAssignmentStore().getAssignment(nodeProfileName).get(ModuleIds.NODE);
            if (name != null && !name.isBlank() && !LoggingProfileRepository.RESERVED_PROFILE_NAME.equals(name)) {
                return name;
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read the per-node logging assignment for node profile '{}': {}",
                    nodeProfileName, e.getMessage());
        }
        return LoggingProfileRepository.RESERVED_PROFILE_NAME;
    }

    /**
     * Whether the given profile menu entry is this tab's "Default" entry. The
     * two-layer architecture has no virtual "Default" menu entry — the profile
     * menu lists only file-backed profiles, and the reserved on-disk
     * {@code default} profile (the built-in default's on-disk entry) is the
     * effective profile while a node profile has no per-node assignment. The
     * virtual {@value ModuleLoggingProfilePanel#DEFAULT_PROFILE_ENTRY} string
     * is kept for compatibility with the core's code paths.
     *
     * @param name the profile menu entry
     * @return true for the reserved default profile (or the virtual Default string)
     */
    private static boolean isDefaultEntry(String name) {
        return name != null && (DEFAULT_PROFILE_ENTRY.equals(name)
                || LoggingProfileRepository.RESERVED_PROFILE_NAME.equals(name));
    }

    /**
     * Pre-selects the profile this node profile <b>applies</b> in the profile
     * menu: the per-node assignment (the SSOT in {@code conf/node/profiles.json}
     * via {@link LoggingAssignmentStore}) — when this panel is bound to a node
     * profile.
     * <p>
     * Without an explicit assignment the selection is reset to the reserved
     * {@code default} profile entry: the node runs with the built-in default,
     * and the shared module applied marker is NOT this tab's applied state —
     * the core constructor may have pre-selected the module's applied profile,
     * so the reset is explicit (that would show a profile the node does not
     * actually use). When the reserved profile is not listed (or the assigned
     * name is missing/unknown, e.g. the profile was deleted since) the first
     * listed profile stands — never the leaked module marker.
     * Defensive: a read failure must never break construction.
     * </p>
     */
    private void selectAppliedProfileByDefault() {
        if (nodeProfileName == null || nodeProfileName.isBlank()) {
            return; // unbound panel: the core constructor's selection stands
        }
        String name = null;
        try {
            name = new LoggingAssignmentStore().getAssignment(nodeProfileName).get(ModuleIds.NODE);
        } catch (Exception e) {
            LOGGER.warn("Failed to read the per-node logging assignment for node profile '{}': {}",
                    nodeProfileName, e.getMessage());
        }
        if (name == null || name.isBlank() || LoggingProfileRepository.RESERVED_PROFILE_NAME.equals(name)) {
            // Nothing custom applied: the node runs with the built-in default.
            // Reset the selection to the reserved 'default' profile entry (the
            // core constructor may have pre-selected the shared module marker).
            if (!selectProfile(LoggingProfileRepository.RESERVED_PROFILE_NAME)
                    && getProfileCombo().getItemCount() > 0) {
                selectProfile((String) getProfileCombo().getItemAt(0));
            }
            return;
        }
        if (selectProfile(name)) {
            nodeLogger().info("Pre-selected applied logging profile '" + name + "' in the profile menu (node profile '" + nodeProfileName + "')");
        } else if (getProfileCombo().getItemCount() > 0) {
            // Stale assignment (the profile was deleted since): the first
            // listed profile stands, never the leaked module marker.
            selectProfile((String) getProfileCombo().getItemAt(0));
        }
    }

    // ── The node's four-state row model (no init snapshot) ─────────────

    /**
     * The node tab's four-state model ({@link NodeLoggingStateResolver}, the
     * same matrix as the node configuration panel): no init snapshot. The
     * applied reference is the disk-based effective profile (see the class
     * Javadoc); when no applied baseline is loaded at all it degrades to the
     * two saved/unsaved states.
     */
    @Override
    protected RowState resolveRowState(String key, String editorValue, String savedValue, String initValue,
            String appliedValue, boolean selectedIsDefault) {
        return NodeLoggingStateResolver.resolve(editorValue, savedValue,
                hasAppliedBaseline() ? appliedValue : null);
    }

    /** The per-item dropdown coloring follows the same four-state model. */
    @Override
    protected RowState valueState(String key, String value) {
        return NodeLoggingStateResolver.resolve(value, savedBaselineFor(key),
                hasAppliedBaseline() ? appliedBaselineFor(key) : null);
    }

    /**
     * The node tab's applied baseline is ALWAYS present: the node always runs with an
     * effective logging profile (the per-node assignment, or the built-in defaults
     * while unassigned). The loaded on-disk baseline can still be empty (in the
     * two-layer architecture the reserved L1 file may not exist), but {@link
     * #recomputeRowStates()} already falls every key back to the built-in row default
     * (the L0 value the node actually starts with), so the four-state "applied"
     * dimension must stay active. Without this override an unassigned node could
     * never show saved-applied (green) even when the viewed profile equals the
     * built-in defaults, because {@code appliedValues} would be empty.
     */
    @Override
    protected boolean hasAppliedBaseline() {
        return true;
    }

    /**
     * Keeps the applied comparison baseline on the values pushed by the last
     * runtime Apply (see {@link #runtimeAppliedValues}) instead of re-resolving
     * from the node's assigned profile. The core re-reads the applied marker
     * after the apply hook returns, and for this node tab that re-resolution
     * must NOT clobber the live editor values just pushed to the running node.
     * Before the first Apply (and after the assignment changes via the check
     * icon) this defers to the core, which resolves the baseline from the node's
     * effective profile (the per-node assignment, or the built-in default while
     * unassigned).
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
     * The node tab's four-state model keeps no init snapshot: the initially
     * loaded value is redundant with the editor value, so the row label omits
     * the generic panel's "(=value)" suffix.
     */
    @Override
    protected boolean showInitialValueInRowLabel() {
        return false;
    }

    @Override
    protected int profileEntryStyle(String name) {
        int style = super.profileEntryStyle(name);
        if (isDefaultEntry(name)) {
            style |= Font.ITALIC;
        }
        if (name != null && name.equals(initialProfileName)) {
            style |= Font.BOLD;
        }
        return style;
    }

    @Override
    protected int valueEntryStyle(String key, String value) {
        int style = 0;
        if (sameValue(value, defaultRowValue(key))) {
            style |= Font.ITALIC;
        }
        String initialValue = initialValues == null ? null : initialValues.getProperty(key);
        if (initialValue != null && sameValue(value, initialValue)) {
            style |= Font.BOLD;
        }
        return style;
    }

    @Override
    protected Set<String> additionalValueComboItems(String key) {
        Set<String> values = new LinkedHashSet<>();
        String defaultValue = defaultRowValue(key);
        String initialValue = initialValues == null ? null : initialValues.getProperty(key);
        if (defaultValue != null && !defaultValue.isBlank()) {
            values.add(defaultValue);
        }
        if (initialValue != null && !initialValue.isBlank()) {
            values.add(initialValue);
        }
        return values;
    }

    private static boolean sameValue(String left, String right) {
        return RowStateResolver.normalize(left).equals(RowStateResolver.normalize(right));
    }

    @Override
    protected void updateProfileComboCollapsedStyle() {
        super.updateProfileComboCollapsedStyle();
        updateCollapsedProfileStatusColor();
    }

    private void updateCollapsedProfileStatusColor() {
        JComboBox<String> combo = getProfileCombo();
        String selected = (String) combo.getSelectedItem();
        if (selected == null) {
            return;
        }
        Color color = isAppliedProfile(selected) ? GuiColors.getApplied() : GuiColors.getSelected();
        combo.setForeground(color);
        JList<?> list = popupList(combo);
        Color defaultListColor = UIManager.getColor("List.foreground");
        if (list != null && defaultListColor != null) {
            list.setForeground(defaultListColor);
        }
    }

    // ── Apply (runtime, no restart) ──────────────────────────────────────

    /**
     * This tab's Apply action (the core's apply hook): push the selected
     * profile's CURRENT editor values (in whatever state — saved, unsaved,
     * saved-applied or unsaved-applied) to the running node at runtime, WITHOUT
     * saving to disk and WITHOUT changing the node's logging assignment. A
     * running node is reconfigured live, WITHOUT a restart (the host's apply
     * action); a stopped node is not started.
     * <p>
     * The applied comparison baseline is set to exactly the editor values just
     * pushed, so the four-state coloring immediately reflects the running node:
     * a saved row reads saved-applied, a dirty row reads unsaved-applied. The
     * assignment (which profile the node uses) is changed ONLY by the profile
     * menu's check icon (see {@link #toggleAssignment}).
     * </p>
     *
     * @param profileName the selected profile whose current values are applied (the default entry included)
     */
    void applyLoggingProfile(String profileName) {
        Properties applied = new Properties();
        for (String key : rowKeys()) {
            String value = editorValueOf(key);
            applied.setProperty(key, value == null ? "" : value);
        }
        overrideAppliedBaseline(applied);
        runtimeAppliedValues = applied;
        runtimeAppliedProfileName = profileName;
        LOGGER.info("Node logging values applied to the running node '{}' (runtime only, no save, no assignment change)",
                nodeProfileName);
        if (applyAction != null) {
            applyAction.run();
        }
        reevaluateRowStates();
        updateProfileComboCollapsedStyle();
        getProfileCombo().repaint();
    }

    // ── Assignment (the profile menu's check icon) ──────────────────────

    /**
     * Whether the bound node profile currently has the given logging profile
     * assigned. The default entry (the reserved on-disk {@code default}
     * profile — see {@link #isDefaultEntry}) is "assigned" when there is no
     * assignment at all (the node runs with the built-in default profile).
     *
     * @param name the profile name from the profile menu (the default entry included)
     * @return true when this node profile's logging assignment is the given profile
     */
    private boolean isAssignedProfile(String name) {
        if (name == null || nodeProfileName == null || nodeProfileName.isBlank()) {
            return false;
        }
        String assigned = currentAssignmentName();
        if (isDefaultEntry(name)) {
            return assigned == null;
        }
        return name.equals(assigned);
    }

    /**
     * The bound node profile's current logging assignment name (the SSOT in
     * {@code conf/node/profiles.json} via {@link LoggingAssignmentStore}), or
     * {@code null} when there is none (the node runs with the built-in default).
     * Defensive: a read failure resolves to {@code null} — the runtime-true
     * answer, never a stale marker.
     *
     * @return the assignment name, or null for the built-in default
     */
    private String currentAssignmentName() {
        try {
            String assigned = new LoggingAssignmentStore().getAssignment(nodeProfileName).get(ModuleIds.NODE);
            return assigned == null || assigned.isBlank() ? null : assigned;
        } catch (Exception e) {
            LOGGER.warn("Failed to read the per-node logging assignment for node profile '{}': {}",
                    nodeProfileName, e.getMessage());
            return null;
        }
    }

    /**
     * Toggles the node profile's logging assignment on the profile menu's
     * check icon (WITHOUT changing the selection) and auto-applies the new
     * effective profile: a running node is reconfigured live (no restart), a
     * stopped node keeps its previous configuration until its next start.
     *
     * @param profileName the profile the icon was clicked on (the default entry clears the assignment)
     */
    private void toggleAssignment(String profileName) {
        if (nodeProfileName == null || nodeProfileName.isBlank()) {
            return;
        }
        // The appearance module's toggle logic (AppearancePanel.toggleAssignment):
        // map the click to the new assignment value and no-op ONLY when that
        // value equals the current assignment. The default entry is the FALLBACK:
        // clicking its icon DELETES the current assignment (the node falls back
        // to the built-in default); clicking it while the built-in default is
        // already in effect is a no-op. A named profile toggles between assigned
        // and cleared.
        String current = currentAssignmentName();
        String newValue;
        if (isDefaultEntry(profileName)) {
            if (current == null) {
                return; // already the built-in default — nothing to delete
            }
            newValue = null; // the default entry's click deletes the assignment
        } else {
            newValue = profileName.equals(current) ? null : profileName;
        }
        try {
            LoggingAssignmentStore store = new LoggingAssignmentStore();
            store.setAssignmentForModule(nodeProfileName, ModuleIds.NODE, newValue);
            if (newValue == null) {
                LOGGER.info("Logging assignment removed for node profile '{}' - the node runs with the "
                        + "built-in default profile", nodeProfileName);
            } else {
                LOGGER.info("Logging profile '{}' assigned to node profile '{}'", profileName, nodeProfileName);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to persist the logging assignment for node profile '{}': {}",
                    nodeProfileName, e.getMessage());
            JOptionPane.showMessageDialog(this,
                    "Failed to save the logging assignment for node profile '" + nodeProfileName + "': " + e.getMessage());
            return;
        }
        // Auto-apply: a running node is reconfigured live (no restart); a
        // stopped node is only normalized to stopped (its next start uses the
        // new effective profile).
        if (applyAction != null) {
            applyAction.run();
        }
        // The applied baseline follows the new effective profile: a new
        // assignment means the node runs the newly assigned profile, so drop
        // any runtime Apply baseline and re-read it, then re-derive the
        // four-state row coloring.
        runtimeAppliedValues = null;
        runtimeAppliedProfileName = null;
        refreshAppliedMarker();
        reevaluateRowStates();
        updateProfileComboCollapsedStyle();
        getProfileCombo().revalidate();
        getProfileCombo().repaint();
    }

    /**
     * Wires the profile menu's check-icon click handling onto the popup's
     * list: a click inside the left icon zone toggles the per-node logging
     * assignment of the clicked row WITHOUT changing the profile selection
     * (the press over the icon is CONSUMED, so the basic list UI never
     * selects the row and the popup stays open), and a click on the row's
     * name keeps the core's normal selection behavior. The hook wraps the
     * list's UI-installed mouse listener: an icon-zone press toggles the
     * assignment and swallows the press; any other press is delegated to
     * the original handler unchanged.
     * <p>
     * The handler must live on the popup list, NOT on the cell: the cell
     * renderer is one shared component for every row (a
     * {@code DefaultListCellRenderer} returns its own label), so a per-cell
     * listener would accumulate a new instance on every render and could
     * not tell which row was clicked.
     * </p>
     * <p>
     * The L&F's UI delegate recreates the popup on a runtime
     * Look-and-Feel change, so this is invoked on every popup show (and
     * once from the constructor) and is a no-op while the bound list is
     * unchanged. Package-private so the tests can bind it without showing
     * the popup (headless).
     * </p>
     *
     * @param combo the profile combo whose popup list carries the check icons
     */
    void bindAssignmentIconClickHandler(JComboBox<String> combo) {
        JList<?> list = popupList(combo);
        if (list == null) {
            LOGGER.warn("Could not reach the profile menu's popup list (L&F: {}) - "
                    + "the assignment check icon is display-only for node profile '{}'",
                    combo.getUI().getClass().getSimpleName(), nodeProfileName);
            return;
        }
        if (list == boundAssignmentIconClickList) {
            return; // the popup survived (no L&F change) — already bound
        }
        // The L&F recreates the popup (and its list) on a Look-and-Feel change, so a
        // previously bound list is already gone — nothing to tear down. Wrap the NEW
        // list's original (UI-installed) mouse listener exactly once: a press over a
        // row's check icon toggles the per-node assignment of that row and CONSUMES
        // the press (the basic list UI never selects the row and the popup never
        // closes), while every other press is delegated to the original handler
        // unchanged (the core's normal row selection). The hook must live on the list,
        // not the cell: the cell renderer is one shared component for every row.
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
                // selection, no popup close. toggleAssignment persists the assignment,
                // auto-applies it (a running node reconfigures live) and re-derives the
                // four-state row coloring; repaint shows the toggled check in place.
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
        // Hand cursor over the icon zone, default over the row's name (the same
        // affordance the configuration panel's per-row reveal eye uses), and the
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
    }

    /**
     * The index of the profile menu row the point of the given event falls in, when
     * that point is over the row's left icon zone (the assignment check icon), else
     * -1. A point past the icon zone (the row's name) keeps the core's normal
     * selection behavior. This is the panel's original icon-zone check (a valid
     * {@code locationToIndex} row within the icon width of the list's left inset).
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
        return e.getX() - list.getInsets().left > NodeAssignmentCellRenderer.ICON_ZONE_WIDTH
                ? -1 : index;
    }

    /**
     * Whether the point of the given event is over the left icon zone of the
     * COLLAPSED profile combo (the assignment check icon painted on the selected
     * profile's row) — the same 20 px zone the popup rows use
     * ({@link #assignmentIconRowIndex}). A point past the icon zone keeps the
     * combo's normal open-dropdown behavior.
     *
     * @param combo the collapsed profile combo
     * @param e     the mouse event (its x position in the combo)
     * @return true when the point is over the combo's left icon zone
     */
    private static boolean isOverCollapsedIconZone(JComboBox<?> combo, MouseEvent e) {
        int x = e.getX() - combo.getInsets().left;
        return x >= 0 && x <= NodeAssignmentCellRenderer.ICON_ZONE_WIDTH;
    }

    /**
     * Makes the assignment check icon on the COLLAPSED profile combo clickable: a
     * press over the left icon zone toggles the selected profile's assignment
     * (check on / off) WITHOUT opening the dropdown, while any other press keeps
     * the combo's normal open-dropdown behavior. Mirrors the popup's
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
        // Hand cursor over the icon zone, default elsewhere (the same affordance as
        // the popup rows and the configuration panel's per-row reveal eye), and the
        // assignment tooltip on the icon zone (the collapsed combo's own tooltip —
        // the shared cell tooltip is only a fallback the L&F does not reliably show).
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
                    ? "The built-in default is in use; no logging profile is explicitly assigned."
                    : "Click to clear this node profile's logging assignment and use the built-in defaults.";
        }
        return isAssignedProfile(name)
                ? "Assigned to this node profile. Click to remove the assignment; a running node immediately "
                + "uses the built-in default logging settings."
                : "Click to assign this logging profile to this node profile. A running node uses the "
                + "updated effective logging settings immediately.";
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
     * The profile menu's popup list — the component the check icons are
     * painted on. The list is owned by the L&F's UI delegate (the
     * {@code ComboPopup} the {@code BasicComboBoxUI} creates in its
     * {@code installUI}) and has no direct public access, so this reaches
     * it through the UI delegate's accessible children (child 0 is the
     * popup) — the same route the JDK's own {@code JComboBox} accessible
     * context uses.
     *
     * @param combo the profile combo
     * @return the popup's list, or null when the L&F does not expose a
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
     * The node tab's profile menu cell: an assignment check per profile
     * (green check = assigned, gray circle = not assigned) followed by the
     * profile name (with the core's dirty star). Text color independently
     * marks the runtime-applied profile (green) and the selected editor profile
     * (blue). The status colors stay visible even while highlighted; only the
     * background follows the selection state.
     * (The icon-zone click itself is handled on the popup's list — see
     * {@link #bindAssignmentIconClickHandler} — because this renderer is a
     * single shared component for every row.)
     */
    private final class NodeAssignmentCellRenderer extends DefaultListCellRenderer {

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
            // The virtual (default) entry is rendered italic (the appearance
            // panel's (default) convention) — it marks the L0 built-in baseline
            // / the "no assignment" state. The shared {@link #profileEntryStyle(String)}
            // mapping (the collapsed selector's cue font uses the same hook);
            // the list's font is the stable base so the shared renderer never
            // leaks an italic font onto other rows.
            Font baseFont = list.getFont();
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

    @Override
    protected boolean isAppliedProfile(String name) {
        if (runtimeAppliedProfileName == null) {
            if (nodeProfileName != null && !nodeProfileName.isBlank()) {
                return isAssignedProfile(name);
            }
            return super.isAppliedProfile(name);
        }
        return isDefaultEntry(name)
                ? isDefaultEntry(runtimeAppliedProfileName)
                : runtimeAppliedProfileName.equals(name);
    }

    private static JComponent buildLinkControl(Consumer<String> onLinkAction, Supplier<String> linkedProfileSupplier) {
        JCheckBox check = new JCheckBox("Link to Node:");
        JComboBox<String> combo = new JComboBox<>();
        combo.addItem("");
        if (linkedProfileSupplier != null) {
            String last = linkedProfileSupplier.get();
            if (last != null && !last.isEmpty()) {
                combo.addItem(last);
                combo.setSelectedItem(last);
            }
        }
        check.addActionListener(e -> combo.setEnabled(check.isSelected()));
        combo.addActionListener(e -> {
            String sel = (String) combo.getSelectedItem();
            if (sel != null && !sel.isEmpty() && onLinkAction != null) {
                onLinkAction.accept(sel);
            }
        });
        JPanel strip = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        strip.setOpaque(false);
        strip.add(check);
        strip.add(combo);
        return strip;
    }
}
