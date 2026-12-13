package application.module.database.gui;

import application.module.database.profile.SQLiteProfile;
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
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

/**
 * The simple SQLite profile configuration surface: the engine settings (journal
 * mode, cache size) of ONE SQLite database profile, modifiable / overridable and
 * persisted with the shared profile-action icon buttons — WITHOUT the database-
 * file creation part (that stays on the Database tab's SQLite profile page).
 * <p>
 * Opened from the node setup wizard's database step while a SQLite database
 * profile is selected. The surface stacks vertically: the bold profile name,
 * the description line, the icon-button row (Reset to Defaults, Reset to
 * Saved, Save — the appearance toolbar's action order — closed by the row-end
 * "?" profile help), the "Show values" state filter (Unsaved / Saved) with
 * its "Show values information" help and the setting rows. The value states are
 * marked like the Database tab's SQLite page and the appearance toolbar's cues:
 * the unsaved-changes asterisk on the row label, the saved color on values
 * matching the saved baseline, <i>italic</i> for built-in default settings and
 * <b>bold</b> for initialized (saved) values. The row label, the collapsed
 * value display (and the editable select's editor text) and EVERY dropdown
 * entry carry the logging/node/logging profile panel's tooltips: the property
 * key, "Init value: X" / "Default value: X" when the value matches those
 * baselines (each gated by its feature flag) and the value's own state
 * ("Status: Saved" / "Status: Unsaved"). The dialog is
 * resizable and packs to the content: a user resize only surfaces the
 * scrollbar of the shrunken dimension — the layout is width-responsive, so a
 * vertical-only resize never forces a horizontal scrollbar (and vice versa).
 */
public final class SqliteProfileConfigDialog {

    /** The closed catalog of the SQLite journal-mode select (as on the SQLite page). */
    private static final String[] JOURNAL_MODES = { "DELETE", "TRUNCATE", "PERSIST", "MEMORY", "WAL", "OFF" };
    /** The cache-size catalog of the editable select (as on the SQLite page). */
    private static final String[] CACHE_SIZES = { "-131072", "-65536", "-32768", "-16384", "-8192", "-4096", "0" };
    /** The shared left inset putting every row's content on the same vertical line. */
    private static final int ROW_LEFT_INSET = 8;
    /** The extra breathing room below the description line. */
    private static final int SUBTITLE_MARGIN = 12;
    /** The dialog's minimum width — a comfortable, slightly larger-than-natural size. */
    private static final int DIALOG_MIN_WIDTH = 560;
    /** The journal-mode row help (the Database tab's SQLite page text). */
    private static final String JOURNAL_MODE_HELP = "Controls how SQLite manages its rollback journal.\n\n"
            + "WAL (Write-Ahead Logging) — recommended: allows concurrent reads and writes, better performance.\n"
            + "DELETE — the default journal mode; the journal file is deleted after each transaction.\n"
            + "TRUNCATE — the journal file is truncated to zero length after each transaction.\n"
            + "PERSIST — the journal file is left on disk but not deleted.\n"
            + "MEMORY — the journal is kept in RAM (not persistent across crashes).\n"
            + "OFF — journaling disabled (NOT recommended; risk of corruption on crash).";
    /** The cache-size row help (the Database tab's SQLite page text). */
    private static final String CACHE_SIZE_HELP = "Sets the size of the SQLite page cache in pages.\n\n"
            + "Negative values are multiplied by 1024 (KiB):\n"
            + "  -131072 → 128 MiB (default)\n"
            + "  -65536  → 64 MiB\n"
            + "  -32768  → 32 MiB\n"
            + "  -16384  → 16 MiB\n"
            + "  -8192   → 8 MiB\n"
            + "  -4096   → 4 MiB\n"
            + "  0       → system default\n\n"
            + "A larger cache improves read performance for frequently accessed data but uses more memory.";

