package application.module.node.gui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

import javax.swing.AbstractButton;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;

import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.ResponsiveToolbarScrollPane;
import application.utils.gui.SearchMatchPanel;
import application.utils.logging.ConsoleColorScheme;
import application.utils.logging.LogScope;
import application.utils.logging.event.CompositeFilter;
import application.utils.logging.event.LevelFilter;
import application.utils.logging.event.LogFilter;
import application.utils.logging.event.LogLevel;
import application.utils.logging.event.LogLevelColors;
import application.utils.logging.event.ProfileFilter;

/**
 * Filter toolbar for the SystemConsole panel.
 * <p>
 * Provides interactive controls to filter log events displayed in the aggregated
 * console: level checkboxes, a grouped profile/System selector, and text search.
 * When any control changes, all active filters are combined into a single
 * {@link CompositeFilter} (AND logic) and delivered to the registered callback.
 * </p>
 * <p>
 * <h3>UI Layout (horizontal toolbar)</h3>
 * <pre>
 * [Level: ☑TRACE ☑DEBUG ☑INFO ☑WARN ☑ERROR] | Profile: [all ▼] | Module: [...] | Search: [...] [X]
 * </pre>
 * </p>
 * <p>
 * <h3>Thread Safety</h3>
 * All mutations must occur on the Swing EDT.
 * </p>
 *
 * @see SystemConsoleSubscriber
 * @see CompositeFilter
 */
public final class ConsoleFilterHeader extends JPanel {

    /** Callback invoked whenever the combined filter expression changes */
    public interface FilterChangeListener {
        /**
         * @param combinedFilter the new combined filter (null = accept all)
         */
        void onFilterChanged(LogFilter combinedFilter);
    }

    private JCheckBox cbTrace;
    private JCheckBox cbDebug;
    private JCheckBox cbInfo;
    private JCheckBox cbWarn;
    private JCheckBox cbError;

    private JButton profilesButton;
    private JPopupMenu profileMenu;
    private JCheckBox selectAllBox;
    /**
     * The always-present toggle for the "System" log — the global / bootstrap
     * lines that carry no {@code (module, profile)} scope (rendered as
     * {@code <system>}). Independent of the per-profile checkboxes.
     */
    private JCheckBox systemBox;
    /** Qualified {@code module.profile} name -> its checkbox. */
    private final Map<String, JCheckBox> profileItems = new LinkedHashMap<>();
    /**
     * When (in {@link System#currentTimeMillis()}) the profile menu last transitioned
     * from visible to hidden, in milliseconds; {@code -1} if it has never been hidden.
     * A press on the "Profiles" button dismisses an already-open menu <i>before</i> the
     * button's action fires (the window activation hides the popup first), so this
     * timestamp lets the action tell "this click just closed the open menu" (keep it
     * closed) apart from "the menu was already closed" (open it) without a
     * dismiss-then-reshow flicker. EDT-only.
     */
    private long profileMenuHiddenAtMs = -1L;
    /**
     * Maximum gap (ms) between the menu becoming hidden and the Profiles action firing
     * for the action to treat the click as "close" rather than "open". A normal click
     * releases well within this window; a stale timestamp (the menu closed earlier by an
     * outside click) is older than this and is therefore treated as "open".
     */
    private static final long REOPEN_GUARD_MS = 500L;

    /**
     * Left indentation (px) applied to the per-profile rows so that the module
     * name sits at the profile checkbox column and the two-level hierarchy
     * (module → profile) is visible.
     */
    private static final int PROFILE_INDENT_PX = 16;
    /**
     * Unified search box (field, match counter, chevron buttons) — shared
     * with the node configuration panel's search. The header only wires its
     * own listeners and delegates the public search API to the component.
     */
    private SearchMatchPanel searchPanel;
    /**
     * Fired (on the EDT) when the user presses Enter in the search field.
     * Convention (implemented by the owning console panel): the first Enter
     * after a query change scrolls to the active (first) match, each further
     * Enter advances to the next match.
     */
    private Runnable searchEnterListener;

    /** Whether the Profile section is part of this header (node console: false) */
    private final boolean showProfile;

    /**
     * Whether the Level section (TRACE..ERROR checkboxes) is part of this
     * header. Consoles whose source stream carries no real log levels hide it:
     * a level filter over fabricated levels would be misleading.
     */
    private final boolean showLevel;

    /**
     * The color scheme that tints each per-profile row in the grouped selector so
     * the dropdown matches the profile body colors in the aggregated System
     * Console. Defaults to {@link ConsoleColorScheme#getDefault()} — the same
     * singleton the {@link SystemConsoleSubscriber} renders with — so the two
     * always agree. A {@code null} scheme leaves rows in the default foreground.
     */
    private final ConsoleColorScheme profileColorScheme;

    private final Consumer<LogFilter> callback;
    private volatile LogFilter currentFilter = null;

