package application.module.node.gui.wizard.steps;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariadbProvisioningService;
import application.module.database.profile.MariadbSqlIdentifiers;
import application.module.node.gui.wizard.WizardBusy;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardScrollPane;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.CustomDrawingIcon;
import application.utils.gui.CustomDrawings;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.HoverScaleIcon;
import application.utils.gui.ProfileActionIcon;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchNavigator;
import application.utils.gui.SearchMatchPanel;
import application.utils.gui.SearchValueHighlight;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ComboBoxEditor;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.JTextField;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * MariaDB profile wizard step — <b>Databases</b>: lists, creates and renames
 * the application databases of the profile's local MariaDB instance.
 * <p>
 * Two-state model, as everywhere in the configuration GUI: a database is
 * <b>Saved</b> when it exists on the server (and is recorded in the profile)
 * under its current name and description, otherwise <b>Unsaved</b> (marked
 * {@code *}). A row is saved with its own Save button, all rows with the
 * global Save or the primary <b>Save &amp; Next</b> button; <b>Reset to
 * Saved</b> reloads the saved databases. Editing the name of a saved database
 * renames it on the server ({@link MariadbProvisioningService#renameDatabase}).
 * Failures are reported in a message dialog. The description is a wizard note
 * (MariaDB has no schema comment) and never reaches the server.
 * </p>
 * <p>
 * The service factory is injectable so headless tests drive the exact
 * provisioning calls without a server.
 * </p>
 */
public class MariaDBDatabasesStep implements WizardStep {

    private static final Logger LOG = LoggerFactory.getLogger(MariaDBDatabasesStep.class);
    private static final String LOAD_ERROR = "Cannot load saved databases. Check the profile and retry.";

    /** The primary button label while unsaved databases exist. */
    public static final String PRIMARY_LABEL = "Save & Next";
    private static final String DATABASE_COLUMNS = "[12!][0:0:,grow 50,fill][0:0:,grow 50,fill]"
            + "[sizegroup actions,fill][sizegroup actions,fill][sizegroup actions,fill]";

    /** One database row: editable name + description and the saved baseline. */
    private static final class DatabaseRow {
        final JPanel panel;
        final JTextField nameField;
        final JTextField descriptionField;
        final JLabel keyLabel;
        final JButton saveButton;
        /** The name saved on the server, {@code null} while the database was never created. */
        String savedName;
        String savedDescription;

        DatabaseRow(JPanel panel, JTextField nameField, JTextField descriptionField, JLabel keyLabel,
                JButton saveButton, String savedName, String savedDescription) {
            this.panel = panel;
            this.nameField = nameField;
            this.descriptionField = descriptionField;
            this.keyLabel = keyLabel;
            this.saveButton = saveButton;
            this.savedName = savedName;
            this.savedDescription = savedDescription == null ? "" : savedDescription;
        }

        String name() {
            return nameField.getText() == null ? "" : nameField.getText().trim();
        }

        String description() {
            return descriptionField.getText() == null ? "" : descriptionField.getText().trim();
        }

        boolean isNameUnsaved() {
            return savedName == null || !savedName.equals(name());
        }

        boolean isDescriptionUnsaved() {
            return !savedDescription.equals(description());
        }

        boolean isUnsaved() {
            return isNameUnsaved() || isDescriptionUnsaved();
        }

        /** @return {@code null} when the row has a valid name, otherwise the reason */
        String validationError() {
            return databaseNameValidationError(name());
        }
    }

    /** Builds the provisioning service for the wizard's profile. */
    @FunctionalInterface
    public interface ServiceFactory {

        /**
         * @param context the shared wizard context (the profile name is known)
         * @return the service to provision with
         * @throws Exception when the profile cannot be loaded
         */
        MariadbProvisioningService create(WizardContext context) throws Exception;
    }

    private final JPanel panel = new JPanel(new BorderLayout(0, 8)) {
        @Override
        public Dimension getPreferredSize() {
            return new Dimension(super.getMinimumSize().width, super.getPreferredSize().height);
        }
    };

    private final List<DatabaseRow> rows = new ArrayList<>();
    private record DatabaseSearchMatch(DatabaseRow row, JTextField field, int offset, int length) {}
    private final List<DatabaseSearchMatch> searchMatches = new ArrayList<>();
    private final SearchMatchNavigator searchNavigator = new SearchMatchNavigator();
    private final Map<JTextField, List<Object>> searchHighlights = new IdentityHashMap<>();
    private final List<java.util.function.Consumer<WizardContext>> changeListeners = new ArrayList<>();
    private final ServiceFactory serviceFactory;
    /** The saved databases of the profile (names), offered in the name dropdowns. */
    private final List<String> savedNames = new ArrayList<>();
    /** The saved description per database name (session baseline for Reset to Saved). */
    private final Map<String, String> savedDescriptions = new LinkedHashMap<>();
    private final Set<String> removedSavedNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private String draftProfileName;
    private String rowsProfileName;
    private WizardContext rowsContext;
    private boolean defaultRowRemoved;

    private JButton adminToggle;
    private boolean adminExpanded;
    private JPanel adminContent;
    private JPanel adminWrapper;
    private Timer adminAnimator;
    private JTextField adminUserField;
    private JPasswordField adminPasswordField;
    private JButton changeAdminCredentials;
    private JTextArea adminStatus;
    private RowTablePanel rowsPanel;
    private JTextField newNameField;
    private JTextField newDescriptionField;
    private JLabel newStatus;
    private JLabel loadStatus;
    private boolean loadFailed;
    private boolean newNameValidationActive;
    private JButton globalSave;
    private JButton resetSaved;
    private SearchMatchPanel search;
    private JPanel header;
    private JComponent heading;
    private JCheckBox unsavedBox;
    private JCheckBox savedBox;
    private CheckboxGroupPanel stateFilter;
    private WizardContext boundContext;
    private boolean rebuildingCombos;
    private volatile String adminError;

    /** Production wiring: the profile's own provisioning service. */
    public MariaDBDatabasesStep() {
        this(MariaDBDatabasesStep::defaultService);
    }

    /**
     * @param serviceFactory injectable provisioning service builder (tests
     *                       capture the exact database list)
     */
    public MariaDBDatabasesStep(ServiceFactory serviceFactory) {
        this.serviceFactory = serviceFactory;
        buildUi();
    }

    /** The production service factory: the profile's metadata, real connection. */
    public static MariadbProvisioningService defaultService(WizardContext context) throws Exception {
        String profileName = context == null ? null : context.getName();
        if (profileName == null || profileName.isBlank()) {
            throw new IllegalArgumentException("The profile name is missing.");
        }
        return MariadbProvisioningService.production(new MariadbProfile(profileName));
    }

    // ------------------------------------------------------------------
    // UI construction
    // ------------------------------------------------------------------

    private void buildUi() {
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        header = new JPanel(new MigLayout("fillx, wrap, insets 0", "[grow]", "[]28[]"));
        header.setOpaque(false);
        heading = WizardTexts.responsiveHeading("Databases");
        heading.setMinimumSize(new Dimension(0, 0));
        header.add(heading, "growx");
        JComponent intro = WizardTexts.responsiveInfo(
                "Create the databases this node needs on the local MariaDB server.<br>"
                        + "The first row is the node database (usually the profile name). "
                        + "Unsaved databases are marked with *.");
        intro.setMinimumSize(new Dimension(0, 0));
        header.add(intro, "growx");
        panel.add(header, BorderLayout.NORTH);

        JPanel body = new JPanel(new BorderLayout(0, 8));
        body.setOpaque(false);
        JPanel middle = new JPanel(new BorderLayout(0, 4));
        middle.setOpaque(false);
        JPanel adminSection = buildAdminSection();
        middle.add(buildToolbar(adminSection), BorderLayout.NORTH);
        rowsPanel = new RowTablePanel(null, 1, 0);
        rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
        rowsPanel.setOpaque(false);
        rowsPanel.setMinimumSize(new Dimension(0, 0));
        rowsPanel.trackAncestorViewport();
        JPanel rowsHolder = new JPanel(new BorderLayout());
        rowsHolder.setOpaque(false);
        rowsHolder.setMinimumSize(new Dimension(0, 0));
        rowsHolder.add(rowsPanel.createLayer(), BorderLayout.NORTH);
        JScrollPane scroll = new WizardScrollPane(rowsHolder,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setName("databases.scroll");
        scroll.setMinimumSize(new Dimension(0, 40));
        scroll.setPreferredSize(new Dimension(0, 145));
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setOpaque(false);
        scroll.setOpaque(false);
        scroll.setColumnHeaderView(buildDatabaseHeader());
        scroll.getColumnHeader().setOpaque(false);
        JPanel added = new JPanel(new BorderLayout());
        added.setOpaque(false);
        added.setMinimumSize(new Dimension(0, 0));
        added.setBorder(new javax.swing.border.TitledBorder("Added databases"));
        added.add(scroll, BorderLayout.CENTER);
        middle.add(added, BorderLayout.CENTER);
        body.add(middle, BorderLayout.CENTER);
        body.add(buildAddPanel(), BorderLayout.SOUTH);
        panel.add(body, BorderLayout.CENTER);
    }

    /** Removes the wizard title when the editor is hosted in a titled section. */
    public void hideEmbeddedHeading() {
        header.remove(heading);
        ((MigLayout) header.getLayout()).setRowConstraints("[]");
        header.revalidate();
    }

    /** Applies the hosting configuration panel's state filter. */
    public void setExternalStateFilter(boolean showUnsaved, boolean showSaved) {
        stateFilter.setVisible(false);
        unsavedBox.setSelected(showUnsaved);
        savedBox.setSelected(showSaved);
        applyFilter();
    }

    private JPanel buildAdminSection() {
        adminToggle = new JButton();
        adminToggle.setName("databases.adminToggle");
        adminToggle.setFocusPainted(false);
        adminToggle.getAccessibleContext().setAccessibleName("Admin access");
        updateAdminToggle();

        adminContent = new JPanel(new MigLayout("fillx, wrap 2, insets 0 4 4 4, gap 6 4, hidemode 3",
                "[::120][grow,fill]", "[]"));
        adminContent.setOpaque(false);
        adminContent.setBorder(BorderFactory.createTitledBorder("Admin access"));
        adminWrapper = new JPanel(new BorderLayout());
        adminWrapper.setName("databases.adminContent");
        adminWrapper.setOpaque(false);
        adminWrapper.setMinimumSize(new Dimension(0, 0));
        adminWrapper.add(adminContent, BorderLayout.CENTER);
        adminWrapper.setVisible(false);

        adminUserField = new JTextField("root", 12);
        adminPasswordField = new JPasswordField(12);
        JButton testAccess = new JButton("Test access");
        testAccess.addActionListener(e -> testAdminAccess(null));
        changeAdminCredentials = new JButton("Change credentials");
        changeAdminCredentials.setName("databases.changeAdminCredentials");
        changeAdminCredentials.setVisible(false);
        adminStatus = new JTextArea();
        adminStatus.setName("databases.adminStatus");
        adminStatus.setOpaque(false);
        adminStatus.setEditable(false);
        adminStatus.setFocusable(false);
        adminStatus.setLineWrap(true);
        adminStatus.setWrapStyleWord(true);
        adminStatus.setMinimumSize(new Dimension(0, 0));
        adminStatus.setFont(javax.swing.UIManager.getFont("Label.font"));
        if (adminStatus.getCaret() instanceof javax.swing.text.DefaultCaret caret) {
            caret.setUpdatePolicy(javax.swing.text.DefaultCaret.NEVER_UPDATE);
        }

        adminContent.add(new JLabel("User"));
        adminContent.add(adminUserField, "growx");
        adminContent.add(new JLabel("Password"));
        adminContent.add(adminPasswordField, "growx");
        adminContent.add(testAccess, "skip 1, split 3, aligny top");
        adminContent.add(changeAdminCredentials, "aligny top");
        adminContent.add(adminStatus, "w 0::, growx");

        adminToggle.addActionListener(e -> {
            adminExpanded = !adminExpanded;
            animateAdminSection();
        });
        return adminWrapper;
    }

    /** Enables the server credential action when embedded in a profile editor. */
    public void setChangeAdminCredentialsHandler(Runnable handler) {
        for (ActionListener listener : changeAdminCredentials.getActionListeners()) {
            changeAdminCredentials.removeActionListener(listener);
        }
        changeAdminCredentials.setVisible(handler != null);
        if (handler != null) changeAdminCredentials.addActionListener(event -> handler.run());
    }

    /** Updates the verified credentials without rebuilding database drafts. */
    public void setVerifiedAdminCredentials(String user, String password) {
        adminUserField.setText(user);
        adminPasswordField.setText(password);
        if (boundContext != null) {
            boundContext.setAdminUsername(user);
            boundContext.setAdminPassword(password);
        }
    }

    private void updateAdminToggle() {
        CustomDrawings.Symbol chevron = adminExpanded ? CustomDrawings.Chevron.UP : CustomDrawings.Chevron.DOWN;
        CustomDrawingIcon icon = new CustomDrawingIcon(chevron, null, 1.2f * HoverScaleIcon.DEFAULT_SCALE);
        ConfigurationUtils.styleProfileIconButton(adminToggle, icon, icon);
        adminToggle.setToolTipText(adminExpanded ? "Hide admin access" : "Show admin access");
    }

    private void animateAdminSection() {
        int startHeight = adminWrapper.isVisible() ? adminWrapper.getPreferredSize().height : 0;
        if (adminAnimator != null && adminAnimator.isRunning()) {
            adminAnimator.stop();
        }
        boolean expanding = adminExpanded;
        int targetHeight = expanding ? adminContent.getPreferredSize().height : 0;
        updateAdminToggle();
        adminWrapper.setVisible(true);
        adminWrapper.setPreferredSize(new Dimension(0, startHeight));
        long startTime = System.nanoTime();
        adminAnimator = new Timer(10, e -> {
            float fraction = Math.min(1f, (System.nanoTime() - startTime) / 250_000_000f);
            float eased = 1f - (float) Math.pow(1f - fraction, 3);
            int height = Math.round(startHeight + (targetHeight - startHeight) * eased);
            adminWrapper.setPreferredSize(new Dimension(0, height));
            if (fraction >= 1f) {
                adminAnimator.stop();
                adminWrapper.setVisible(expanding);
                adminWrapper.setPreferredSize(expanding ? null : new Dimension(0, 0));
            }
            adminWrapper.revalidate();
            panel.repaint();
        });
        adminAnimator.start();
        adminWrapper.revalidate();
    }

    private JPanel buildDatabaseHeader() {
        JPanel header = new JPanel(new MigLayout("fillx, insets 2 4, gap 6 0", DATABASE_COLUMNS));
        header.setOpaque(false);
        header.add(javax.swing.Box.createHorizontalStrut(12));
        header.add(new JLabel("Database name", JLabel.CENTER), "growx");
        header.add(new JLabel("Description", JLabel.CENTER), "growx");
        JButton action = new JButton();
        ConfigurationUtils.styleProfileIconButton(action, ProfileActionIcon.SAVE_PROFILE,
                GuiConstants.getToolBarIconSize());
        header.add(javax.swing.Box.createRigidArea(action.getPreferredSize()));
        header.add(javax.swing.Box.createRigidArea(action.getPreferredSize()));
        header.add(javax.swing.Box.createRigidArea(new HelpButton().getPreferredSize()));
        return header;
    }

    /** Save / Reset to Saved actions above the Show values + Search row (the Configuration panel arrangement). */
    private JPanel buildToolbar(JPanel adminSection) {
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        actions.setOpaque(false);
        resetSaved = new JButton();
        resetSaved.setName("databases.resetSaved");
        globalSave = new JButton();
        globalSave.setName("databases.saveAll");
        ConfigurationUtils.styleProfileIconButton(resetSaved, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        ConfigurationUtils.styleProfileIconButton(globalSave, FontAwesome.FLOPPY_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        resetSaved.setToolTipText("Reset to Saved: reload the saved databases (unsaved rows are discarded)");
        globalSave.setToolTipText("Save: create / rename all unsaved databases on the server");
        resetSaved.addActionListener(e -> resetToSaved());
        globalSave.addActionListener(e -> saveRowsInteractive(unsavedRows()));
        actions.add(resetSaved);
        actions.add(globalSave);
        actions.add(adminToggle);

        search = new SearchMatchPanel("Filter by database name or description.");
        search.setSearchTextListener(text -> {
            applyFilter();
            showActiveSearchMatch();
        });
        search.setSearchNavigationListener(this::navigateSearch);
        search.setEnterListener(() -> navigateSearch(true));
        search.setLayout(new MigLayout("insets 0 4 0 4, gap 4 0, hidemode 3", "[40::,fill][][][]"));
        search.getSearchField().setMinimumSize(new Dimension(40, search.getSearchField().getMinimumSize().height));
        stateFilter = new CheckboxGroupPanel("Show values");
        unsavedBox = stateFilter.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        savedBox = stateFilter.addCheckbox("Saved", GuiColors.getSaved(), true);
        stateFilter.setChangeListener(abstractButton -> applyFilter());
        HelpButton valuesHelp = new HelpButton();
        valuesHelp.setToolTipText("Show values information");
        valuesHelp.addActionListener(e -> HelpDialog.showValues(valuesHelp,
                "Choose which databases to show. A database is saved when it exists on the server "
                        + "under its current name and description; the search matches names and descriptions.",
                List.of(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "Not created yet or edited after the last save; marked with *."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "Created on the server and unchanged."))));
        stateFilter.add(valuesHelp);
        JPanel filters = ConfigurationUtils.compactSearchFilterRow(stateFilter, search);

        JPanel toolbar = new JPanel(new MigLayout("fillx, wrap, insets 0, gap 0 4, hidemode 3", "[grow]"));
        toolbar.setOpaque(false);
        toolbar.add(actions, "growx");
        toolbar.add(adminSection, "growx");
        loadStatus = new JLabel(LOAD_ERROR);
        loadStatus.setName("databases.loadError");
        loadStatus.setForeground(GuiColors.getContrastRed());
        loadStatus.setVisible(false);
        toolbar.add(loadStatus, "growx");
        toolbar.add(filters, "growx");
        return toolbar;
    }

    /** The key/value input (name + description) with the "+" button that adds a database. */
    private JPanel buildAddPanel() {
        JPanel add = new JPanel(new MigLayout("fillx, insets 4 4 0 4, gap 6 4, hidemode 3",
                "[grow 50,fill][grow 50,fill][][]"));
        add.setOpaque(false);
        add.setMinimumSize(new Dimension(0, 0));
        add.setBorder(new javax.swing.border.TitledBorder("New database"));
        newNameField = new JTextField();
        newNameField.setName("databases.newName");
        newNameField.putClientProperty("JTextField.placeholderText", "Database name");
        newDescriptionField = new JTextField();
        newDescriptionField.setName("databases.newDescription");
        newDescriptionField.putClientProperty("JTextField.placeholderText", "Description");
        newNameField.setMinimumSize(new Dimension(0, newNameField.getMinimumSize().height));
        newDescriptionField.setMinimumSize(new Dimension(0, newDescriptionField.getMinimumSize().height));
        newStatus = new JLabel();
        newStatus.setName("databases.newStatus");
        newStatus.setOpaque(false);
        newStatus.setForeground(GuiColors.getContrastRed());
        newStatus.setVisible(false);
        newNameField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refreshNewNameValidation(); }
            @Override public void removeUpdate(DocumentEvent e) { refreshNewNameValidation(); }
            @Override public void changedUpdate(DocumentEvent e) { refreshNewNameValidation(); }
        });

        JButton addButton = new JButton();
        addButton.setName("databases.add");
        ConfigurationUtils.styleProfileIconButton(addButton, ProfileActionIcon.NEW_PROFILE,
                GuiConstants.getToolBarIconSize());
        addButton.setToolTipText("Add database to the list");
        addButton.addActionListener(e -> addFromInputs());
        newNameField.addActionListener(e -> addFromInputs());
        newDescriptionField.addActionListener(e -> addFromInputs());

        add.add(new JLabel("Database name", JLabel.CENTER), "growx");
        add.add(new JLabel("Description", JLabel.CENTER), "growx, wrap");
        add.add(newNameField, "growx");
        add.add(newDescriptionField, "growx");
        add.add(addButton);
        add.add(helpButton("New database", false), "wrap");
        add.add(newStatus, "span, growx");
        return add;
    }

    private void addFromInputs() {
        if (loadFailed) {
            return;
        }
        String name = newNameField.getText().trim();
        newNameValidationActive = true;
        if (refreshNewNameValidation() != null) {
            return;
        }
        newNameValidationActive = false;
        String restoredName = savedNames.stream()
                .filter(saved -> saved.equalsIgnoreCase(name) && removedSavedNames.contains(saved))
                .findFirst().orElse(null);
        if (restoredName != null) {
            removedSavedNames.remove(restoredName);
        }
        addRow(name, newDescriptionField.getText().trim(), restoredName,
                restoredName == null ? null : savedDescriptions.getOrDefault(restoredName, ""));
        newNameField.setText("");
        newDescriptionField.setText("");
        newNameField.requestFocusInWindow();
    }

    private static String databaseNameValidationError(String name) {
        try {
            MariadbSqlIdentifiers.requireDatabaseName(name);
        } catch (IllegalArgumentException ex) {
            return ex.getMessage();
        }
        return null;
    }

    private String refreshNewNameValidation() {
        if (!newNameValidationActive) return null;
        String name = newNameField.getText().trim();
        String error = databaseNameValidationError(name);
        if (error == null) {
            synchronized (rows) {
                for (DatabaseRow existing : rows) {
                    if (existing.name().equalsIgnoreCase(name)) {
                        error = "'" + name + "' is already in the list.";
                        break;
                    }
                }
            }
        }
        newStatus.setText(error == null ? "" : error);
        newStatus.setVisible(error != null);
        return error;
    }

    private HelpButton helpButton(String title, boolean existing) {
        HelpButton help = new HelpButton();
        help.setToolTipText(title + " information");
        help.addActionListener(e -> {
            JPanel content = HelpDialog.content();
            content.add(HelpDialog.title(title));
            HelpDialog.addSubsection(content, "Database name");
            content.add(HelpDialog.paragraph("Required: 1–64 letters, digits, _ or $. "
                    + "The first character cannot be a digit; system names are reserved."));
            HelpDialog.addSubsection(content, "Description");
            content.add(HelpDialog.paragraph("Optional wizard note; it is not a MariaDB database comment."));
            HelpDialog.addSubsection(content, "Actions");
            content.add(HelpDialog.paragraph(existing
                    ? "Save creates or renames the database. Remove hides the row in this wizard; "
                            + "the database stays on the server."
                    : "Select + to add the database to the list."));
            HelpDialog.show(help, "MariaDB databases", content);
        });
        return help;
    }

    /** An editable dropdown over {@code field} (the Configuration panel's value-combo arrangement). */
    private JComboBox<String> editableCombo(JTextField field, java.util.function.Supplier<List<String>> choices) {
        JComboBox<String> combo = new JComboBox<>();
        combo.setEditable(true);
        combo.putClientProperty("JTextField.placeholderText",
                field.getClientProperty("JTextField.placeholderText"));
        ComboBoxEditor editor = new ComboBoxEditor() {
            @Override public java.awt.Component getEditorComponent() { return field; }
            @Override public Object getItem() { return field.getText(); }
            @Override public void setItem(Object item) {
                String text = item == null ? "" : item.toString();
                if (!rebuildingCombos && !field.getText().equals(text)) {
                    field.setText(text);
                }
            }
            @Override public void selectAll() { field.selectAll(); }
            @Override public void addActionListener(ActionListener listener) { field.addActionListener(listener); }
            @Override public void removeActionListener(ActionListener listener) { field.removeActionListener(listener); }
        };
        field.setBorder(null);
        boolean was = rebuildingCombos;
        rebuildingCombos = true;
        try {
            combo.setEditor(editor);
            ConfigurationUtils.styleComboEditor(combo);
        } finally {
            rebuildingCombos = was;
        }
        combo.setMinimumSize(new Dimension(0, combo.getMinimumSize().height));
        combo.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                boolean was = rebuildingCombos;
                rebuildingCombos = true;
                try {
                    combo.removeAllItems();
                    for (String choice : choices.get()) {
                        combo.addItem(choice);
                    }
                } finally {
                    rebuildingCombos = was;
                }
            }
            @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        return combo;
    }

    /** Appends a database row; {@code savedName == null} means not created yet (unsaved). */
    private void addRow(String name, String description, String savedName, String savedDescription) {
        JTextField nameField = new JTextField(name == null ? "" : name);
        JTextField descriptionField = new JTextField(description == null ? "" : description);
        nameField.putClientProperty("JTextField.placeholderText", "Database name");
        descriptionField.putClientProperty("JTextField.placeholderText", "Description");
        JLabel keyLabel = new JLabel("*");
        keyLabel.setOpaque(false);
        JButton save = new JButton();
        save.setName("databases.row.save");
        ConfigurationUtils.styleProfileIconButton(save, ProfileActionIcon.SAVE_PROFILE,
                GuiConstants.getToolBarIconSize());
        HelpButton help = helpButton("Database", true);
        help.setName("databases.row.help");
        JButton remove = new JButton();
        remove.setName("databases.row.remove");
        ConfigurationUtils.styleProfileIconButton(remove, ProfileActionIcon.DELETE_PROFILE,
                GuiConstants.getToolBarIconSize());
        remove.setToolTipText("Remove from the list (a saved database stays on the server)");

        JPanel row = new JPanel(new MigLayout("insets 2 4 2 4, gap 6 0, fillx, hidemode 3",
                DATABASE_COLUMNS));
        row.setName("databases.row");
        row.setOpaque(false);
        JComboBox<String> nameCombo = editableCombo(nameField, () -> nameChoices(nameField));
        JComboBox<String> descriptionCombo = editableCombo(descriptionField, () -> descriptionChoices(nameField));
        row.add(keyLabel);
        row.add(nameCombo, "w 0::, growx");
        row.add(descriptionCombo, "w 0::, growx");
        row.add(save);
        row.add(remove);
        row.add(help);
        row.setMinimumSize(new Dimension(0, 0));
        row.setAlignmentX(0f);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));

        DatabaseRow databaseRow = new DatabaseRow(row, nameField, descriptionField, keyLabel, save,
                savedName, savedDescription);
        save.addActionListener(e -> saveRowsInteractive(List.of(databaseRow)));
        remove.addActionListener(e -> removeRow(databaseRow));
        DocumentListener refresh = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refreshRow(databaseRow); }
            @Override public void removeUpdate(DocumentEvent e) { refreshRow(databaseRow); }
            @Override public void changedUpdate(DocumentEvent e) { refreshRow(databaseRow); }
        };
        nameField.getDocument().addDocumentListener(refresh);
        descriptionField.getDocument().addDocumentListener(refresh);
        synchronized (rows) {
            rows.add(databaseRow);
        }
        rowsPanel.add(row);
        refreshRow(databaseRow);
        rowsPanel.revalidate();
        rowsPanel.repaint();
    }

    private List<String> nameChoices(JTextField nameField) {
        List<String> choices = new ArrayList<>(savedNames);
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                if (row.savedName != null && !choices.contains(row.savedName)) {
                    choices.add(row.savedName);
                }
            }
        }
        return choices;
    }

    private List<String> descriptionChoices(JTextField nameField) {
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                if (row.nameField == nameField) {
                    return row.savedName == null || row.savedDescription.isEmpty()
                            ? Collections.emptyList() : List.of(row.savedDescription);
                }
            }
        }
        return Collections.emptyList();
    }

    private void removeRow(DatabaseRow target) {
        if (target.savedName != null) {
            int choice = JOptionPane.showConfirmDialog(panel,
                    "Remove '" + target.savedName + "' from this wizard's list?\n"
                            + "The database and its data will remain on the server.",
                    "Remove database", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice != JOptionPane.YES_OPTION) {
                return;
            }
            removedSavedNames.add(target.savedName);
        } else if (rows.size() == 1) {
            defaultRowRemoved = true;
        }
        synchronized (rows) {
            rows.remove(target);
        }
        rowsPanel.remove(target.panel);
        rowsPanel.revalidate();
        rowsPanel.repaint();
        refreshAll();
    }

    /** Re-evaluates the saved/unsaved state of a row (colour, asterisk, Save enablement). */
    private void refreshRow(DatabaseRow row) {
        boolean unsaved = row.isUnsaved();
        boolean invalid = row.validationError() != null;
        Color stateColor = unsaved ? GuiColors.getUnsaved() : GuiColors.getSaved();
        row.keyLabel.setForeground(stateColor);
        row.keyLabel.setText(unsaved ? "*" : "");
        row.nameField.setForeground(invalid ? GuiColors.getContrastRed()
                : row.isNameUnsaved() ? GuiColors.getUnsaved() : GuiColors.getSaved());
        row.descriptionField.setForeground(row.isDescriptionUnsaved() ? GuiColors.getUnsaved() : GuiColors.getSaved());
        row.saveButton.setEnabled(!loadFailed && unsaved && !invalid);
        row.saveButton.setToolTipText(unsaved ? "Save: create or rename this database on the server"
                : "Saved");
        refreshAll();
    }

    private void refreshAll() {
        if (globalSave != null) {
            globalSave.setEnabled(!loadFailed && !unsavedRows().isEmpty());
        }
        refreshNewNameValidation();
        applyFilter();
        fireChangeListeners();
    }

    private List<DatabaseRow> unsavedRows() {
        List<DatabaseRow> result = new ArrayList<>();
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                if (row.isUnsaved()) {
                    result.add(row);
                }
            }
        }
        return result;
    }

    /** Applies the search text and the Unsaved / Saved checkboxes to the visible rows. */
    private void applyFilter() {
        if (search == null || unsavedBox == null) {
            return;
        }
        String query = search.getSearchText().trim();
        searchMatches.clear();
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                boolean unsaved = row.isUnsaved();
                boolean stateVisible = unsaved ? unsavedBox.isSelected() : savedBox.isSelected();
                int previousCount = searchMatches.size();
                if (stateVisible && !query.isEmpty()) {
                    collectMatches(row, row.nameField, query);
                    collectMatches(row, row.descriptionField, query);
                }
                row.panel.setVisible(stateVisible && (query.isEmpty() || searchMatches.size() > previousCount));
            }
        }
        searchNavigator.setMatchCount(searchMatches.size());
        paintSearchMatches();
        rowsPanel.revalidate();
        rowsPanel.repaint();
    }

    private void collectMatches(DatabaseRow row, JTextField field, String query) {
        String text = field.getText();
        for (int offset = 0; offset <= text.length() - query.length();) {
            if (text.regionMatches(true, offset, query, 0, query.length())) {
                searchMatches.add(new DatabaseSearchMatch(row, field, offset, query.length()));
                offset += query.length();
            } else {
                offset++;
            }
        }
    }

    private void navigateSearch(boolean next) {
        searchNavigator.navigate(next);
        paintSearchMatches();
        showActiveSearchMatch();
    }

    private void paintSearchMatches() {
        searchHighlights.forEach((field, tags) -> tags.forEach(field.getHighlighter()::removeHighlight));
        searchHighlights.clear();
        for (int i = 0; i < searchMatches.size(); i++) {
            DatabaseSearchMatch match = searchMatches.get(i);
            try {
                Object tag = match.field().getHighlighter().addHighlight(match.offset(),
                        match.offset() + match.length(), i == searchNavigator.activeIndex()
                                ? SearchValueHighlight.PAINTER_ACTIVE : SearchValueHighlight.PAINTER);
                searchHighlights.computeIfAbsent(match.field(), field -> new ArrayList<>()).add(tag);
            } catch (BadLocationException ex) {
                throw new IllegalStateException("Invalid database search match", ex);
            }
        }
        search.setMatchIndicatorText(searchNavigator.indicator());
        search.setChevronsVisible(searchNavigator.hasMatches());
    }

    private void showActiveSearchMatch() {
        if (!searchNavigator.hasMatches()) return;
        DatabaseRow row = searchMatches.get(searchNavigator.activeIndex()).row();
        row.panel.scrollRectToVisible(new java.awt.Rectangle(0, 0, row.panel.getWidth(), row.panel.getHeight()));
    }

    // ------------------------------------------------------------------
    // Saving
    // ------------------------------------------------------------------

    /** Row / global Save buttons: saves the rows and reports failures in a dialog. */
    private void saveRowsInteractive(List<DatabaseRow> targets) {
        Window parent = SwingUtilities.getWindowAncestor(panel);
        if (!saveRows(parent, boundContext, targets)) {
            return;
        }
        if (boundContext != null && !targets.isEmpty()) {
            boundContext.setPrimaryDatabase(firstSavedName());
        }
    }

    private String firstSavedName() {
        synchronized (rows) {
            return rows.isEmpty() ? null : rows.get(0).name();
        }
    }

    /**
     * Saves the given rows (admin test first). Failures are shown in a dialog;
     * saved rows turn Saved even when others fail.
     *
     * @return {@code true} when every row is saved
     */
    private boolean saveRows(Window parent, WizardContext context, List<DatabaseRow> targets) {
        if (loadFailed) {
            showMessage(parent, LOAD_ERROR, JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (targets.isEmpty()) {
            return true;
        }
        for (DatabaseRow row : targets) {
            String error = row.validationError();
            if (error != null) {
                showMessage(parent, "'" + row.name() + "': " + error, JOptionPane.ERROR_MESSAGE);
                return false;
            }
        }
        if (context == null || context.getName() == null || context.getName().isBlank()) {
            showMessage(parent, "Name the profile first.", JOptionPane.ERROR_MESSAGE);
            return false;
        }
        MariadbProvisioningService service;
        try {
            service = serviceFactory.create(context);
        } catch (Exception ex) {
            showMessage(parent, "Cannot load the profile's provisioning service:\n" + ex.getMessage(),
                    JOptionPane.ERROR_MESSAGE);
            return false;
        }
        String adminUser = adminUserField.getText().trim();
        String adminPassword = new String(adminPasswordField.getPassword());
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        try {
            WizardBusy.call(parent, "Saving databases ...", () -> {
                if (context.isAttachToExistingProfile()) {
                    // Attach-session gate (§2.3): the server must already be
                    // running — a stopped/unverified instance is an explicit
                    // error, never an auto-start.
                    MariadbProvisioningService.ProvisioningResult gate =
                            service.requireInstanceRunning(null);
                    if (gate.isFailure()) {
                        errors.add(gate.error());
                        return Boolean.FALSE;
                    }
                }
                if (!performAdminTest(service, adminUser, adminPassword)) {
                    errors.add("Admin access failed: " + adminError);
                    return Boolean.FALSE;
                }
                for (DatabaseRow row : targets) {
                    saveRowOnServer(service, row, errors);
                }
                return Boolean.TRUE;
            });
        } catch (Exception ex) {
            showMessage(parent, "Saving the databases failed: " + ex.getMessage(), JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (!errors.isEmpty()) {
            showMessage(parent, String.join("\n", errors), JOptionPane.ERROR_MESSAGE);
            return false;
        }
        return true;
    }

    /** Creates, renames or just re-baselines one row; adds a message to {@code errors} on failure. */
    private void saveRowOnServer(MariadbProvisioningService service, DatabaseRow row, List<String> errors) {
        String name = row.name();
        String description = row.description();
        try {
            MariadbProvisioningService.ProvisioningResult result = null;
            if (row.savedName == null) {
                result = service.createDatabase(name, null);
            } else if (!row.savedName.equalsIgnoreCase(name)) {
                result = service.renameDatabase(row.savedName, name, null);
            }
            if (result != null && result.isFailure()) {
                errors.add("'" + name + "': " + result.error());
                return;
            }
        } catch (Exception ex) {
            errors.add("'" + name + "': " + ex.getMessage());
            return;
        }
        WizardBusy.edt(() -> {
            if (row.savedName != null) {
                savedDescriptions.remove(row.savedName);
                savedNames.remove(row.savedName);
            }
            row.savedName = name;
            row.savedDescription = description;
            savedDescriptions.put(name, description);
            if (!savedNames.contains(name)) {
                savedNames.add(name);
            }
            refreshRow(row);
        });
    }

    /** Reloads the databases saved in the profile; unsaved rows and edits are discarded. */
    private void resetToSaved() {
        if (!loadSavedNames(boundContext)) {
            refreshAll();
            return;
        }
        removedSavedNames.clear();
        defaultRowRemoved = false;
        rowsPanel.setVisible(true);
        rowsProfileName = boundContext.getName();
        rowsContext = boundContext;
        rebuildRows(boundContext, Collections.emptyList());
    }

    // ------------------------------------------------------------------
    // WizardStep contract
    // ------------------------------------------------------------------

    @Override
    public String getId() {
        return "mariadb-databases";
    }

    @Override
    public String getTitle() {
        return "Databases";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.DATABASE;
    }

    @Override
    public JComponent getPanel() {
        return panel;
    }

    @Override
    public void onEnter(WizardContext context) {
        String profileName = context == null ? null : context.getName();
        boolean profileChanged = !Objects.equals(draftProfileName, profileName);
        boolean retrying = loadFailed && rowsContext == context && Objects.equals(rowsProfileName, profileName);
        boolean switchedProfile = rowsContext == context && rowsProfileName != null
                && !Objects.equals(rowsProfileName, profileName);
        boundContext = context;
        if (!loadSavedNames(context)) {
            rowsPanel.setVisible(rowsContext == context && Objects.equals(rowsProfileName, profileName));
            refreshAll();
            return;
        }
        if (profileChanged) {
            draftProfileName = profileName;
            removedSavedNames.clear();
            defaultRowRemoved = false;
            savedDescriptions.clear();
        }
        List<WizardContext.DatabaseDraft> drafts = retrying && !rows.isEmpty()
                ? collectDrafts(false)
                : context == null || switchedProfile ? Collections.emptyList() : context.getDatabasesDraft();
        rowsPanel.setVisible(true);
        rowsProfileName = profileName;
        rowsContext = context;
        rebuildRows(context, drafts);
        seedAdminCredentials(context);
    }

    /** Reads saved database names without replacing the previous snapshot on failure. */
    private boolean loadSavedNames(WizardContext context) {
        if (context == null) {
            setLoadFailed(true);
            return false;
        }
        try {
            MariadbProfile profile = serviceFactory.create(context).getProfile();
            profile.requireReadableMetadata();
            List<String> loaded = new ArrayList<>();
            for (MariadbProfile.DatabaseInfo info : profile.getCreatedDatabases()) {
                if (info != null && info.name != null && !info.name.isBlank()) {
                    loaded.add(info.name);
                }
            }
            savedNames.clear();
            savedNames.addAll(loaded);
            setLoadFailed(false);
            return true;
        } catch (Exception ex) {
            LOG.warn("Cannot load saved databases for MariaDB profile '{}' ({})",
                    context.getName(), ex.getClass().getSimpleName());
            setLoadFailed(true);
            return false;
        }
    }

    private void setLoadFailed(boolean failed) {
        loadFailed = failed;
        loadStatus.setVisible(failed);
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                row.saveButton.setEnabled(!failed && row.isUnsaved() && row.validationError() == null);
            }
        }
    }

    /** Rebuilds the rows: the drafts (saved when the profile has them), then the other saved databases. */
    private void rebuildRows(WizardContext context, List<WizardContext.DatabaseDraft> drafts) {
        synchronized (rows) {
            rows.clear();
        }
        rowsPanel.removeAll();
        List<String> remainingSaved = new ArrayList<>(savedNames);
        for (WizardContext.DatabaseDraft draft : drafts) {
            if (draft.name() != null && removedSavedNames.contains(draft.name())) {
                continue;
            }
            String saved = savedNames.stream().filter(n -> n.equalsIgnoreCase(draft.name())).findFirst().orElse(null);
            remainingSaved.remove(saved);
            String savedDescription = saved == null ? null : savedDescriptions.computeIfAbsent(saved,
                    name -> draft.description() == null ? "" : draft.description());
            addRow(draft.name(), draft.description(), saved, savedDescription);
        }
        for (String saved : remainingSaved) {
            if (removedSavedNames.contains(saved)) {
                continue;
            }
            String description = savedDescriptions.getOrDefault(saved, "");
            addRow(saved, description, saved, description);
        }
        synchronized (rows) {
            if (rows.isEmpty() && removedSavedNames.isEmpty() && !defaultRowRemoved
                    && context != null && context.getName() != null && !context.getName().isBlank()) {
                addRow(context.getName().trim(), "", null, null);
            }
        }
        refreshAll();
    }

    private void seedAdminCredentials(WizardContext context) {
        if (context == null) {
            return;
        }
        if (context.getAdminUsername() != null) {
            adminUserField.setText(context.getAdminUsername());
        }
        if (context.getAdminPassword() != null) {
            adminPasswordField.setText(context.getAdminPassword());
        }
    }

    @Override
    public String validate(WizardContext context) {
        if (loadFailed) {
            return LOAD_ERROR;
        }
        List<DatabaseRow> snapshot;
        synchronized (rows) {
            snapshot = new ArrayList<>(rows);
        }
        if (snapshot.isEmpty()) {
            return "Add at least one database (the node database).";
        }
        for (DatabaseRow row : snapshot) {
            if (row.validationError() == null) {
                return null;
            }
        }
        return snapshot.get(0).validationError();
    }

    @Override
    public void onExit(WizardContext context) {
        if (context == null || loadFailed) {
            return;
        }
        context.setDatabasesDraft(collectDrafts(true));
        context.setAdminUsername(adminUserField.getText().trim());
        context.setAdminPassword(new String(adminPasswordField.getPassword()));
    }

    private List<WizardContext.DatabaseDraft> collectDrafts(boolean validOnly) {
        List<WizardContext.DatabaseDraft> drafts = new ArrayList<>();
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                if (!validOnly || row.validationError() == null) {
                    drafts.add(new WizardContext.DatabaseDraft(row.name(), row.description()));
                }
            }
        }
        return drafts;
    }

    @Override
    public void addChangeListener(java.util.function.Consumer<WizardContext> listener) {
        changeListeners.add(listener);
    }

    private void fireChangeListeners() {
        for (java.util.function.Consumer<WizardContext> listener : changeListeners) {
            listener.accept(boundContext);
        }
    }

    /**
     * Save &amp; Next: saves every unsaved database (admin access is tested
     * first). Failures are reported in a dialog and keep the user here.
     *
     * @return {@code true} to stay on this step, {@code false} to advance
     */
    @Override
    public boolean performPrimaryAction(Window parent, WizardContext context) {
        if (loadFailed || context == null || context.getName() == null || context.getName().isBlank()) {
            return true;
        }
        onExit(context);
        List<DatabaseRow> targets = unsavedRows();
        if (!saveRows(parent, context, targets)) {
            return true;
        }
        onExit(context);
        context.setPrimaryDatabase(firstSavedName());
        return false;
    }

    /** @return {@code true} when the admin access is usable (otherwise {@link #adminError} is set) */
    private boolean performAdminTest(MariadbProvisioningService service, String adminUser, String adminPassword) {
        try {
            if (!adminUser.isEmpty()) {
                service.setAdminCredentials(adminUser, adminPassword);
            }
            MariadbProvisioningService.ProvisioningResult admin =
                    service.testAdminAccess((message, progress) -> showAdminStatus(null, message));
            if (admin.isFailure()) {
                adminError = admin.error();
                showAdminStatus(GuiColors.getContrastRed(), "Test failed: " + admin.error());
                return false;
            }
            showAdminStatus(GuiColors.getStatusConsistent(), "Admin access OK");
            return true;
        } catch (Exception ex) {
            adminError = ex.getMessage();
            showAdminStatus(GuiColors.getContrastRed(), "Test failed: " + ex.getMessage());
            return false;
        }
    }

    /** Updates the admin status line (EDT-safe); a null colour keeps the current one. */
    private void showAdminStatus(Color color, String text) {
        WizardBusy.edt(() -> {
            if (color != null) {
                adminStatus.setForeground(color);
            }
            adminStatus.setText(text);
        });
    }

    @Override
    public String getPrimaryButtonLabel(WizardContext context) {
        return unsavedRows().isEmpty() ? null : PRIMARY_LABEL;
    }

    /**
     * Whether any database row is unsaved (not created yet, or edited after the
     * last save). This is the host dirty/close contract (redesign plan §3.4): the
     * Configuration panel and the container's close-warn ask this before the
     * editor is discarded. The predicate is {@link DatabaseRow#isUnsaved()} — the
     * same rows the editor draws with the {@code *} marker — except the untouched
     * auto-generated default row, which the wizard discards silently on close and
     * the host contract has never warned about (see
     * {@link #isUntouchedDefaultRow}).
     *
     * @return {@code true} when at least one database row is unsaved
     */
    public boolean hasUnsavedChanges() {
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                if (row.isUnsaved() && !isUntouchedDefaultRow(row)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Guard for leaving this step with unsaved database rows (redesign plan §2.2).
     * <p>
     * When the step holds unsaved rows — a new database the user has not yet
     * created, or an edit made after the last save — the user is offered
     * Save / Discard / Cancel before the wizard navigates away. Save and Discard
     * both allow the wizard to leave this step; only Cancel keeps it here.
     * </p>
     * <p>
     * The untouched auto-generated default row is not a pending change
     * ({@link #hasUnsavedChanges()} excludes it), so a fresh attach session that
     * never edited a row never sees this dialog.
     * </p>
     *
     * @param parent  the wizard dialog (the window parent for the prompt)
     * @param context the current wizard context
     * @return {@code true} when the wizard may leave this step; {@code false} to stay
     */
    @Override
    public boolean confirmExit(java.awt.Window parent, WizardContext context) {
        if (!hasUnsavedChanges()) {
            return true;
        }
        Object[] choices = { "Save", "Discard", "Cancel" };
        int result = JOptionPane.showOptionDialog(parent,
                "You have unsaved database changes.\n\n"
                        + "Save creates them on the server; Discard reverts to the last saved state.",
                "Unsaved changes", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, choices, choices[0]);
        if (result == 0) {
            // "Save": commit the pending drafts to the server (the step's primary
            // action). performPrimaryAction returns true to stay (failure) and
            // false to advance (success), so invert it for the confirmExit contract.
            return !performPrimaryAction(parent, context);
        }
        if (result == 1) {
            // "Discard": revert the step's unsaved rows to the last saved baseline.
            discardUnsavedRows();
            return true;
        }
        // Cancel (index 2) blocks the navigation; the wizard stays on this step.
        return false;
    }

    /**
     * Reverts the step's unsaved database rows to the last saved baseline
     * (redesign plan §2.2, the "Discard" choice of {@link #confirmExit}).
     * <p>
     * The removed-saved set and the default-row flag are reset and the rows are
     * rebuilt from the saved database names with no drafts re-applied, so any new
     * or edited row the user had not saved is dropped from the editor. The wizard
     * context's drafts are left untouched; they are re-collected on the next
     * {@link #onExit(WizardContext)}.
     * </p>
     */
    private void discardUnsavedRows() {
        removedSavedNames.clear();
        defaultRowRemoved = false;
        WizardContext ctx = rowsContext != null ? rowsContext : boundContext;
        rebuildRows(ctx, Collections.emptyList());
    }

    /**
     * The untouched default database row (named after the profile, no
     * description, never created) that {@link #rebuildRows} auto-generates when
     * the profile has no saved databases. It is a UI affordance, not a user
     * change: the wizard discards it silently on close and the legacy host
     * close-warn never counted it, so the host dirty contract must not warn
     * about it either (the same rule as the users step's default
     * {@code signum@localhost} row).
     *
     * @param row the row to test (never null)
     * @return {@code true} when the row is exactly the untouched default
     */
    private boolean isUntouchedDefaultRow(DatabaseRow row) {
        return row.savedName == null
                && row.savedDescription.isEmpty()
                && draftProfileName != null && !draftProfileName.trim().isEmpty()
                && draftProfileName.trim().equals(row.name())
                && row.description().isEmpty();
    }

    /**
     * Tests the admin access standalone (the "Test access" button) and shows
     * the result in the admin section.
     *
     * @param parent the wizard dialog (nullable)
     */
    public void testAdminAccess(Window parent) {
        if (boundContext == null || boundContext.getName() == null || boundContext.getName().isBlank()) {
            showMessage(parent, "Name the profile first.", JOptionPane.ERROR_MESSAGE);
            return;
        }
        Window owner = parent != null ? parent : SwingUtilities.getWindowAncestor(panel);
        String user = adminUserField.getText().trim();
        String password = new String(adminPasswordField.getPassword());
        try {
            MariadbProvisioningService service = serviceFactory.create(boundContext);
            WizardBusy.call(owner, "Testing admin access ...", () -> performAdminTest(service, user, password));
        } catch (Exception ex) {
            showAdminStatus(GuiColors.getContrastRed(), "Failed: " + ex.getMessage());
        }
    }

    private static void showMessage(Window parent, String text, int messageType) {
        // Without a wizard parent (headless unit tests) a modal dialog would block.
        if (parent == null) {
            return;
        }
        try {
            JOptionPane.showMessageDialog(parent, text, "Databases", messageType);
        } catch (java.awt.HeadlessException ex) {
            // Headless environment: nothing to show.
        }
    }
}
