package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProfile;
import application.module.database.profile.PostgresProvisioningService;
import application.module.database.profile.PostgresProvisioningService.ProvisioningResult;
import application.module.database.profile.PostgresSqlIdentifiers;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardScrollPane;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.CustomDrawingIcon;
import application.utils.gui.CustomDrawings;
import application.utils.gui.GuiColors;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.HoverScaleIcon;
import application.utils.gui.GuiConstants;
import application.utils.gui.ProfileActionIcon;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchPanel;
import application.utils.gui.CheckboxGroupPanel;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.JScrollPane;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * PostgreSQL profile wizard step — <b>Databases</b>: lists and creates the
 * application databases of the profile's local PostgreSQL instance.
 * <p>
 * Two-state model, as in the MariaDB databases step: a database is <b>Saved</b>
 * when it exists on the server (recorded as the row's saved name), otherwise
 * <b>Unsaved</b> (marked {@code *} and coloured {@code getUnsaved()}). A row is
 * saved with its own Save button, or all unsaved rows with the global Save or
 * the primary <b>Save &amp; Next</b> button (which runs
 * {@link PostgresProvisioningService#createDatabases}). Leaving the step with
 * unsaved rows offers Save / Discard / Cancel. The service factory is injectable
 * so headless tests drive the exact provisioning calls without a server.
 * </p>
 */
public class PostgresDatabasesStep implements WizardStep {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresDatabasesStep.class);
    private static final String LOAD_ERROR = "Cannot load the profile. Check the instance and retry.";

    /** The primary button label while unsaved databases exist. */
    public static final String PRIMARY_LABEL = "Save & Next";
    /** The per-row MigLayout columns: marker, name, description, Save, Remove. */
    private static final String ROW_COLUMNS = "[12!][0:0:,grow,fill][0:0:,grow,fill]"
            + "[sizegroup actions,fill][sizegroup actions,fill][]";

    /** One database row: editable name + description, the {@code *} marker and the saved baseline. */
    private static final class DatabaseRow {
        final JPanel panel;
        final JTextField nameField;
        final JTextField descriptionField;
        final JLabel keyLabel;
        final JButton saveButton;
        /** The name saved on the server; {@code null} while the database was never created. */
        String savedName;

        DatabaseRow(JPanel panel, JTextField nameField, JTextField descriptionField,
                JLabel keyLabel, JButton saveButton, String savedName) {
            this.panel = panel;
            this.nameField = nameField;
            this.descriptionField = descriptionField;
            this.keyLabel = keyLabel;
            this.saveButton = saveButton;
            this.savedName = savedName;
        }

        String name() {
            return nameField.getText() == null ? "" : nameField.getText().trim();
        }

        String description() {
            return descriptionField.getText() == null ? "" : descriptionField.getText().trim();
        }

        /** Unsaved: never created, or the name changed after the last save. */
        boolean isUnsaved() {
            return savedName == null || !savedName.equals(name());
        }

        String validationError() {
            try {
                PostgresSqlIdentifiers.requireDatabaseName(name());
                return null;
            } catch (IllegalArgumentException ex) {
                return ex.getMessage();
            }
        }
    }
    private final JPanel panel = new JPanel(new BorderLayout(0, 8)) {
        @Override
        public Dimension getPreferredSize() {
            return new Dimension(super.getMinimumSize().width, super.getPreferredSize().height);
        }
    };
    private final List<DatabaseRow> rows = new ArrayList<>();
    private final RowTablePanel rowsPanel = new RowTablePanel(null, 1, 0);
    private final List<Consumer<WizardContext>> changeListeners = new ArrayList<>();
    private final ServiceFactory serviceFactory;

    private JTextField adminUserField;
    private JPasswordField adminPasswordField;
    private JTextField adminStatus;
    private JButton globalSave;
    private JButton resetSaved;
    private JButton adminToggle;
    private JTextField newNameField;
    private JLabel newStatus;
    private JTextField newDescriptionField;
    private SearchMatchPanel search;
    private JCheckBox showUnsaved;
    private JCheckBox showSaved;
    private JPanel header;
    private JComponent[] headingComponents = new JComponent[0];
    private JComponent filterRow;
    private WizardContext boundContext;
    private WizardContext renderedContext;
    private String renderedProfileName;
    private boolean loadFailed;
    private PostgresProvisioningService attachedService;

    /** Builds the provisioning service for the wizard's profile. */
    @FunctionalInterface
    public interface ServiceFactory {

        /**
         * @param context the shared wizard context (the profile name is known)
         * @return the service to provision with
         * @throws Exception when the profile cannot be loaded
         */
        PostgresProvisioningService create(WizardContext context) throws Exception;
    }

    /** Production wiring: the profile's own provisioning service. */
    public PostgresDatabasesStep() {
        this(PostgresDatabasesStep::defaultService);
    }

    /**
     * @param serviceFactory injectable provisioning service builder (tests
     *                       capture the exact database list)
     */
    public PostgresDatabasesStep(ServiceFactory serviceFactory) {
        this.serviceFactory = serviceFactory;
        buildUi();
    }

    /** The production service factory: the profile's metadata, real connection. */
    public static PostgresProvisioningService defaultService(WizardContext context) throws Exception {
        String profileName = context == null ? null : context.getName();
        if (profileName == null || profileName.isBlank()) {
            throw new IllegalArgumentException("The profile name is missing.");
        }
        PostgresProfile profile = PostgresProfile.loadExisting(profileName);
        return context.isAttachToExistingProfile()
                ? PostgresProvisioningService.forAttachedProfile(profile)
                : PostgresProvisioningService.production(profile);
    }

    private PostgresProvisioningService serviceFor(WizardContext context) throws Exception {
        if (!context.isAttachToExistingProfile()) return serviceFactory.create(context);
        if (attachedService == null) throw new IllegalStateException(LOAD_ERROR);
        return attachedService;
    }

    private void buildUi() {
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        javax.swing.JEditorPane title = WizardTexts.responsiveHeading("Databases");
        title.setMinimumSize(new Dimension(0, 0));
        javax.swing.JEditorPane intro = WizardTexts.responsiveInfo(
                "Create the databases this node needs on the local PostgreSQL server.<br>"
                        + "The first row is the node database (usually the profile name). "
                        + "Unsaved databases are marked with *.");
        intro.setMinimumSize(new Dimension(0, 0));
        header = new JPanel(new MigLayout("fillx, wrap, insets 0", "[grow]", "[]28[]"));
        header.setOpaque(false);
        header.add(title, "growx");
        header.add(intro, "growx");
        headingComponents = new JComponent[] { title, intro };
        panel.add(header, BorderLayout.NORTH);

        JPanel body = new JPanel(new BorderLayout(0, 8));
        body.setOpaque(false);

        JPanel admin = new JPanel(new MigLayout("fillx, wrap 2, insets 0 4 4 4, gap 6 4, hidemode 3",
                "[::120][grow,fill]", "[]"));
        admin.setOpaque(false);
        admin.setBorder(BorderFactory.createTitledBorder("Admin access"));
        admin.setAlignmentX(0f);
        admin.setMaximumSize(new Dimension(Integer.MAX_VALUE, admin.getPreferredSize().height));
        adminUserField = new JTextField("postgres", 12);
        adminPasswordField = new JPasswordField(12);
        JButton testAccess = new JButton("Test access");
        testAccess.addActionListener(e -> testAdminAccess());
        adminStatus = new JTextField();
        adminStatus.setEditable(false);
        adminStatus.setFocusable(false);
        admin.add(new JLabel("User"));
        admin.add(adminUserField, "growx");
        admin.add(new JLabel("Password"));
        admin.add(adminPasswordField, "growx");
        admin.add(testAccess, "skip 1, split 3, aligny top");
        admin.add(adminStatus, "w 0::, growx");
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(0f);
        resetSaved = new JButton();
        resetSaved.setName("databases.resetSaved");
        ConfigurationUtils.styleProfileIconButton(resetSaved, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        resetSaved.setToolTipText("Reset to Saved: reload the saved databases (unsaved rows are discarded)");
        resetSaved.addActionListener(e -> resetToSaved());
        resetSaved.setEnabled(false);
        actions.add(resetSaved);
        globalSave = new JButton();
        globalSave.setName("databases.saveAll");
        ConfigurationUtils.styleProfileIconButton(globalSave, FontAwesome.FLOPPY_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        globalSave.setToolTipText("Save: create all unsaved databases on the server");
        globalSave.addActionListener(e -> saveRowsInteractive(unsavedRows()));
        globalSave.setEnabled(false);
        actions.add(globalSave);
        adminToggle = new JButton();
        adminToggle.setName("databases.adminToggle");
        adminToggle.setFocusPainted(false);
        adminToggle.getAccessibleContext().setAccessibleName("Admin access");
        updateAdminToggle(false);
        adminToggle.addActionListener(e -> {
            admin.setVisible(!admin.isVisible());
            updateAdminToggle(admin.isVisible());
            body.revalidate();
        });
        actions.add(adminToggle);
        admin.setVisible(false);

        search = new SearchMatchPanel("Filter by database name or description.");
        search.setSearchTextListener(text -> applyFilter());
        CheckboxGroupPanel stateFilter = new CheckboxGroupPanel("Show values");
        showUnsaved = stateFilter.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        showSaved = stateFilter.addCheckbox("Saved", GuiColors.getSaved(), true);
        stateFilter.setChangeListener(button -> applyFilter());
        HelpButton valuesHelp = new HelpButton();
        valuesHelp.setToolTipText("Show values information");
        valuesHelp.addActionListener(e -> HelpDialog.showValues(valuesHelp,
                "Choose which databases to show. A database is saved when it exists on the server "
                        + "under its current name; the search matches names and descriptions.",
                List.of(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "Not created yet or renamed after the last save; marked with *."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "Created on the server and unchanged."))));
        stateFilter.add(valuesHelp);
        JPanel toolbar = new JPanel();
        toolbar.setLayout(new BoxLayout(toolbar, BoxLayout.Y_AXIS));
        toolbar.setOpaque(false);
        toolbar.add(actions);
        toolbar.add(admin);
        filterRow = ConfigurationUtils.compactSearchFilterRow(stateFilter, search);
        toolbar.add(filterRow);
        body.add(toolbar, BorderLayout.NORTH);

        rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
        rowsPanel.setOpaque(false);
        rowsPanel.setMinimumSize(new Dimension(0, 0));
        JPanel rowsHolder = new JPanel(new BorderLayout());
        rowsHolder.setOpaque(false);
        rowsHolder.add(rowsPanel.createLayer(), BorderLayout.NORTH);
        JScrollPane scroll = new WizardScrollPane(rowsHolder,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setName("databases.scroll");
        scroll.setMinimumSize(new Dimension(0, 40));
        scroll.setPreferredSize(new Dimension(0, 145));
        scroll.setBorder(BorderFactory.createEmptyBorder());
        JPanel columns = new JPanel(new MigLayout("insets 2 4, gap 6 0", ROW_COLUMNS));
        columns.setOpaque(false);
        columns.add(Box.createHorizontalStrut(12));
        columns.add(new JLabel("Database name", JLabel.CENTER), "growx");
        columns.add(new JLabel("Description", JLabel.CENTER), "growx");
        scroll.setColumnHeaderView(columns);
        JPanel added = new JPanel(new BorderLayout());
        added.setOpaque(false);
        added.setAlignmentX(0f);
        added.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        added.setBorder(BorderFactory.createTitledBorder("Added databases"));
        added.add(scroll, BorderLayout.CENTER);
        body.add(added, BorderLayout.CENTER);

        panel.add(body, BorderLayout.CENTER);

        JPanel add = new JPanel(new MigLayout("fillx, insets 4 4 0 4, gap 6 4, hidemode 3",
                "[grow 50,fill][grow 50,fill][]"));
        add.setOpaque(false);
        add.setBorder(BorderFactory.createTitledBorder("New database"));
        newNameField = new JTextField();
        newNameField.setName("databases.newName");
        newDescriptionField = new JTextField();
        newDescriptionField.setName("databases.newDescription");
        newNameField.addActionListener(e -> addFromInput());
        newDescriptionField.addActionListener(e -> addFromInput());
        JButton addButton = new JButton();
        addButton.setName("databases.add");
        ConfigurationUtils.styleProfileIconButton(addButton, ProfileActionIcon.NEW_PROFILE,
                GuiConstants.getToolBarIconSize());
        addButton.setToolTipText("Add database to the list");
        addButton.addActionListener(e -> addFromInput());
        add.add(new JLabel("Database name", JLabel.CENTER), "growx");
        add.add(new JLabel("Description", JLabel.CENTER), "growx, wrap");
        add.add(newNameField, "growx");
        add.add(newDescriptionField, "growx");
        add.add(addButton, "wrap");
        newStatus = new JLabel();
        newStatus.setName("databases.newStatus");
        newStatus.setForeground(GuiColors.getContrastRed());
        newStatus.setVisible(false);
        add.add(newStatus, "span, growx");
        panel.add(add, BorderLayout.SOUTH);
    }

    private void updateAdminToggle(boolean expanded) {
        CustomDrawings.Symbol chevron = expanded ? CustomDrawings.Chevron.UP : CustomDrawings.Chevron.DOWN;
        CustomDrawingIcon icon = new CustomDrawingIcon(chevron, null, 1.2f * HoverScaleIcon.DEFAULT_SCALE);
        ConfigurationUtils.styleProfileIconButton(adminToggle, icon, icon);
        adminToggle.setToolTipText(expanded ? "Hide admin access" : "Show admin access");
    }

    /** Drops never-saved rows and restores renamed saved rows to their saved name. */
    private void resetToSaved() {
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                if (row.savedName != null && !row.savedName.equals(row.name())) {
                    row.nameField.setText(row.savedName);
                }
            }
        }
        discardUnsavedRows();
    }

    private HelpButton rowHelp() {
        HelpButton help = new HelpButton();
        help.setName("databases.row.help");
        help.setToolTipText("Database information");
        help.addActionListener(e -> {
            JPanel content = HelpDialog.content();
            content.add(HelpDialog.title("Database"));
            HelpDialog.addSubsection(content, "Database name");
            content.add(HelpDialog.paragraph("Required: a valid PostgreSQL identifier; system names are reserved."));
            HelpDialog.addSubsection(content, "Description");
            content.add(HelpDialog.paragraph("Optional wizard note; it is not stored on the server."));
            HelpDialog.addSubsection(content, "Actions");
            content.add(HelpDialog.paragraph("Save creates the database. Remove hides the row in this wizard; "
                    + "the database stays on the server."));
            HelpDialog.show(help, "PostgreSQL databases", content);
        });
        return help;
    }

    /** Removes the wizard title and introduction when the step is hosted by a titled section. */
    public void hideEmbeddedHeading() {
        for (JComponent component : headingComponents) {
            header.remove(component);
        }
        header.setVisible(false);
        header.revalidate();
    }

    /** Applies the hosting panel's search text and state filter; the step's own filter row is hidden. */
    public void setExternalFilter(String text, boolean showUnsavedRows, boolean showSavedRows) {
        filterRow.setVisible(false);
        showUnsaved.setSelected(showUnsavedRows);
        showSaved.setSelected(showSavedRows);
        search.getSearchField().setText(text == null ? "" : text);
        applyFilter();
    }

    /** Appends a visible database row; {@code savedName == null} means unsaved. */
    private void addRow(String name, String description, String savedName) {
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
        JButton remove = new JButton();
        remove.setName("databases.row.remove");
        ConfigurationUtils.styleProfileIconButton(remove, ProfileActionIcon.DELETE_PROFILE,
                GuiConstants.getToolBarIconSize());
        remove.setToolTipText("Remove from the list (a saved database stays on the server)");

        JPanel row = new JPanel(new MigLayout("insets 2 4 2 4, gap 6 0, fillx, hidemode 3", ROW_COLUMNS));
        row.setName("databases.row");
        row.setOpaque(false);
        row.add(keyLabel);
        row.add(nameField, "w 0::, growx");
        row.add(descriptionField, "w 0::, growx");
        row.add(save);
        row.add(remove);
        row.add(rowHelp());
        row.setMinimumSize(new Dimension(0, 0));
        row.setAlignmentX(0f);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));

        DatabaseRow databaseRow = new DatabaseRow(row, nameField, descriptionField, keyLabel, save, savedName);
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

    private void removeRow(DatabaseRow target) {
        if (target.savedName != null) {
            int choice = JOptionPane.showConfirmDialog(panel,
                    "Remove '" + target.savedName + "' from this wizard's list?\n"
                            + "The database and its data will remain on the server.",
                    "Remove database", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice != JOptionPane.YES_OPTION) {
                return;
            }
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
        row.keyLabel.setForeground(unsaved ? GuiColors.getUnsaved() : GuiColors.getSaved());
        row.keyLabel.setText(unsaved ? "*" : "");
        row.nameField.setForeground(invalid ? GuiColors.getContrastRed()
                : unsaved ? GuiColors.getUnsaved() : GuiColors.getSaved());
        row.saveButton.setEnabled(!loadFailed && unsaved && !invalid);
        row.saveButton.setToolTipText(unsaved ? "Save: create this database on the server" : "Saved");
        refreshAll();
    }

    private void refreshAll() {
        if (globalSave != null) {
            globalSave.setEnabled(!loadFailed && !unsavedRows().isEmpty());
        }
        if (resetSaved != null) {
            resetSaved.setEnabled(!unsavedRows().isEmpty());
        }
        fireChangeListeners();
        applyFilter();
    }

    private void applyFilter() {
        if (search == null || showUnsaved == null || showSaved == null) {
            return;
        }
        String text = search.getSearchText().trim().toLowerCase(java.util.Locale.ROOT);
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                boolean stateVisible = row.isUnsaved() ? showUnsaved.isSelected() : showSaved.isSelected();
                boolean matches = row.name().toLowerCase(java.util.Locale.ROOT).contains(text)
                        || row.description().toLowerCase(java.util.Locale.ROOT).contains(text);
                row.panel.setVisible(stateVisible && matches);
            }
        }
        rowsPanel.revalidate();
        rowsPanel.repaint();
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

    private void addFromInput() {
        String name = newNameField.getText().trim();
        String error = null;
        try {
            PostgresSqlIdentifiers.requireDatabaseName(name);
        } catch (IllegalArgumentException ex) {
            error = ex.getMessage();
        }
        if (error == null) {
            for (DatabaseRow row : rows) {
                if (row.name().equals(name)) {
                    error = "'" + name + "' is already in the list.";
                    break;
                }
            }
        }
        if (error != null) {
            newStatus.setText(error);
            newStatus.setVisible(true);
            return;
        }
        newStatus.setText("");
        newStatus.setVisible(false);
        addRow(name, newDescriptionField.getText().trim(), null);
        newNameField.setText("");
        newDescriptionField.setText("");
        newNameField.requestFocusInWindow();
    }

    /** Saves the given rows (admin access is applied first); reports failures in a dialog. */
    private void saveRowsInteractive(List<DatabaseRow> targets) {
        Window parent = javax.swing.SwingUtilities.getWindowAncestor(panel);
        if (loadFailed) {
            showMessage(parent, LOAD_ERROR, JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (targets.isEmpty()) {
            return;
        }
        if (boundContext == null || boundContext.getName() == null || boundContext.getName().isBlank()) {
            showMessage(parent, "Name the profile first.", JOptionPane.ERROR_MESSAGE);
            return;
        }
        saveRows(parent, boundContext, targets);
    }

    private boolean saveRows(Window parent, WizardContext context, List<DatabaseRow> targets) {
        List<String> names = new ArrayList<>();
        for (DatabaseRow row : targets) {
            names.add(row.name());
        }
        PostgresProvisioningService service;
        try {
            service = serviceFor(context);
        } catch (Exception ex) {
            showMessage(parent, "Cannot load the profile's provisioning service:\n" + ex.getMessage(),
                    JOptionPane.ERROR_MESSAGE);
            return false;
        }
        String adminUser = adminUserField.getText().trim();
        String adminPassword = new String(adminPasswordField.getPassword());
        if (!adminUser.isBlank()) {
            try {
                service.setAdminCredentials(adminUser, adminPassword);
            } catch (IllegalArgumentException ex) {
                showMessage(parent, ex.getMessage(), JOptionPane.ERROR_MESSAGE);
                return false;
            }
        }
        adminStatus.setForeground(GuiColors.getFaintText());
        adminStatus.setText("Creating " + names.size() + " database(s) ...");
        List<ProvisioningResult> results = service.createDatabases(names, null);
        long failures = results.stream().filter(ProvisioningResult::isFailure).count();
        if (failures > 0) {
            adminStatus.setForeground(GuiColors.getContrastRed());
            ProvisioningResult firstFailure = results.stream().filter(ProvisioningResult::isFailure).findFirst().orElseThrow();
            adminStatus.setText(failures + " database(s) could not be created: " + firstFailure.error());
            return false;
        }
        adminStatus.setForeground(GuiColors.getStatusConsistent());
        adminStatus.setText("All databases saved.");
        for (DatabaseRow row : targets) {
            row.savedName = row.name();
        }
        refreshAll();
        if (context != null && !names.isEmpty()) {
            context.setPrimaryDatabase(names.get(0));
        }
        return true;
    }

    private void testAdminAccess() {
        if (boundContext == null || boundContext.getName() == null || boundContext.getName().isBlank()) {
            adminStatus.setForeground(GuiColors.getFaintText());
            adminStatus.setText("Name the profile first.");
            return;
        }
        try {
            PostgresProvisioningService service = serviceFor(boundContext);
            service.setAdminCredentials(adminUserField.getText().trim(),
                    new String(adminPasswordField.getPassword()));
            adminStatus.setForeground(GuiColors.getFaintText());
            adminStatus.setText("Testing admin access ...");
            ProvisioningResult result = service.testAdminAccess(null);
            if (result.isFailure()) {
                adminStatus.setForeground(GuiColors.getContrastRed());
                adminStatus.setText("Admin access failed: " + result.error());
            } else {
                adminStatus.setForeground(GuiColors.getStatusConsistent());
                adminStatus.setText("Admin access verified.");
            }
        } catch (Exception ex) {
            LOG.warn("Admin access test failed", ex);
            adminStatus.setForeground(GuiColors.getContrastRed());
            adminStatus.setText("Admin access test failed: " + ex.getMessage());
        }
    }

    private static void showMessage(Window parent, String message, int type) {
        JOptionPane.showMessageDialog(parent, message, "PostgreSQL databases", type);
    }

    /** The database names currently listed (a defensive copy, row order). */
    public List<String> getDatabaseNames() {
        List<String> names = new ArrayList<>();
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                names.add(row.name());
            }
        }
        return names;
    }

    @Override
    public String getId() {
        return "postgresql-databases";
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
    public String getPrimaryButtonLabel(WizardContext context) {
        if (context != null && context.isAttachToExistingProfile()) {
            return null;
        }
        return unsavedRows().isEmpty() ? null : PRIMARY_LABEL;
    }

    @Override
    public boolean performPrimaryAction(Window parent, WizardContext context) {
        if (loadFailed || context == null || context.getName() == null || context.getName().isBlank()) {
            return true;
        }
        onExit(context);
        List<DatabaseRow> targets = unsavedRows();
        if (targets.isEmpty() || saveRows(parent, context, targets)) {
            onExit(context);
            if (!targets.isEmpty() && !context.getDatabasesDraft().isEmpty()) {
                context.setPrimaryDatabase(context.getDatabasesDraft().get(0).name());
            }
            return false;
        }
        return true;
    }

    public boolean hasUnsavedChanges() {
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                if (row.isUnsaved()) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean confirmExit(Window parent, WizardContext context) {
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
            return !performPrimaryAction(parent, context);
        }
        if (result == 1) {
            discardUnsavedRows();
            return true;
        }
        return false;
    }

    /** Reverts the step's unsaved database rows to the last saved baseline. */
    private void discardUnsavedRows() {
        List<DatabaseRow> kept = new ArrayList<>();
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                if (!row.isUnsaved()) {
                    kept.add(row);
                }
            }
            rows.clear();
            rows.addAll(kept);
        }
        rowsPanel.removeAll();
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                rowsPanel.add(row.panel);
            }
        }
        rowsPanel.revalidate();
        rowsPanel.repaint();
        refreshAll();
    }

    @Override
    public String validate(WizardContext context) {
        if (loadFailed) {
            return LOAD_ERROR;
        }
        if (context != null && context.isAttachToExistingProfile()) {
            return null;
        }
        List<DatabaseRow> snapshot;
        synchronized (rows) {
            snapshot = new ArrayList<>(rows);
        }
        if (snapshot.isEmpty()) {
            return "Add at least one database (the node database).";
        }
        for (DatabaseRow row : snapshot) {
            if (row.validationError() != null) {
                return "'" + row.name() + "': " + row.validationError();
            }
        }
        return null;
    }

    @Override
    public void onExit(WizardContext context) {
        if (context == null || loadFailed) {
            return;
        }
        List<WizardContext.DatabaseDraft> drafts = new ArrayList<>();
        synchronized (rows) {
            for (DatabaseRow row : rows) {
                drafts.add(new WizardContext.DatabaseDraft(row.name(), row.description()));
            }
        }
        context.setDatabasesDraft(drafts);
        if (!adminUserField.getText().isBlank()) {
            context.setAdminUsername(adminUserField.getText().trim());
            context.setAdminPassword(new String(adminPasswordField.getPassword()));
        }
    }

    @Override
    public void onEnter(WizardContext context) {
        boundContext = context;
        if (context == null) {
            return;
        }
        if (renderedContext == context && java.util.Objects.equals(renderedProfileName, context.getName())) {
            seedAdminCredentials(context);
            return;
        }
        renderedContext = context;
        renderedProfileName = context.getName();
        loadFailed = false;
        attachedService = null;
        if (context.isAttachToExistingProfile()) {
            try {
                attachedService = serviceFactory.create(context);
                PostgresProfile profile = attachedService.getProfile();
                if (profile == null) {
                    throw new IllegalStateException("Profile is unavailable.");
                }
                context.setAdminUsername(profile.getAdminUsername());
                context.setAdminPassword(profile.getAdminPassword());
            } catch (Exception ex) {
                LOG.warn("Cannot load PostgreSQL profile credentials", ex);
                loadFailed = true;
                adminStatus.setText(LOAD_ERROR);
            }
        }
        // Rebuild the visible rows from the drafts collected so far, so navigating
        // back to this step restores the databases the user already added.
        synchronized (rows) {
            rows.clear();
        }
        rowsPanel.removeAll();
        List<WizardContext.DatabaseDraft> drafts = context.getDatabasesDraft();
        if (drafts.isEmpty() && !context.isAttachToExistingProfile()
                && context.getName() != null && !context.getName().isBlank()) {
            addRow(context.getName().trim(), "", null);
        } else {
            for (WizardContext.DatabaseDraft draft : drafts) {
                addRow(draft.name(), draft.description(),
                        context.isAttachToExistingProfile() ? draft.name() : null);
            }
        }
        seedAdminCredentials(context);
    }

    private void seedAdminCredentials(WizardContext context) {
        if (context.getAdminUsername() != null) {
            adminUserField.setText(context.getAdminUsername());
        }
        if (context.getAdminPassword() != null) {
            adminPasswordField.setText(context.getAdminPassword());
        }
    }

    @Override
    public void bindContext(WizardContext context) {
        boundContext = context;
    }

    @Override
    public void addChangeListener(Consumer<WizardContext> listener) {
        if (listener != null) {
            changeListeners.add(listener);
        }
    }

    private void fireChangeListeners() {
        for (Consumer<WizardContext> listener : changeListeners) {
            listener.accept(boundContext);
        }
    }
}