    /**
     * Fired (on the EDT) with the current search text after EVERY keystroke.
     * The search is a live "find in console" highlight — it does NOT filter.
     */
    private Consumer<String> searchTextListener;
    /**
     * Fired (on the EDT) for chevron navigation:
     * {@code true} = next match, {@code false} = previous match.
     */
    private Consumer<Boolean> searchNavigationListener;
    /**
     * Fingerprint of the last delivered control state (see {@link #currentStateKey()}).
     * Makes {@link #rebuildFilter()} idempotent: an unchanged state re-fires no callback.
     * EDT-only.
     */
    private volatile String lastStateKey = null;

    /** The titled sections of this header (for re-unifying heights when a section is added). */
    private List<JComponent> titledBoxes = new ArrayList<>();

    // ── Constructor ───────────────────────────────────────────────────────

    /**
     * Creates a filter header toolbar with all sections (Level, Profile,
     * Module, Search).
     *
     * @param callback receiver for combined filter changes (may be null)
     */
    public ConsoleFilterHeader(Consumer<LogFilter> callback) {
        this(callback, true, true);
    }

    /**
     * Creates a filter header toolbar with selective sections.
     * <p>
     * The initial filter expression is built eagerly, so
     * {@link #getCurrentFilter()} is non-null right after construction
     * (whenever any section produces a filter).
     * </p>
     *
     * @param callback   receiver for combined filter changes (may be null)
     * @param showProfile whether the Profile section should be shown
     * @param showModule  whether the Module section should be shown
     */
    public ConsoleFilterHeader(Consumer<LogFilter> callback, boolean showProfile, boolean showModule) {
        this(callback, showProfile, showModule, true, ConsoleColorScheme.getDefault());
    }

    /**
     * Creates a filter header toolbar with selective sections.
     *
     * @param callback   receiver for combined filter changes (may be null)
     * @param showProfile whether the Profile section should be shown
     * @param showModule  whether the Module section should be shown
     * @param showLevel   whether the Level (TRACE..ERROR) section should be shown
     */
    public ConsoleFilterHeader(Consumer<LogFilter> callback, boolean showProfile, boolean showModule,
                               boolean showLevel) {
        this(callback, showProfile, showModule, showLevel, ConsoleColorScheme.getDefault());
    }

    /**
     * Creates a filter header toolbar with selective sections and an explicit
     * profile color scheme.
     * <p>
     * The initial filter expression is built eagerly, so
     * {@link #getCurrentFilter()} is non-null right after construction
     * (whenever any section produces a filter).
     * </p>
     *
     * @param callback           receiver for combined filter changes (may be null)
     * @param showProfile        whether the Profile section should be shown
     * @param showModule         whether the Module section should be shown
     * @param showLevel          whether the Level (TRACE..ERROR) section should
     *                           be shown (false = the header never builds a
     *                           level filter, for streams without real levels)
     * @param profileColorScheme color scheme for tinting the per-profile selector
     *                           rows (null = default foreground; typically
     *                           {@link ConsoleColorScheme#getDefault()})
     */
    public ConsoleFilterHeader(Consumer<LogFilter> callback, boolean showProfile, boolean showModule,
                               boolean showLevel, ConsoleColorScheme profileColorScheme) {
        this.callback = callback;
        this.showProfile = showProfile;
        this.showLevel = showLevel;
        // showModule is accepted for source-compatibility with UnifiedConsolePanel;
        // the free-text module field was replaced by the grouped profile selector
        // (module filtering is inherent to the per-profile checkboxes), so it is
        // intentionally ignored.
        this.profileColorScheme = profileColorScheme;
        initUI();
        // Establish the initial filter from the default control state.
        rebuildFilter();
    }

    // ── UI Initialization ────────────────────────────────────────────────

    private void initUI() {
        setOpaque(false);
        setLayout(new BorderLayout(0, 0));

        JPanel mainPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        mainPanel.setOpaque(false);

        List<JComponent> titledBoxes = new ArrayList<>();
        if (showLevel) {
            CheckboxGroupPanel levelPanel = buildLevelPanel();
            addFilterSection(mainPanel, titledBoxes, levelPanel);
        }
        if (showProfile) {
            addFilterSection(mainPanel, titledBoxes, buildProfilePanel());
        }
        SearchMatchPanel searchMatchPanel = buildSearchPanel();
        addFilterSection(mainPanel, titledBoxes, searchMatchPanel);
        this.titledBoxes = titledBoxes;
        ConfigurationUtils.unifyTitledBoxHeights(titledBoxes.toArray(new JComponent[0]));

        // Wrap in the same responsive toolbar scroll pane the button rows use:
        // when the window is narrowed, a horizontal scrollbar appears and the
        // row height adjusts dynamically (no content overlap, no wrapping).
        // The thin 4px empty border lives on the WRAPPER (not on the search
        // box): it clears the row above and the possibly appearing horizontal
        // scrollbar below. Inner top/bottom insets are 0 so the wrapper's
        // border alone defines the vertical spacing.
        JScrollPane filterScroll = new ResponsiveToolbarScrollPane(mainPanel, new Insets(0, 10, 0, 5), false);
        filterScroll.setBorder(new EmptyBorder(4, 0, 4, 0));
        add(filterScroll, BorderLayout.CENTER);
    }

