package application.module.database.gui;

import application.module.database.profile.SQLiteProfile;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The simple SQLite profile configuration surface: the engine settings (journal
 * mode, cache size) of ONE SQLite database profile, modifiable / overridable and
 * persisted with the shared profile-action icon buttons — WITHOUT the database-
 * file creation part (that stays on the Database tab's SQLite profile page).
 * <p>
 * Opened from the node setup wizard's database step while a SQLite database
 * profile is selected; the profile's name is shown at the top of the surface,
 * with the icon-button row directly below it. The layout mirrors the Database
 * tab's profile toolbar: the "Show values" state filter (Unsaved / Saved) with
 * its "Show values information" help, a "Reset to Saved" button (active only
 * while a saved configuration exists) and the row-end "?" profile help.
 */
public final class SqliteProfileConfigDialog {

    /** The closed catalog of the SQLite journal-mode select (as on the SQLite page). */
    private static final String[] JOURNAL_MODES = { "DELETE", "TRUNCATE", "PERSIST", "MEMORY", "WAL", "OFF" };
    /** The cache-size catalog of the editable select (as on the SQLite page). */
    private static final String[] CACHE_SIZES = { "-131072", "-65536", "-32768", "-16384", "-8192", "-4096", "0" };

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
    /** The saved baselines (null = no saved configuration yet) for the value states. */
    private String savedJournalBaseline;
    private String savedCacheBaseline;
    private boolean savedExists;

    private SqliteProfileConfigDialog(Component parent, String profileName) {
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
    /** Shows the modal configuration surface for the named SQLite profile. */
    public static void show(Component parent, String profileName) {
        SqliteProfileConfigDialog d = new SqliteProfileConfigDialog(parent, profileName);
        JComponent content = d.buildContent();
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "SQLite Profile configuration", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setResizable(false);
        dialog.add(content);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
        dialog.dispose();
    }

    /** Builds the surface's content: header (name + icon row), rows and Close. */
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

    /** The header: the bold profile name, the icon-button row below it, the subtitle. */
    private JComponent buildHeader() {
        JPanel header = new JPanel();
        header.setLayout(new javax.swing.BoxLayout(header, javax.swing.BoxLayout.Y_AXIS));
        header.setOpaque(false);
        JLabel name = new JLabel(profile.getProfileName());
        GuiFontManager.applyDefaultFont(name);
        name.setFont(GuiFontManager.getBoldScaledDefaultFont(1.4f));
        name.setAlignmentX(0f);
        header.add(name);
        header.add(buildIconRow());
        JEditorPane subtitle = new JEditorPane();
        subtitle.setContentType("text/html");
        subtitle.setText("Modify the engine settings of this SQLite database profile; "
                + "Save persists them to the profile's profile.json.");
        subtitle.setEditable(false);
        subtitle.setOpaque(false);
        subtitle.setBorder(BorderFactory.createEmptyBorder());
        GuiFontManager.applyDefaultFont(subtitle);
        subtitle.setAlignmentX(0f);
        header.add(subtitle);
        return header;
    }

    /**
     * The icon-button row below the profile name: Save, Reset to Defaults,
     * Reset to Saved (saved color, active only while a saved configuration
     * exists), the "Show values" state filter with its "?" information button
     * and the row-end "?" profile help — in that order.
     */
    private JComponent buildIconRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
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
        row.add(saveBtn);
        row.add(resetDefaultBtn);
        row.add(resetSavedBtn);
        // The value-state filter box with its "Show values information" help.
        showValuesPanel.add(showColorLegendHelpBtn());
        row.add(showValuesPanel);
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
    /** The two setting rows as individually toggleable row panels. */
    private JComponent buildRows() {
        JPanel rows = new JPanel();
        rows.setLayout(new javax.swing.BoxLayout(rows, javax.swing.BoxLayout.Y_AXIS));
        rows.setOpaque(false);
        addSettingRow(journalRow, "SQLite Journal Mode:", journalModeCombo);
        addSettingRow(cacheRow, "SQLite Cache Size:", cacheSizeCombo);
        rows.add(journalRow);
        rows.add(cacheRow);
        return rows;
    }

    private static void addSettingRow(JPanel row, String labelText, JComboBox<String> combo) {
        row.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(4, 0, 4, 8);
        row.add(settingLabel(labelText), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.insets = new Insets(4, 0, 4, 0);
        row.add(combo, c);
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

    private static JComponent settingLabel(String text) {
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
        resetSavedBtn.setEnabled(savedExists);
        journalRow.setVisible(isVisible(valueStatus(savedJournalBaseline, journalText())));
        cacheRow.setVisible(isVisible(valueStatus(savedCacheBaseline, cacheText())));
        journalRow.revalidate();
        cacheRow.revalidate();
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
                        + "with the value saved in the profile's profile.json.",
                List.of(
                        new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "Differs from the value saved in the profile (or not saved yet)."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "Matches the value saved in the profile's profile.json.")));
    }

    /** The structured profile help behind the row-end "?" button. */
    private void showProfileHelp() {
        JPanel content = HelpDialog.profileContent("SQLite Profile configuration",
                "Adjust the engine settings of the SQLite database profile named above.");
        HelpDialog.addToolbarActions(content,
                new HelpDialog.ActionItem(saveBtn.getIcon(), "Save",
                        "Saves the current engine settings to the profile's profile.json."),
                new HelpDialog.ActionItem(resetDefaultBtn.getIcon(), "Reset to Defaults",
                        "Copies the hardcoded defaults into the selects (unsaved until Save)."),
                new HelpDialog.ActionItem(resetSavedBtn.getIcon(), "Reset to Saved",
                        "Restores the selects from the saved profile.json content; active only "
                                + "while a saved configuration exists."));
        content.add(HelpDialog.paragraph(
                "The <b>Show values</b> filter hides rows by value state: "
                        + "<b>Unsaved</b> (differs from the saved value) and <b>Saved</b> (matches it)."));
        HelpDialog.show(saveBtn, "SQLite Profile Help", content);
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