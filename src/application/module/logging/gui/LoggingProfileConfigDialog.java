package application.module.logging.gui;

import application.module.logging.LoggingProfileRepository;
import application.utils.config.ModuleIds;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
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
 * real logging profile is selected; the profile's name is shown at the top of the
 * surface, with the icon-button row directly below it: Save, Reset to Defaults,
 * Reset to Saved (saved color, active only while a saved profile file exists),
 * the "Show values" state filter (Unsaved / Saved) with its "?" information
 * button and the row-end "?" profile help. The Close button sits in the standard
 * bottom-right corner.
 * </p>
 */
public final class LoggingProfileConfigDialog {

    /** The fixed log-level catalog (the same as the logging module's panel). */
    private static final String[] LOG_LEVELS = { "ERROR", "WARN", "INFO", "DEBUG", "TRACE", "OFF" };

    private final LoggingProfileRepository repository = new LoggingProfileRepository();
    private final String profileName;
    /** key → the row's level select, in stable (sorted) key order. */
    private final Map<String, JComboBox<String>> rowCombos = new LinkedHashMap<>();
    /** key → the row panel, shown / hidden by the Show values filter. */
    private final Map<String, JPanel> rowPanels = new LinkedHashMap<>();
    /** The saved baselines (key → on-disk value) for the value states. */
    private final Map<String, String> savedBaseline = new LinkedHashMap<>();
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
    private JPanel rowsContainer;

    private LoggingProfileConfigDialog(String profileName) {
        this.profileName = profileName;
        this.showUnsavedBox = showValuesPanel.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        this.showSavedBox = showValuesPanel.addCheckbox("Saved", GuiColors.getSaved(), true);
        this.savedExists = repository.hasProfile(ModuleIds.NODE, profileName);
        showValuesPanel.setChangeListener(button -> refreshRowVisibility());
    }

    /** Shows the modal configuration surface for the named logging profile. */
    public static void show(Component parent, String profileName) {
        LoggingProfileConfigDialog d = new LoggingProfileConfigDialog(profileName);
        JComponent content = d.buildContent();
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "Logging Profile configuration", Dialog.ModalityType.APPLICATION_MODAL);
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
        rebuildRows(currentValues());
        refreshRowVisibility();
        return content;
    }

    /** The header: the bold profile name, the icon-button row below it, the subtitle. */
    private JComponent buildHeader() {
        JPanel header = new JPanel();
        header.setLayout(new javax.swing.BoxLayout(header, javax.swing.BoxLayout.Y_AXIS));
        header.setOpaque(false);
        JLabel name = new JLabel(profileName);
        GuiFontManager.applyDefaultFont(name);
        name.setFont(GuiFontManager.getBoldScaledDefaultFont(1.4f));
        name.setAlignmentX(0f);
        header.add(name);
        header.add(buildIconRow());
        JEditorPane subtitle = new JEditorPane();
        subtitle.setContentType("text/html");
        subtitle.setText("Modify the log levels of this logging profile; "
                + "Save persists them to the profile's file.");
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
     * Reset to Saved (saved color, active only while a saved profile exists),
     * the "Show values" state filter with its "?" information button and the
     * row-end "?" profile help — in that order.
     */
    private JComponent buildIconRow() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        saveBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Save<br><br>Saves the current log levels to the selected logging profile."));
        saveBtn.addActionListener(e -> save());
        resetDefaultBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Defaults<br><br>Copies the built-in default log levels into the "
                        + "rows. Press Save to persist."));
        resetDefaultBtn.addActionListener(e -> rebuildRows(defaultValues()));
        resetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Restores the rows from the profile's saved on-disk "
                        + "content."));
        resetSavedBtn.addActionListener(e -> rebuildRows(new LinkedHashMap<>(savedBaseline)));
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
    /** The rows container the level rows are rebuilt into (sorted key order). */
    private JComponent buildRows() {
        rowsContainer = new JPanel();
        rowsContainer.setLayout(new javax.swing.BoxLayout(rowsContainer, javax.swing.BoxLayout.Y_AXIS));
        rowsContainer.setOpaque(false);
        return rowsContainer;
    }

    /** Rebuilds the level rows from the given key → value map. */
    private void rebuildRows(Map<String, String> values) {
        rowCombos.clear();
        rowPanels.clear();
        rowsContainer.removeAll();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            JComboBox<String> combo = createLevelCombo(entry.getValue());
            JPanel row = new JPanel(new GridBagLayout());
            row.setOpaque(false);
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = 0;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(4, 0, 4, 8);
            row.add(settingLabel(entry.getKey()), c);
            c.gridx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.weightx = 1;
            c.insets = new Insets(4, 0, 4, 0);
            row.add(combo, c);
            rowsContainer.add(row);
            rowCombos.put(entry.getKey(), combo);
            rowPanels.put(entry.getKey(), row);
        }
        rowsContainer.revalidate();
        refreshRowVisibility();
    }

    /** One editable level select (the fixed catalog, seeded with the value). */
    private JComboBox<String> createLevelCombo(String value) {
        JComboBox<String> combo = new JComboBox<>(LOG_LEVELS);
        combo.setEditable(true);
        ConfigurationUtils.styleComboEditor(combo);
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

    /** The profile's current on-disk values, in sorted key order. */
    private Map<String, String> currentValues() {
        return toSortedMap(repository.loadProps(ModuleIds.NODE, profileName));
    }

    /** The built-in default values (the reserved profile), in sorted key order. */
    private Map<String, String> defaultValues() {
        return toSortedMap(repository.loadProps(ModuleIds.NODE, LoggingProfileRepository.RESERVED_PROFILE_NAME));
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

    /** Applies the Show values filter to the rows + the Reset-to-Saved enabled state. */
    private void refreshRowVisibility() {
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

    private static String valueText(JComboBox<String> combo) {
        Object value = combo.getEditor().getItem();
        return value == null ? "" : value.toString().trim();
    }

    /** Persists the current rows into the profile's on-disk file. */
    private void save() {
        Properties out = new Properties();
        for (Map.Entry<String, JComboBox<String>> entry : rowCombos.entrySet()) {
            out.setProperty(entry.getKey(), valueText(entry.getValue()));
        }
        try {
            repository.saveProps(ModuleIds.NODE, profileName, out);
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
                        + "with the value saved in the profile's file.",
                List.of(
                        new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "Differs from the value saved in the profile (or not saved yet)."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "Matches the value saved in the profile's file.")));
    }

    /** The structured profile help behind the row-end "?" button. */
    private void showProfileHelp() {
        JPanel content = HelpDialog.profileContent("Logging Profile configuration",
                "Adjust the log levels of the logging profile named above.");
        HelpDialog.addToolbarActions(content,
                new HelpDialog.ActionItem(saveBtn.getIcon(), "Save",
                        "Saves the current log levels to the profile's on-disk file."),
                new HelpDialog.ActionItem(resetDefaultBtn.getIcon(), "Reset to Defaults",
                        "Copies the built-in default log levels into the rows (unsaved until Save)."),
                new HelpDialog.ActionItem(resetSavedBtn.getIcon(), "Reset to Saved",
                        "Restores the rows from the saved profile file; active only while a saved "
                                + "profile exists."));
        content.add(HelpDialog.paragraph(
                "The <b>Show values</b> filter hides rows by value state: "
                        + "<b>Unsaved</b> (differs from the saved value) and <b>Saved</b> (matches it)."));
        HelpDialog.show(saveBtn, "Logging Profile Help", content);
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
}