    private static void addFilterSection(JPanel row, List<JComponent> titledBoxes, JComponent section) {
        if (row.getComponentCount() > 0) {
            row.add(Box.createHorizontalStrut(4));
        }
        row.add(section);
        titledBoxes.add(section);
    }

    private CheckboxGroupPanel buildLevelPanel() {
        // Shared titled checkbox-group box (like the node configuration's
        // "Show values" box): unchecking a level rebuilds the combined filter.
        CheckboxGroupPanel panel = new CheckboxGroupPanel("Show levels");
        panel.setChangeListener(button -> rebuildFilter());

        cbTrace = addLevelCheckbox(panel, "TRACE", LogLevel.TRACE);
        cbDebug = addLevelCheckbox(panel, "DEBUG", LogLevel.DEBUG);
        cbInfo  = addLevelCheckbox(panel, "INFO", LogLevel.INFO);
        cbWarn  = addLevelCheckbox(panel, "WARN", LogLevel.WARN);
        cbError = addLevelCheckbox(panel, "ERROR", LogLevel.ERROR);

        // Default: all levels visible; unchecking a level hides messages
        // of that level.
        cbTrace.setSelected(true);
        cbDebug.setSelected(true);
        cbInfo.setSelected(true);
        cbWarn.setSelected(true);
        cbError.setSelected(true);

        return panel;
    }

    private JCheckBox addLevelCheckbox(CheckboxGroupPanel panel, String text, LogLevel level) {
        // Tint the checkbox with its level color (INFO keeps the default text
        // color, because LogLevelColors.INFO is null).
        JCheckBox cb = panel.addCheckbox(text, LogLevelColors.colorFor(level), true);
        cb.putClientProperty("LogLevel", level);
        return cb;
    }

    private JPanel buildProfilePanel() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        panel.setOpaque(false);
        panel.setBorder(new TitledBorder("Show profiles"));