    private final SQLiteProfile profile;
    private final JComboBox<String> journalModeCombo;
    private final JComboBox<String> cacheSizeCombo;
    /** The value-state filter (Unsaved / Saved) — the SQLite tab's search-row pattern. */
    private final CheckboxGroupPanel showValuesPanel = new CheckboxGroupPanel("Show values");
    private final JCheckBox showUnsavedBox;
    private final JCheckBox showSavedBox;
    /** The icon buttons — kept as fields so the profile help can reuse their installed glyphs. */
    private final JButton saveBtn = new JButton();
    private final JButton resetDefaultBtn = new JButton();
    private final JButton resetSavedBtn = new JButton();
    /** The two setting rows, shown / hidden by the Show values filter. */
    private final JPanel journalRow = new JPanel(new GridBagLayout());
    private final JPanel cacheRow = new JPanel(new GridBagLayout());
    private final RowTablePanel rows = new RowTablePanel(null, 1, 0);
    /** The setting rows' labels — the unsaved asterisk is appended to their text. */
    private JLabel journalRowLabel;
    private JLabel cacheRowLabel;
    /** The saved baselines (null = no saved configuration yet) for the value states. */
    private String savedJournalBaseline;
    /** The dialog's profile name (the BOLD profile-menu cue + session snapshot key). */
    private final String profileName;
    /** Session-stable, per-profile initialized-value snapshot (the BOLD value cue). */
    private final SessionValueInitialization sessionInit = new SessionValueInitialization();
    private String savedCacheBaseline;
    private boolean savedExists;

