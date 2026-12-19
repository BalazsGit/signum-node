package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProfile;
import application.module.database.profile.PostgresProvisioningService;
import application.module.database.profile.PostgresProvisioningService.ProvisioningResult;
import application.module.database.profile.PostgresProvisioningService.DatabaseGrantState;
import application.module.database.profile.PostgresProvisioningService.GrantSnapshot;
import application.module.database.profile.PostgresSqlIdentifiers;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardScrollPane;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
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
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * PostgreSQL profile wizard step — <b>Users</b>: lists and creates the roles
 * (with their per-database grants) of the profile's local PostgreSQL instance.
 * <p>
 * Two-state model, as in the MariaDB users step: an account is <b>Pending</b>
 * until it is provisioned, then <b>Created</b> (or <b>Failed</b>). Each account
 * can be granted database-level PostgreSQL privileges on multiple databases.
 * Saving a row runs
 * {@link PostgresProvisioningService#provisionUser}. The service factory is
 * injectable so headless tests drive the exact provisioning calls without a
 * server.
 * </p>
 */
public class PostgresUsersStep implements WizardStep {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresUsersStep.class);

    /** The primary button label while any account is still pending. */
    public static final String PRIMARY_LABEL = "Create users & Next";
    /** The per-row MigLayout columns: marker, account, status and actions. */
    private static final String ROW_COLUMNS =
            "[12!][0:0:,grow,fill][0:0:,grow,fill][sizegroup actions][sizegroup actions][sizegroup actions][]";
    /** The preset list of the per-database permission combo (PostgreSQL database-level privileges). */
    private static final String PRESET_ALL = "ALL PRIVILEGES";
    private static final String PRESET_CONNECT = "CONNECT";
    private static final String PRESET_CREATE = "CREATE";
    private static final String PRESET_TEMPORARY = "TEMPORARY";
    private static final String PRESET_NONE = "No direct grant";
    /** The service token form of each permission preset. */
    private static final Map<String, String> PRESET_TOKENS = Map.of(
            PRESET_ALL, "ALL",
            PRESET_CONNECT, "CONNECT",
            PRESET_CREATE, "CREATE",
            PRESET_TEMPORARY, "TEMPORARY");
    /** The length of a generated password. */
    private static final int GENERATED_PASSWORD_LENGTH = 20;
    private static final String PASSWORD_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    /** The per-user provisioning state. */
    private enum RowState {
        PENDING, CREATED, FAILED
    }

    /** One editable account row and its database grants. */
    private static final class UserRow {
        final JPanel panel;
        final String name;
        final String host;
        String password;
        final JButton accountButton;
        final JButton passwordButton;
        final JLabel statusLabel;
        final JLabel keyLabel;
        final JButton saveButton;
        RowState state = RowState.PENDING;
        String failureDetail;
        boolean existingAccount;
        String savedPassword;
        List<WizardContext.GrantDraft> existingGrants = List.of();
        final Map<String, String> grants = new LinkedHashMap<>();
        Map<String, String> loadedGrants = Map.of();
        GrantSnapshot grantSnapshot;
        PostgresProvisioningService grantService;
        boolean loadingGrants;
        boolean grantDrift;
        boolean needsReopen;

        UserRow(JPanel panel, String name, String host, String password, JButton accountButton,
                JButton passwordButton, JLabel statusLabel, JLabel keyLabel, JButton saveButton) {
            this.panel = panel;
            this.name = name;
            this.host = host;
            this.password = password;
            this.accountButton = accountButton;
            this.passwordButton = passwordButton;
            this.statusLabel = statusLabel;
            this.keyLabel = keyLabel;
            this.saveButton = saveButton;
        }

        String name() {
            return name;
        }

        String host() {
            return host;
        }

        String password() {
            return password;
        }

        boolean isUnsaved() {
            return state != RowState.CREATED;
        }

        String validationError() {
            try {
                PostgresSqlIdentifiers.requireUserName(name());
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
    private final List<UserRow> users = new ArrayList<>();
    private final RowTablePanel rowsPanel = new RowTablePanel(null, 1, 0);
    private final JPanel permissionsPanel = new JPanel();
    private JPanel permissionsSection;
    private UserRow selectedUser;
    private final List<Consumer<WizardContext>> changeListeners = new ArrayList<>();
    private final ServiceFactory serviceFactory;

    private JTextField newNameField;
    private JLabel newStatus;
    private JTextField newHostField;
    private JPasswordField newPasswordField;
    private JButton globalSave;
    private JButton resetSaved;
    private JButton checkServer;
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
    private PostgresProfile attachedProfile;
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
    public PostgresUsersStep() {
        this(PostgresUsersStep::defaultService);
    }

    /**
     * @param serviceFactory injectable provisioning service builder (tests
     *                       capture the exact user + grant set)
     */
    public PostgresUsersStep(ServiceFactory serviceFactory) {
        this.serviceFactory = serviceFactory;
        buildUi();
    }

    /** The production service factory: the profile's metadata, real connection. */
    public static PostgresProvisioningService defaultService(WizardContext context) throws Exception {
        PostgresProvisioningService service = PostgresDatabasesStep.defaultService(context);
        if (context.getAdminUsername() != null && !context.getAdminUsername().isBlank()) {
            service.setAdminCredentials(context.getAdminUsername(), context.getAdminPassword());
        }
        return service;
    }

    private void buildUi() {
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        javax.swing.JEditorPane title = WizardTexts.responsiveHeading("Users and permissions");
        title.setMinimumSize(new Dimension(0, 0));
        javax.swing.JEditorPane intro = WizardTexts.responsiveInfo(
                "Create the accounts that connect to your databases and choose what each may do.");
        intro.setMinimumSize(new Dimension(0, 0));
        header = new JPanel(new MigLayout("fillx, wrap, insets 0", "[grow]", "[]28[]"));
        header.setOpaque(false);
        header.add(title, "growx");
        header.add(intro, "growx");
        headingComponents = new JComponent[] { title, intro };
        panel.add(header, BorderLayout.NORTH);

        JPanel body = new JPanel(new BorderLayout(0, 4));
        body.setOpaque(false);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(0f);
        resetSaved = new JButton();
        resetSaved.setName("users.resetSaved");
        ConfigurationUtils.styleProfileIconButton(resetSaved, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        resetSaved.setToolTipText("Reset to Saved: discard unsaved changes");
        resetSaved.addActionListener(e -> resetToSaved());
        resetSaved.setEnabled(false);
        actions.add(resetSaved);
        globalSave = new JButton();
        globalSave.setName("users.saveAll");
        ConfigurationUtils.styleProfileIconButton(globalSave, FontAwesome.FLOPPY_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        globalSave.setToolTipText("Save all unsaved users");
        globalSave.addActionListener(e -> saveUsersInteractive());
        globalSave.setEnabled(false);
        actions.add(globalSave);
        checkServer = new JButton();
        checkServer.setName("users.checkServer");
        ConfigurationUtils.styleProfileIconButton(checkServer, FontAwesome.REFRESH, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        checkServer.setToolTipText("Refresh the selected user's direct grants from the server");
        checkServer.addActionListener(e -> {
            if (selectedUser != null) loadDirectPermissions(selectedUser);
        });
        checkServer.setEnabled(false);
        actions.add(checkServer);
        HelpButton actionsHelp = new HelpButton();
        actionsHelp.setName("users.toolbar.help");
        actionsHelp.setToolTipText("User actions information");
        actionsHelp.addActionListener(e -> HelpDialog.show(actionsHelp, "PostgreSQL users",
                HelpDialog.profileContent("User actions",
                        "Reset to Saved discards unsaved account changes. Save creates or updates all unsaved "
                                + "accounts on the server. Refresh reads the selected user's direct permissions "
                                + "from the server.")));
        actions.add(actionsHelp);
        search = new SearchMatchPanel("Filter by username or host.");
        search.setSearchTextListener(text -> applyFilter());
        CheckboxGroupPanel stateFilter = new CheckboxGroupPanel("Show values");
        showUnsaved = stateFilter.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        showSaved = stateFilter.addCheckbox("Saved", GuiColors.getSaved(), true);
        stateFilter.setChangeListener(button -> applyFilter());
        HelpButton valuesHelp = new HelpButton();
        valuesHelp.setName("users.values.help");
        valuesHelp.setToolTipText("Show values information");
        valuesHelp.addActionListener(e -> HelpDialog.showValues(valuesHelp,
                "Choose which users to show. A user is saved when it exists on the server with its current "
                        + "settings; the search matches usernames and hosts.",
                List.of(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "Not created yet or changed after the last save; marked with *."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "Created on the server and unchanged."))));
        stateFilter.add(valuesHelp);
        JPanel toolbar = new JPanel();
        toolbar.setLayout(new BoxLayout(toolbar, BoxLayout.Y_AXIS));
        toolbar.setOpaque(false);
        toolbar.add(actions);
        filterRow = ConfigurationUtils.compactSearchFilterRow(stateFilter, search);
        toolbar.add(filterRow);
        body.add(toolbar, BorderLayout.NORTH);

        rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
        rowsPanel.setOpaque(false);
        rowsPanel.setMinimumSize(new Dimension(0, 0));
        JPanel added = new JPanel(new BorderLayout());
        added.setOpaque(false);
        added.setAlignmentX(0f);
        added.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        added.setBorder(BorderFactory.createTitledBorder("Added users"));
        JPanel rowsHolder = new JPanel(new BorderLayout());
        rowsHolder.setOpaque(false);
        rowsHolder.add(rowsPanel.createLayer(), BorderLayout.NORTH);
        JScrollPane scroll = new WizardScrollPane(rowsHolder,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setName("users.scroll");
        scroll.setMinimumSize(new Dimension(0, 40));
        scroll.setPreferredSize(new Dimension(0, 110));
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        added.add(scroll, BorderLayout.CENTER);
        permissionsSection = new JPanel(new BorderLayout(0, 2));
        permissionsSection.setName("users.permissions");
        permissionsSection.setOpaque(false);
        permissionsSection.setBorder(BorderFactory.createTitledBorder("Permissions"));
        permissionsSection.setMinimumSize(new Dimension(0, 0));
        permissionsPanel.setLayout(new BoxLayout(permissionsPanel, BoxLayout.Y_AXIS));
        permissionsPanel.setOpaque(false);
        JPanel permissionsHolder = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(0, super.getPreferredSize().height);
            }
        };
        permissionsHolder.setOpaque(false);
        permissionsHolder.add(permissionsPanel, BorderLayout.NORTH);
        JScrollPane permissionsScroll = new WizardScrollPane(permissionsHolder,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        permissionsScroll.setName("users.grants.scroll");
        permissionsScroll.setMinimumSize(new Dimension(0, 40));
        permissionsScroll.setPreferredSize(new Dimension(0, 130));
        permissionsScroll.setBorder(BorderFactory.createEmptyBorder());
        permissionsScroll.setOpaque(false);
        permissionsScroll.getViewport().setOpaque(false);
        permissionsSection.add(permissionsScroll, BorderLayout.CENTER);
        JPanel lists = new JPanel(new MigLayout("fill, wrap, insets 0, gap 0 4",
                "[grow,fill]", "[grow,fill][grow,fill]"));
        lists.setOpaque(false);
        lists.add(added, "grow");
        lists.add(permissionsSection, "grow");
        body.add(lists, BorderLayout.CENTER);
        panel.add(body, BorderLayout.CENTER);

        JPanel add = new JPanel(new MigLayout("fillx, insets 4, gap 4 4, hidemode 3",
                "[grow,fill][grow,fill][grow,fill][][]", ""));
        add.setOpaque(false);
        add.setBorder(BorderFactory.createTitledBorder("New user"));
        newNameField = new JTextField();
        newNameField.setName("users.newName");
        newHostField = new JTextField("localhost");
        newHostField.setName("users.newHost");
        newPasswordField = new JPasswordField();
        newPasswordField.setName("users.newPassword");
        JButton generate = new JButton();
        generate.setName("users.generatePassword");
        ConfigurationUtils.styleProfileIconButton(generate, FontAwesome.KEY, GuiColors.getButtonIcon(),
                GuiConstants.getToolBarIconSize());
        generate.setToolTipText("Generate a secure password");
        generate.addActionListener(e -> generatePassword());
        JButton addButton = new JButton();
        addButton.setName("users.add");
        ConfigurationUtils.styleProfileIconButton(addButton, ProfileActionIcon.NEW_PROFILE,
                GuiConstants.getToolBarIconSize());
        addButton.setToolTipText("Add user to the list");
        addButton.addActionListener(e -> addUserFromInput());
        add.add(new JLabel("Username", JLabel.CENTER), "growx");
        add.add(new JLabel("Host", JLabel.CENTER), "growx");
        add.add(new JLabel("Password", JLabel.CENTER), "growx, wrap");
        add.add(newNameField, "w 0::, growx");
        add.add(newHostField, "w 0::, growx");
        add.add(newPasswordField, "w 0::, growx");
        add.add(generate);
        add.add(addButton, "wrap");
        newStatus = new JLabel();
        newStatus.setName("users.newStatus");
        newStatus.setForeground(GuiColors.getContrastRed());
        newStatus.setVisible(false);
        add.add(newStatus, "span, growx");
        panel.add(add, BorderLayout.SOUTH);
    }

    /** Appends a visible account row (state PENDING until provisioned). */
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

    private UserRow addUser(String name, String host, String password) {
        String accountName = name == null ? "" : name.trim();
        String accountHost = host == null || host.isBlank() ? "localhost" : host.trim();
        JButton account = new JButton(accountName + "@" + accountHost);
        account.setName("users.row.account");
        account.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        account.setBorder(BorderFactory.createEmptyBorder());
        account.setContentAreaFilled(false);
        account.setFont(javax.swing.UIManager.getFont("Label.font"));
        account.setToolTipText("Select this user to view its permissions");
        JLabel status = new JLabel();
        status.setName("users.row.status");
        JLabel keyLabel = new JLabel("*");
        keyLabel.setOpaque(false);
        JButton save = new JButton();
        save.setName("users.row.save");
        ConfigurationUtils.styleProfileIconButton(save, ProfileActionIcon.SAVE_PROFILE,
                GuiConstants.getToolBarIconSize());
        JButton remove = new JButton();
        remove.setName("users.row.remove");
        ConfigurationUtils.styleProfileIconButton(remove, ProfileActionIcon.DELETE_PROFILE,
                GuiConstants.getToolBarIconSize());
        remove.setToolTipText("Remove from the list (a created account stays on the server)");
        JButton editPassword = new JButton();
        editPassword.setName("users.row.password");
        ConfigurationUtils.styleProfileIconButton(editPassword, FontAwesome.KEY, GuiColors.getButtonIcon(),
                GuiConstants.getToolBarIconSize());
        editPassword.setToolTipText("Change this user's password");

        JPanel row = new JPanel(new MigLayout("insets 2 4 2 4, gap 6 0, fillx, hidemode 3", ROW_COLUMNS));
        row.setName("users.row");
        row.setOpaque(false);
        row.add(keyLabel);
        row.add(account, "w 0::, growx");
        row.add(status, "w 0::, growx");
        row.add(save);
        row.add(remove);
        row.add(editPassword);
        row.add(rowHelp());
        row.setMinimumSize(new Dimension(0, 0));
        row.setAlignmentX(0f);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));

        UserRow userRow = new UserRow(row, accountName, accountHost, password == null ? "" : password,
                account, editPassword, status, keyLabel, save);
        List<String> databases = availableDatabases();
        if (!databases.isEmpty()) {
            String preferred = boundContext == null ? null : boundContext.getPrimaryDatabase();
            userRow.grants.put(databases.contains(preferred) ? preferred : databases.get(0), "ALL");
        }
        account.addActionListener(e -> selectUser(userRow));
        editPassword.addActionListener(e -> editPassword(userRow));
        row.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent event) { selectUser(userRow); }
        });
        save.addActionListener(e -> saveUsersInteractive(userRow));
        remove.addActionListener(e -> removeUser(userRow));
        synchronized (users) {
            users.add(userRow);
        }
        rowsPanel.add(row);
        if (selectedUser == null) {
            selectedUser = userRow;
            refreshPermissions();
        }
        refreshUser(userRow);
        rowsPanel.revalidate();
        rowsPanel.repaint();
        return userRow;
    }

    /** Re-evaluates the state of a row (colour, asterisk, Save enablement). */
    private void refreshUser(UserRow row) {
        boolean unsaved = row.isUnsaved();
        boolean invalid = row.validationError() != null;
        Color stateColor = row.state == RowState.FAILED ? GuiColors.getContrastRed()
                : unsaved ? GuiColors.getUnsaved() : GuiColors.getSaved();
        row.keyLabel.setForeground(stateColor);
        row.keyLabel.setText(unsaved ? "*" : "");
        row.accountButton.setForeground(invalid ? GuiColors.getContrastRed() : stateColor);
        row.statusLabel.setForeground(stateColor);
        row.statusLabel.setText(row.state == RowState.CREATED ? "saved"
                : row.state == RowState.FAILED ? "failed (hover for details)" : "");
        row.statusLabel.setToolTipText(row.state == RowState.FAILED ? row.failureDetail : null);
        row.saveButton.setEnabled(!loadFailed && !row.loadingGrants && !row.needsReopen && unsaved && !invalid);
        row.saveButton.setToolTipText(unsaved ? "Save account changes on the server" : "Saved");
        refreshAll();
    }

    private void refreshAll() {
        if (globalSave != null) {
            globalSave.setEnabled(!loadFailed && !unsavedUsers().isEmpty()
                    && users.stream().noneMatch(row -> row.loadingGrants || row.needsReopen));
        }
        if (resetSaved != null) {
            resetSaved.setEnabled(!unsavedUsers().isEmpty());
        }
        updateCheckServer();
        fireChangeListeners();
        applyFilter();
    }

    private void updateCheckServer() {
        if (checkServer != null) {
            UserRow user = selectedUser;
            checkServer.setEnabled(user != null && !loadFailed && user.existingAccount && !user.loadingGrants
                    && user.state == RowState.CREATED && user.passwordButton.isEnabled());
        }
    }

    /** Reverts unsaved accounts; a failed save may have changed the server, so it asks to reopen instead. */
    private void resetToSaved() {
        if (users.stream().anyMatch(row -> row.loadingGrants)) return;
        if (users.stream().anyMatch(row -> row.state == RowState.FAILED)) {
            showMessage(javax.swing.SwingUtilities.getWindowAncestor(panel),
                    "A failed save may have changed the server. Reopen the profile and verify the account before retrying.",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        discardUnsavedUsers();
    }

    private HelpButton rowHelp() {
        HelpButton help = new HelpButton();
        help.setName("users.row.help");
        help.setToolTipText("User information");
        help.addActionListener(e -> {
            JPanel content = HelpDialog.content();
            content.add(HelpDialog.title("User"));
            HelpDialog.addSubsection(content, "Account");
            content.add(HelpDialog.paragraph("A PostgreSQL role (username) with the password set here. "
                    + "Select a user to see and edit its database permissions."));
            HelpDialog.addSubsection(content, "Actions");
            content.add(HelpDialog.paragraph("Save creates or updates the account. The key changes the password. "
                    + "Remove hides the row; a created account stays on the server."));
            HelpDialog.show(help, "PostgreSQL users", content);
        });
        return help;
    }

    private void applyFilter() {
        if (search == null || showUnsaved == null || showSaved == null) {
            return;
        }
        String text = search.getSearchText().trim().toLowerCase(java.util.Locale.ROOT);
        synchronized (users) {
            for (UserRow row : users) {
                boolean stateVisible = row.isUnsaved() ? showUnsaved.isSelected() : showSaved.isSelected();
                boolean matches = row.name().toLowerCase(java.util.Locale.ROOT).contains(text)
                        || row.host().toLowerCase(java.util.Locale.ROOT).contains(text);
                row.panel.setVisible(stateVisible && matches);
                row.panel.setOpaque(row == selectedUser);
                row.panel.setBackground(GuiColors.getHoverRow());
            }
        }
        rowsPanel.revalidate();
        rowsPanel.repaint();
    }

    private List<UserRow> unsavedUsers() {
        List<UserRow> result = new ArrayList<>();
        synchronized (users) {
            for (UserRow row : users) {
                if (row.isUnsaved()) {
                    result.add(row);
                }
            }
        }
        return result;
    }

    private void addUserFromInput() {
        String name = newNameField.getText().trim();
        if (name.isEmpty()) {
            return;
        }
        String error = null;
        try {
            PostgresSqlIdentifiers.requireUserName(name);
        } catch (IllegalArgumentException ex) {
            error = ex.getMessage();
        }
        if (error == null) {
            for (UserRow row : users) {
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
        UserRow added = addUser(name, newHostField.getText().trim(), new String(newPasswordField.getPassword()));
        selectUser(added);
        newNameField.setText("");
        newPasswordField.setText("");
        newNameField.requestFocusInWindow();
    }

    private void removeUser(UserRow target) {
        if (target.state == RowState.FAILED) {
            showMessage(javax.swing.SwingUtilities.getWindowAncestor(panel),
                    "A failed save may have changed the server. Reopen the wizard and verify the account before retrying.",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (target.existingAccount) {
            int choice = JOptionPane.showConfirmDialog(panel,
                    "Remove '" + target.name() + "' from this wizard's list?\n"
                            + "The account will remain on the server.",
                    "Remove user", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (choice != JOptionPane.YES_OPTION) {
                return;
            }
        }
        synchronized (users) {
            users.remove(target);
        }
        rowsPanel.remove(target.panel);
        if (selectedUser == target) {
            selectedUser = users.isEmpty() ? null : users.get(0);
            refreshPermissions();
        }
        rowsPanel.revalidate();
        rowsPanel.repaint();
        refreshAll();
    }

    private void selectUser(UserRow user) {
        if (selectedUser != user) {
            selectedUser = user;
            applyFilter();
            refreshPermissions();
        }
    }

    private void editPassword(UserRow user) {
        selectUser(user);
        JPasswordField input = new JPasswordField(user.password(), 24);
        int result = JOptionPane.showConfirmDialog(panel, input, "Password for " + user.name(),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            setSelectedPassword(new String(input.getPassword()));
        }
    }

    void setSelectedPassword(String password) {
        if (selectedUser == null || !selectedUser.passwordButton.isEnabled()) {
            throw new IllegalStateException("Select a locally managed account.");
        }
        if (password == null) throw new IllegalArgumentException("The password must not be null.");
        if (!password.equals(selectedUser.password)) {
            selectedUser.password = password;
            updateExistingState(selectedUser);
            refreshUser(selectedUser);
        }
    }

    private void updateExistingState(UserRow user) {
        if (user.existingAccount && user.state != RowState.FAILED) {
            boolean changed = !java.util.Objects.equals(user.password, user.savedPassword)
                    || (user.grantSnapshot != null && !user.grants.equals(user.loadedGrants));
            user.state = changed ? RowState.PENDING : RowState.CREATED;
        }
    }

    private List<String> availableDatabases() {
        List<String> names = new ArrayList<>();
        if (boundContext == null) return names;
        if (boundContext.isAttachToExistingProfile()) {
            if (attachedProfile != null) {
                for (PostgresProfile.DatabaseInfo database : attachedProfile.getCreatedDatabases()) {
                    if (!names.contains(database.name)) names.add(database.name);
                }
            }
        } else {
            for (WizardContext.DatabaseDraft database : boundContext.getDatabasesDraft()) {
                if (!names.contains(database.name())) names.add(database.name());
            }
            if (names.isEmpty() && boundContext.getName() != null && !boundContext.getName().isBlank()) {
                names.add(nodeDatabase(boundContext));
            }
        }
        return names;
    }

    private void refreshPermissions() {
        if (permissionsSection == null) return;
        UserRow user = selectedUser;
        permissionsSection.setBorder(BorderFactory.createTitledBorder(user == null
                ? "Permissions" : "Permissions - " + user.name() + "@" + user.host()));
        permissionsPanel.removeAll();
        if (user == null) {
            permissionsPanel.add(new JLabel("Select a user."));
        } else {
            if (user.existingAccount) {
                JButton load = new JButton(user.loadingGrants ? "Loading permissions..." : "Load direct permissions");
                load.setName("users.grants.load");
                load.setEnabled(!loadFailed && user.passwordButton.isEnabled() && !user.loadingGrants
                        && user.state == RowState.CREATED);
                load.setToolTipText("Read the current direct permissions from the verified local server.");
                load.addActionListener(event -> loadDirectPermissions(user));
                load.setAlignmentX(0f);
                load.setMaximumSize(load.getPreferredSize());
                permissionsPanel.add(load);
                JPanel info = new JPanel(new java.awt.GridLayout(0, 1));
                info.setName("users.grants.status");
                info.setOpaque(false);
                info.setAlignmentX(0f);
                info.setMinimumSize(new Dimension(0, 0));
                if (!user.passwordButton.isEnabled()) {
                    info.add(new JLabel("This connection user is not managed"));
                    info.add(new JLabel("by the local profile."));
                } else if (user.grantSnapshot == null) {
                    info.add(new JLabel("Load server permissions before editing."));
                } else if (user.grantDrift) {
                    info.add(new JLabel("Server and profile permissions differ."));
                    info.add(new JLabel("Server values are shown."));
                } else {
                    info.add(new JLabel("Direct server permissions are shown."));
                }
                info.add(new JLabel("PUBLIC, membership, other grantors"));
                info.add(new JLabel("or ownership can still allow access."));
                info.setMaximumSize(new Dimension(Integer.MAX_VALUE, info.getPreferredSize().height));
                permissionsPanel.add(info);
            }
            List<String> databases = availableDatabases();
            for (String database : user.grants.keySet()) {
                if (!databases.contains(database)) databases.add(database);
            }
            if (databases.isEmpty()) {
                permissionsPanel.add(new JLabel("No local profile-managed database is available."));
            }
            for (String database : databases) {
                addPermissionRow(user, database);
            }
        }
        permissionsPanel.revalidate();
        permissionsPanel.repaint();
        updateCheckServer();
    }

    private void addPermissionRow(UserRow user, String database) {
        JLabel marker = new JLabel();
        marker.setName("users.grant.marker");
        JLabel databaseLabel = new JLabel(database);
        databaseLabel.setName("users.grant.name");
        JComboBox<String> combo = new JComboBox<>(new String[] {
                PRESET_NONE, PRESET_ALL, PRESET_CONNECT, PRESET_CREATE, PRESET_TEMPORARY,
                "CONNECT, CREATE", "CONNECT, TEMPORARY", "CREATE, TEMPORARY" });
        combo.setName("users.grant");
        combo.putClientProperty("postgresql.grantScope", database);
        String token = user.grants.get(database);
        String label = token == null ? PRESET_NONE : "ALL".equalsIgnoreCase(token) ? PRESET_ALL : token;
        boolean found = false;
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (combo.getItemAt(i).equalsIgnoreCase(label)) {
                combo.setSelectedIndex(i);
                found = true;
                break;
            }
        }
        if (!found) {
            combo.addItem(label);
            combo.setSelectedItem(label);
        }
        DatabaseGrantState live = user.grantSnapshot == null ? null : user.grantSnapshot.databases().stream()
                .filter(state -> state.name().equals(database)).findFirst().orElse(null);
        boolean editable = user.existingAccount ? live != null && live.editable()
                : availableDatabases().contains(database);
        combo.setEnabled(editable && !user.loadingGrants && user.state != RowState.FAILED);
        combo.setToolTipText(live != null && !live.editable()
                ? "Ownership, another grantor or a grant option requires manual administration."
                : "Direct database privileges; other grants may also provide access.");
        combo.addActionListener(event -> {
            String choice = (String) combo.getSelectedItem();
            if (PRESET_NONE.equals(choice)) user.grants.remove(database);
            else user.grants.put(database, PRESET_TOKENS.getOrDefault(choice, choice));
            updateExistingState(user);
            paintPermission(user, database, marker, databaseLabel, combo);
            refreshUser(user);
        });
        paintPermission(user, database, marker, databaseLabel, combo);
        JPanel row = new JPanel(new MigLayout("fillx, insets 2 4, gap 6 0",
                "[12!][0:0:,grow,fill][0:140:160,fill]"));
        row.setName("users.grant.row");
        row.setOpaque(false);
        row.add(marker);
        row.add(databaseLabel, "w 0::, growx");
        row.add(combo, "w 0::, growx");
        permissionsPanel.add(row);
    }

    private void paintPermission(UserRow user, String database, JLabel marker, JLabel label, JComboBox<?> combo) {
        boolean assigned = user.grants.containsKey(database);
        boolean unsaved = user.existingAccount
                ? user.grantSnapshot != null
                        && !java.util.Objects.equals(user.grants.get(database), user.loadedGrants.get(database))
                : assigned;
        Color color = unsaved ? GuiColors.getUnsaved() : assigned ? GuiColors.getSaved() : GuiColors.getFaintText();
        marker.setText(unsaved ? "*" : "");
        marker.setForeground(color);
        label.setForeground(color);
        combo.setForeground(color);
    }

    private void loadDirectPermissions(UserRow user) {
        WizardContext context = boundContext;
        if (context == null || user.loadingGrants || user.state != RowState.CREATED
                || !user.passwordButton.isEnabled()) return;
        user.loadingGrants = true;
        refreshUser(user);
        refreshPermissions();
        new javax.swing.SwingWorker<GrantSnapshot, Void>() {
            private PostgresProvisioningService service;

            @Override
            protected GrantSnapshot doInBackground() throws Exception {
                service = context.isAttachToExistingProfile() ? attachedService : serviceFactory.create(context);
                if (service == null) throw new IllegalStateException("Profile is unavailable.");
                return service.loadDirectGrants(user.name());
            }

            @Override
            protected void done() {
                if (boundContext != context || !users.contains(user)) return;
                user.loadingGrants = false;
                try {
                    GrantSnapshot snapshot = get();
                    boolean drift = false;
                    for (DatabaseGrantState state : snapshot.databases()) {
                        if (!permissionSet(user.grants.get(state.name())).equals(state.permissions())) drift = true;
                        user.grants.remove(state.name());
                        String value = permissionToken(state.permissions());
                        if (value != null) user.grants.put(state.name(), value);
                    }
                    user.grantSnapshot = snapshot;
                    user.grantService = service;
                    user.loadedGrants = new LinkedHashMap<>(user.grants);
                    user.grantDrift = drift;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    showMessage(javax.swing.SwingUtilities.getWindowAncestor(panel),
                            "Loading PostgreSQL permissions was interrupted.", JOptionPane.ERROR_MESSAGE);
                } catch (java.util.concurrent.ExecutionException ex) {
                    Throwable cause = ex.getCause();
                    String detail = cause instanceof java.sql.SQLException ? cause.getMessage()
                            : "The profile or server could not be verified.";
                    LOG.warn("Cannot load PostgreSQL direct permissions for {}: {}", user.name(), detail);
                    showMessage(javax.swing.SwingUtilities.getWindowAncestor(panel),
                            "Cannot load direct permissions: " + detail, JOptionPane.ERROR_MESSAGE);
                }
                refreshUser(user);
                if (selectedUser == user) refreshPermissions();
            }
        }.execute();
    }

    private static java.util.Set<String> permissionSet(String value) {
        if (value == null || value.isBlank()) return java.util.Set.of();
        if ("ALL".equalsIgnoreCase(value) || "ALL PRIVILEGES".equalsIgnoreCase(value)) {
            return java.util.Set.copyOf(PostgresProvisioningService.GRANULAR_PERMISSIONS);
        }
        return java.util.Arrays.stream(value.split(","))
                .map(token -> token.trim().toUpperCase(java.util.Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private static String permissionToken(java.util.Set<String> permissions) {
        if (permissions.isEmpty()) return null;
        if (permissions.equals(java.util.Set.copyOf(PostgresProvisioningService.GRANULAR_PERMISSIONS))) return "ALL";
        List<String> sorted = new ArrayList<>();
        PostgresProvisioningService.GRANULAR_PERMISSIONS.stream().filter(permissions::contains).forEach(sorted::add);
        permissions.stream().filter(permission -> !sorted.contains(permission)).sorted().forEach(sorted::add);
        return String.join(", ", sorted);
    }

    /** Fills the new-password field with a random 20-character password. */
    private void generatePassword() {
        SecureRandom random = new SecureRandom();
        StringBuilder builder = new StringBuilder(GENERATED_PASSWORD_LENGTH);
        for (int i = 0; i < GENERATED_PASSWORD_LENGTH; i++) {
            builder.append(PASSWORD_ALPHABET.charAt(random.nextInt(PASSWORD_ALPHABET.length())));
        }
        newPasswordField.setText(builder.toString());
    }

    /** Saves a single account row (the row's own Save button). */
    private void saveUsersInteractive(UserRow target) {
        Window parent = javax.swing.SwingUtilities.getWindowAncestor(panel);
        if (boundContext == null || boundContext.getName() == null || boundContext.getName().isBlank()) {
            showMessage(parent, "Name the profile first.", JOptionPane.ERROR_MESSAGE);
            return;
        }
        saveUsers(parent, boundContext, List.of(target));
    }

    /** Saves all unsaved accounts; reports failures per row (coloured state). */
    private void saveUsersInteractive() {
        Window parent = javax.swing.SwingUtilities.getWindowAncestor(panel);
        if (loadFailed) {
            showMessage(parent, "Cannot load the profile. Check the instance and retry.", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (boundContext == null || boundContext.getName() == null || boundContext.getName().isBlank()) {
            showMessage(parent, "Name the profile first.", JOptionPane.ERROR_MESSAGE);
            return;
        }
        saveUsers(parent, boundContext, unsavedUsers());
    }

    private boolean saveUsers(Window parent, WizardContext context, List<UserRow> targets) {
        if (loadFailed) {
            showMessage(parent, "Cannot load the profile. Check the instance and retry.", JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (users.stream().anyMatch(row -> row.loadingGrants)) {
            showMessage(parent, "Wait until PostgreSQL permissions have finished loading.", JOptionPane.WARNING_MESSAGE);
            return false;
        }
        if (targets.isEmpty()) {
            return true;
        }
        if (targets.stream().anyMatch(row -> row.needsReopen)) {
            showMessage(parent, "A previous save may have changed the server. Cancel the wizard, check the server "
                    + "and profile, then reopen it.",
                    JOptionPane.WARNING_MESSAGE);
            return false;
        }
        PostgresProvisioningService service;
        try {
            service = context.isAttachToExistingProfile() ? attachedService : serviceFactory.create(context);
            if (service == null) throw new IllegalStateException("Profile is unavailable.");
        } catch (Exception ex) {
            showMessage(parent, "Cannot load the profile's provisioning service:\n" + ex.getMessage(),
                    JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (context.isAttachToExistingProfile() && targets.stream().anyMatch(row -> !row.existingAccount)) {
            PostgresProfile profile = service.getProfile();
            if (profile == null || targets.stream().filter(row -> !row.existingAccount)
                    .flatMap(row -> row.grants.keySet().stream())
                    .anyMatch(name -> profile.getCreatedDatabases().stream()
                            .noneMatch(database -> database.name.equals(name)))) {
                showMessage(parent, "Choose only databases managed by this PostgreSQL profile.",
                        JOptionPane.ERROR_MESSAGE);
                return false;
            }
        }
        boolean allSaved = true;
        for (UserRow row : targets) {
            if (row.validationError() != null) {
                row.state = RowState.FAILED;
                refreshUser(row);
                allSaved = false;
                continue;
            }
            ProvisioningResult result;
            boolean grantsChanged = row.existingAccount && row.grantSnapshot != null
                    && !row.grants.equals(row.loadedGrants);
            PostgresProvisioningService accountService = grantsChanged ? row.grantService : service;
            if (grantsChanged) {
                Map<String, String> changes = new LinkedHashMap<>();
                for (DatabaseGrantState state : row.grantSnapshot.databases()) {
                    if (!java.util.Objects.equals(row.grants.get(state.name()), row.loadedGrants.get(state.name()))) {
                        changes.put(state.name(), row.grants.getOrDefault(state.name(), ""));
                    }
                }
                try {
                    result = accountService.updateDirectGrants(row.grantSnapshot, changes);
                } catch (IllegalArgumentException | IllegalStateException ex) {
                    result = new ProvisioningResult(row.name(), PostgresProvisioningService.Status.FAILED,
                            ex.getMessage(), false);
                }
                if (!result.isFailure()) {
                    row.existingGrants = updateGrantDrafts(row.existingGrants, changes);
                    row.grantSnapshot = null;
                    row.grantService = null;
                    row.loadedGrants = Map.of();
                    row.grantDrift = false;
                    if (!java.util.Objects.equals(row.password(), row.savedPassword)) {
                        result = accountService.provisionUser(row.name(), row.host(), row.password(), Map.of(), null);
                        if (result.isFailure()) {
                            result = new ProvisioningResult(row.name(), PostgresProvisioningService.Status.FAILED,
                                    "Permissions were saved, but the password change failed: " + result.error(), true);
                        }
                    }
                }
            } else if (row.existingAccount && java.util.Objects.equals(row.password(), row.savedPassword)) {
                result = new ProvisioningResult(row.name(), PostgresProvisioningService.Status.EXISTED, null, false);
            } else {
                Map<String, String> grants = row.existingAccount ? Map.of() : new LinkedHashMap<>(row.grants);
                result = service.provisionUser(row.name(), row.host(), row.password(), grants, null);
            }
            row.state = result.isFailure() ? RowState.FAILED : RowState.CREATED;
            row.failureDetail = result.isFailure() ? result.error() : null;
            row.needsReopen = result.isFailure() && result.serverMayHaveChanged();
            if (!result.isFailure()) {
                if (!row.existingAccount) {
                    row.existingGrants = grantDrafts(row.grants);
                    row.existingAccount = true;
                }
                row.savedPassword = row.password();
            }
            if (result.isFailure()) {
                allSaved = false;
                if (context.isAttachToExistingProfile() || (grantsChanged && result.serverMayHaveChanged())) {
                    showMessage(parent, result.error(), JOptionPane.ERROR_MESSAGE);
                }
            }
            refreshUser(row);
        }
        refreshPermissions();
        if (allSaved && !targets.isEmpty()) {
            context.setPrimaryUser(targets.get(0).name());
            context.setPrimaryUserHost(targets.get(0).host());
        }
        return allSaved;
    }

    private static void showMessage(Window parent, String message, int type) {
        JOptionPane.showMessageDialog(parent, message, "PostgreSQL users", type);
    }

    /** The account names currently listed (a defensive copy, row order). */
    public List<String> getUserNames() {
        List<String> names = new ArrayList<>();
        synchronized (users) {
            for (UserRow row : users) {
                names.add(row.name());
            }
        }
        return names;
    }

    @Override
    public String getId() {
        return "postgresql-users";
    }

    @Override
    public String getTitle() {
        return "Users";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.USERS;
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
        return unsavedUsers().isEmpty() ? null : PRIMARY_LABEL;
    }

    @Override
    public boolean performPrimaryAction(Window parent, WizardContext context) {
        if (loadFailed || context == null || context.getName() == null || context.getName().isBlank()) {
            return true;
        }
        onExit(context);
        if (saveUsers(parent, context, unsavedUsers())) {
            onExit(context);
            return false;
        }
        return true;
    }

    public boolean hasUnsavedChanges() {
        synchronized (users) {
            for (UserRow row : users) {
                if (row.isUnsaved()) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean confirmExit(Window parent, WizardContext context) {
        if (users.stream().anyMatch(row -> row.loadingGrants)) {
            showMessage(parent, "Wait until PostgreSQL permissions have finished loading.", JOptionPane.WARNING_MESSAGE);
            return false;
        }
        if (!hasUnsavedChanges()) {
            return true;
        }
        Object[] choices = { "Save", "Discard", "Cancel" };
        int result = JOptionPane.showOptionDialog(parent,
                "You have unsaved account changes.\n\n"
                        + "Save creates them on the server; Discard reverts to the last saved state.",
                "Unsaved changes", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, choices, choices[0]);
        if (result == 0) {
            return !performPrimaryAction(parent, context);
        }
        if (result == 1) {
            if (users.stream().anyMatch(row -> row.state == RowState.FAILED)) {
                showMessage(parent, "A failed save may have changed the server. Reopen the wizard and verify the account before retrying.",
                        JOptionPane.WARNING_MESSAGE);
                return false;
            }
            discardUnsavedUsers();
            return true;
        }
        return false;
    }

    /** Reverts the step's unsaved account rows to the last saved baseline. */
    void discardUnsavedUsers() {
        List<UserRow> kept = new ArrayList<>();
        synchronized (users) {
            for (UserRow row : users) {
                if (row.existingAccount && row.isUnsaved()) {
                    row.password = row.savedPassword;
                    if (row.grantSnapshot != null) {
                        row.grants.clear();
                        row.grants.putAll(row.loadedGrants);
                    }
                    row.state = RowState.CREATED;
                    refreshUser(row);
                }
                if (!row.isUnsaved()) {
                    kept.add(row);
                }
            }
            users.clear();
            users.addAll(kept);
        }
        rowsPanel.removeAll();
        synchronized (users) {
            for (UserRow row : users) {
                rowsPanel.add(row.panel);
            }
        }
        if (!users.contains(selectedUser)) {
            selectedUser = users.isEmpty() ? null : users.get(0);
        }
        refreshPermissions();
        rowsPanel.revalidate();
        rowsPanel.repaint();
        refreshAll();
    }

    @Override
    public String validate(WizardContext context) {
        if (loadFailed) {
            return "Cannot load the profile. Check the instance and retry.";
        }
        if (context != null && context.isAttachToExistingProfile()) {
            return null;
        }
        List<UserRow> snapshot;
        synchronized (users) {
            snapshot = new ArrayList<>(users);
        }
        if (snapshot.isEmpty()) {
            return "Add at least one user (the node account).";
        }
        for (UserRow row : snapshot) {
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
        List<WizardContext.UserDraft> drafts = new ArrayList<>();
        synchronized (users) {
            for (UserRow row : users) {
                List<WizardContext.GrantDraft> grants = row.existingAccount
                        ? row.existingGrants : grantDrafts(row.grants);
                drafts.add(new WizardContext.UserDraft(row.name(), row.host(), row.password(),
                        grants));
            }
        }
        context.setUsersDraft(drafts);
    }

    private static List<WizardContext.GrantDraft> grantDrafts(Map<String, String> grants) {
        List<WizardContext.GrantDraft> drafts = new ArrayList<>();
        grants.forEach((database, permissions) -> drafts.add(new WizardContext.GrantDraft(database, permissions)));
        return drafts;
    }

    private static List<WizardContext.GrantDraft> updateGrantDrafts(List<WizardContext.GrantDraft> existing,
            Map<String, String> changes) {
        List<WizardContext.GrantDraft> result = new ArrayList<>();
        for (WizardContext.GrantDraft grant : existing) {
            if (!changes.containsKey(grant.database())) result.add(grant);
        }
        changes.forEach((database, permissions) -> {
            if (!permissions.isBlank()) result.add(new WizardContext.GrantDraft(database, permissions));
        });
        return result;
    }

    private static String nodeDatabase(WizardContext context) {
        String primary = context.getPrimaryDatabase();
        return primary == null || primary.isBlank() ? context.getName().trim() : primary.trim();
    }

    @Override
    public void onEnter(WizardContext context) {
        boundContext = context;
        if (context == null) {
            return;
        }
        if (renderedContext == context && java.util.Objects.equals(renderedProfileName, context.getName())) {
            return;
        }
        renderedContext = context;
        renderedProfileName = context.getName();
        loadFailed = false;
        attachedProfile = null;
        attachedService = null;
        if (context.isAttachToExistingProfile()) {
            loadAttachedProfile(context);
        }
        // Rebuild the visible rows from the drafts collected so far, so navigating
        // back to this step restores the accounts the user already added.
        synchronized (users) {
            users.clear();
        }
        selectedUser = null;
        rowsPanel.removeAll();
        List<WizardContext.UserDraft> drafts = context.getUsersDraft();
        if (drafts.isEmpty() && !context.isAttachToExistingProfile()
                && context.getName() != null && !context.getName().isBlank()) {
            addUser(context.getName().trim(), "localhost", "");
        } else {
            for (WizardContext.UserDraft draft : drafts) {
                PostgresProfile.UserInfo managed = attachedProfile == null ? null
                        : attachedProfile.getCreatedUsers().stream()
                                .filter(user -> user.username.equals(draft.name())).findFirst().orElse(null);
                UserRow row = addUser(draft.name(), managed == null ? draft.host() : managed.host,
                        managed == null ? draft.password() : managed.password);
                if (context.isAttachToExistingProfile()) {
                    row.existingAccount = true;
                    row.existingGrants = managed == null ? draft.grants() : managedGrants(managed);
                    row.grants.clear();
                    for (WizardContext.GrantDraft grant : row.existingGrants) {
                        row.grants.put(grant.database(), grant.permissions());
                    }
                    row.passwordButton.setEnabled(managed != null);
                    if (managed == null) {
                        row.passwordButton.setToolTipText("This connection account is not managed by the local profile.");
                    }
                    row.savedPassword = row.password();
                    row.state = RowState.CREATED;
                    refreshUser(row);
                } else {
                    row.grants.clear();
                    for (WizardContext.GrantDraft grant : draft.grants()) {
                        row.grants.put(grant.database(), grant.permissions());
                    }
                }
            }
        }
        if (context.isAttachToExistingProfile() && attachedProfile != null) {
            for (PostgresProfile.UserInfo user : attachedProfile.getCreatedUsers()) {
                if (users.stream().noneMatch(row -> row.name().equals(user.username))) {
                    UserRow row = addUser(user.username, user.host, user.password);
                    row.existingAccount = true;
                    row.existingGrants = managedGrants(user);
                    row.grants.clear();
                    for (WizardContext.GrantDraft grant : row.existingGrants) {
                        row.grants.put(grant.database(), grant.permissions());
                    }
                    row.savedPassword = row.password();
                    row.state = RowState.CREATED;
                    refreshUser(row);
                }
            }
        }
        refreshPermissions();
    }

    private void loadAttachedProfile(WizardContext context) {
        try {
            attachedService = serviceFactory.create(context);
            attachedProfile = attachedService.getProfile();
            if (attachedProfile == null) throw new IllegalStateException("Profile is unavailable.");
            loadFailed = false;
        } catch (Exception ex) {
            LOG.warn("Cannot load PostgreSQL profile for account editing", ex);
            attachedProfile = null;
            attachedService = null;
            loadFailed = true;
        }
    }

    private List<WizardContext.GrantDraft> managedGrants(PostgresProfile.UserInfo user) {
        List<WizardContext.GrantDraft> grants = new ArrayList<>();
        for (PostgresProfile.UserGrant grant : user.grants) {
            String database = "global".equals(grant.databaseId) ? "postgres" : grant.databaseId;
            for (PostgresProfile.DatabaseInfo db : attachedProfile.getCreatedDatabases()) {
                if (db.id.equals(database)) {
                    database = db.name;
                    break;
                }
            }
            grants.add(new WizardContext.GrantDraft(database, grant.permissions));
        }
        return grants;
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