        profilesButton = new JButton("Profiles");
        profilesButton.setToolTipText("Show/hide log lines by module and profile");
        profilesButton.addActionListener(e -> {
            // A press on the button dismisses an already-open menu before this action
            // fires (the window activation hides the popup first), so by the time the
            // action runs the menu is already hidden. If it was hidden very recently,
            // this click is the one that closed it, so keep it closed; otherwise the
            // menu was already closed, so open it. This yields a clean toggle with no
            // dismiss-then-reshow flicker.
            long hiddenAt = profileMenuHiddenAtMs;
            if (hiddenAt >= 0L && System.currentTimeMillis() - hiddenAt < REOPEN_GUARD_MS) {
                profileMenuHiddenAtMs = -1L;
                return;
            }
            showProfileMenu();
        });
        panel.add(profilesButton);
        return panel;
    }

    /**
     * Populates the grouped profile selector with the given
     * {@code (module, profile)} scopes.
     * <p>
     * The dropdown is arranged by module; each profile appears as a checkbox
     * under its module. Check states for previously known scopes are preserved;
     * newly appearing scopes default to <i>visible</i>. Must be called on the
     * Swing EDT. No-op when this header has no Profile section.
     * </p>
     *
     * @param scopes the known scopes (may be null or empty)
     */
    public void setProfileScopes(Collection<LogScope> scopes) {
        if (profilesButton == null) {
            return;
        }
        // Remember current check states so they survive the menu rebuild.
        Map<String, Boolean> previous = new HashMap<>();
        for (Map.Entry<String, JCheckBox> entry : profileItems.entrySet()) {
            previous.put(entry.getKey(), entry.getValue().isSelected());
        }

        // Group by module (module names sorted; profiles sorted within a module).
        Map<String, List<LogScope>> byModule = new TreeMap<>();
        if (scopes != null) {
            for (LogScope scope : scopes) {
                if (scope != null) {
                    byModule.computeIfAbsent(scope.module(), k -> new ArrayList<>()).add(scope);
                }
            }
        }
        for (List<LogScope> list : byModule.values()) {
            list.sort(Comparator.comparing(LogScope::submodule, Comparator.nullsFirst(Comparator.naturalOrder()))
                    .thenComparing(LogScope::profile));
        }

        if (profileMenu == null) {
            // Override hide() (the method the popup's click-away dismissal invokes) to
            // record when the menu is dismissed, so the Profiles button can tell "this
            // click closed the open menu" (keep it closed) apart from "the menu was
            // already closed" (open it). A plain ComponentListener is not reliable here:
            // a popup's isShowing() state changes without a component-visibility change.
            profileMenu = new JPopupMenu() {
                @Override
                public void hide() {
                    super.hide();
                    profileMenuHiddenAtMs = System.currentTimeMillis();
                }
            };
        }
        profileMenu.removeAll();
        profileItems.clear();

        boolean previousSystem = systemBox == null || systemBox.isSelected();

        // The popup holds a single panel of real JCheckBoxes (not
        // JCheckBoxMenuItems). A JCheckBoxMenuItem collapses the shared
        // MenuSelectionManager selection on click, which hides the popup and
        // forces a hide/show cycle (a visible flicker). A plain JCheckBox inside
        // a popup panel does not participate in that selection, so toggling it
        // NEVER hides the popup. The popup still closes on an outside click
        // (the JPopupMenu default), which is the desired behavior.
        JComponent content = buildProfileContent(byModule, previous, previousSystem);
        profileMenu.add(content);

        syncSelectAllBox();
        rebuildFilter();
    }

    /**
     * Builds the panel of profile checkboxes that the grouped profile popup
     * displays.
     * <p>
     * Layout (top to bottom): a "Select all" checkbox, a separator, the
     * always-present "System" toggle, then each module as a bold header with its
     * profiles indented underneath. A horizontal separator is drawn before every
     * module block, so it sits under the "System" toggle (for the first module)
     * and separates one module from the next (for the rest), grouping the rows.
     * Every checkbox triggers the shared
     * {@link #rebuildFilter()} after its change, and each profile row is tinted
     * with the same per-profile color the System Console renders the body with
     * (identical {@code resolveEventColor} call on the shared scheme), so the
     * dropdown matches the console.
     * </p>
     *
     * @param byModule       the scopes grouped by module (module names sorted,
     *                       profiles sorted within a module)
     * @param previous       previous check states by qualified name (preserved
     *                       across rebuilds); unknown scopes default to visible
     * @param previousSystem previous state of the System toggle
     * @return the content panel to add to the popup
     */
    private JComponent buildProfileContent(Map<String, List<LogScope>> byModule,
                                           Map<String, Boolean> previous,
                                           boolean previousSystem) {
        Box content = Box.createVerticalBox();
        content.setOpaque(false);
        content.setBorder(new EmptyBorder(6, 10, 6, 10));

        selectAllBox = new JCheckBox("Select all", true);
        selectAllBox.addActionListener(e -> {
            boolean v = selectAllBox.isSelected();
            if (systemBox != null) {
                systemBox.setSelected(v);
            }
            for (JCheckBox box : profileItems.values()) {
                box.setSelected(v);
            }
            rebuildFilter();
        });
        content.add(selectAllBox);

        addSeparator(content);

        // The always-present "System" scope toggles the global / bootstrap lines
        // (the ones rendered as <system>). It sits at the checkbox column (no
        // indent), ahead of the per-module groups.
        systemBox = new JCheckBox("System", previousSystem);
        systemBox.setToolTipText("Show/hide system (global, no-profile) log lines");
        systemBox.addActionListener(e -> {
            syncSelectAllBox();
            rebuildFilter();
        });
        content.add(systemBox);

        for (Map.Entry<String, List<LogScope>> module : byModule.entrySet()) {
            // A separator before every module block: under the "System" toggle for
            // the first module, and between one module and the next for the rest.
            addSeparator(content);
            // Bold module-name header, sitting in the checkbox column; the
            // profile rows are indented underneath it (module -> profile).
            JLabel header = new JLabel(module.getKey());
            header.setFont(header.getFont().deriveFont(Font.BOLD));
            header.setBorder(new EmptyBorder(6, 0, 2, 0));
            content.add(header);
            String previousSubmodule = null;
            for (LogScope scope : module.getValue()) {
                String submodule = scope.submodule();
                if (submodule != null && !submodule.equals(previousSubmodule)) {
                    JLabel subheading = new JLabel(submodule.equals(application.utils.config.ModuleIds.MARIADB)
                            ? "MariaDB" : submodule);
                    subheading.setFont(subheading.getFont().deriveFont(Font.BOLD));
                    subheading.setBorder(new EmptyBorder(2, PROFILE_INDENT_PX, 2, 0));
                    content.add(subheading);
                    previousSubmodule = submodule;
                }
                String qualified = scope.qualifiedName();
                boolean selected = previous.containsKey(qualified) ? previous.get(qualified) : true;
                JCheckBox box = new JCheckBox(scope.profile(), selected);
                // Indent the profile rows so the module name sits at the
                // checkbox column (visible module -> profile hierarchy).
                box.setBorder(new EmptyBorder(0, PROFILE_INDENT_PX * (submodule != null ? 2 : 1), 0, 0));
                // Tint the row with the SAME per-profile color the System Console
                // renders the body with (identical resolveEventColor call on the
                // shared scheme), so the dropdown matches the console.
                if (profileColorScheme != null) {
                    box.setForeground(profileColorScheme.resolveEventColor(
                            scope.qualifiedName(), scope.profile()));
                }
                box.addActionListener(e -> {
                    syncSelectAllBox();
                    rebuildFilter();
                });
                content.add(box);
                profileItems.put(qualified, box);
            }
        }
        return content;
    }

    /**
     * Appends a horizontal separator, padded by 6px struts above and below, to the
     * given vertical box. Used to group the profile popup's sections ("Select
     * all" / "System" / each module block).
     *
     * @param content the vertical box to append the separator to
     */
    private void addSeparator(Box content) {
        content.add(Box.createVerticalStrut(6));
        content.add(new JSeparator(JSeparator.HORIZONTAL));
        content.add(Box.createVerticalStrut(6));
    }

    /**
     * Keeps the "Select all" checkbox in sync with the System toggle and the
     * per-profile checkboxes (checked only while everything is visible).
     */
    private void syncSelectAllBox() {
        if (selectAllBox == null) {
            return;
        }
        boolean all = isSystemVisible();
        for (JCheckBox item : profileItems.values()) {
            if (!item.isSelected()) {
                all = false;
                break;
            }
        }
        selectAllBox.setSelected(all);
    }

    /**
     * Opens the grouped profile menu (or an empty hint when the selector has
     * not been populated yet). The always-present "System" toggle keeps the
     * menu non-empty once {@link #setProfileScopes(Collection)} has run.
     */
    private void showProfileMenu() {
        if (profileMenu == null || (profileItems.isEmpty() && systemBox == null)) {
            JPopupMenu empty = new JPopupMenu();
            JMenuItem none = new JMenuItem("No profiles detected");
            none.setEnabled(false);
            empty.add(none);
            empty.show(profilesButton, 0, profilesButton.getHeight());
            return;
        }
        profileMenu.show(profilesButton, 0, profilesButton.getHeight());
    }

    /**
     * @return the set of currently visible (checked) qualified
     *         {@code module.profile} names (possibly empty, never null)
     */
    public Set<String> getVisibleProfiles() {
        Set<String> visible = new HashSet<>();
        for (Map.Entry<String, JCheckBox> entry : profileItems.entrySet()) {
            if (entry.getValue().isSelected()) {
                visible.add(entry.getKey());
            }
        }
        return visible;
    }

    /**
     * Sets which profiles are visible by qualified {@code module.profile} name.
     * Names not present in the current scope set are ignored.
     *
     * @param qualifiedNames the qualified names to make visible (null = none)
     */
    public void setVisibleProfiles(Collection<String> qualifiedNames) {
        if (profilesButton == null) {
            return;
        }
        Set<String> wanted = new HashSet<>(qualifiedNames != null ? qualifiedNames : List.of());
        for (Map.Entry<String, JCheckBox> entry : profileItems.entrySet()) {
            entry.getValue().setSelected(wanted.contains(entry.getKey()));
        }
        syncSelectAllBox();
        rebuildFilter();
    }

    /**
     * @return {@code true} while the "System" scope (the global / bootstrap
     *         lines rendered as {@code <system>}) is visible. Always {@code true}
     *         before the selector is populated.
     */
    public boolean isSystemVisible() {
        return systemBox == null || systemBox.isSelected();
    }

    /**
     * Shows or hides the "System" scope (the global / bootstrap lines rendered
     * as {@code <system>}). No-op when the selector is not populated yet.
     *
     * @param visible whether system lines should be visible
     */
    public void setSystemVisible(boolean visible) {
        if (systemBox != null) {
            systemBox.setSelected(visible);
            syncSelectAllBox();
            rebuildFilter();
        }
    }

    private SearchMatchPanel buildSearchPanel() {
        // Unified search box shared with the node configuration panel: a
        // compact, left-aligned "Search" titled box (16-column field, match
        // counter, chevron buttons). The header is only a listener forwarder
        // and a delegator of the public search API.
        searchPanel = new SearchMatchPanel("Text to find in the console (live highlighting)");
        searchPanel.setSearchTextListener(text -> fireSearchTextChanged());
        searchPanel.setSearchNavigationListener(this::fireSearchNavigation);
        searchPanel.setEnterListener(this::fireSearchEnter);
        return searchPanel;
    }

    /**
     * Adds a host-specific action button to the end of the toolbar row, in the
     * same titled-box visual language as the level / profile / search sections.
     * <p>
     * This is the extension point for console-specific controls that do not
     * belong to the shared filter sections (e.g. the MariaDB console's
     * "tail the daemon log" action): the button participates in the header's
     * titled-box height unification, so the row stays visually consistent.
     * Must be called on the Swing EDT, before the header is first shown.
     * </p>
     *
     * @param sectionTitle the titled-box title (e.g. "Log file")
     * @param buttonLabel  the button text (e.g. "Tail")
     * @param tooltip      the button tooltip (a one-line honest description)
     * @param action       the action to run when the button is pressed (never null)
     * @return the created button (for styling or test assertions)
     */
    public JButton addActionButton(String sectionTitle, String buttonLabel, String tooltip, Runnable action) {
        if (action == null) {
            throw new NullPointerException("action must not be null");
        }
        JPanel section = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        section.setOpaque(false);
        section.setBorder(new TitledBorder(sectionTitle));
        JButton button = new JButton(buttonLabel);
        button.setToolTipText(tooltip);
        button.addActionListener(e -> action.run());
        section.add(button);

        // Find the toolbar row (the FlowLayout panel inside the header's
        // responsive scroll pane) and append the section there, keeping the
        // strut/section alternation the constructor established.
        JPanel mainPanel = null;
        for (Component child : getComponents()) {
            if (child instanceof JScrollPane scrollPane) {
                Component view = scrollPane.getViewport() == null ? null : scrollPane.getViewport().getView();
                if (view instanceof JPanel panel) {
                    if (panel.getLayout() instanceof FlowLayout) {
                        mainPanel = panel;
                        break;
                    }
                    // ResponsiveToolbarScrollPane wraps the row in a transparent
                    // BorderLayout wrapper: the FlowLayout row is its CENTER child.
                    if (panel.getComponentCount() > 0
                            && panel.getComponent(0) instanceof JPanel inner
                            && inner.getLayout() instanceof FlowLayout) {
                        mainPanel = inner;
                        break;
                    }
                }
            }
            if (child instanceof JPanel panel && panel.getLayout() instanceof FlowLayout) {
                mainPanel = panel;
                break;
            }
        }
        if (mainPanel == null) {
            throw new IllegalStateException("The header's toolbar row is not available yet");
        }
        if (mainPanel.getComponentCount() > 0) {
            mainPanel.add(Box.createHorizontalStrut(4));
        }
        mainPanel.add(section);
        titledBoxes.add(section);
        ConfigurationUtils.unifyTitledBoxHeights(titledBoxes.toArray(new JComponent[0]));
        mainPanel.revalidate();
        mainPanel.repaint();
        return button;
    }

    // ── Filter Building ──────────────────────────────────────────────────

    /**
     * Rebuilds the combined {@link LogFilter} from all active control states
     * and invokes the callback.
     * <p>
     * Must be called on the Swing EDT.
     */
    public void rebuildFilter() {
        // Idempotency (v4 P2.2): if the control state is unchanged, nothing was
        // delivered differently — skip building and skip the callback.
        String stateKey = currentStateKey();
        if (stateKey.equals(lastStateKey)) {
            return;
        }

        List<LogFilter> filters = new ArrayList<>();

        // Level filter
        LogFilter levelFilter = buildLevelFilter();
        if (levelFilter != null) {
            filters.add(levelFilter);
        }

        // Profile filter
        LogFilter profileFilter = buildProfileFilter();
        if (profileFilter != null) {
            filters.add(profileFilter);
        }

        // NOTE: the search field is a live "find in console" highlight, not a
        // filter — it is delivered via the search text listener instead.

        LogFilter combined;
        if (filters.isEmpty()) {
            combined = null;
        } else if (filters.size() == 1) {
            combined = filters.get(0);
        } else {
            combined = CompositeFilter.and(filters.toArray(new LogFilter[0]));
        }

        lastStateKey = stateKey;
        currentFilter = combined;

        if (callback != null) {
            callback.accept(combined);
        }
    }

    /**
     * Canonical fingerprint of the current control state (levels, profile,
     * module). Used by {@link #rebuildFilter()} to
     * detect no-op rebuilds without relying on {@code LogFilter} identity.
     */
    private String currentStateKey() {
        return getSelectedLevels() + "|" + getVisibleProfiles() + "|" + isSystemVisible() + "|";
    }

    /** Number of level checkboxes shown in the header (TRACE..ERROR) */
    private static final int SELECTABLE_LEVEL_COUNT = 5;

    private LogFilter buildLevelFilter() {
        // No level section (a stream without real levels): never build a level
        // filter — blocking or selecting on fabricated levels would be dishonest.
        if (!showLevel || cbTrace == null) {
            return null;
        }
        Set<LogLevel> selectedLevels = new HashSet<>();
        for (AbstractButton btn : new AbstractButton[]{cbTrace, cbDebug, cbInfo, cbWarn, cbError}) {
            if (btn.isSelected()) {
                LogLevel level = (LogLevel) btn.getClientProperty("LogLevel");
                if (level != null) {
                    selectedLevels.add(level);
                }
            }
        }

        if (selectedLevels.isEmpty()) {
            // Nothing selected = block all
            return e -> false;
        }
        if (selectedLevels.size() == SELECTABLE_LEVEL_COUNT) {
            // All selectable levels are visible = no filter needed
            return null;
        }

        // Any subset (including 4 of 5) must produce a filter so that the
        // unselected level(s) are actually excluded.
        return LevelFilter.including(selectedLevels.toArray(new LogLevel[0]));
    }

    private LogFilter buildProfileFilter() {
        boolean systemVisible = isSystemVisible();

        // No profiles are known yet: only the System toggle can filter.
        if (profileItems.isEmpty()) {
            return systemVisible ? null : ProfileFilter.excludingNullProfile();
        }

        Set<String> checked = getVisibleProfiles();
        Set<String> known = new HashSet<>(profileItems.keySet());
        boolean allProfilesVisible = checked.containsAll(known);

        // Everything (all profiles + system) is visible: no profile filter.
        if (allProfilesVisible && systemVisible) {
            return null;
        }

        // Otherwise decide per line: system lines follow the System toggle,
        // profile lines follow the checked set (a full check = all pass).
        return event -> {
            if (event == null) {
                return false;
            }
            String profile = event.getProfileName();
            if (profile == null) {
                return systemVisible; // system / bootstrap line
            }
            if (allProfilesVisible) {
                return true;
            }
            LogScope scope = event.getScope();
            return scope == null ? checked.contains(profile) : checked.contains(scope.qualifiedName());
        };
    }

    // ── Search (live highlight, not a filter) ─────────────────────────────

    /**
     * Registers a listener that is invoked with the current search text after
     * every change (each keystroke). The search does not filter the console;
     * the consumer is expected to highlight the matching text and provide
     * match navigation.
     *
     * @param listener callback (may be null to clear)
     */
    public void setSearchTextListener(Consumer<String> listener) {
        this.searchTextListener = listener;
    }

    /**
     * Registers a listener for chevron navigation:
     * {@code true} = next match, {@code false} = previous match.
     *
     * @param listener callback (may be null to clear)
     */
    public void setSearchNavigationListener(Consumer<Boolean> listener) {
        this.searchNavigationListener = listener;
    }

    /**
     * Registers a listener invoked when the user presses Enter in the search
     * field.
     *
     * @param listener callback (may be null to clear)
     */
    public void setSearchEnterListener(Runnable listener) {
        this.searchEnterListener = listener;
    }

    /**
     * Updates the match counter label shown next to the search field.
     * A non-empty text (e.g. {@code "1/23"}) makes the label visible;
     * a null or empty text hides it.
     * Must be called on the Swing EDT.
     *
     * @param text the indicator text (null or empty hides the label)
     */
    public void setSearchMatchIndicatorText(String text) {
        if (searchPanel != null) {
            searchPanel.setMatchIndicatorText(text);
        }
    }

    /** @return the current match indicator text (empty while the label is hidden) */
    public String getSearchMatchIndicatorText() {
        return searchPanel == null ? "" : searchPanel.getMatchIndicatorText();
    }

    /**
     * Shows or hides the search navigation chevron buttons (previous/next
     * match). They are only useful while the current search has at least one
     * match, so the owning console panel drives this from the match count.
     * Must be called on the Swing EDT.
     *
     * @param visible true while the search has matches
     */
    public void setSearchChevronsVisible(boolean visible) {
        if (searchPanel != null) {
            searchPanel.setChevronsVisible(visible);
        }
    }

    /** Fires the search text listener with the current field text. EDT-only. */
    private void fireSearchTextChanged() {
        if (searchTextListener != null) {
            searchTextListener.accept(getSearchText());
        }
    }

    /** Fires the search navigation listener (true = next, false = previous). EDT-only. */
    private void fireSearchNavigation(boolean next) {
        if (searchNavigationListener != null) {
            searchNavigationListener.accept(next);
        }
    }

    /** Fires the search Enter listener. EDT-only. */
    private void fireSearchEnter() {
        if (searchEnterListener != null) {
            searchEnterListener.run();
        }
    }

    // ── Legacy profile API (backward compatibility) ───────────────────────

    /**
     * Legacy convenience that treats each name as a bare node profile and maps
     * it to the {@code node} module scope.
     *
     * @param profiles bare profile names (may be null or empty)
     * @deprecated use {@link #setProfileScopes(Collection)} with real
     *             {@link LogScope} values so profiles are grouped by module
     */
    @Deprecated(since = "4.0")
    public void setProfiles(List<String> profiles) {
        List<LogScope> scopes = new ArrayList<>();
        if (profiles != null) {
            for (String name : profiles) {
                if (name != null && !name.isEmpty() && !"(all)".equalsIgnoreCase(name.trim())) {
                    scopes.add(LogScope.of("node", name.trim()));
                }
            }
        }
        setProfileScopes(scopes);
    }

    /**
     * Legacy convenience overload accepting varargs.
     *
     * @param profiles bare profile names (may be null or empty)
     * @deprecated use {@link #setProfileScopes(Collection)} with real
     *             {@link LogScope} values
     */
    @Deprecated(since = "4.0")
    public void setProfiles(String... profiles) {
        setProfiles(profiles != null ? List.of(profiles) : null);
    }

    // ── Public Accessors / Mutators ──────────────────────────────────────

    /** @return the current combined filter, or null if accepting all */
    public LogFilter getCurrentFilter() {
        return currentFilter;
    }

    /**
     * Resets all controls to their default state (accept all).
     * Must be called on EDT.
     */
    public void resetToDefaults() {
        if (cbTrace != null) {
            cbTrace.setSelected(true);
            cbDebug.setSelected(true);
            cbInfo.setSelected(true);
            cbWarn.setSelected(true);
            cbError.setSelected(true);
        }

        // Profiles: make every known profile and the System scope visible again.
        if (profilesButton != null) {
            if (systemBox != null) {
                systemBox.setSelected(true);
            }
            for (JCheckBox item : profileItems.values()) {
                item.setSelected(true);
            }
            syncSelectAllBox();
        }

        // Direct field access (no listener fire): resetToDefaults is a
        // programmatic reset, not a user keystroke.
        if (searchPanel != null) {
            searchPanel.getSearchField().setText("");
        }

        rebuildFilter();
    }

    /**
     * Returns the set of currently selected log levels.
     * Empty when the header has no level section.
     */
    public Set<LogLevel> getSelectedLevels() {
        Set<LogLevel> levels = new HashSet<>();
        for (AbstractButton btn : new AbstractButton[]{cbTrace, cbDebug, cbInfo, cbWarn, cbError}) {
            if (btn != null && btn.isSelected()) {
                LogLevel level = (LogLevel) btn.getClientProperty("LogLevel");
                if (level != null) {
                    levels.add(level);
                }
            }
        }
        return levels;
    }

    /**
     * Sets which log levels should be visible.
     * Pass an empty set to block all levels.
     */
    public void setSelectedLevels(Set<LogLevel> levels) {
        if (cbTrace == null) {
            // No level section (a stream without real levels): nothing to select —
            // stay callable so external callers (search reset, tests) cannot NPE.
            return;
        }
        cbTrace.setSelected(levels.contains(LogLevel.TRACE));
        cbDebug.setSelected(levels.contains(LogLevel.DEBUG));
        cbInfo.setSelected(levels.contains(LogLevel.INFO));
        cbWarn.setSelected(levels.contains(LogLevel.WARN));
        cbError.setSelected(levels.contains(LogLevel.ERROR));
        rebuildFilter();
    }

    /**
     * @return {@code "(all)"} while every known profile is visible (or none are
     *         known); otherwise a {@code k/n} summary. An empty string when this
     *         header has no Profile section.
     * @deprecated use {@link #getVisibleProfiles()}
     */
    @Deprecated(since = "4.0")
    public String getProfileText() {
        if (profilesButton == null) {
            return "";
        }
        int known = profileItems.size();
        int checked = getVisibleProfiles().size();
        if (known == 0 || checked == known) {
            return "(all)";
        }
        return checked + "/" + known;
    }

    /**
     * Selects "all profiles" (null/empty/"(all)") or only the named profile.
     *
     * @param name the profile to show, or null/empty/"(all)" for all
     * @deprecated use {@link #setVisibleProfiles(Collection)}
     */
    @Deprecated(since = "4.0")
    public void setProfileText(String name) {
        if (profilesButton == null) {
            return;
        }
        if (name == null || name.isEmpty() || "(all)".equalsIgnoreCase(name.trim())) {
            setVisibleProfiles(profileItems.keySet());
        } else {
            setVisibleProfiles(Set.of(name.trim()));
        }
    }

    /**
     * @return an empty string. The free-text module filter was removed; module
     *         filtering is now inherent to the grouped profile selector.
     * @deprecated module filtering was replaced by {@link #getVisibleProfiles()}
     */
    @Deprecated(since = "4.0")
    public String getModuleText() {
        return "";
    }

    /**
     * @param name ignored (the free-text module filter was removed)
     * @deprecated use {@link #setVisibleProfiles(Collection)}
     */
    @Deprecated(since = "4.0")
    public void setModuleText(String name) {
        // Intentionally a no-op: the module filter was replaced by the grouped
        // profile selector.
    }

    /**
     * Returns the current search text.
     */
    public String getSearchText() {
        return searchPanel == null ? "" : searchPanel.getSearchText();
    }

    /**
     * Sets the search text (fires the live search listener).
     */
    public void setSearchText(String text) {
        if (searchPanel != null) {
            searchPanel.setSearchText(text);
        }
    }

    @Override
    public String toString() {
        return "ConsoleFilterHeader{filter=" + currentFilter + '}';
    }
}