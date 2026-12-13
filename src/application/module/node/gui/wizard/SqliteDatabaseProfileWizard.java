package application.module.node.gui.wizard;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.profile.ProfileCreateDefaults;
import application.module.node.profile.SqliteDatabasePaths;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import application.utils.gui.RowTablePanel;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Self-contained modal wizard that creates a new <b>SQLite database profile</b> —
 * a file-based profile in the database module's convention area
 * ({@code ./database/SQLite/<name>/profile.json}) together with its database file.
 * One or more node profiles can reference the created profile (plan §2.5.1).
 * <p>
 * The form is intentionally simple: a profile-name field and a database-file field.
 * The database-file field shows the file name <b>without</b> its {@code .db}
 * extension, which is displayed as a faint suffix label beside it (the same
 * convention the profile editor's database-file rows use). The database file the
 * user names is created (empty) alongside the profile — SQLite initializes it on
 * first connection.
 * </p>
 * <p>
 * The wizard creates a <b>new profile</b> or <b>adds a database file to an
 * existing profile</b>: the profile-name and database-file inputs are editable
 * dropdowns listing the existing profiles / database files, so an existing
 * profile can be selected and a fresh file added to it. The only rejection is a
 * <b>duplicate database file</b> — a file name that already exists in the chosen
 * profile's directory (a profile cannot hold two files with the same name). The
 * wizard is 0..N: the caller may open it repeatedly to create several profiles
 * and files. It is runnable <b>standalone</b> (from the Database module) and as a
 * <b>sub-dialog</b> of the node setup wizard (an icon button in the database /
 * node-configuration step).
 * </p>
 * <p>
 * Creation runs through a single headless entry point
 * ({@link #createProfile(String, String)}) so the logic is unit-testable without
 * the GUI and the file write lives in exactly one place (plan AD-03).
 * </p>
 */
public class SqliteDatabaseProfileWizard extends JDialog {

    private static final Logger LOGGER = LoggerFactory.getLogger(SqliteDatabaseProfileWizard.class);

    /** The dialog's window title (tests locate it by this exact text). */
    public static final String TITLE = "New SQLite Database";

    /** The default database file of a per-profile SQLite database (SSOT). */
    private static final String DEFAULT_DB_FILE = ProfileCreateDefaults.DEFAULT_SQLITE_FILE_NAME;

    /** The ".db" extension of the database file, shown as the file field's suffix label. */
    private static final String DB_SUFFIX = ".db";

    /** The default database-file field text (the default file without its ".db" suffix). */
    private static final String DEFAULT_DB_FILE_BASE = stripDbSuffix(DEFAULT_DB_FILE);

    /** The maximum length of a new database profile name (kept consistent with node profiles). */
    private static final int MAX_NAME_LENGTH = 32;

    /** The wrap width of the dialog's body/preview text panes (selectable, wraps inside the dialog). */
    private static final int TEXT_WRAP_WIDTH = 560;

    // ------------------------------------------------------------------
    // Headless creation core (the single source of the file write)
    // ------------------------------------------------------------------

    /**
     * Validates the (name, database file) input of a new SQLite database profile.
     *
     * @return {@code null} when the input is acceptable, otherwise a user-facing
     *         error message
     */
    static String validateInput(String rawName, String rawDbFile) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) {
            return "The profile name must not be empty.";
        }
        if (name.length() > MAX_NAME_LENGTH) {
            return "The profile name must not exceed " + MAX_NAME_LENGTH + " characters.";
        }
        if (name.equals(".") || name.equals("..")
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0) {
            return "The profile name must not contain path separators.";
        }
        String file = rawDbFile == null ? "" : rawDbFile.trim();
        if (file.isEmpty()) {
            return "The database file name must not be empty.";
        }
        if (!SqliteDatabasePaths.isDbFile(file)) {
            return "The database file must have a \".db\" extension.";
        }
        return null;
    }

    /**
     * The full database file name of the database-file field's base value: appends
     * the {@code .db} extension when it does not already end in it (case-insensitive).
     * The field shows the file name without its extension (the {@code .db} is the
     * suffix label beside it), so this is the single point that turns the field
     * value into the real file name.
     *
     * @param rawBase the database-file field's text (the name without its extension)
     * @return the full {@code *.db} file name, or the empty string for blank input
     */
    static String withDbSuffix(String rawBase) {
        String base = rawBase == null ? "" : rawBase.trim();
        if (base.isEmpty()) {
            return "";
        }
        return base.toLowerCase(Locale.ROOT).endsWith(DB_SUFFIX) ? base : base + DB_SUFFIX;
    }

    /**
     * Removes a trailing {@code .db} extension (case-insensitive) from a file name.
     *
     * @param rawFile a database file name
     * @return the name without its {@code .db} extension (unchanged when absent)
     */
    static String stripDbSuffix(String rawFile) {
        String file = rawFile == null ? "" : rawFile.trim();
        return file.toLowerCase(Locale.ROOT).endsWith(DB_SUFFIX)
                ? file.substring(0, file.length() - DB_SUFFIX.length())
                : file;
    }

    /**
     * Composes the canonical JDBC URL of the new profile (SSOT:
     * {@link SqliteDatabasePaths#composeUrl}):
     * {@code jdbc:sqlite:file:./database/SQLite/<name>/<file>}. For the default file
     * name this is identical to {@link ProfileCreateDefaults#sqliteDbUrl(String)}.
     */
    static String composeUrl(String name, String dbFile) {
        return SqliteDatabasePaths.composeUrl(
                SqliteDatabasePaths.profileDir(name == null ? "" : name.trim()),
                dbFile == null ? "" : dbFile.trim());
    }

    /**
     * Whether a database profile with the given name already exists (discovery SSOT:
     * {@link DatabaseConfigurationUtils#getProfileNames}).
     */
    static boolean profileExists(String name) {
        if (name == null || name.trim().isEmpty()) {
            return false;
        }
        return DatabaseConfigurationUtils.getProfileNames(null, DatabaseEngine.SQLITE.toString())
                .contains(name.trim());
    }

    /**
     * Whether the named database file already exists in the named profile's directory
     * — the only disk-level conflict (a profile cannot hold two files with the same
     * name). Blank profile / file input yields {@code false}.
     */
    static boolean databaseFileExists(String name, String file) {
        if (name == null || name.trim().isEmpty() || file == null || file.trim().isEmpty()) {
            return false;
        }
        return Files.exists(SqliteDatabasePaths.profileDir(name.trim()).resolve(file.trim()));
    }

    /**
     * The dialog's single red warning: the named database file already exists in the
     * chosen profile's directory.
     */
    static String fileExistsMessage(String name, String file) {
        return "Database file '" + file + "' already exists in profile '" + name
                + "' — choose a different database file name.";
    }

    /**
     * Creates the named SQLite database profile — or, when the profile already exists,
     * adds the named database file to it — the single file-write entry point: writes
     * {@code profile.json} (engine settings only — the database URL is derived, never
     * stored; the node profile's {@code DB.Url} is the SSOT of the assignment; an
     * existing profile's settings survive), ensures the data directory (SSOT:
     * {@link ProfileCreateDefaults#ensureSqliteDatabaseProfile}) and creates the named
     * database file (empty — SQLite initializes it on first connection).
     *
     * @return the normalized profile name
     * @throws IllegalArgumentException when the input fails {@link #validateInput} or
     *                                  when the database file already exists in the profile
     */
    static String createProfile(String rawName, String rawDbFile) {
        String error = validateInput(rawName, rawDbFile);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        String name = rawName.trim();
        String file = rawDbFile.trim();
        if (databaseFileExists(name, file)) {
            throw new IllegalArgumentException(fileExistsMessage(name, file));
        }
        String url = composeUrl(name, file);
        ProfileCreateDefaults.ensureSqliteDatabaseProfile(name, url);
        createDatabaseFile(name, file);
        LOGGER.info("Created the SQLite database profile '{}' -> {}", name, url);
        return name;
    }

    /**
     * Creates the named database file (empty) when it does not exist yet — the
     * profile's data directory is ensured first. A non-{@code .db} file name is
     * never created (defense in depth; {@link #validateInput} already rejects it).
     */
    private static void createDatabaseFile(String name, String file) {
        if (!SqliteDatabasePaths.isDbFile(file)) {
            return;
        }
        Path target = SqliteDatabasePaths.profileDir(name).resolve(file);
        try {
            if (!Files.exists(target)) {
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.createFile(target);
                LOGGER.info("Created new SQLite database file: {}", target);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not create the database file '" + file
                    + "' of profile '" + name + "': " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // GUI
    // ------------------------------------------------------------------

    /**
     * The profile-name input: an <b>editable</b> dropdown listing the existing
     * SQLite profiles, so the user can either pick an existing profile (to add a
     * file to it) or type a brand-new profile name.
     */
    private final JComboBox<String> nameCombo = newEditableCombo(null);
    /**
     * The database-file input: an <b>editable</b> dropdown listing the existing
     * {@code *.db} files of the chosen profile (by base name, the {@code .db}
     * extension being the faint suffix label beside it), so the user can either
     * pick an existing file or type a fresh file name to add a new file.
     */
    private final JComboBox<String> dbFileCombo = newEditableCombo(DEFAULT_DB_FILE_BASE);
    private final javax.swing.JEditorPane preview = WizardTexts.info("", TEXT_WRAP_WIDTH);
    private final javax.swing.JEditorPane status = WizardTexts.info(" ", TEXT_WRAP_WIDTH);

    /** The profile name created by a successful "Create" (null until then / on cancel). */
    private String createdProfileName = null;

    /**
     * @param owner the parent window (may be {@code null} for a root-level dialog)
     */
    public SqliteDatabaseProfileWizard(Window owner) {
        super(owner);
        setTitle(TITLE);
        setModal(true);
        // Defensive icon-font registration (the app registers it at startup; this
        // covers standalone/test construction).
        IconFontSwing.register(FontAwesome.getIconFont());
        buildUi();
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                onCancel();
            }
        });
    }

    /**
     * A new editable single-line combo with the optional initial editor text. The
     * editor text is set through {@link JComboBox.ComboBoxEditor#setItem} — the same
     * pattern the JDBC panel's editable path / file selects use.
     */
    private static JComboBox<String> newEditableCombo(String initialText) {
        JComboBox<String> combo = new JComboBox<>();
        combo.setEditable(true);
        if (initialText != null && !initialText.isEmpty()) {
            combo.getEditor().setItem(initialText);
        }
        return combo;
    }

    private void buildUi() {
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setResizable(false);

        // GridBagLayout (not BoxLayout): every row is anchored WEST and fills the
        // width, so the fixed-width display panes sit on the left edge, aligned with
        // the form labels. BoxLayout mis-positions a narrow (max-width-capped) pane
        // toward the right regardless of its alignmentX.
        JPanel content = new JPanel(new GridBagLayout());
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(18, 22, 14, 22));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;

        // Header: the database icon (the same glyph the profile toolbars use, at the
        // dialog icon size) + the bold title.
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        header.setOpaque(false);
        header.add(new JLabel(IconFontSwing.buildIcon(FontAwesome.DATABASE,
                GuiConstants.ICON_SIZE_DIALOG, GuiColors.getButtonIcon())));
        header.add(titleLabel());
        c.gridy = 0;
        c.insets = new Insets(0, 0, 0, 0);
        content.add(header, c);

        // Description: left-aligned on the form's left edge.
        c.gridy = 1;
        c.insets = new Insets(10, 0, 0, 0);
        String description = "Create a new SQLite database, or add a new database file to an existing "
                + "one. It stores the engine settings and its database file in the database module's convention "
                + "area (./database/SQLite/&lt;name&gt;/) and can be used by one or more node profiles.";
        content.add(WizardTexts.info(description, TEXT_WRAP_WIDTH), c);

        // The input form: Profile name + Database file.
        c.gridy = 2;
        c.insets = new Insets(14, 0, 0, 0);
        content.add(buildForm(), c);

        // The live preview (profile directory + composed URL) and the status line use
        // fixed-height rows in a stable-height block. Without reserved row heights,
        // GridBagLayout vertically centers their combined preferred height, so a
        // multi-line warning moves the preview upward.
        int lineH = preview.getFontMetrics(preview.getFont()).getHeight();
        int previewH = 3 * lineH;
        int statusH = 3 * lineH;
        int blockH = previewH + 6 + statusH;
        JPanel previewBlock = new JPanel(new GridBagLayout());
        previewBlock.setOpaque(false);
        previewBlock.setPreferredSize(new Dimension(TEXT_WRAP_WIDTH, blockH));
        previewBlock.setMaximumSize(new Dimension(Integer.MAX_VALUE, blockH));
        GridBagConstraints pc = new GridBagConstraints();
        pc.gridx = 0;
        pc.anchor = GridBagConstraints.NORTHWEST;
        pc.fill = GridBagConstraints.HORIZONTAL;
        pc.weightx = 1;
        pc.gridy = 0;
        pc.insets = new Insets(0, 0, 0, 0);
        JPanel previewSlot = new JPanel(new BorderLayout());
        previewSlot.setOpaque(false);
        previewSlot.setPreferredSize(new Dimension(TEXT_WRAP_WIDTH, previewH));
        previewSlot.add(preview, BorderLayout.NORTH);
        previewBlock.add(previewSlot, pc);
        pc.gridy = 1;
        pc.insets = new Insets(6, 0, 0, 0);
        JPanel statusSlot = new JPanel(new BorderLayout());
        statusSlot.setOpaque(false);
        statusSlot.setPreferredSize(new Dimension(TEXT_WRAP_WIDTH, statusH));
        statusSlot.add(status, BorderLayout.NORTH);
        previewBlock.add(statusSlot, pc);
        c.gridy = 3;
        c.insets = new Insets(12, 0, 0, 0);
        content.add(previewBlock, c);

        // The action row.
        c.gridy = 4;
        c.insets = new Insets(16, 0, 0, 0);
        content.add(buildButtons(), c);

        setContentPane(content);
        GuiFontManager.applyFontToTree(this, UIManager.getFont("Label.font"));
        // applyFontToTree re-asserts the plain label font on every component —
        // re-apply the bold title font afterwards so the heading keeps its weight.
        ((JLabel) header.getComponent(1)).setFont(
                GuiFontManager.getBoldScaledDefaultFont(WizardStep.KEYWORD_FONT_SCALE));

        // Populate the dropdowns (existing profiles / files) before sizing, so the
        // dialog packs to the right width for the discovered items.
        refreshNameCandidates();
        refreshDbFileCandidates();
        updatePreviewAndStatus(); // size the dialog for the initial content first
        pack();
        setLocationRelativeTo(getOwner());

        installListeners();
    }

    private static JLabel titleLabel() {
        JLabel title = new JLabel(TITLE);
        title.setFont(GuiFontManager.getBoldScaledDefaultFont(WizardStep.KEYWORD_FONT_SCALE));
        return title;
    }

    private JComponent buildForm() {
        RowTablePanel form = new RowTablePanel(new GridBagLayout(), 0);
        form.setOpaque(false);
        ConfigurationUtils.styleComboEditor(nameCombo);
        ConfigurationUtils.styleComboEditor(dbFileCombo);

        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 0, 4, GuiConstants.KEY_VALUE_GAP);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        JLabel profileLabel = formLabel("Profile name:");
        RowTablePanel.markRowStart(profileLabel);
        form.add(profileLabel, c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(nameCombo, c);

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        JLabel databaseLabel = formLabel("Database file:");
        RowTablePanel.markRowStart(databaseLabel);
        form.add(databaseLabel, c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(dbFileCombo, c);
        c.gridx = 2;
        c.weightx = 0;
        form.add(makeDbSuffixLabel(), c);
        return form.createLayer();
    }

    /**
     * The database-file field's {@code .db} suffix label — the same convention the
     * profile editor's database-file rows use (the field holds the name without the
     * extension, the extension is displayed faintly beside it).
     */
    private static JLabel makeDbSuffixLabel() {
        JLabel label = new JLabel(DB_SUFFIX);
        label.setOpaque(false);
        label.setForeground(GuiColors.getFaintText());
        return label;
    }

    private static JLabel formLabel(String text) {
        JLabel l = new JLabel(text);
        GuiFontManager.applyDefaultFont(l);
        return l;
    }

    private JPanel buildButtons() {
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton create = new JButton("Create");
        JButton cancel = new JButton("Cancel");
        create.setFocusable(false);
        cancel.setFocusable(false);
        create.addActionListener(e -> onCreate());
        cancel.addActionListener(e -> onCancel());
        buttons.add(create);
        buttons.add(cancel);
        getRootPane().setDefaultButton(create);
        return buttons;
    }

    private void installListeners() {
        DocumentListener nameListener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                onNameChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                onNameChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                onNameChanged();
            }
        };
        DocumentListener fileListener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updatePreviewAndStatus();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updatePreviewAndStatus();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updatePreviewAndStatus();
            }
        };
        // The editable combos expose their editor text field's document — both typing
        // and a popup selection update it, so both refresh through these listeners.
        JTextField nameEditor = ConfigurationUtils.findEditorTextField(nameCombo);
        if (nameEditor != null) {
            nameEditor.getDocument().addDocumentListener(nameListener);
        }
        JTextField fileEditor = ConfigurationUtils.findEditorTextField(dbFileCombo);
        if (fileEditor != null) {
            fileEditor.getDocument().addDocumentListener(fileListener);
        }
        // A popup selection also posts an action event (a safety net alongside the
        // editor document, in case an L&F does not fire it for a selection).
        nameCombo.addActionListener(e -> onNameChanged());
        dbFileCombo.addActionListener(e -> updatePreviewAndStatus());
    }

    /** The profile-name field's current text (the editor's item, or blank). */
    private String currentName() {
        Object item = nameCombo.getEditor().getItem();
        return item == null ? "" : item.toString();
    }

    /** The database-file field's current base text (without the {@code .db} suffix). */
    private String dbFileText() {
        Object item = dbFileCombo.getEditor().getItem();
        return item == null ? "" : item.toString();
    }

    /** The database-file field's value as a full {@code .db} file name. */
    private String dbFile() {
        return withDbSuffix(dbFileText());
    }

    /**
     * Fills the profile-name dropdown with the existing SQLite profiles (the
     * discovery SSOT: {@link DatabaseConfigurationUtils#getProfileNames}), sorted
     * case-insensitively, preserving the field's current text — a brand-new name is
     * not forced into the list (the combo stays editable).
     */
    private void refreshNameCandidates() {
        String current = currentName();
        nameCombo.removeAllItems();
        List<String> profiles = new ArrayList<>(
                DatabaseConfigurationUtils.getProfileNames(null, DatabaseEngine.SQLITE.toString()));
        profiles.sort(String.CASE_INSENSITIVE_ORDER);
        profiles.forEach(nameCombo::addItem);
        nameCombo.getEditor().setItem(current);
    }

    /**
     * Fills the database-file dropdown with the existing {@code *.db} files of the
     * chosen profile (base names, the {@code .db} suffix shown beside the field),
     * preserving the field's current text — a fresh file name is offered as the
     * editable text even when it is not yet one of the discovered files.
     */
    private void refreshDbFileCandidates() {
        String name = currentName();
        String currentFile = dbFileText();
        dbFileCombo.removeAllItems();
        if (!name.isEmpty()) {
            for (String file : SqliteDatabasePaths.discoverDbFiles(SqliteDatabasePaths.profileDir(name))) {
                dbFileCombo.addItem(stripDbSuffix(file));
            }
        }
        dbFileCombo.getEditor().setItem(currentFile);
    }

    /** Reacts to a profile-name change: refresh the file candidates, then the status. */
    private void onNameChanged() {
        refreshDbFileCandidates();
        updatePreviewAndStatus();
    }

    /**
     * Refreshes the live preview (profile directory + composed URL) and the status
     * line (validation error / "already exists" note / "Ready to create.") from the
     * current field values.
     */
    private void updatePreviewAndStatus() {
        String name = currentName().trim();
        String file = dbFile();

        if (!name.isEmpty()) {
            String url = composeUrl(name, file);
            String dir = SqliteDatabasePaths.profileDir(name).toString().replace('\\', '/');
            preview.setText(WizardTexts.wrap(
                    "Profile directory: <b>" + WizardTexts.escape(dir) + "</b><br>"
                            + "Database URL: " + WizardTexts.escape(url)));
        } else {
            preview.setText(WizardTexts.wrap(" "));
        }

        String error = validateInput(name, file);
        if (error != null) {
            status.setForeground(GuiColors.getContrastRed());
            status.setText(WizardTexts.wrap(WizardTexts.escape(error)));
        } else if (!name.isEmpty() && databaseFileExists(name, file)) {
            status.setForeground(GuiColors.getContrastRed());
            status.setText(WizardTexts.wrap(WizardTexts.escape(fileExistsMessage(name, file))));
        } else {
            status.setForeground(GuiColors.getFaintText());
            status.setText(WizardTexts.wrap(
                    name.isEmpty() ? "Enter a profile name to continue." : "Ready to create."));
        }
        preview.revalidate();
        status.revalidate();
    }

    private void onCreate() {
        String name = currentName();
        String file = dbFile();
        if (validateInput(name, file) != null || databaseFileExists(name, file)) {
            updatePreviewAndStatus();
            return;
        }
        try {
            createdProfileName = createProfile(name, file);
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not create the SQLite database profile '{}'", name, ex);
            status.setForeground(GuiColors.getContrastRed());
            status.setText(WizardTexts.wrap(
                    WizardTexts.escape("Could not create the profile: " + ex.getMessage())));
            status.revalidate();
            return;
        }
        dispose();
    }

    private void onCancel() {
        createdProfileName = null;
        dispose();
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** @return the name of the profile created by "Create", or {@code null} when cancelled. */
    public String getCreatedProfileName() {
        return createdProfileName;
    }

    /** Shows the (already constructed) wizard modally. Must run on the event dispatch thread. */
    public void showAndWait() {
        setVisible(true);
    }

    /**
     * Shows the wizard modally and returns the created profile name (or {@code null}
     * when the user cancelled). Marshals to the event dispatch thread when called from
     * another thread, so hosts may call it from any thread.
     *
     * @param parent the parent component (its owner window is used for modality; may
     *               be {@code null} for a root-level dialog)
     * @return the created profile name, or {@code null} when cancelled
     */
    public static String show(Component parent) {
        return show(parent, null);
    }

    /**
     * Shows the wizard modally, prefilling the profile name field with the given
     * suggested name ({@code null}/blank: no prefill), and returns the created
     * profile name (or {@code null} when the user cancelled). Marshals to the event
     * dispatch thread when called from another thread, so hosts may call it from any
     * thread.
     *
     * @param parent          the parent component (its owner window is used for
     *                        modality; may be {@code null} for a root-level dialog)
     * @param suggestedName   the profile name to prefill, or {@code null}
     * @return the created profile name, or {@code null} when cancelled
     */
    public static String show(Component parent, String suggestedName) {
        Window owner = ownerOf(parent);
        final String[] result = new String[1];
        Runnable task = () -> {
            SqliteDatabaseProfileWizard wizard = new SqliteDatabaseProfileWizard(owner);
            if (suggestedName != null && !suggestedName.isBlank()) {
                wizard.prefillName(suggestedName.trim());
            }
            wizard.setVisible(true); // modal: blocks until the user finishes
            result[0] = wizard.getCreatedProfileName();
        };
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            try {
                SwingUtilities.invokeAndWait(task);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                LOGGER.warn("The SQLite database profile wizard failed", ex);
            }
        }
        return result[0];
    }

    /** The modal owner window for the parent component (walking up past nested dialogs). */
    private static Window ownerOf(Component parent) {
        if (parent == null) {
            return null;
        }
        Window owner = SwingUtilities.windowForComponent(parent);
        while (owner instanceof JDialog) {
            Window next = ((JDialog) owner).getOwner();
            if (next == null) {
                break;
            }
            owner = next;
        }
        return owner;
    }

    // ------------------------------------------------------------------
    // Test accessors (package-private: the GUI regression tests locate the fields)
    // ------------------------------------------------------------------

    JComboBox<String> getNameCombo() {
        return nameCombo;
    }

    JComboBox<String> getDbFileCombo() {
        return dbFileCombo;
    }

    /**
     * Sets the profile-name field's text (a prefill) — the editor change fires the
     * listeners (see {@link #installListeners}), which refresh the database-file
     * candidates for the prefilled profile.
     *
     * @param name the profile name to prefill (null: cleared)
     */
    void prefillName(String name) {
        nameCombo.getEditor().setItem(name == null ? "" : name.trim());
    }

    Component getRootPanel() {
        return getContentPane();
    }
}