    private SqliteProfileConfigDialog(Component parent, String profileName) {
        this.profileName = profileName;
        this.profile = loadProfile(profileName);
        this.journalModeCombo = new JComboBox<>(JOURNAL_MODES);
        ConfigurationUtils.styleInputComponent(journalModeCombo);
        this.cacheSizeCombo = new JComboBox<>(CACHE_SIZES);
        this.cacheSizeCombo.setEditable(true);
        ConfigurationUtils.styleComboEditor(this.cacheSizeCombo);
        this.showUnsavedBox = showValuesPanel.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        this.showSavedBox = showValuesPanel.addCheckbox("Saved", GuiColors.getSaved(), true);
        this.savedExists = savedProfileJsonExists();
        if (savedExists) {
            this.savedJournalBaseline = profile.getConfiguration().get(SQLiteProfile.CFG_JOURNAL_MODE);
            this.savedCacheBaseline = profile.getConfiguration().get(SQLiteProfile.CFG_CACHE_SIZE);
        }
        // The dropdown entries are colored by the state of their OWN value and
        // their font style re-derived per entry (bold = initialized/saved,
        // italic = built-in default) — the shared ConfigurationUtils
        // stateAwareDropdownRenderer template (the appearance combo's rule) —
        // and carry the logging/node/logging profile panel's entry tooltips
        // (Default value / Init value / Status).
        journalModeCombo.setRenderer(toolTipAwareRenderer(journalModeCombo, SQLiteProfile.CFG_JOURNAL_MODE,
                this::journalText, () -> savedJournalBaseline));
        cacheSizeCombo.setRenderer(toolTipAwareRenderer(cacheSizeCombo, SQLiteProfile.CFG_CACHE_SIZE,
                this::cacheText, () -> savedCacheBaseline));
        showValuesPanel.setChangeListener(button -> refreshRowVisibility());
        journalModeCombo.addActionListener(e -> refreshRowVisibility());
        JTextField cacheEditor = cacheSizeCombo.getEditor() == null ? null
                : (JTextField) cacheSizeCombo.getEditor().getEditorComponent();
        if (cacheEditor != null) {
            cacheEditor.getDocument().addDocumentListener(new DocumentListener() {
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
        }
    }
    /**
     * The state-aware dropdown renderer with the logging/node/logging profile
     * panel's entry tooltips: every popup entry lists "Default value: X" when
     * it equals the built-in default, "Init value: X" when it equals the
     * initialized (saved-at-open) value (each gated by its feature flag) and
     * its own state ("Status: Saved" / "Status: Unsaved") — on BOTH the popup
     * list's hover path ({@link ComboBoxItemToolTips#install}) and the
     * rendered cell itself (the logging panel's valueCellRenderer recipe).
     *
     * @param combo         the value select the renderer belongs to (its current-value supplier)
     * @param key           the raw property key (the DB.SqliteJournalMode / DB.SqliteCacheSize constant)
     * @param currentValue  the supplier of the row's current (editor/selected) value
     * @param savedBaseline the supplier of the row's saved (live) baseline (may return null)
     * @return the tooltip-aware, state-aware dropdown renderer
     */
    private ListCellRenderer<String> toolTipAwareRenderer(JComboBox<String> combo, String key,
            Supplier<String> currentValue, Supplier<String> savedBaseline) {
        DefaultListCellRenderer delegate = ConfigurationUtils.stateAwareDropdownRenderer(currentValue,
                savedBaseline, () -> SQLiteProfile.DEFAULTS.get(key),
                () -> initValue(key, savedBaseline.get()));
        return (list, value, index, isSelected, cellHasFocus) -> {
            if (list != null && index >= 0) {
                ComboBoxItemToolTips.install(list, item -> item instanceof String text
                        ? valueTooltip(key, savedBaseline.get(), text)
                        : null);
            }
            Component cell = delegate.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (cell instanceof JComponent jc && value instanceof String text) {
                jc.setToolTipText(valueTooltip(key, savedBaseline.get(), text));
            }
            return cell;
        };
    }

    /** Shows the modal configuration surface for the named SQLite profile. */
    public static void show(Component parent, String profileName) {
        JDialog dialog = buildDialog(parent, profileName);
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
     * vice versa).
     */
    static JDialog buildDialog(Component parent, String profileName) {
        SqliteProfileConfigDialog d = new SqliteProfileConfigDialog(parent, profileName);
        JComponent content = d.buildContent();
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "SQLite Profile configuration", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setResizable(true);
        JScrollPane scrollPane = new JScrollPane(content,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        d.rows.trackViewport(scrollPane.getViewport());
        dialog.add(scrollPane);
        // The window opens a bit wider than the content's natural width.
        dialog.setMinimumSize(new Dimension(DIALOG_MIN_WIDTH, 0));
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        return dialog;
    }

    /** Builds the surface's content: header (name, subtitle, icon row, Show values filter), rows and Close. */
    private JComponent buildContent() {
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(16, 20, 8, 20));
        content.add(buildHeader(), BorderLayout.NORTH);
        content.add(buildRows(), BorderLayout.CENTER);
        content.add(buildCloseRow(), BorderLayout.SOUTH);
        seedFromProfile();
        refreshRowVisibility();
        return content;
    }

    /**
     * The header stack, top to bottom: the bold profile name, the description
     * line, the icon-button row (closed by the row-end "?" profile help) and
     * the "Show values" state-filter row.
     */
    private JComponent buildHeader() {
        JPanel header = new JPanel();
        header.setLayout(new javax.swing.BoxLayout(header, javax.swing.BoxLayout.Y_AXIS));
        header.setOpaque(false);
        JLabel name = new JLabel(profile.getProfileName());
        GuiFontManager.applyDefaultFont(name);
        name.setFont(GuiFontManager.getBoldScaledDefaultFont(1.4f));
        name.setAlignmentX(0f);
        name.setBorder(BorderFactory.createEmptyBorder(0, ROW_LEFT_INSET, 0, 0));
        header.add(name);
        // A plain JLabel: the description text must NOT be selectable — a
        // JEditorPane (even non-editable) still allows click-drag selection.
        JLabel subtitle = new JLabel("Modify the engine settings of this SQLite database profile.");
        subtitle.setOpaque(false);
        subtitle.setBorder(BorderFactory.createEmptyBorder(0, ROW_LEFT_INSET, SUBTITLE_MARGIN, 0));
        GuiFontManager.applyDefaultFont(subtitle);
        subtitle.setAlignmentX(0f);
        header.add(subtitle);
        header.add(buildIconRow());
        header.add(buildShowValuesRow());
        return header;
    }

    /**
     * The icon-button row below the subtitle: Reset to Defaults, Reset to
     * Saved (saved color, active only while a saved configuration exists)
     * and Save — the appearance toolbar's action order — closed by the
     * row-end "?" profile help.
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
        saveBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Save<br><br>Saves the current engine settings to the selected SQLite profile."));
        saveBtn.addActionListener(e -> save());
        resetDefaultBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Defaults<br><br>Copies the hardcoded default engine settings into "
                        + "the selects. Press Save to persist."));
        resetDefaultBtn.addActionListener(e -> seedDefaults());
        resetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Restores the selects from the profile's saved on-disk "
                        + "content (profile.json)."));
        resetSavedBtn.addActionListener(e -> resetFromSaved());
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
    /** The two setting rows as individually toggleable row panels. */
    private JComponent buildRows() {
        rows.setLayout(new javax.swing.BoxLayout(rows, javax.swing.BoxLayout.Y_AXIS));
        rows.setOpaque(false);
        // Pin both setting rows to the shared left edge (the BoxLayout aggregate
        // alignment — see buildIconRow).
        journalRow.setAlignmentX(0f);
        cacheRow.setAlignmentX(0f);
        journalRowLabel = addSettingRow(journalRow, "SQLite Journal Mode", journalModeCombo,
                rowHelpButton(JOURNAL_MODE_HELP, "SQLite Journal Mode"));
        cacheRowLabel = addSettingRow(cacheRow, "SQLite Cache Size", cacheSizeCombo,
                rowHelpButton(CACHE_SIZE_HELP, "SQLite Cache Size"));
        // One fixed label-column width so BOTH input fields start on the same
        // vertical line (the SQLite page's aligned label column).
        pinLabelWidth(journalRowLabel, cacheRowLabel);
        rows.add(journalRow);
        rows.add(cacheRow);
        return rows.createLayer();
    }

    /** Pins every row label to one shared width — the widest asterisked text. */
    private static void pinLabelWidth(JLabel... labels) {
        int width = 0;
        for (JLabel label : labels) {
            width = Math.max(width,
                    label.getFontMetrics(label.getFont()).stringWidth(label.getText() + " *"));
        }
        for (JLabel label : labels) {
            label.setPreferredSize(new Dimension(width, label.getPreferredSize().height));
        }
    }

    /** The row-end "?" help button of a setting row (the Database tab's pattern). */
    private static JButton rowHelpButton(String help, String title) {
        HelpButton helpButton = new HelpButton();
        helpButton.addActionListener(e -> JOptionPane.showMessageDialog(helpButton, help, title,
                JOptionPane.INFORMATION_MESSAGE));
        return helpButton;
    }

    private static JLabel addSettingRow(JPanel row, String labelText, JComboBox<String> combo, JButton helpButton) {
        row.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(4, ROW_LEFT_INSET, 4, GuiConstants.KEY_VALUE_GAP);
        JLabel label = settingLabel(labelText);
        row.add(label, c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.insets = new Insets(4, 0, 4, 0);
        row.add(combo, c);
        // The row-end "?" help (the Database tab's SQLite page pattern).
        c.gridx = 2;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        c.anchor = GridBagConstraints.EAST;
        c.insets = new Insets(4, ConfigurationUtils.INPUT_ACTION_GAP, 4, ROW_LEFT_INSET);
        row.add(helpButton, c);
        return label;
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

    /** Seeds the two selects from the profile's stored configuration. */
    private void seedFromProfile() {
        setComboValue(journalModeCombo, profile.getConfiguration().get(SQLiteProfile.CFG_JOURNAL_MODE), false);
        setComboValue(cacheSizeCombo, profile.getConfiguration().get(SQLiteProfile.CFG_CACHE_SIZE), true);
    }

    /** Resets both selects to the hardcoded defaults. */
    private void seedDefaults() {
        setComboValue(journalModeCombo, SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_JOURNAL_MODE), false);
        setComboValue(cacheSizeCombo, SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_CACHE_SIZE), true);
    }

    private static void setComboValue(JComboBox<String> combo, String value, boolean editable) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (editable) {
            combo.getEditor().setItem(value);
        } else {
            combo.setSelectedItem(value);
        }
    }

    /** Reads the editable cache-size select's current text. */
    private String cacheText() {
        Object value = cacheSizeCombo.getEditor().getItem();
        return value == null ? "" : value.toString().trim();
    }

    private String journalText() {
        return String.valueOf(journalModeCombo.getSelectedItem());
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

    /** Applies the Show values filter to the rows + the Reset-to-Saved enabled state. */
    private void refreshRowVisibility() {
        refreshValueStates();
        resetSavedBtn.setEnabled(savedExists);
        journalRow.setVisible(isVisible(valueStatus(savedJournalBaseline, journalText())));
        cacheRow.setVisible(isVisible(valueStatus(savedCacheBaseline, cacheText())));
        journalRow.revalidate();
        cacheRow.revalidate();
    }

    /**
     * Applies the value-state cues to both setting rows, mirroring the Database
     * tab's SQLite page and the appearance profile toolbar's cues: the row
     * label carries a trailing " *" while the value differs from the saved
     * baseline (unsaved); the value is painted in the saved color while it
     * matches the saved baseline and in the normal text color while it does
     * not; the value is <i>italic</i> while it equals the built-in default
     * setting and <b>bold</b> while it equals the initialized (saved) value —
     * the two cues compose (bold-italic), the appearance toolbar's pattern.
     */
    private void refreshValueStates() {
        styleRowValue(journalRowLabel, "SQLite Journal Mode", journalModeCombo,
                SQLiteProfile.CFG_JOURNAL_MODE, savedJournalBaseline, journalText(),
                SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_JOURNAL_MODE));
        styleRowValue(cacheRowLabel, "SQLite Cache Size", cacheSizeCombo,
                SQLiteProfile.CFG_CACHE_SIZE, savedCacheBaseline, cacheText(),
                SQLiteProfile.DEFAULTS.get(SQLiteProfile.CFG_CACHE_SIZE));
    }

    /**
     * Marks one setting row's value state: the unsaved asterisk, the state
     * color, the style cues AND the logging-profile panel's tooltips — the
     * label tooltip (key + baselines + state) and the value tooltip on the
     * collapsed display and the editable select's editor text.
     */
    private void styleRowValue(JLabel label, String baseText, JComponent valueComponent,
            String key, String savedBaseline, String current, String defaultValue) {
        ValueStatus status = valueStatus(savedBaseline, current);
        label.setText(baseText + (status == ValueStatus.UNSAVED ? " *" : ""));
        label.setToolTipText(keyTooltip(key, savedBaseline, current));
        String tooltip = valueTooltip(key, savedBaseline, current);
        valueComponent.setToolTipText(tooltip);
        Color color = status == ValueStatus.SAVED ? GuiColors.getSaved() : GuiColors.getUnsaved();
        // The key label shares the row's state color (the logging-profile
        // panels' label/value pattern) — same state, same call site.
        label.setForeground(color);
        int style = Font.PLAIN;
        if (defaultValue != null && current != null && current.equals(defaultValue)) {
            style |= Font.ITALIC;
        }
        if (savedBaseline != null && savedBaseline.equals(current)) {
            style |= Font.BOLD;
        }
        Font baseFont = valueComponent.getFont();
        valueComponent.setFont(baseFont.deriveFont(style));
        if (valueComponent instanceof JComboBox<?> combo && combo.isEditable()
                && combo.getEditor() != null
                && combo.getEditor().getEditorComponent() instanceof JComponent editor) {
            editor.setForeground(color);
            editor.setFont(baseFont.deriveFont(style));
            editor.setToolTipText(tooltip);
        } else {
            valueComponent.setForeground(color);
        }
    }

    /**
     * The row label (key) tooltip, the logging/node/logging profile panel's
     * row-label pattern: the raw property key, the initialized (saved-at-open)
     * value, the built-in default value (each gated by its feature flag) and
     * the row's current state.
     *
     * @param key           the raw property key (DB.SqliteJournalMode / DB.SqliteCacheSize)
     * @param savedBaseline the row's saved (live) baseline (null when not saved yet)
     * @param currentValue  the row's current editor value
     * @return the HTML tooltip string
     */
    private String keyTooltip(String key, String savedBaseline, String currentValue) {
        StringBuilder sb = new StringBuilder("<html>");
        sb.append(key);
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String init = initValue(key, savedBaseline);
            if (init != null && !init.isBlank()) {
                sb.append("<br>Init value: ").append(init);
            }
        }
        if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
            String def = SQLiteProfile.DEFAULTS.get(key);
            if (def != null && !def.isBlank()) {
                sb.append("<br>Default value: ").append(def);
            }
        }
        sb.append("<br>Status: ").append(statusName(savedBaseline, currentValue));
        return sb.append("</html>").toString();
    }

    /**
     * The value tooltip (the collapsed value display, the editor text and
     * every dropdown entry): "Default value: X" when the value equals the
     * built-in default, "Init value: X" when it equals the initialized
     * (saved-at-open) value (each gated by its feature flag) and the value's
     * own state — the logging/node/logging profile panel's value-tooltip
     * pattern in its 2-state (Saved / Unsaved) form.
     *
     * @param key           the raw property key
     * @param savedBaseline the row's saved (live) baseline (null when not saved yet)
     * @param value         the value being described (the current value or a dropdown entry)
     * @return the HTML tooltip string
     */
    private String valueTooltip(String key, String savedBaseline, String value) {
        StringBuilder sb = new StringBuilder("<html>");
        boolean first = true;
        if (ConfigurationUtils.SHOW_DEFAULT_CUE) {
            String def = SQLiteProfile.DEFAULTS.get(key);
            if (value != null && def != null && !def.isBlank() && value.equals(def)) {
                sb.append("Default value: ").append(def);
                first = false;
            }
        }
        if (ConfigurationUtils.SHOW_INIT_CUE) {
            String init = initValue(key, savedBaseline);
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
        sb.append("Status: ").append(statusName(savedBaseline, value));
        return sb.append("</html>").toString();
    }

    /** The initialized (saved-at-open) value of one row (the idempotent capture wins first). */
    private String initValue(String key, String savedBaseline) {
        sessionInit.capture(profileName, key, savedBaseline);
        return sessionInit.initializedValue(profileName, key);
    }

    /** The 2-state name of a value's state against the saved baseline. */
    private static String statusName(String savedBaseline, String value) {
        return valueStatus(savedBaseline, value) == ValueStatus.SAVED ? "Saved" : "Unsaved";
    }

    /** Persists the two selects into the profile's profile.json. */
    private void save() {
        profile.getConfiguration().put(SQLiteProfile.CFG_JOURNAL_MODE, journalText());
        profile.getConfiguration().put(SQLiteProfile.CFG_CACHE_SIZE, cacheText());
        try {
            profile.saveToProfileJson();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(null,
                    "Failed to save the SQLite profile: " + ex.getMessage(),
                    "Save failed", JOptionPane.ERROR_MESSAGE);
            return;
        }
        savedJournalBaseline = journalText();
        savedCacheBaseline = cacheText();
        savedExists = true;
        refreshRowVisibility();
    }

    /** Restores the selects from the saved on-disk content. */
    private void resetFromSaved() {
        if (!savedExists) {
            return;
        }
        setComboValue(journalModeCombo, savedJournalBaseline, false);
        setComboValue(cacheSizeCombo, savedCacheBaseline, true);
        refreshRowVisibility();
    }

    /** Whether a saved profile.json exists on disk. */
    private boolean savedProfileJsonExists() {
        Path root = profile.getProfileRoot();
        return root != null && Files.exists(root.resolve("profile.json"));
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
                        + "with the value saved in the profile's profile.json. A row whose value "
                        + "differs from the saved one carries a trailing asterisk (*) on its label; "
                        + "the value and its key are painted in the saved color while the value "
                        + "matches the saved baseline and in the normal text color while it does not.",
                List.of(
                        new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "Differs from the value saved in the profile (or not saved yet) — "
                                        + "the row label carries an asterisk (*)."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "Matches the value saved in the profile's profile.json — painted in "
                                        + "the saved color; BOLD marks a value equal to the "
                                        + "initialized (saved) one, ITALIC a value equal to the "
                                        + "built-in default setting.")));
    }

    /** The structured profile help behind the row-end "?" button. */
    private void showProfileHelp() {
        HelpDialog.show(saveBtn, "SQLite Profile Help", buildProfileHelpContent());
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
        JPanel content = HelpDialog.profileContent("SQLite Profile configuration",
                "Adjust the engine settings of the SQLite database profile named above.");
        HelpDialog.addToolbarActions(content,
                new HelpDialog.ActionItem(resetDefaultBtn.getIcon(), "Reset to Defaults",
                        "Copies the hardcoded defaults into the selects (unsaved until Save)."),
                new HelpDialog.ActionItem(resetSavedBtn.getIcon(), "Reset to Saved",
                        "Restores the selects from the saved profile.json content; active only "
                                + "while a saved configuration exists."),
                new HelpDialog.ActionItem(saveBtn.getIcon(), "Save",
                        "Saves the current engine settings to the profile's profile.json."));
        return content;
    }

    /** Loads the stored profile.json when it exists, else the defaults. */
    private static SQLiteProfile loadProfile(String profileName) {
        try {
            SQLiteProfile fresh = new SQLiteProfile(profileName);
            Path json = fresh.getProfileRoot() == null ? null : fresh.getProfileRoot().resolve("profile.json");
            if (json != null && Files.exists(json)) {
                JsonObject parsed = JsonParser.parseString(Files.readString(json)).getAsJsonObject();
                return new SQLiteProfile(profileName, parsed);
            }
        } catch (RuntimeException | IOException ex) {
            // Fall back to the hardcoded defaults.
        }
        return new SQLiteProfile(profileName);
    }
}