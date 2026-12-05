package application.module.database.gui;

import application.module.database.profile.SQLiteProfile;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiFontManager;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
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

/**
 * The simple SQLite profile configuration surface: the engine settings (journal
 * mode, cache size) of ONE SQLite database profile, modifiable / overridable and
 * persisted with the shared profile-action icon buttons — WITHOUT the database-
 * file creation part (that stays on the Database tab's SQLite profile page).
 * <p>
 * Opened from the node setup wizard's database step while a SQLite database
 * profile is selected; the profile's name is shown at the top of the surface.
 */
public final class SqliteProfileConfigDialog {

    /** The closed catalog of the SQLite journal-mode select (as on the SQLite page). */
    private static final String[] JOURNAL_MODES = { "DELETE", "TRUNCATE", "PERSIST", "MEMORY", "WAL", "OFF" };
    /** The cache-size catalog of the editable select (as on the SQLite page). */
    private static final String[] CACHE_SIZES = { "-131072", "-65536", "-32768", "-16384", "-8192", "-4096", "0" };

    private final SQLiteProfile profile;
    private final JComboBox<String> journalModeCombo;
    private final JComboBox<String> cacheSizeCombo;

    private SqliteProfileConfigDialog(Component parent, String profileName) {
        this.profile = loadProfile(profileName);
        this.journalModeCombo = new JComboBox<>(JOURNAL_MODES);
        ConfigurationUtils.styleInputComponent(journalModeCombo);
        this.cacheSizeCombo = new JComboBox<>(CACHE_SIZES);
        this.cacheSizeCombo.setEditable(true);
        ConfigurationUtils.styleComboEditor(this.cacheSizeCombo);
    }

    /** Shows the modal configuration surface for the named SQLite profile. */
    public static void show(Component parent, String profileName) {
        SqliteProfileConfigDialog d = new SqliteProfileConfigDialog(parent, profileName);
        JComponent content = d.buildContent(parent, profileName);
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

    /**
     * Builds the surface's content (header with the profile name, the two
     * setting rows and the icon-button row) — package-private so the unit tests
     * can drive it headlessly without the modal wrapper.
     */
    JComponent buildContent(Component parent, String profileName) {
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(16, 20, 8, 20));
        content.add(buildHeader(profileName), BorderLayout.NORTH);
        content.add(buildRows(), BorderLayout.CENTER);
        content.add(buildFooter(), BorderLayout.SOUTH);
        seedFromProfile();
        return content;
    }

    /** The header: the profile name in bold + a short subtitle line. */
    private JComponent buildHeader(String profileName) {
        JPanel header = new JPanel();
        header.setLayout(new javax.swing.BoxLayout(header, javax.swing.BoxLayout.Y_AXIS));
        header.setOpaque(false);
        JLabel name = new JLabel(profileName);
        GuiFontManager.applyDefaultFont(name);
        name.setFont(GuiFontManager.getBoldScaledDefaultFont(1.4f));
        name.setAlignmentX(0f);
        header.add(name);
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

    /** The two setting rows: journal-mode select + editable cache-size select. */
    private JComponent buildRows() {
        JPanel rows = new JPanel(new GridBagLayout());
        rows.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(4, 0, 4, 8);
        rows.add(settingLabel("SQLite Journal Mode:"), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.insets = new Insets(4, 0, 4, 0);
        rows.add(journalModeCombo, c);
        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(4, 0, 4, 8);
        rows.add(settingLabel("SQLite Cache Size:"), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.insets = new Insets(4, 0, 4, 0);
        rows.add(cacheSizeCombo, c);
        return rows;
    }

    /** The icon-button row: Save + Reset to Defaults + a plain Close. */
    private JComponent buildFooter() {
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        footer.setOpaque(false);
        JButton saveBtn = new JButton();
        saveBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Save<br><br>Saves the current engine settings to the selected SQLite profile."));
        saveBtn.addActionListener(e -> save());
        JButton resetBtn = new JButton();
        resetBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Defaults<br><br>Copies the hardcoded default engine settings into "
                        + "the selects. Press Save to persist."));
        resetBtn.addActionListener(e -> seedDefaults());
        ConfigurationUtils.configureProfileToolbar(null, saveBtn, null, null, null, null, null,
                resetBtn, null, null);
        footer.add(saveBtn);
        footer.add(resetBtn);
        JButton closeBtn = new JButton("Close");
        closeBtn.addActionListener(e -> {
            Window w = SwingUtilities.getWindowAncestor(closeBtn);
            if (w != null) {
                w.dispose();
            }
        });
        footer.add(closeBtn);
        return footer;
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

    /** Persists the two selects into the profile's profile.json. */
    private void save() {
        profile.getConfiguration().put(SQLiteProfile.CFG_JOURNAL_MODE,
                String.valueOf(journalModeCombo.getSelectedItem()));
        profile.getConfiguration().put(SQLiteProfile.CFG_CACHE_SIZE, cacheText());
        try {
            profile.saveToProfileJson();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(null,
                    "Failed to save the SQLite profile: " + ex.getMessage(),
                    "Save failed", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Loads the stored profile.json when it exists, else the defaults. */
    private static SQLiteProfile loadProfile(String profileName) {
        try {
            SQLiteProfile fresh = new SQLiteProfile(profileName);
            Path json = fresh.getProfileRoot().resolve("profile.json");
            if (Files.exists(json)) {
                JsonObject parsed = JsonParser.parseString(Files.readString(json)).getAsJsonObject();
                return new SQLiteProfile(profileName, parsed);
            }
        } catch (RuntimeException | IOException ex) {
            // Fall back to the hardcoded defaults.
        }
        return new SQLiteProfile(profileName);
    }
}