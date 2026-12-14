package application.module.logging.gui;

import application.module.logging.LoggingProfileRepository;
import application.module.node.logging.NodeLoggingProvider;
import application.utils.config.ModuleIds;
import application.utils.logging.LoggingKeyCatalog;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ComboBoxItemToolTips;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.SessionValueInitialization;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.RowTablePanel;
import application.utils.logging.LoggingModuleRegistry;
import application.utils.logging.ModuleLoggingProfile;
import application.utils.logging.ModuleLoggingProvider;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * The simple logging-profile configuration surface: the log-level rows of ONE
 * logging profile, modifiable / overridable and persisted with the shared
 * profile-action icon buttons — the same family as
 * {@code SqliteProfileConfigDialog} (the node setup wizard's database step).
 * <p>
 * Opened from the wizard's logging selection step via its settings gear while a
 * real logging profile is selected. The surface stacks vertically exactly like
 * the SQLite sibling: the bold profile name, the description line, the
 * icon-button row (Reset to Defaults, Reset to Saved, Save — the appearance
 * toolbar's action order — closed by the row-end "?" profile help), the
 * "Show values" state filter (Unsaved / Saved) with its "Show values
 * information" help and the level rows, each closed by its own "?" log-level
 * help. The value states are marked like the SQLite sibling and the Database
 * tab's SQLite page: the unsaved-changes asterisk on the row label, the saved
 * color on values matching the saved baseline, <i>italic</i> for built-in
 * (L0) default levels and <b>bold</b> for initialized (saved) values. The row
 * label, the value display (the editable select's editor text) and EVERY
 * dropdown entry carry the logging/node/logging profile panel's tooltips: the
 * property key, "Init value: X" / "Default value: X" when the value matches
 * those baselines (each gated by its feature flag) and the value's own state
 * ("Status: Saved" / "Status: Unsaved") — the SAME contract as the SQLite
 * sibling. The
 * Close button sits in the standard bottom-right corner. The dialog is
 * resizable and packs to the content: a user resize only surfaces the
 * scrollbar of the shrunken dimension — the layout is width-responsive, so a
 * vertical-only resize never forces a horizontal scrollbar (and vice versa).
 * </p>
 */
public final class LoggingProfileConfigDialog {

    /** The fixed log-level catalog (the same as the logging module's panel). */
    private static final String[] LOG_LEVELS = { "ERROR", "WARN", "INFO", "DEBUG", "TRACE", "OFF" };
    /** The shared left inset putting every row's content on the same vertical line. */
    private static final int ROW_LEFT_INSET = 8;
    /** The extra breathing room below the description line. */
    private static final int SUBTITLE_MARGIN = 12;
    /** The dialog's minimum width — a comfortable, slightly larger-than-natural size. */
    private static final int DIALOG_MIN_WIDTH = 560;
    /**
     * The shared row help: EVERY row is a "logger → log level" pair, so one
     * text documents all of them (the SQLite sibling's two rows carry
     * per-setting texts because its two settings differ).
     */
    private static final String LOG_LEVEL_HELP = "Sets the log level of this logger, i.e. the minimum severity of the records it emits.\n\n"
            + "ERROR — errors only.\n"
            + "WARN — warnings and errors.\n"
            + "INFO — informational messages; the typical production level.\n"
            + "DEBUG — detailed diagnostic output.\n"
            + "TRACE — the finest level of detail.\n"
            + "OFF — suppresses all logging for this logger.\n\n"
            + "Press Save to persist the change to the profile's file.";

    private final LoggingProfileRepository repository = new LoggingProfileRepository();
    private final String profileName;
    private final String moduleId;
    /** Session-stable, per-profile initialized-value snapshot (the BOLD value cue). */
    private final SessionValueInitialization sessionInit = new SessionValueInitialization();
    /** key → the row's level select, in stable (sorted) key order. */
    private final Map<String, JComboBox<String>> rowCombos = new LinkedHashMap<>();
    /** key → the row panel, shown / hidden by the Show values filter. */
    private final Map<String, JPanel> rowPanels = new LinkedHashMap<>();
    /** key → the row label: the unsaved asterisk is appended to its text. */
    private final Map<String, JLabel> rowLabels = new LinkedHashMap<>();
    /** The saved baselines (key → on-disk value) for the value states. */
    private final Map<String, String> savedBaseline = new LinkedHashMap<>();
    /** The built-in (L0) default baselines (key → node module's default level) for the value states. */
    private final Map<String, String> defaultsBaseline = new LinkedHashMap<>();
    private boolean savedExists;
    /** The value-state filter (Unsaved / Saved) — the SQLite dialog's pattern. */
    private final CheckboxGroupPanel showValuesPanel = new CheckboxGroupPanel("Show values");
    private final JCheckBox showUnsavedBox;
    private final JCheckBox showSavedBox;
    /** The icon buttons — kept as fields so the profile help can reuse their glyphs. */
    private final JButton saveBtn = new JButton();
    private final JButton resetDefaultBtn = new JButton();
    private final JButton resetSavedBtn = new JButton();
    /** The rows container the level rows are rebuilt into. */
    private RowTablePanel rowsContainer;

    private LoggingProfileConfigDialog(String profileName) {
        this(profileName, ModuleIds.NODE);
    }

    private LoggingProfileConfigDialog(String profileName, String moduleId) {
        if (!ModuleIds.NODE.equals(moduleId)) {
            throw new IllegalArgumentException("Unsupported logging module: " + moduleId);
        }
        this.profileName = profileName;
        this.moduleId = moduleId;
        this.showUnsavedBox = showValuesPanel.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        this.showSavedBox = showValuesPanel.addCheckbox("Saved", GuiColors.getSaved(), true);
        this.savedExists = repository.hasProfile(moduleId, profileName);
        // The value-state baselines for the dropdown cues: the saved (initialized)
        // values as loaded (the SQLite dialog reads its baselines the same way)
        // and the built-in L0 defaults (the node module's logging provider) —
        // so the BOLD (initialized) / ITALIC (default) cues work from the first
        // opening.
        this.defaultsBaseline.putAll(defaultValues());
        this.savedBaseline.putAll(toSortedMap(repository.loadProps(moduleId, profileName)));
        showValuesPanel.setChangeListener(button -> refreshRowVisibility());
    }

    /** Shows the modal configuration surface for the named logging profile. */
    public static void show(Component parent, String profileName) {
        show(parent, profileName, ModuleIds.NODE);
    }

    /** Shows a logging profile for the specified module. */
    public static void show(Component parent, String profileName, String moduleId) {
        JDialog dialog = buildDialog(parent, profileName, moduleId);
        dialog.setVisible(true);
        dialog.dispose();
    }

    /**
     * Builds the modal configuration dialog — packed to the content's
     * preferred size, resizable and scroll-wrapped — WITHOUT showing it: the
     * layout / sizing is unit-testable through this factory. The content sits
     * in an as-needed scroll pane, so a user resize only surfaces the
     * scrollbar of the shrunken dimension — the layout is width-responsive,
     * hence a vertical-only resize never forces a horizontal scrollbar (and
     * vice versa) — the SAME pattern as {@code SqliteProfileConfigDialog}.
     */
    static JDialog buildDialog(Component parent, String profileName) {
        return buildDialog(parent, profileName, ModuleIds.NODE);
    }

    static JDialog buildDialog(Component parent, String profileName, String moduleId) {
        LoggingProfileConfigDialog d = new LoggingProfileConfigDialog(profileName, moduleId);
        JComponent content = d.buildContent();
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "Logging Profile configuration", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        // A profile may carry MANY loggers — the surface must stay usable on a
        // SMALL screen: resizable + auto scrollbars (the SQLite sibling's pattern).
        dialog.setResizable(true);
        JScrollPane scrollPane = new JScrollPane(content,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        d.rowsContainer.trackViewport(scrollPane.getViewport());
        dialog.add(scrollPane);
        // The window opens a bit wider than the content's natural width.
        dialog.setMinimumSize(new Dimension(DIALOG_MIN_WIDTH, 0));
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        return dialog;
    }
    /** Builds the surface's content: header (name, subtitle, icon row, Show values), rows and Close. */
    private JComponent buildContent() {
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(16, 20, 8, 20));
        content.add(buildHeader(), BorderLayout.NORTH);
        content.add(buildRows(), BorderLayout.CENTER);
        content.add(buildCloseRow(), BorderLayout.SOUTH);
        rebuildRows(currentValues());
        refreshRowVisibility();
        return content;
    }

    /**
     * The header stack, top to bottom: the bold profile name, the description
     * line, the icon-button row (closed by the row-end "?" profile help) and
     * the "Show values" state-filter row — the SQLite sibling's order.
     */
    private JComponent buildHeader() {
        JPanel header = new JPanel();
        header.setLayout(new javax.swing.BoxLayout(header, javax.swing.BoxLayout.Y_AXIS));
        header.setOpaque(false);
        JLabel name = new JLabel(profileName);
        GuiFontManager.applyDefaultFont(name);
        name.setFont(GuiFontManager.getBoldScaledDefaultFont(1.4f));
        name.setAlignmentX(0f);
        name.setBorder(BorderFactory.createEmptyBorder(0, ROW_LEFT_INSET, 0, 0));
        header.add(name);
        // A plain JLabel: the description text must NOT be selectable — a
        // JEditorPane (even non-editable) still allows click-drag selection.
        JLabel subtitle = new JLabel("Modify the log levels of this logging profile; "
                + "Save persists them to the profile's file.");
        subtitle.setOpaque(false);
        subtitle.setBorder(BorderFactory.createEmptyBorder(0, ROW_LEFT_INSET, SUBTITLE_MARGIN, 0));
        GuiFontManager.applyDefaultFont(subtitle);
        subtitle.setAlignmentX(0f);
        header.add(subtitle);
        if (savedBaseline.keySet().stream().anyMatch(LoggingKeyCatalog::isSharedDatabaseLoggerKey)) {
            header.add(new JLabel("<html>Legacy Hikari, jOOQ or JDBC levels are ignored and preserved. "
                    + "Configure them under System logging.</html>"));
        }
        header.add(buildIconRow());
        header.add(buildShowValuesRow());
        return header;
    }

    /**
     * The icon-button row below the subtitle: Reset to Defaults, Reset to
     * Saved (saved color, active only while a saved profile file exists) and
     * Save — the appearance toolbar's action order — closed by the row-end
     * "?" profile help.
     */
    private JComponent buildIconRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        // BoxLayout's cross-axis offset of EVERY child is derived from the
        // AGGREGATE alignment of all siblings (SizeRequirements: a component's
        // offset = totalAscent - min(totalAscent, max*alignment)); a sibling
        // with the default 0.5 alignment would therefore push this alignment-0
        // row off the left edge — pin it to 0 like the name/subtitle rows.
        row.setAlignmentX(0f);
        resetDefaultBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Defaults<br><br>Copies the built-in default log levels into the "
                        + "rows. Press Save to persist."));
        resetDefaultBtn.addActionListener(e -> rebuildRows(defaultValues()));
        resetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Restores the rows from the profile's saved on-disk "
                        + "content."));
        resetSavedBtn.addActionListener(e -> rebuildRows(new LinkedHashMap<>(savedBaseline)));
        saveBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Save<br><br>Saves the current log levels to the selected logging profile."));
        saveBtn.addActionListener(e -> save());
        // The Save / Reset-to-Defaults glyphs come from the shared profile-action
        // catalog; the Reset-to-Saved carries the saved color with the disk glyph
        // (the Database tab's pattern).
        ConfigurationUtils.configureProfileToolbar(null, saveBtn, null, null, null, null, null,
                resetDefaultBtn, null, null);
        ConfigurationUtils.styleProfileIconButton(resetSavedBtn, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        // The action order mirrors the appearance profile toolbar
        // (AppearancePanel): Reset to Defaults, Reset to Saved, Save — with
        // the row-end "?" profile help closing the row.
        row.add(resetDefaultBtn);
        row.add(resetSavedBtn);
        row.add(saveBtn);
        // The row-end "?" profile help (the same flat glyph / size as the Database tab).
        JButton helpBtn = new JButton();
        helpBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Profile help<br><br>Explains every control of this surface."));
        helpBtn.addActionListener(e -> showProfileHelp());
        ConfigurationUtils.styleProfileIconButton(helpBtn, FontAwesome.QUESTION_CIRCLE,
                GuiColors.getButtonIcon(), GuiConstants.getToolBarIconSize());
        row.add(helpBtn);
        return row;
    }

    /** The "Show values" state-filter row below the icon-button row. */
    private JComponent buildShowValuesRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        // See buildIconRow: the 0 alignment pins this row to the shared left edge.
        row.setAlignmentX(0f);
        // The value-state filter box with its "Show values information" help.
        showValuesPanel.add(showColorLegendHelpBtn());
        row.add(showValuesPanel);
        return row;
    }
    /** The rows container the level rows are rebuilt into (sorted key order). */
    private JComponent buildRows() {
        rowsContainer = new RowTablePanel(null, 1, 0);
        rowsContainer.setLayout(new javax.swing.BoxLayout(rowsContainer, javax.swing.BoxLayout.Y_AXIS));
        rowsContainer.setOpaque(false);
        return rowsContainer.createLayer();
    }

    /**
     * Rebuilds the level rows from the given key → value map: label + full-width
     * combo + row-end "?" log-level help (the SQLite sibling's row structure),
     * with one pinned label-column width so every combo starts on the same
     * vertical line.
     */
    private void rebuildRows(Map<String, String> values) {
        rowCombos.clear();
        rowPanels.clear();
        rowLabels.clear();
        rowsContainer.removeAll();
        List<JLabel> labels = new java.util.ArrayList<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            if (LoggingKeyCatalog.isSharedDatabaseLoggerKey(key)) {
                continue;
            }
            JComboBox<String> combo = createLevelCombo(key, entry.getValue());
            JPanel row = new JPanel(new GridBagLayout());
            row.setOpaque(false);
            // Pin the row to the shared left edge (the BoxLayout aggregate
            // alignment — see buildIconRow).
            row.setAlignmentX(0f);
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = 0;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(4, ROW_LEFT_INSET, 4, GuiConstants.KEY_VALUE_GAP);
            JLabel label = settingLabel(key);
            row.add(label, c);
            c.gridx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.weightx = 1;
            c.insets = new Insets(4, 0, 4, 0);
            row.add(combo, c);
            // The row-end "?" log-level help (the SQLite sibling's row pattern).
            c.gridx = 2;
            c.fill = GridBagConstraints.NONE;
            c.weightx = 0;
            c.anchor = GridBagConstraints.EAST;
            c.insets = new Insets(4, ConfigurationUtils.INPUT_ACTION_GAP, 4, ROW_LEFT_INSET);
            row.add(rowHelpButton(), c);
            rowsContainer.add(row);
            rowCombos.put(key, combo);
            rowPanels.put(key, row);
            rowLabels.put(key, label);
            labels.add(label);
        }
        // One fixed label-column width so EVERY combo starts on the same
        // vertical line (the SQLite sibling's aligned label column).
        pinLabelWidth(labels.toArray(new JLabel[0]));
        rowsContainer.revalidate();
        refreshRowVisibility();
    }

    /** Pins every row label to one shared width — the widest asterisked text. */
    private static void pinLabelWidth(JLabel... labels) {
        if (labels.length == 0) {
            return;
        }
        int width = 0;
        for (JLabel label : labels) {
            width = Math.max(width,
                    label.getFontMetrics(label.getFont()).stringWidth(label.getText() + " *"));
        }
        for (JLabel label : labels) {
            label.setPreferredSize(new Dimension(width, label.getPreferredSize().height));
        }
    }

    /** The row-end "?" help button of a level row (the shared log-level text). */
    private static JButton rowHelpButton() {
        HelpButton helpButton = new HelpButton();
        helpButton.setToolTipText("Log level help");
        helpButton.addActionListener(e -> JOptionPane.showMessageDialog(helpButton, LOG_LEVEL_HELP,
                "Log level", JOptionPane.INFORMATION_MESSAGE));
        return helpButton;
    }

    /** One editable level select (the fixed catalog, seeded with the value). */
    private JComboBox<String> createLevelCombo(String key, String value) {
        JComboBox<String> combo = new JComboBox<>(LOG_LEVELS);
        combo.setEditable(true);
        ConfigurationUtils.styleComboEditor(combo);
        // The shared state-aware dropdown renderer: every popup entry is
        // colored by the state of its OWN value (saved yellow, unsaved the
        // normal text color) and its font style re-derived per entry (bold =
        // the initialized/saved value, italic = the built-in default) — and it
        // carries the logging/node/logging profile panel's entry tooltips
        // (Default value / Init value / Status).
        combo.setRenderer(toolTipAwareRenderer(combo, key));
        JTextField editor = (JTextField) combo.getEditor().getEditorComponent();
        editor.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refreshRowVisibility();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refreshRowVisibility();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refreshRowVisibility();
            }
        });
        if (value != null && !value.isBlank()) {
            combo.getEditor().setItem(value);
        }
        return combo;
    }

    /**
     * The state-aware dropdown renderer with the logging/node/logging profile
     * panel's entry tooltips: every popup entry lists "Default value: X" when
     * it equals the built-in (L0) default level, "Init value: X" when it
     * equals the initialized (saved-at-open) value (each gated by its feature
     * flag) and its own state ("Status: Saved" / "Status: Unsaved") — on BOTH
     * the popup list's hover path ({@link ComboBoxItemToolTips#install}) and
     * the rendered cell itself (the logging panel's valueCellRenderer recipe,
     * the SQLite sibling's identical pattern).
     *
     * @param combo the level select the renderer belongs to (its current-value supplier)
     * @param key   the logger key the row belongs to
     * @return the tooltip-aware, state-aware dropdown renderer
     */
    private ListCellRenderer<String> toolTipAwareRenderer(JComboBox<String> combo, String key) {
        DefaultListCellRenderer delegate = ConfigurationUtils.stateAwareDropdownRenderer(
                () -> valueText(combo),
                () -> savedBaseline.get(key),
                () -> defaultsBaseline.get(key),
                () -> initValue(key));
        return (list, value, index, isSelected, cellHasFocus) -> {
            if (list != null && index >= 0) {
                ComboBoxItemToolTips.install(list, item -> item instanceof String text
                        ? valueTooltip(key, text)
                        : null);
            }
            Component cell = delegate.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (cell instanceof JComponent jc && value instanceof String text) {
                jc.setToolTipText(valueTooltip(key, text));
            }
            return cell;
        };
    }

    /** The profile's current on-disk values, in sorted key order. */
    private Map<String, String> currentValues() {
        Map<String, String> values = new TreeMap<>();
        values.putAll(toSortedMap(repository.loadProps(moduleId, profileName)));
        return values;
    }

    /**
     * The built-in (L0) default log levels, in sorted key order. The node
     * module's logging provider is the single source of truth — the SAME source
     * the logging module's profile panel reads its row defaults from. (The
     * virtual {@code (default)} profile is name-only: its {@code loadProps}
     * returns an empty map, so it cannot serve as the default baseline.)
     */
    private Map<String, String> defaultValues() {
        ModuleLoggingProvider provider = LoggingModuleRegistry.getInstance().getProvider(moduleId);
        ModuleLoggingProfile profile = provider != null ? provider.getProfile() : new NodeLoggingProvider().getProfile();
        Map<String, String> defaults = profile.getDefaults();
        Map<String, String> sorted = new TreeMap<>();
        if (defaults != null) {
            sorted.putAll(defaults);
        }
        return sorted;
    }

    private static Map<String, String> toSortedMap(Properties props) {
        Map<String, String> map = new TreeMap<>();
        if (props != null) {
            for (String key : props.stringPropertyNames()) {
                map.put(key, props.getProperty(key));
            }
        }
        return map;
    }
    /** The value state of a row: matches the saved on-disk value, or does not. */
    private enum ValueStatus {
        UNSAVED,
        SAVED
    }

    private static ValueStatus valueStatus(String baseline, String current) {
        return baseline != null && baseline.equals(current) ? ValueStatus.SAVED : ValueStatus.UNSAVED;
    }

    /** The Show values filter decides which value-state rows are visible. */
    private boolean isVisible(ValueStatus status) {
        return status == ValueStatus.UNSAVED ? showUnsavedBox.isSelected() : showSavedBox.isSelected();
    }

    /** Applies the value-state cues, then the Show values filter + the Reset-to-Saved enabled state. */
    private void refreshRowVisibility() {
        refreshValueStates();
        resetSavedBtn.setEnabled(savedExists);
        for (Map.Entry<String, JPanel> entry : rowPanels.entrySet()) {
            JComboBox<String> combo = rowCombos.get(entry.getKey());
            String current = combo == null ? "" : valueText(combo);
            entry.getValue().setVisible(isVisible(valueStatus(savedBaseline.get(entry.getKey()), current)));
        }
        if (rowsContainer != null) {
            rowsContainer.revalidate();
        }
    }

    /**
     * Applies the value-state cues to every row, mirroring the SQLite sibling
     * and the Database tab's SQLite page: the row label carries a trailing
     * " *" while the value differs from the saved baseline (unsaved); the value
     * is painted in the saved color while it matches the saved baseline and in
     * the normal text color while it does not; the value is <i>italic</i> while
     * it equals the built-in (L0) default level and <b>bold</b> while it equals
     * the initialized (saved) value — the two cues compose (bold-italic), the
     * appearance toolbar's pattern.
     */
    private void refreshValueStates() {
        for (Map.Entry<String, JComboBox<String>> entry : rowCombos.entrySet()) {
            String key = entry.getKey();
            styleRowValue(rowLabels.get(key), key, entry.getValue(),
                    savedBaseline.get(key), valueText(entry.getValue()), defaultsBaseline.get(key));
        }
    }

    /**
     * Marks one level row's value state: the unsaved asterisk, the state
     * color, the style cues AND the logging-profile panel's tooltips — the
     * label tooltip (key + baselines + state) and the value tooltip on the
     * collapsed display and the editor text.
     */
    private void styleRowValue(JLabel label, String key, JComboBox<String> combo,
            String savedBaseline, String current, String defaultValue) {
        if (label == null || combo == null) {
            return;
        }
        sessionInit.capture(profileName, key, savedBaseline);
        ValueStatus status = valueStatus(savedBaseline, current);
        label.setText(key + (status == ValueStatus.UNSAVED ? " *" : ""));
        label.setToolTipText(keyTooltip(key, current));
        String tooltip = valueTooltip(key, current);
        combo.setToolTipText(tooltip);
        Color color = status == ValueStatus.SAVED ? GuiColors.getSaved() : GuiColors.getUnsaved();
        // The key label shares the row's state color (the logging-profile
        // panels' label/value pattern) — same state, same call site.
        label.setForeground(color);
        // The shared flag-aware style hook — the SAME rule the dropdown renderer
        // uses, so the collapsed value and the popup can never disagree.
        int style = ConfigurationUtils.valueStateStyle(
                sessionInit.isInitialized(profileName, key, current),
                defaultValue != null && defaultValue.equals(current));
        Font baseFont = combo.getFont();
        if (baseFont == null) {
            return;
        }
        if (combo.getEditor() != null
                && combo.getEditor().getEditorComponent() instanceof JComponent editor) {
            editor.setForeground(color);
            editor.setFont(baseFont.deriveFont(style));
            editor.setToolTipText(tooltip);
        } else {
            combo.setForeground(color);
            combo.setFont(baseFont.deriveFont(style));
        }
    }

    private static String valueText(JComboBox<String> combo) {
        Object value = combo.getEditor().getItem();
        return value == null ? "" : value.toString().trim();
    }

    /**
     * The row label (key) tooltip, the logging/node/logging profile panel's
     * row-label pattern: the raw property key, the initialized (saved-at-open)
     * value, the built-in (L0) default value (each gated by its feature flag)
     * and the row's current state.
     *
     * @param key      the logger key the row belongs to
     * @param current  the row's current editor value
     * @return the HTML tooltip string
     */
    private String keyTooltip(String key, String current) {
        String saved = savedBaseline.get(key);
        StringBuilder sb = new StringBuilder("<html>");
        sb.append(key);
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String init = initValue(key);
            if (init != null && !init.isBlank()) {
                sb.append("<br>Init value: ").append(init);
            }
        }
        if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
            String def = defaultsBaseline.get(key);
            if (def != null && !def.isBlank()) {
                sb.append("<br>Default value: ").append(def);
            }
        }
        sb.append("<br>Status: ").append(statusName(saved, current));
        return sb.append("</html>").toString();
    }

    /**
     * The value tooltip (the collapsed value display, the editor text and
     * every dropdown entry): "Default value: X" when the value equals the
     * built-in (L0) default level, "Init value: X" when it equals the
     * initialized (saved-at-open) value (each gated by its feature flag) and
     * the value's own state — the logging/node/logging profile panel's
     * value-tooltip pattern in its 2-state (Saved / Unsaved) form.
     *
     * @param key    the logger key the row belongs to
     * @param value  the value being described (the current value or a dropdown entry)
     * @return the HTML tooltip string
     */
    private String valueTooltip(String key, String value) {
        String saved = savedBaseline.get(key);
        StringBuilder sb = new StringBuilder("<html>");
        boolean first = true;
        if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
            String def = defaultsBaseline.get(key);
            if (value != null && def != null && !def.isBlank() && value.equals(def)) {
                sb.append("Default value: ").append(def);
                first = false;
            }
        }
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String init = initValue(key);
            if (value != null && init != null && !init.isBlank() && value.equals(init)) {
                if (!first) {
                    sb.append("<br>");
                }
                sb.append("Init value: ").append(init);
                first = false;
            }
        }
        if (!first) {
            sb.append("<br>");
        }
        sb.append("Status: ").append(statusName(saved, value));
        return sb.append("</html>").toString();
    }

    /** The initialized (saved-at-open) value of one row (the idempotent capture wins first). */
    private String initValue(String key) {
        String saved = savedBaseline.get(key);
        sessionInit.capture(profileName, key, saved);
        return sessionInit.initializedValue(profileName, key);
    }

    /** The 2-state name of a value's state against the saved baseline. */
    private static String statusName(String saved, String value) {
        return valueStatus(saved, value) == ValueStatus.SAVED ? "Saved" : "Unsaved";
    }

    /** Persists the current rows into the profile's on-disk file. */
    private void save() {
        Properties out = new Properties();
        for (Map.Entry<String, JComboBox<String>> entry : rowCombos.entrySet()) {
            out.setProperty(entry.getKey(), valueText(entry.getValue()));
        }
        try {
            Properties saved = repository.loadPropsStrict(moduleId, profileName);
            for (String key : saved.stringPropertyNames()) {
                if (LoggingKeyCatalog.isSharedDatabaseLoggerKey(key)) {
                    out.setProperty(key, saved.getProperty(key));
                }
            }
            repository.saveProps(moduleId, profileName, out);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(null,
                    "Failed to save the logging profile: " + ex.getMessage(),
                    "Save failed", JOptionPane.ERROR_MESSAGE);
            return;
        }
        savedBaseline.clear();
        savedBaseline.putAll(toSortedMap(out));
        savedExists = true;
        refreshRowVisibility();
    }

    /** The "Show values information" help button inside the filter box. */
    private JComponent showColorLegendHelpBtn() {
        HelpButton colorHelpBtn = new HelpButton();
        colorHelpBtn.setToolTipText("Show values information");
        colorHelpBtn.addActionListener(e -> showColorLegendHelp());
        return colorHelpBtn;
    }

    /** The value-state legend of the Show values filter (Unsaved / Saved). */
    private void showColorLegendHelp() {
        HelpDialog.showValues(saveBtn,
                "Choose which value states to show. The states compare the current editor value "
                        + "with the value saved in the profile's file. A row whose value "
                        + "differs from the saved one carries a trailing asterisk (*) on its label; "
                        + "the value and its key are painted in the saved color while the value "
                        + "matches the saved baseline and in the normal text color while it does not.",
                List.of(
                        new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "Differs from the value saved in the profile (or not saved yet) — "
                                        + "the row label carries an asterisk (*)."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "Matches the value saved in the profile's file — painted in "
                                        + "the saved color; BOLD marks a value equal to the "
                                        + "initialized (saved) one, ITALIC a value equal to the "
                                        + "built-in default setting.")));
    }

    /** The structured profile help behind the row-end "?" button. */
    private void showProfileHelp() {
        HelpDialog.show(saveBtn, "Logging Profile Help", buildProfileHelpContent());
    }

    /**
     * The flat, tab-less profile help content: the introduction and the
     * toolbar actions section (the SAME order and the SAME installed glyphs
     * as the icon toolbar, so the help cannot drift from the UI). The
     * value-state cues (the Unsaved / Saved colors, the bold / italic text
     * cues, the unsaved asterisk) are deliberately NOT repeated here — the
     * dedicated "Show values" popup ({@link #showColorLegendHelp()})
     * documents them, so this page stays focused on the toolbar actions only.
     */
    private JPanel buildProfileHelpContent() {
        JPanel content = HelpDialog.profileContent("Logging Profile configuration",
                "Adjust the log levels of the logging profile named above.");
        HelpDialog.addToolbarActions(content,
                new HelpDialog.ActionItem(resetDefaultBtn.getIcon(), "Reset to Defaults",
                        "Copies the built-in default log levels into the rows (unsaved until Save)."),
                new HelpDialog.ActionItem(resetSavedBtn.getIcon(), "Reset to Saved",
                        "Restores the rows from the saved profile file; active only while a saved "
                                + "profile exists."),
                new HelpDialog.ActionItem(saveBtn.getIcon(), "Save",
                        "Saves the current log levels to the profile's on-disk file."));
        return content;
    }

    /** The bottom-right Close button (the standard dialog button corner). */
    private JComponent buildCloseRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        row.setOpaque(false);
        JButton closeBtn = new JButton("Close");
        closeBtn.addActionListener(e -> {
            Window w = SwingUtilities.getWindowAncestor(closeBtn);
            if (w != null) {
                w.dispose();
            }
        });
        row.add(closeBtn);
        return row;
    }

    private static JLabel settingLabel(String text) {
        JLabel label = new JLabel(text);
        GuiFontManager.applyDefaultFont(label);
        return label;
    }
}