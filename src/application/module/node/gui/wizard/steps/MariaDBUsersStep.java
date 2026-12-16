package application.module.node.gui.wizard.steps;

import application.module.database.profile.MariadbProvisioningService;
import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariaDbConnectionReferences;
import application.module.database.profile.MariadbSqlIdentifiers;
import application.module.node.gui.wizard.WizardBusy;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardScrollPane;
import application.module.node.gui.wizard.WizardTexts;
import application.module.node.profile.MariaDbUserReferences;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.ProfileActionIcon;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchNavigator;
import application.utils.gui.SearchMatchPanel;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * MariaDB profile wizard step — <b>Users and permissions</b> (D4/D5):
 * creates the application user accounts on the profile's local MariaDB
 * server and grants them per-database privileges.
 * <p>
 * A filterable list shows the {@code user@host} accounts and their state.
 * The selected account's permissions are edited below it. Removing a saved
 * account deletes it from the server after confirmation. New users have a
 * masked password field and a {@code SecureRandom} generator (20 chars).
 * </p>
 * <p>
 * The primary button (<b>Create users &amp; Next</b> while any user is still
 * pending) provisions each user through the
 * {@link MariadbProvisioningService#provisionUser} (create, per-database
 * grants) and runs {@code FLUSH PRIVILEGES}; partial failure keeps the user
 * on the step with per-row states, as in the Databases step.
 * </p>
 */
public class MariaDBUsersStep implements WizardStep {

    private static final Logger LOG = LoggerFactory.getLogger(MariaDBUsersStep.class);
    private JPanel header;
    private JComponent heading;
    /** The primary button label while any user is still pending (D5). */
    public static final String PRIMARY_LABEL = "Create users & Next";

    /** Preset labels of the per-database grant combo (D4). */
    public static final String PRESET_ALL = "ALL PRIVILEGES";
    public static final String PRESET_READ_ONLY = "READ ONLY";
    public static final String PRESET_READ_WRITE = "READ/WRITE";
    public static final String PRESET_CUSTOM = "CUSTOM…";
    public static final String PRESET_NONE = "No direct grant";

    /** The service token form of each preset (D4). */
    public static final String TOKEN_ALL = "ALL";
    public static final String TOKEN_READ_ONLY = "SELECT";
    public static final String TOKEN_READ_WRITE = "SELECT, INSERT, UPDATE, DELETE";

    /** The grant map key of the global grant (the service's {@code *}). */
    public static final String GLOBAL_GRANT_KEY = "*";

    /** The generated password length (D5: 20 chars). */
    static final int GENERATED_PASSWORD_LENGTH = 20;

    /** The host choices of the "Add user" combo (legacy typical hosts). */
    static final String[] TYPICAL_HOSTS = {"localhost", "%", "127.0.0.1", "::1"};

    /** The step's per-user state. */
    private enum RowState {
        /** Not provisioned yet. */
        PENDING,
        /** Provisioned (created or already present). */
        CREATED,
        /** Provisioning failed. */
        FAILED
    }

    /** One editable user row (account + password + per-database grants). */
    private static final class UserRow {
        String name;
        String host;
        String password;
        /** database (or {@link #GLOBAL_GRANT_KEY}) → permission token, in edit order */
        final Map<String, String> grants = new LinkedHashMap<>();
        RowState state = RowState.PENDING;
        JPanel rowPanel;
        JLabel stateMarker;
        JLabel statusLabel;
        SearchMatchLabel accountLabel;
        JButton saveButton;
        boolean created;
        boolean saveAttempted;
        boolean saveOutcomeUnknown;
        boolean deletionOutcomeUnknown;
        boolean verificationFailed;
        boolean verificationPending;
        String savedPassword;
        final Map<String, String> savedGrants = new LinkedHashMap<>();

        UserRow(String name, String host, String password) {
            this.name = name;
            this.host = host;
            this.password = password;
        }

        /** @return the {@code user@host} account label */
        String account() {
            return name + "@" + host;
        }

        /** @return {@code null} when the account is valid, otherwise the reason */
        String validationError() {
            try {
                MariadbSqlIdentifiers.requireUserName(name);
            } catch (IllegalArgumentException ex) {
                return ex.getMessage();
            }
            try {
                MariadbSqlIdentifiers.requireHost(host);
            } catch (IllegalArgumentException ex) {
                return ex.getMessage();
            }
            return null;
        }
    }

    /**
     * Maps a grant-combo preset label to the service's permission token form.
     * Labels that are not presets pass through unchanged (a custom token
     * produced by the granular dialog).
     *
     * @param preset the combo label ({@link #PRESET_ALL}, {@link #PRESET_READ_ONLY},
     *               {@link #PRESET_READ_WRITE} or a custom token)
     * @return the token form ({@code ALL}, {@code SELECT}, ... or the input)
     */
    public static String presetToToken(String preset) {
        if (preset == null) {
            return "";
        }
        String p = preset.trim();
        if (PRESET_ALL.equalsIgnoreCase(p)) {
            return TOKEN_ALL;
        }
        if (PRESET_READ_ONLY.equalsIgnoreCase(p)) {
            return TOKEN_READ_ONLY;
        }
        if (PRESET_READ_WRITE.equalsIgnoreCase(p)) {
            return TOKEN_READ_WRITE;
        }
        return p;
    }

    /**
     * Maps a permission token back to its preset label (or {@link #PRESET_CUSTOM}
     * when the token is not one of the preset tokens).
     *
     * @param token the token form (e.g. {@code SELECT, INSERT})
     * @return the combo label to display
     */
    public static String tokenToPreset(String token) {
        if (token == null || "USAGE".equalsIgnoreCase(token.trim())) {
            return PRESET_NONE;
        }
        String t = token.trim().toUpperCase(Locale.ROOT);
        if (TOKEN_ALL.equals(t)) {
            return PRESET_ALL;
        }
        if (TOKEN_READ_ONLY.equals(t)) {
            return PRESET_READ_ONLY;
        }
        if (TOKEN_READ_WRITE.equals(t)) {
            return PRESET_READ_WRITE;
        }
        return PRESET_CUSTOM;
    }

    /**
     * Generates a random account password (20 chars from letters, digits and
     * {@code !@#$%^&*}) with a cryptographically strong RNG.
     *
     * @return the generated password (never null)
     */
    private static final SecureRandom PASSWORD_RANDOM = new SecureRandom();
    private static final String PASSWORD_ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789!@#$%^&*";

    public static String generatePassword() {
        StringBuilder sb = new StringBuilder(GENERATED_PASSWORD_LENGTH);
        for (int i = 0; i < GENERATED_PASSWORD_LENGTH; i++) {
            sb.append(PASSWORD_ALPHABET.charAt(PASSWORD_RANDOM.nextInt(PASSWORD_ALPHABET.length())));
        }
        return sb.toString();
    }

    /** Production wiring: the profile's own provisioning service. */
    public MariaDBUsersStep() {
        this(MariaDBDatabasesStep::defaultService);
    }

    /**
     * @param serviceFactory injectable provisioning service builder (tests
     *                       capture the exact user / grant list)
     */
    public MariaDBUsersStep(MariaDBDatabasesStep.ServiceFactory serviceFactory) {
        this(serviceFactory, MariaDbUserReferences::inspect);
    }

    /**
     * Creates a users editor with optional automatic refresh of saved grants.
     * A configuration view can disable automatic server access independently of
     * the installation wizard.
     */
    public MariaDBUsersStep(MariaDBDatabasesStep.ServiceFactory serviceFactory, boolean autoRefreshSavedGrants) {
        this(serviceFactory, MariaDbUserReferences::inspect, MariaDbConnectionReferences::inspect,
                autoRefreshSavedGrants);
    }

    MariaDBUsersStep(MariaDBDatabasesStep.ServiceFactory serviceFactory,
            Function<String, MariaDbUserReferences.Inspection> nodeInspector) {
        this(serviceFactory, nodeInspector, MariaDbConnectionReferences::inspect);
    }

    MariaDBUsersStep(MariaDBDatabasesStep.ServiceFactory serviceFactory,
            Function<String, MariaDbUserReferences.Inspection> nodeInspector,
            Function<String, MariaDbConnectionReferences.Inspection> databaseInspector) {
        this(serviceFactory, nodeInspector, databaseInspector, true);
    }

    private MariaDBUsersStep(MariaDBDatabasesStep.ServiceFactory serviceFactory,
            Function<String, MariaDbUserReferences.Inspection> nodeInspector,
            Function<String, MariaDbConnectionReferences.Inspection> databaseInspector,
            boolean autoRefreshSavedGrants) {
        this.serviceFactory = serviceFactory;
        this.nodeInspector = nodeInspector;
        this.databaseInspector = databaseInspector;
        this.autoRefreshSavedGrants = autoRefreshSavedGrants;
        buildUi();
    }

    private void buildUi() {
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        header = new JPanel(new MigLayout("fillx, wrap, insets 0", "[grow]", "[]28[]"));
        header.setOpaque(false);
        heading = WizardTexts.responsiveHeading("Users and permissions");
        heading.setMinimumSize(new Dimension(0, 0));
        header.add(heading, "growx");
        JComponent intro = WizardTexts.responsiveInfo(
                "Create the accounts that connect to your databases and choose what each may do.");
        intro.setMinimumSize(new Dimension(0, 0));
        header.add(intro, "growx");
        panel.add(header, BorderLayout.NORTH);

        JPanel middle = new JPanel(new MigLayout("fillx, wrap, insets 0, gap 0 4, hidemode 3", "[grow,fill]"));
        middle.setOpaque(false);
        middle.add(buildToolbar(), "growx");
        middle.add(buildUserList(), "growx");
        middle.add(buildGrantEditor(), "growx");
        panel.add(middle, BorderLayout.CENTER);

        panel.add(buildAddUserPanel(), BorderLayout.SOUTH);
    }

    /** Removes the wizard title when the editor is hosted in a titled section. */
    public void hideEmbeddedHeading() {
        header.remove(heading);
        ((MigLayout) header.getLayout()).setRowConstraints("[]");
        header.revalidate();
    }

    /** Applies the hosting configuration panel's state filter. */
    public void setExternalStateFilter(boolean showUnsaved, boolean showSaved) {
        externalStateFilter = true;
        stateFilter.setVisible(false);
        unsavedBox.setSelected(showUnsaved);
        savedBox.setSelected(showSaved);
        refreshUserList();
        updateGrantIndicators();
    }

    private JPanel buildUserList() {
        JPanel section = new JPanel(new BorderLayout(0, 2));
        section.setOpaque(false);
        section.setBorder(BorderFactory.createTitledBorder("Added users"));
        section.setMinimumSize(new Dimension(0, 0));
        RowTablePanel table = new RowTablePanel(null, 1, 0);
        table.trackAncestorViewport();
        userListPanel = table;
        userListPanel.setLayout(new BoxLayout(userListPanel, BoxLayout.Y_AXIS));
        userListPanel.setOpaque(false);
        JPanel userHolder = new JPanel(new BorderLayout());
        userHolder.setOpaque(false);
        userHolder.add(table.createLayer(), BorderLayout.NORTH);
        javax.swing.JScrollPane scroll = new WizardScrollPane(userHolder,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setName("users.scroll");
        scroll.setMinimumSize(new Dimension(0, 40));
        scroll.setPreferredSize(new Dimension(0, 110));
        section.add(scroll, BorderLayout.CENTER);
        return section;
    }

    private JPanel buildGrantEditor() {
        JPanel section = new JPanel(new BorderLayout(0, 2));
        grantSection = section;
        section.setName("users.permissions");
        section.setOpaque(false);
        section.setBorder(BorderFactory.createTitledBorder("Permissions"));
        section.setMinimumSize(new Dimension(0, 0));
        grantEditorPanel = new JPanel();
        grantEditorPanel.setLayout(new BoxLayout(grantEditorPanel, BoxLayout.Y_AXIS));
        grantEditorPanel.setOpaque(false);
        JPanel grantHolder = new JPanel(new BorderLayout());
        grantHolder.setOpaque(false);
        grantHolder.add(grantEditorPanel, BorderLayout.NORTH);
        javax.swing.JScrollPane scroll = new WizardScrollPane(grantHolder,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setName("users.grants.scroll");
        scroll.setMinimumSize(new Dimension(0, 40));
        scroll.setPreferredSize(new Dimension(0, 130));
        section.add(scroll, BorderLayout.CENTER);
        return section;
    }

    private JPanel buildAddUserPanel() {
        JPanel section = new JPanel(new MigLayout("fillx, insets 4, gap 4 4, hidemode 3",
                "[grow,fill][grow,fill][grow,fill][][][]"));
        section.setOpaque(false);
        section.setBorder(BorderFactory.createTitledBorder("New user"));
        section.setMinimumSize(new Dimension(0, 0));
        addUserField = new JTextField();
        addUserField.setName("users.newName");
        addUserField.putClientProperty("JTextField.placeholderText", "Username");
        addHostCombo = new JComboBox<>(TYPICAL_HOSTS);
        addHostCombo.setName("users.newHost");
        addHostCombo.setEditable(true);
        addHostCombo.setSelectedItem("localhost");
        addPasswordField = new JPasswordField();
        addPasswordField.setName("users.newPassword");
        addPasswordField.putClientProperty("JTextField.placeholderText", "Password");
        addUserField.setMinimumSize(new Dimension(0, addUserField.getMinimumSize().height));
        addHostCombo.setMinimumSize(new Dimension(0, addHostCombo.getMinimumSize().height));
        addPasswordField.setMinimumSize(new Dimension(0, addPasswordField.getMinimumSize().height));
        JButton generate = new JButton();
        generate.setName("users.generatePassword");
        ConfigurationUtils.styleProfileIconButton(generate, FontAwesome.KEY, GuiColors.getButtonIcon(),
                GuiConstants.getToolBarIconSize());
        generate.setToolTipText("Generate a secure password");
        generate.addActionListener(e -> addPasswordField.setText(generatePassword()));

        addStatus = new JLabel();
        addStatus.setOpaque(false);
        addStatus.setVisible(false);
        JButton addUser = new JButton();
        addUser.setName("users.add");
        ConfigurationUtils.styleProfileIconButton(addUser, ProfileActionIcon.NEW_PROFILE,
                GuiConstants.getToolBarIconSize());
        addUser.setToolTipText("Add user to the list");
        addUser.addActionListener(e -> onAddUser());

        section.add(new JLabel("Username", JLabel.CENTER), "growx");
        section.add(new JLabel("Host", JLabel.CENTER), "growx");
        section.add(new JLabel("Password", JLabel.CENTER), "growx, wrap");
        section.add(addUserField, "w 0::, growx");
        section.add(addHostCombo, "w 0::, growx");
        section.add(addPasswordField, "w 0::, growx");
        section.add(generate);
        section.add(addUser);
        section.add(userHelp(), "wrap");
        section.add(addStatus, "span, growx");
        return section;
    }

    private JPanel buildToolbar() {
        JPanel toolbar = new JPanel(new MigLayout("fillx, wrap, insets 0, gap 0 4", "[grow]"));
        toolbar.setOpaque(false);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        actions.setOpaque(false);
        JButton reset = new JButton();
        reset.setName("users.resetSaved");
        ConfigurationUtils.styleProfileIconButton(reset, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        reset.setToolTipText("Reset to Saved: discard unsaved changes");
        reset.addActionListener(e -> resetToSaved());
        JButton save = new JButton();
        save.setName("users.saveAll");
        ConfigurationUtils.styleProfileIconButton(save, FontAwesome.FLOPPY_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        save.setToolTipText("Save all unsaved users");
        save.addActionListener(e -> saveRowsInteractive(new ArrayList<>(users)));
        JButton verify = new JButton();
        verify.setName("users.checkServer");
        ConfigurationUtils.styleProfileIconButton(verify, FontAwesome.REFRESH, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        verify.setToolTipText("Refresh the selected user's direct grants from the server");
        verify.addActionListener(e -> inspectSelectedUser());
        actions.add(reset);
        actions.add(save);
        actions.add(verify);
        HelpButton actionsHelp = new HelpButton();
        actionsHelp.setName("users.toolbar.help");
        actionsHelp.setToolTipText("User actions information");
        actionsHelp.addActionListener(e -> {
            JPanel content = HelpDialog.content();
            HelpDialog.addSubsection(content, "Reset to saved");
            content.add(HelpDialog.paragraph("Discard unsaved changes. Accounts deleted from the server "
                    + "cannot be restored by reset."));
            HelpDialog.addSubsection(content, "Save");
            content.add(HelpDialog.paragraph("Create new accounts and apply pending direct permission changes."));
            HelpDialog.addSubsection(content, "Check server");
            content.add(HelpDialog.paragraph("Refresh the selected account's direct grants from the server. Global, role, "
                    + "table and other host grants can also affect access."));
            HelpDialog.addSubsection(content, "Delete user");
            content.add(HelpDialog.paragraph("Before deleting a saved account, review possible local node profile "
                    + "references and visible DEFINER objects. Other dependencies may not be detectable."));
            HelpDialog.show(actionsHelp, "User actions", content);
        });
        actions.add(actionsHelp);
        toolbar.add(actions, "growx");

        CheckboxGroupPanel states = new CheckboxGroupPanel("Show values");
        stateFilter = states;
        unsavedBox = states.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
        savedBox = states.addCheckbox("Saved", GuiColors.getSaved(), true);
        states.setChangeListener(button -> refreshUserList());
        HelpButton valuesHelp = new HelpButton();
        valuesHelp.setName("users.values.help");
        valuesHelp.setToolTipText("Show values information");
        valuesHelp.addActionListener(e -> HelpDialog.showValues(valuesHelp,
                "Choose which users to show. Failed rows remain visible with unsaved users.",
                List.of(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "New or edited user; changes have not been saved."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "The account and its recorded permissions have no pending edits."),
                        new HelpDialog.LegendItem(GuiColors.getContrastRed(), "Failed",
                                "The last operation failed or the server state needs attention."))));
        states.add(valuesHelp);
        search = new SearchMatchPanel("Filter by username or host.");
        search.setLayout(new MigLayout("insets 0 4 0 4, gap 4 0, hidemode 3", "[40::,fill][][][]"));
        search.getSearchField().setMinimumSize(new Dimension(40, search.getSearchField().getMinimumSize().height));
        search.setSearchTextListener(text -> {
            refreshUserList();
            updateSearchHighlights(true);
        });
        search.setSearchNavigationListener(this::navigateSearch);
        search.setEnterListener(() -> navigateSearch(true));
        JPanel filters = ConfigurationUtils.compactSearchFilterRow(states, search);
        toolbar.add(filters, "growx");
        return toolbar;
    }

    private HelpButton userHelp() {
        HelpButton help = new HelpButton();
        help.setToolTipText("User and permissions information");
        help.addActionListener(e -> {
            JPanel content = HelpDialog.content();
            content.add(HelpDialog.title("Users and permissions"));
            HelpDialog.addSubsection(content, "Account");
            content.add(HelpDialog.paragraph("An account is identified by its username and host. "
                    + "The password is used only when creating a new account."));
            HelpDialog.addSubsection(content, "Permissions");
            content.add(HelpDialog.paragraph("No direct grant does not guarantee no access: global, "
                    + "role, table or other host-pattern grants may still apply. For saved users, direct grants "
                    + "are refreshed from the server and recorded in the profile. Unsaved edits are kept. "
                    + "Global grants apply to all databases; a refresh does not prove effective access. "
                    + "A star marks an unsaved account or permission; a question mark means the server state "
                    + "is unverified. Wildcard scopes and privileges the editor cannot represent require manual inspection."));
            HelpDialog.addSubsection(content, "Actions");
            content.add(HelpDialog.paragraph("Save applies pending changes. Delete removes a saved account "
                    + "and its direct privileges from the server and profile after confirmation. "
                    + "Deleting an unsaved account only removes the draft."));
            HelpDialog.show(help, "MariaDB users", content);
        });
        return help;
    }

    // ------------------------------------------------------------------
    // User list + grant editor
    // ------------------------------------------------------------------

    /** Creates the user row (account + grants) and appends it to the list. */
    private UserRow addUserRow(String name, String host, String password, Map<String, String> grants) {
        UserRow user = new UserRow(name, host, password);
        if (grants != null) {
            user.grants.putAll(grants);
        }
        if (grants == null && !databases().isEmpty()) {
            user.grants.put(databases().get(0), TOKEN_ALL);
        }

        user.accountLabel = new SearchMatchLabel(user.account());
        user.accountLabel.setName("users.row.account");
        user.accountLabel.setMinimumSize(new Dimension(0, user.accountLabel.getMinimumSize().height));
        user.stateMarker = new JLabel();
        user.stateMarker.setName("users.row.marker");
        user.statusLabel = new JLabel();
        user.statusLabel.setOpaque(false);
        user.saveButton = new JButton();
        user.saveButton.setName("users.row.save");
        ConfigurationUtils.styleProfileIconButton(user.saveButton, ProfileActionIcon.SAVE_PROFILE,
                GuiConstants.getToolBarIconSize());
        user.saveButton.setToolTipText("Save this user");
        user.saveButton.addActionListener(e -> saveRowsInteractive(List.of(user)));
        JButton remove = new JButton();
        remove.setName("users.row.remove");
        ConfigurationUtils.styleProfileIconButton(remove, ProfileActionIcon.DELETE_PROFILE,
                GuiConstants.getToolBarIconSize());
        remove.setToolTipText("Delete this user; saved accounts are removed from the server after confirmation");
        remove.addActionListener(e -> removeUser(user));
        HelpButton help = userHelp();
        help.setName("users.row.help");
        user.rowPanel = new JPanel(new MigLayout("insets 2 4, gap 4 0, fillx, hidemode 3",
                "[12!][0:0:,grow,fill][0:0:,grow,fill][][][]"));
        user.rowPanel.setName("users.row");
        user.rowPanel.setOpaque(false);
        user.rowPanel.setMinimumSize(new Dimension(0, 0));
        user.rowPanel.setAlignmentX(0f);
        user.rowPanel.add(user.stateMarker);
        user.rowPanel.add(user.accountLabel, "w 0::, growx");
        user.rowPanel.add(user.statusLabel, "w 0::, growx");
        user.rowPanel.add(user.saveButton);
        user.rowPanel.add(remove);
        user.rowPanel.add(help);
        user.rowPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, user.rowPanel.getPreferredSize().height));
        java.awt.event.MouseAdapter selection = new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                select(user);
            }
        };
        user.rowPanel.addMouseListener(selection);
        user.stateMarker.addMouseListener(selection);
        user.accountLabel.addMouseListener(selection);
        user.statusLabel.addMouseListener(selection);

        synchronized (users) {
            users.add(user);
        }
        userListPanel.add(user.rowPanel);
        applyUserState(user, RowState.PENDING, null);
        select(user);
        fireChangeListeners();
        return user;
    }

    private void select(UserRow user) {
        boolean changed = selected != user;
        selected = user;
        refreshUserList();
        refreshGrantEditor();
        if (autoRefreshSavedGrants && changed && user != null && user.created && initialized && loadError == null
                && !user.deletionOutcomeUnknown) {
            refreshServerGrants(user, false);
        }
    }

    private void refreshUserList() {
        String query = search == null ? "" : search.getSearchField().getText().trim().toLowerCase(Locale.ROOT);
        searchMatches.clear();
        synchronized (users) {
            for (UserRow user : users) {
                boolean pending = user.state != RowState.CREATED;
                boolean visible = ((externalStateFilter && user.state == RowState.FAILED)
                        || (pending ? unsavedBox.isSelected() : savedBox.isSelected()))
                        && user.account().toLowerCase(Locale.ROOT).contains(query);
                user.rowPanel.setVisible(visible);
                user.rowPanel.setOpaque(user == selected);
                user.rowPanel.setBackground(GuiColors.getHoverRow());
                user.rowPanel.repaint();
                if (visible && !query.isEmpty()) {
                    String account = user.account().toLowerCase(Locale.ROOT);
                    for (int offset = account.indexOf(query); offset >= 0;
                            offset = account.indexOf(query, offset + query.length())) {
                        searchMatches.add(new UserSearchMatch(user, offset, query.length()));
                    }
                }
            }
        }
        searchNavigator.setMatchCount(searchMatches.size());
        updateSearchHighlights(false);
        userListPanel.revalidate();
        userListPanel.repaint();
    }

    private void navigateSearch(boolean next) {
        searchNavigator.navigate(next);
        updateSearchHighlights(true);
    }

    private void updateSearchHighlights(boolean scroll) {
        if (search == null) return;
        search.setMatchIndicatorText(searchNavigator.indicator());
        search.setChevronsVisible(searchNavigator.hasMatches());
        for (UserRow user : users) {
            List<SearchMatchLabel.HighlightBand> bands = new ArrayList<>();
            for (int i = 0; i < searchMatches.size(); i++) {
                UserSearchMatch match = searchMatches.get(i);
                if (match.user() == user) {
                    bands.add(new SearchMatchLabel.HighlightBand(match.offset(), match.length(),
                            i == searchNavigator.activeIndex()
                                    ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch()));
                }
            }
            user.accountLabel.setHighlightBands(bands);
        }
        if (scroll && searchNavigator.hasMatches()) {
            UserRow active = searchMatches.get(searchNavigator.activeIndex()).user();
            active.rowPanel.scrollRectToVisible(
                    new java.awt.Rectangle(0, 0, active.rowPanel.getWidth(), active.rowPanel.getHeight()));
        }
    }

    private void applyUserState(UserRow user, RowState state, String detail) {
        WizardBusy.edt(() -> applyUserStateOnEdt(user, state, detail));
    }

    private void applyUserStateOnEdt(UserRow user, RowState state, String detail) {
        user.state = state;
        boolean unsaved = state == RowState.PENDING || (state == RowState.FAILED
                && (!user.created || user.saveOutcomeUnknown || !user.grants.equals(user.savedGrants)));
        user.stateMarker.setText(unsaved ? "*" : "");
        user.stateMarker.setForeground(state == RowState.FAILED ? GuiColors.getContrastRed() : GuiColors.getUnsaved());
        user.stateMarker.setToolTipText(unsaved ? "Unsaved account or permission changes" : null);
        if (state == RowState.PENDING) {
            user.statusLabel.setForeground(GuiColors.getUnsaved());
            user.statusLabel.setText("");
        } else if (state == RowState.CREATED) {
            user.statusLabel.setForeground(GuiColors.getStatusConsistent());
            user.statusLabel.setText(detail == null ? "saved" : detail);
        } else {
            user.statusLabel.setForeground(GuiColors.getContrastRed());
            user.statusLabel.setText(detail == null ? "failed" : "failed: " + detail);
        }
        user.statusLabel.setToolTipText(detail);
        user.accountLabel.setForeground(state == RowState.FAILED ? GuiColors.getContrastRed()
                : state == RowState.CREATED ? GuiColors.getSaved() : GuiColors.getUnsaved());
        user.saveButton.setEnabled(state != RowState.CREATED && !user.deletionOutcomeUnknown);
        refreshUserList();
        if (selected == user) updateGrantIndicators();
    }

    /** The databases of the wizard session (or the default node database). */
    private List<String> databases() {
        if (boundContext != null && !boundContext.getDatabasesDraft().isEmpty()) {
            List<String> names = new ArrayList<>();
            for (WizardContext.DatabaseDraft draft : boundContext.getDatabasesDraft()) {
                names.add(draft.name());
            }
            return names;
        }
        String name = boundContext == null ? null : boundContext.getName();
        List<String> fallback = new ArrayList<>();
        if (name != null && !name.isBlank()) {
            fallback.add(name.trim());
        }
        return fallback;
    }

    /** Re-renders the grant editor of {@link #selected} (one combo per database). */
    private void refreshGrantEditor() {
        grantSection.setBorder(BorderFactory.createTitledBorder(selected == null
                ? "Permissions" : "Permissions — " + selected.account()));
        grantEditorPanel.removeAll();
        if (selected == null) {
            grantEditorPanel.add(WizardTexts.info("Select a user."));
            grantEditorPanel.revalidate();
            grantEditorPanel.repaint();
            return;
        }
        List<String> dbs = new ArrayList<>(databases());
        for (String target : selected.grants.keySet()) {
            if (!GLOBAL_GRANT_KEY.equals(target) && dbs.stream().noneMatch(target::equalsIgnoreCase)) {
                dbs.add(target);
            }
        }
        dbs.add(GLOBAL_GRANT_KEY);
        for (String db : dbs) {
            JComboBox<String> combo = new JComboBox<>(new String[]{
                    PRESET_NONE, PRESET_ALL, PRESET_READ_ONLY, PRESET_READ_WRITE});
            combo.putClientProperty("mariadb.grantScope", db);
            String token = selected.grants.get(db);
            String preset = token == null || token.isBlank() ? PRESET_NONE : tokenToPreset(token);
            if (PRESET_CUSTOM.equals(preset)) {
                String label = token.toUpperCase(Locale.ROOT);
                combo.addItem(label);
                combo.setSelectedItem(label);
            } else {
                combo.setSelectedItem(preset);
            }
            combo.addActionListener(e -> {
                String label = (String) combo.getSelectedItem();
                if (label == null) {
                    return;
                }
                String previous = selected.grants.get(db);
                if (PRESET_NONE.equals(label)) {
                    selected.grants.remove(db);
                } else {
                    selected.grants.put(db, presetToToken(label));
                }
                if (!java.util.Objects.equals(previous, selected.grants.get(db))) {
                    refreshGrantState(selected);
                    fireChangeListeners();
                }
            });

            JButton custom = new JButton("Custom…");
            custom.addActionListener(e -> openCustomDialog(db));

            JPanel row = new JPanel(new MigLayout("fillx, insets 2 4, gap 6 0",
                    "[12!][0:0:,grow,fill][0:140:160,fill][]"));
            row.setName("users.grant.row");
            row.putClientProperty("mariadb.grantScope", db);
            row.setOpaque(false);
            boolean missingDatabase = !GLOBAL_GRANT_KEY.equals(db)
                    && databases().stream().noneMatch(db::equalsIgnoreCase);
            JLabel dbLabel = new JLabel(GLOBAL_GRANT_KEY.equals(db) ? "global"
                    : missingDatabase ? db + " (not listed)" : db);
            dbLabel.setName("users.grant.name");
            dbLabel.setToolTipText(GLOBAL_GRANT_KEY.equals(db)
                    ? "Global privileges apply to every database, including future databases."
                    : missingDatabase ? "This database is not in the wizard list. You can keep or revoke its "
                            + "existing direct grant, but cannot add a new grant here."
                            : db);
            dbLabel.setOpaque(false);
            JLabel marker = new JLabel();
            marker.setName("users.grant.marker");
            row.setMinimumSize(new Dimension(0, 0));
            row.add(marker);
            row.add(dbLabel, "w 0::, growx");
            row.add(combo, "w 0::, growx");
            row.add(custom);
            grantEditorPanel.add(row);
        }
        updateGrantIndicators();
        grantEditorPanel.revalidate();
        grantEditorPanel.repaint();
    }

    private void updateGrantIndicators() {
        if (selected == null) return;
        for (java.awt.Component component : grantEditorPanel.getComponents()) {
            if (!(component instanceof JPanel row)) continue;
            Object scope = row.getClientProperty("mariadb.grantScope");
            if (!(scope instanceof String db)) continue;
            JLabel marker = (JLabel) row.getComponent(0);
            JLabel label = (JLabel) row.getComponent(1);
            JComboBox<?> combo = (JComboBox<?>) row.getComponent(2);
            String value = selected.grants.get(db);
            boolean unknown = selected.verificationFailed || selected.verificationPending
                    || selected.saveOutcomeUnknown || selected.deletionOutcomeUnknown;
            boolean unsaved = selected.created
                    ? !java.util.Objects.equals(value, selected.savedGrants.get(db))
                    : hasPrivileges(value);
            if (externalStateFilter) {
                row.setVisible(unknown || (!selected.created && !unsaved)
                        || (unsaved ? unsavedBox.isSelected() : savedBox.isSelected()));
            }
            java.awt.Color color = unknown ? GuiColors.getContrastRed()
                    : unsaved ? GuiColors.getUnsaved()
                    : selected.created ? GuiColors.getSaved() : GuiColors.getFaintText();
            marker.setText(unsaved ? "*" : unknown ? "?" : "");
            marker.setForeground(color);
            marker.setToolTipText(unknown && unsaved ? "Permission changes are unsaved and the server state is unverified."
                    : unknown ? "Server permissions are unverified."
                    : unsaved ? "Permission changes have not been saved."
                    : selected.created ? "Matches the recorded direct permissions."
                    : "No direct grant is selected for this new account.");
            label.setForeground(color);
            combo.setForeground(color);
        }
        grantEditorPanel.revalidate();
        grantEditorPanel.repaint();
    }

    /** The granular permission dialog (D4: the legacy checkbox set). */
    private void openCustomDialog(String db) {
        Window parent = SwingUtilities.getWindowAncestor(panel);
        CheckboxGroupPanel grants = new CheckboxGroupPanel("Privileges");
        for (String permission : MariadbProvisioningService.GRANULAR_PERMISSIONS) {
            grants.addCheckbox(permission, GuiColors.getSaved(),
                    currentTokenContainsSelected(db, permission));
        }
        boolean[] confirmed = {false};
        JDialog dialog = new JDialog(parent);
        dialog.setModalityType(java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setTitle("Privileges on " + db);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.add(grants, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton ok = new JButton("OK");
        ok.addActionListener(e -> {
            confirmed[0] = true;
            dialog.dispose();
        });
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dialog.dispose());
        buttons.add(ok);
        buttons.add(cancel);
        dialog.add(buttons, BorderLayout.SOUTH);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        if (!confirmed[0] || selected == null) {
            return;
        }
        List<String> checked = new ArrayList<>();
        for (int i = 0; i < grants.getComponentCount(); i++) {
            java.awt.Component child = grants.getComponent(i);
            if (child instanceof JCheckBox box && box.isSelected()) {
                checked.add(box.getText());
            }
        }
        if (checked.isEmpty()) selected.grants.remove(db);
        else selected.grants.put(db, String.join(", ", checked));
        refreshGrantState(selected);
        fireChangeListeners();
        refreshGrantEditor();
    }

    private void refreshGrantState(UserRow user) {
        if (user.deletionOutcomeUnknown) {
            applyUserStateOnEdt(user, RowState.FAILED, "deletion unverified; use delete to check");
        } else if (user.verificationFailed) {
            applyUserStateOnEdt(user, RowState.FAILED, "server refresh failed; retry");
        } else if (user.created && !user.saveOutcomeUnknown && user.grants.equals(user.savedGrants)) {
            applyUserStateOnEdt(user, RowState.CREATED, "saved (profile; not checked)");
        } else {
            applyUserStateOnEdt(user, RowState.PENDING, null);
        }
    }

    private boolean currentTokenContainsSelected(String db, String permission) {
        if (selected == null) {
            return false;
        }
        String token = selected.grants.get(db);
        if (token == null) {
            return false;
        }
        if (TOKEN_ALL.equalsIgnoreCase(token.trim())) return true;
        for (String part : token.split(",")) {
            if (part.trim().toUpperCase(Locale.ROOT).equals(permission)) {
                return true;
            }
        }
        return false;
    }

    /** The "Add" button of the add-user panel. */
    private void onAddUser() {
        String name = addUserField.getText() == null ? "" : addUserField.getText().trim();
        Object hostItem = addHostCombo.getSelectedItem();
        String host = hostItem == null ? "" : hostItem.toString().trim();
        if (addUser(name, host, new String(addPasswordField.getPassword()))) {
            addUserField.setText("");
            addPasswordField.setText("");
        }
    }

    /**
     * Adds a user row (the public entry of the "Add user" panel). Duplicate
     * {@code user@host} accounts (case-insensitive) and invalid names/hosts
     * are rejected with an inline message; on success the row is appended and
     * selected.
     *
     * @param name     the user name
     * @param host     the host part
     * @param password the account password (may be empty)
     * @return {@code true} when the user was added
     */
    public boolean addUser(String name, String host, String password) {
        if (loadError != null) {
            addStatus.setForeground(GuiColors.getContrastRed());
            addStatus.setText(loadError);
            addStatus.setVisible(true);
            return false;
        }
        if (name == null || name.isBlank() || host == null || host.isBlank()) {
            addStatus.setForeground(GuiColors.getContrastRed());
            addStatus.setText("Enter a user name and a host.");
            addStatus.setVisible(true);
            return false;
        }
        name = name.trim();
        host = host.trim();
        final String finalName = name;
        final String finalHost = host;
        UserRow existing;
        synchronized (users) {
            existing = users.stream()
                    .filter(u -> u.name.equalsIgnoreCase(finalName) && u.host.equalsIgnoreCase(finalHost))
                    .findFirst().orElse(null);
        }
        if (existing != null) {
            addStatus.setForeground(GuiColors.getContrastRed());
            addStatus.setText("The account " + existing.account() + " already exists (same user@host).");
            addStatus.setVisible(true);
            return false;
        }
        try {
            MariadbSqlIdentifiers.requireUserName(name);
            MariadbSqlIdentifiers.requireHost(host);
        } catch (IllegalArgumentException ex) {
            addStatus.setForeground(GuiColors.getContrastRed());
            addStatus.setText(ex.getMessage());
            addStatus.setVisible(true);
            return false;
        }
        addUserRow(name, host, password == null ? "" : password, null);
        addStatus.setForeground(GuiColors.getFaintText());
        addStatus.setText("");
        addStatus.setVisible(false);
        return true;
    }

    private void removeUser(UserRow user) {
        if (loadError != null) {
            showMessage(SwingUtilities.getWindowAncestor(panel), loadError);
            return;
        }
        if (user.created || user.saveAttempted || user.saveOutcomeUnknown || user.deletionOutcomeUnknown) {
            MariadbProvisioningService service;
            try {
                service = serviceFactory.create(boundContext);
            } catch (Exception ex) {
                LOG.warn("Cannot prepare deletion of account '{}'.", user.account());
                showMessage(SwingUtilities.getWindowAncestor(panel), "Could not prepare account deletion.");
                return;
            }
            if (!user.deletionOutcomeUnknown && !confirmUserDeletion(user, service)) return;
            if (user.deletionOutcomeUnknown && JOptionPane.showConfirmDialog(panel,
                    "Verify the previous deletion of '" + user.account() + "'?\n"
                            + "No new server deletion will be attempted.",
                    "Verify deletion", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                    != JOptionPane.YES_OPTION) {
                return;
            }
            try {
                MariadbProvisioningService.ProvisioningResult result = WizardBusy.call(
                        SwingUtilities.getWindowAncestor(panel), "Deleting user ...",
                        () -> service.deleteUser(user.name, user.host, user.deletionOutcomeUnknown, null));
                if (result.isFailure()) {
                    user.deletionOutcomeUnknown |= result.serverMayHaveChanged();
                    applyUserStateOnEdt(user, RowState.FAILED, result.error());
                    showMessage(SwingUtilities.getWindowAncestor(panel), result.error());
                    fireChangeListeners();
                    return;
                }
            } catch (Exception ex) {
                user.deletionOutcomeUnknown = true;
                LOG.warn("Unexpected error deleting account '{}'.", user.account());
                applyUserStateOnEdt(user, RowState.FAILED, "deletion unverified; use delete to check");
                showMessage(SwingUtilities.getWindowAncestor(panel),
                        "The server may have changed. Use Delete to verify before trying again.");
                fireChangeListeners();
                return;
            }
        }
        users.remove(user);
        userListPanel.remove(user.rowPanel);
        if (selected == user) {
            select(users.isEmpty() ? null : users.get(0));
        }
        if (boundContext != null) {
            if (user.name.equals(boundContext.getPrimaryUser())
                    && (boundContext.getPrimaryUserHost() == null
                            || user.host.equalsIgnoreCase(boundContext.getPrimaryUserHost()))) {
                boundContext.setPrimaryUser(null);
                boundContext.setPrimaryUserHost(null);
                boundContext.setDbUser("");
                boundContext.setDbPassword("");
                boundContext.setDbJdbcUrl(null);
            }
            onExit(boundContext);
        }
        refreshUserList();
        refreshGrantEditor();
        fireChangeListeners();
    }

    private record DeletionInspection(MariaDbUserReferences.Inspection nodes,
            MariaDbConnectionReferences.Inspection databases,
            MariadbProvisioningService.DefinerInspection definers) {}

    private boolean confirmUserDeletion(UserRow user, MariadbProvisioningService service) {
        DeletionInspection inspection;
        try {
            inspection = WizardBusy.call(SwingUtilities.getWindowAncestor(panel), "Checking dependencies ...",
                    () -> inspectDeletionDependencies(user, service));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            showMessage(SwingUtilities.getWindowAncestor(panel), "Dependency inspection was interrupted.");
            return false;
        } catch (Exception ex) {
            LOG.warn("Dependency inspection failed for account '{}'.", user.account());
            inspection = new DeletionInspection(
                    new MariaDbUserReferences.Inspection(List.of(), List.of("Node profile check failed.")),
                    new MariaDbConnectionReferences.Inspection(List.of(), List.of("Database profile check failed.")),
                    new MariadbProvisioningService.DefinerInspection(List.of(), List.of("DEFINER check failed.")));
        }
        StringBuilder text = new StringBuilder("Permanently delete '").append(user.account())
                .append("' from MariaDB and this profile? Direct grants will be removed.\n\n")
                .append("Possible node profiles (same username; verify server and host):\n");
        appendInspection(text, inspection.nodes().profiles());
        text.append("\nPossible generic database profile references (same username):\n");
        appendInspection(text, inspection.databases().profiles());
        text.append("\nVisible DEFINER objects:\n");
        appendInspection(text, inspection.definers().objects());
        List<String> failures = new ArrayList<>(inspection.nodes().failures());
        failures.addAll(inspection.databases().failures());
        failures.addAll(inspection.definers().failures());
        if (!failures.isEmpty()) {
            text.append("\nIncomplete checks:\n");
            appendInspection(text, failures);
        }
        text.append("\nOnly saved local node and generic database profiles and server objects visible to")
                .append(" the administrator are checked.")
                .append(" JDBC-embedded credentials, other applications, unsaved settings and hidden objects")
                .append(" may also be affected.")
                .append(" Results can change before deletion.\n")
                .append("Existing sessions may remain connected. Reset cannot restore this account.");
        JTextArea details = new JTextArea(text.toString(), 15, 50);
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        details.setCaretPosition(0);
        JScrollPane scroll = new JScrollPane(details);
        scroll.setPreferredSize(new Dimension(480, 260));
        if (JOptionPane.showConfirmDialog(panel, scroll, "Delete user",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return false;
        return failures.isEmpty() || JOptionPane.showConfirmDialog(panel,
                "Some dependency checks were incomplete. Unknown dependencies may be affected.\n"
                        + "Delete the account anyway?",
                "Incomplete dependency checks", JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION;
    }

    private DeletionInspection inspectDeletionDependencies(UserRow user, MariadbProvisioningService service) {
        MariaDbUserReferences.Inspection nodes;
        MariaDbConnectionReferences.Inspection databases;
        MariadbProvisioningService.DefinerInspection definers;
        try {
            nodes = nodeInspector.apply(user.name);
        } catch (RuntimeException ex) {
            LOG.warn("Node profile inspection failed for account '{}'.", user.account());
            nodes = new MariaDbUserReferences.Inspection(List.of(), List.of("Node profile check failed."));
        }
        try {
            databases = databaseInspector.apply(user.name);
        } catch (RuntimeException ex) {
            LOG.warn("Database profile inspection failed for account '{}'.", user.account());
            databases = new MariaDbConnectionReferences.Inspection(List.of(), List.of("Database profile check failed."));
        }
        try {
            definers = service.inspectDefiners(user.name, user.host, null);
        } catch (RuntimeException ex) {
            LOG.warn("DEFINER inspection failed for account '{}'.", user.account());
            definers = new MariadbProvisioningService.DefinerInspection(List.of(), List.of("DEFINER check failed."));
        }
        return new DeletionInspection(nodes, databases, definers);
    }

    private static void appendInspection(StringBuilder text, List<String> entries) {
        if (entries.isEmpty()) {
            text.append("  None found.\n");
        } else {
            for (String entry : entries) text.append("  - ").append(entry).append('\n');
        }
    }

    private void resetToSaved() {
        if (loadError != null) {
            showMessage(SwingUtilities.getWindowAncestor(panel), loadError);
            return;
        }
        if (users.stream().anyMatch(user -> user.saveOutcomeUnknown || user.deletionOutcomeUnknown)) {
            showMessage(SwingUtilities.getWindowAncestor(panel),
                    "A previous save failed and may have partially changed the server. "
                            + "Retry the affected user or inspect the server before resetting.");
            return;
        }
        if (users.stream().anyMatch(user -> user.state != RowState.CREATED)
                && JOptionPane.showConfirmDialog(panel, "Discard unsaved user and permission changes?\n"
                        + "Accounts and privileges already created on the server will remain there.",
                        "Reset users", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                        != JOptionPane.YES_OPTION) {
            return;
        }
        for (UserRow user : new ArrayList<>(users)) {
            if (!user.created) {
                users.remove(user);
                userListPanel.remove(user.rowPanel);
            } else {
                restoreSaved(user);
            }
        }
        select(users.isEmpty() ? null : users.get(0));
        fireChangeListeners();
    }

    private void restoreSaved(UserRow user) {
        user.password = user.savedPassword;
        user.grants.clear();
        user.grants.putAll(user.savedGrants);
        applyUserStateOnEdt(user, user.verificationFailed ? RowState.FAILED : RowState.CREATED,
                user.verificationFailed ? "server refresh failed; retry" : "saved (profile; not checked)");
    }

    // ------------------------------------------------------------------
    // Host dirty/close contract (redesign plan §3.4)
    // ------------------------------------------------------------------

    /**
     * Whether any user row still has unsaved changes — a pending account, or a
     * failed row whose creation/grants are not yet recorded as saved. The
     * Configuration panel and the container's close-warn ask this before the
     * editor is discarded.
     * <p>
     * The predicate mirrors the per-row {@code *} marker set in
     * {@link #applyUserStateOnEdt}, so an unsaved row is exactly one the editor
     * draws as unsaved — except the untouched auto-generated default suggestion
     * row, which the wizard discards silently on close and the host contract has
     * never warned about (see {@link #isUntouchedDefaultRow}).
     * </p>
     *
     * @return {@code true} when at least one user row is unsaved
     */
    public boolean hasUnsavedChanges() {
        synchronized (users) {
            for (UserRow user : users) {
                boolean unsaved = user.state == RowState.PENDING
                        || (user.state == RowState.FAILED
                            && (!user.created || user.saveOutcomeUnknown || !user.grants.equals(user.savedGrants)));
                if (unsaved && !isUntouchedDefaultRow(user)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The untouched auto-generated default suggestion row ({@code signum@localhost},
     * no password) that {@link #onEnter} creates when the profile has no saved
     * users. The editor also seeds it with the {@code ALL} grant on the profile
     * database (the wizard's starting point), so the untouched shape is:
     * {@code signum@localhost}, empty password, and grants that are either empty
     * or exactly {@code {<profile database> = ALL}}. It is a UI affordance, not a
     * user change: the wizard discards it silently on close and the legacy host
     * close-warn never counted it, so the host dirty contract must not warn about
     * it either.
     *
     * @param user the row to test (never null)
     * @return {@code true} when the row is exactly the untouched default
     */
    private boolean isUntouchedDefaultRow(UserRow user) {
        if (!"signum".equals(user.name) || !"localhost".equalsIgnoreCase(user.host)
                || (user.password != null && !user.password.isEmpty())) {
            return false;
        }
        if (user.grants.isEmpty()) {
            return true;
        }
        String profileDatabase = boundProfileName == null ? "" : boundProfileName.trim();
        return profileDatabase.isEmpty()
                || (user.grants.size() == 1 && "ALL".equals(user.grants.get(profileDatabase)));
    }

    // ------------------------------------------------------------------
    // WizardStep contract
    // ------------------------------------------------------------------

    @Override
    public String getId() {
        return "mariadb-users";
    }

    @Override
    public String getTitle() {
        return "Users and permissions";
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
    public void onEnter(WizardContext context) {
        String profileName = context == null ? null : context.getName();
        if (initialized && loadError == null && context == boundContext
                && java.util.Objects.equals(boundProfileName, profileName)) {
            refreshGrantEditor();
            if (selected != null && selected.created && !selected.deletionOutcomeUnknown) refreshOnEnter(selected);
            return;
        }
        boolean sameRows = rowsContext == context && java.util.Objects.equals(rowsProfileName, profileName);
        boolean profileChanged = rowsContext == context && rowsProfileName != null
                && !java.util.Objects.equals(rowsProfileName, profileName);
        initialized = true;
        boundProfileName = profileName;
        boundContext = context;
        if (context == null) {
            synchronized (users) {
                users.clear();
            }
            userListPanel.removeAll();
            selected = null;
            rowsContext = null;
            rowsProfileName = null;
            loadError = null;
            addStatus.setVisible(false);
            userListPanel.setVisible(true);
            grantEditorPanel.setVisible(true);
            refreshUserList();
            refreshGrantEditor();
            return;
        }
        MariadbProfile profile;
        try {
            profile = serviceFactory.create(context).getProfile();
            profile.requireReadableMetadata();
        } catch (Exception ex) {
            LOG.warn("Cannot load saved users for MariaDB profile '{}' ({})",
                    profileName, ex.getClass().getSimpleName());
            loadError = "Cannot load saved users for this profile. Check the profile and retry.";
            addStatus.setForeground(GuiColors.getContrastRed());
            addStatus.setText(loadError);
            addStatus.setVisible(true);
            userListPanel.setVisible(sameRows);
            grantEditorPanel.setVisible(sameRows);
            return;
        }
        loadError = null;
        addStatus.setVisible(false);
        userListPanel.setVisible(true);
        grantEditorPanel.setVisible(true);
        if (sameRows) {
            refreshUserList();
            refreshGrantEditor();
            return;
        }
        synchronized (users) {
            users.clear();
        }
        userListPanel.removeAll();
        selected = null;
        rowsContext = context;
        rowsProfileName = profileName;
        List<MariadbProfile.UserInfo> saved = new ArrayList<>(profile.getCreatedUsers());
        List<WizardContext.UserDraft> drafts = profileChanged ? List.of() : context.getUsersDraft();
        for (WizardContext.UserDraft draft : drafts) {
            Map<String, String> grants = new LinkedHashMap<>();
            for (WizardContext.GrantDraft grant : draft.grants()) {
                grants.put(grant.database(), grant.permissions());
            }
            UserRow row = addUserRow(draft.name(), draft.host(), draft.password(), grants);
            MariadbProfile.UserInfo match = saved.stream()
                    .filter(info -> info.username.equals(draft.name()) && info.host.equalsIgnoreCase(draft.host()))
                    .findFirst().orElse(null);
            if (match != null) {
                setSavedBaseline(row, match, profile);
                saved.remove(match);
            }
        }
        for (MariadbProfile.UserInfo info : saved) {
            Map<String, String> grants = savedGrants(info, profile);
            UserRow row = addUserRow(info.username, info.host, info.password, grants);
            setSavedBaseline(row, info, profile);
        }
        if (users.isEmpty()) {
            addUserRow("signum", "localhost", "", null);
        }
        if (selected != null && selected.created && !selected.deletionOutcomeUnknown) refreshOnEnter(selected);
    }

    private void refreshOnEnter(UserRow user) {
        if (!autoRefreshSavedGrants) return;
        if (SwingUtilities.isEventDispatchThread() && panel.getParent() != null
                && SwingUtilities.getWindowAncestor(panel) == null) {
            user.verificationPending = true;
            updateGrantIndicators();
            WizardContext context = boundContext;
            String profileName = boundProfileName;
            SwingUtilities.invokeLater(() -> {
                user.verificationPending = false;
                if (boundContext == context && java.util.Objects.equals(boundProfileName, profileName)
                        && loadError == null && selected == user) refreshServerGrants(user, false);
            });
        } else {
            refreshServerGrants(user, false);
        }
    }

    private Map<String, String> savedGrants(MariadbProfile.UserInfo info, MariadbProfile profile) {
        Map<String, String> result = new LinkedHashMap<>();
        for (MariadbProfile.UserGrant grant : info.grants) {
            String target = "global".equalsIgnoreCase(grant.databaseId) ? GLOBAL_GRANT_KEY
                    : profile.getCreatedDatabases().stream()
                            .filter(db -> grant.databaseId.equals(db.id))
                            .map(db -> db.name).findFirst().orElse(grant.databaseId);
            result.put(target, grant.permissions);
        }
        return result;
    }

    private void setSavedBaseline(UserRow row, MariadbProfile.UserInfo info, MariadbProfile profile) {
        row.created = true;
        row.savedPassword = info.password == null ? "" : info.password;
        row.password = row.savedPassword;
        row.savedGrants.clear();
        row.savedGrants.putAll(savedGrants(info, profile));
        if (row.grants.equals(row.savedGrants)) {
            applyUserStateOnEdt(row, RowState.CREATED, "saved (profile; not checked)");
        } else {
            applyUserStateOnEdt(row, RowState.PENDING, null);
        }
    }

    @Override
    public String validate(WizardContext context) {
        if (loadError != null) return loadError;
        List<UserRow> snapshot;
        synchronized (users) {
            snapshot = new ArrayList<>(users);
        }
        if (snapshot.isEmpty()) {
            return "Add at least one user (the node account).";
        }
        boolean hasConnectionGrant = false;
        for (UserRow user : snapshot) {
            String error = validateUser(user);
            if (error != null) return error;
            hasConnectionGrant |= user.grants.values().stream().anyMatch(MariaDBUsersStep::hasPrivileges);
        }
        if (!hasConnectionGrant) return "At least one user needs a direct database or global grant.";
        return null;
    }

    private String validateUser(UserRow user) {
        if (user.deletionOutcomeUnknown) {
            return user.account() + ": deletion is unverified. Use Delete to verify it.";
        }
        if (user.verificationPending) return user.account() + ": waiting for the server privilege refresh.";
        if (user.verificationFailed) {
            return user.account() + ": direct privileges could not be refreshed. Check the server and retry.";
        }
        String error = user.validationError();
        if (error != null) return user.account() + ": " + error;
        for (String database : user.grants.keySet()) {
            if (database == null || (!GLOBAL_GRANT_KEY.equals(database)
                    && databases().stream().noneMatch(database::equalsIgnoreCase)
                    && !java.util.Objects.equals(user.savedGrants.get(database), user.grants.get(database)))) {
                return user.account() + ": database '" + database + "' is no longer in the database list.";
            }
        }
        return null;
    }

    @Override
    public void onExit(WizardContext context) {
        if (context == null || loadError != null) {
            return;
        }
        List<WizardContext.UserDraft> drafts = new ArrayList<>();
        synchronized (users) {
            for (UserRow user : users) {
                if (user.validationError() != null) {
                    continue;
                }
                List<WizardContext.GrantDraft> grants = new ArrayList<>();
                for (Map.Entry<String, String> entry : user.grants.entrySet()) {
                    grants.add(new WizardContext.GrantDraft(entry.getKey(), entry.getValue()));
                }
                drafts.add(new WizardContext.UserDraft(user.name, user.host, user.password, grants));
            }
        }
        context.setUsersDraft(drafts);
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

    /** D5: "Create users &amp; Next" while any valid user is pending or failed. */
    @Override
    public String getPrimaryButtonLabel(WizardContext context) {
        boolean pending = false;
        synchronized (users) {
            pending = users.stream().anyMatch(u -> u.validationError() == null
                    && u.state != RowState.CREATED);
        }
        return pending ? PRIMARY_LABEL : null;
    }

    /**
     * Provisions each pending user (create + per-database grants), then runs
     * {@code FLUSH PRIVILEGES}; partial failure keeps the step with per-row
     * states. The primary connection (first user + its first granted database)
     * is recorded in the context.
     *
     * @return {@code true} to stay on this step, {@code false} to advance
     */
    @Override
    public boolean performPrimaryAction(Window parent, WizardContext context) {
        if (context == null || context.getName() == null || context.getName().isBlank()) {
            return true;
        }
        String validationError = validate(context);
        if (validationError != null) {
            showMessage(parent, validationError);
            return true;
        }
        List<UserRow> valid;
        synchronized (users) {
            valid = users.stream()
                    .filter(u -> u.validationError() == null).toList();
        }
        if (valid.isEmpty()) {
            return true;
        }
        if (!saveRows(parent, context, valid)) {
            return true;
        }
        recordPrimaryConnection(context, valid.stream()
                .filter(user -> user.grants.values().stream().anyMatch(MariaDBUsersStep::hasPrivileges))
                .findFirst().orElseThrow());
        fireChangeListeners();
        return false;
    }

    private void saveRowsInteractive(List<UserRow> rows) {
        if (loadError != null) {
            showMessage(SwingUtilities.getWindowAncestor(panel), loadError);
            return;
        }
        List<UserRow> pending = rows.stream().filter(user -> user.state != RowState.CREATED).toList();
        if (pending.isEmpty()) return;
        Window parent = SwingUtilities.getWindowAncestor(panel);
        for (UserRow user : pending) {
            String error = validateUser(user);
            if (error != null) {
                showMessage(parent, error);
                return;
            }
        }
        saveRows(parent, boundContext, pending);
    }

    private void inspectSelectedUser() {
        Window parent = SwingUtilities.getWindowAncestor(panel);
        UserRow user = selected;
        if (loadError != null || boundContext == null) {
            showMessage(parent, loadError == null ? "Select a profile first." : loadError);
            return;
        }
        if (user == null || (!user.created && !user.saveOutcomeUnknown)) {
            showMessage(parent, "Select a saved or partially saved user before checking the server.");
            return;
        }
        if (user.deletionOutcomeUnknown) {
            showMessage(parent, "Use Delete to verify the previous deletion; no new deletion will be attempted.");
            return;
        }
        refreshServerGrants(user, true);
    }

    private void refreshServerGrants(UserRow user, boolean showSuccess) {
        Window parent = SwingUtilities.getWindowAncestor(panel);
        try {
            MariadbProvisioningService service = serviceFactory.create(boundContext);
            MariadbProfile.UserInfo profileUser = service.getProfile().getCreatedUsers().stream()
                    .filter(info -> user.name.equals(info.username) && user.host.equalsIgnoreCase(info.host))
                    .findFirst().orElse(null);
            if (profileUser == null) {
                user.verificationFailed = true;
                applyUserStateOnEdt(user, RowState.FAILED, "account missing from profile");
                showMessage(parent, "This account is not recorded in the profile. Inspect the server before retrying.");
                return;
            }
            List<String> scopeNames = new ArrayList<>(databases());
            for (String target : user.grants.keySet()) {
                if (!GLOBAL_GRANT_KEY.equals(target) && scopeNames.stream().noneMatch(target::equalsIgnoreCase)) {
                    scopeNames.add(target);
                }
            }
            MariadbProvisioningService.DirectGrantInspection result = WizardBusy.call(parent,
                    "Reading direct privileges ...",
                    () -> service.refreshProfileDirectGrants(user.name, user.host, scopeNames, null));
            Map<String, String> server = new LinkedHashMap<>();
            for (Map.Entry<String, String> grant : result.serverGrants().entrySet()) {
                String target = grant.getKey();
                String displayed = java.util.stream.Stream.concat(
                        java.util.stream.Stream.concat(databases().stream(), user.savedGrants.keySet().stream()),
                        user.grants.keySet().stream()).filter(target::equalsIgnoreCase).findFirst().orElse(target);
                server.put(displayed, grant.getValue());
            }
            boolean conflict = mergeServerGrants(user, server);
            user.created = true;
            user.saveOutcomeUnknown = false;
            user.verificationFailed = false;
            user.savedPassword = profileUser.password == null ? "" : profileUser.password;
            user.password = user.savedPassword;
            refreshGrantState(user);
            if (conflict) {
                user.statusLabel.setText("server changed");
                user.statusLabel.setToolTipText("Your edits were kept; review them against the refreshed server grants.");
            }
            refreshGrantEditor();
            if (conflict || showSuccess) {
                showMessage(parent, (conflict
                        ? "The server changed a permission you edited. Your edit was kept; review it before saving."
                        : "Direct grants were refreshed from the server and recorded in the profile.")
                        + "\nGlobal grants, roles, table grants and other host patterns can also affect access.");
            }
            fireChangeListeners();
        } catch (Exception ex) {
            LOG.warn("Cannot inspect direct grants for account '{}'.", user.account());
            user.verificationFailed = true;
            applyUserStateOnEdt(user, RowState.FAILED, "server refresh failed");
            String reason = ex instanceof java.sql.SQLException ? ex.getMessage() : "Check the connection and retry.";
            showMessage(parent, "Cannot refresh direct grants. The displayed profile values may be stale.\n" + reason);
        }
    }

    private boolean mergeServerGrants(UserRow user, Map<String, String> server) {
        boolean conflict = false;
        java.util.Set<String> targets = new java.util.LinkedHashSet<>(user.savedGrants.keySet());
        targets.addAll(server.keySet());
        for (String target : targets) {
            String old = user.savedGrants.get(target);
            String edited = user.grants.get(target);
            String actual = server.get(target);
            if (java.util.Objects.equals(old, edited)) {
                if (actual == null) user.grants.remove(target);
                else user.grants.put(target, actual);
            } else if (!java.util.Objects.equals(old, actual)) {
                conflict = true;
            }
        }
        user.savedGrants.clear();
        user.savedGrants.putAll(server);
        return conflict;
    }

    private boolean saveRows(Window parent, WizardContext context, List<UserRow> valid) {
        if (context == null || context.getName() == null || context.getName().isBlank()) {
            showMessage(parent, "Select a MariaDB profile before saving users.");
            return false;
        }
        boolean globalChange = valid.stream().anyMatch(user -> user.state != RowState.CREATED
                && user.grants.containsKey(GLOBAL_GRANT_KEY)
                && !java.util.Objects.equals(user.grants.get(GLOBAL_GRANT_KEY),
                        user.savedGrants.get(GLOBAL_GRANT_KEY)));
        boolean delegationChange = valid.stream().filter(user -> user.state != RowState.CREATED)
                .anyMatch(user -> user.grants.entrySet().stream().anyMatch(entry ->
                        entry.getValue().toUpperCase(Locale.ROOT).contains("GRANT OPTION")
                                && !java.util.Objects.equals(entry.getValue(),
                                        user.savedGrants.get(entry.getKey()))));
        boolean existingGrantChange = valid.stream().filter(user -> user.state != RowState.CREATED)
                .anyMatch(user -> user.savedGrants.entrySet().stream().anyMatch(entry ->
                        !java.util.Objects.equals(entry.getValue(), user.grants.get(entry.getKey()))));
        if (parent != null && (globalChange || delegationChange || existingGrantChange) && JOptionPane.showConfirmDialog(parent,
                (globalChange ? "Global privileges apply to all databases, including future databases.\n" : "")
                        + (delegationChange ? "GRANT OPTION allows the account to grant its privileges to others.\n" : "")
                        + (existingGrantChange ? "Existing direct privileges will be changed or removed on the server. "
                                + "Changes are not transactional; other grants may still provide access.\n" : "")
                        + "Continue saving these user permissions?",
                "Confirm elevated privileges", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                        != JOptionPane.YES_OPTION) {
            return false;
        }
        MariadbProvisioningService service;
        try {
            service = serviceFactory.create(context);
        } catch (Exception ex) {
            LOG.warn("Cannot load provisioning service for MariaDB profile '{}'.", context.getName());
            showMessage(parent, "Cannot load the profile's provisioning service. Check the profile and retry.");
            return false;
        }
        if (context.isAttachToExistingProfile()) {
            // Attach-session gate (§2.3): the server must already be running —
            // a stopped/unverified instance is an explicit error, never an
            // auto-start (the attach wizard never installs or starts it).
            MariadbProvisioningService.ProvisioningResult gate =
                    service.requireInstanceRunning(null);
            if (gate.isFailure()) {
                showMessage(parent, gate.error());
                return false;
            }
        }
        boolean allCreated;
        boolean flushed;
        try {
            boolean[] outcome = WizardBusy.call(parent, "Creating users ...", () -> {
                boolean all = true;
                for (UserRow user : valid) {
                    if (user.state != RowState.CREATED && !provisionUserSafe(service, user)) {
                        all = false;
                    }
                }
                boolean flush;
                try {
                    flush = service.flushPrivileges((message, progress) -> {
                    });
                } catch (Exception ex) {
                    flush = false;
                }
                return new boolean[] { all, flush };
            });
            allCreated = outcome[0];
            flushed = outcome[1];
        } catch (Exception ex) {
            LOG.warn("User provisioning failed for MariaDB profile '{}'.", context.getName());
            showMessage(parent, "Saving the users failed. The server may have been partially changed; "
                    + "check the profile and retry.");
            return false;
        }
        if (!flushed) {
            for (UserRow user : valid) {
                if (user.saveAttempted) {
                    user.saveOutcomeUnknown = true;
                    applyUserState(user, RowState.FAILED, "privilege flush failed; retry");
                }
            }
        }
        if (!allCreated || !flushed) {
            String details = valid.stream().filter(user -> user.state == RowState.FAILED)
                    .map(user -> user.account() + ": " + user.statusLabel.getText())
                    .collect(java.util.stream.Collectors.joining("\n"));
            showMessage(parent, "Some user changes failed or could not be verified. "
                    + "The server may have been partially changed; inspect failed rows and retry.\n" + details);
            return false;
        }
        fireChangeListeners();
        return true;
    }

    private boolean provisionUserSafe(MariadbProvisioningService service, UserRow user) {
        boolean previousAttempt = user.saveAttempted;
        boolean previousUnknown = user.saveOutcomeUnknown;
        try {
            user.saveAttempted = true;
            user.saveOutcomeUnknown = true;
            MariadbProvisioningService.ProvisioningResult result = service.provisionUser(
                    user.name, user.host, user.password == null ? "" : user.password,
                    false, user.grants, (message, progress) -> WizardBusy.edt(() -> user.statusLabel.setText(message)));
            if (result.isFailure()) {
                user.saveAttempted = previousAttempt || result.serverMayHaveChanged();
                user.saveOutcomeUnknown = previousUnknown || result.serverMayHaveChanged();
                applyUserState(user, RowState.FAILED, result.error());
                return false;
            }
            String savedPassword = user.password;
            if (result.status() == MariadbProvisioningService.Status.EXISTED) {
                MariadbProfile.UserInfo existing = service.getProfile().getCreatedUsers().stream()
                        .filter(info -> user.name.equals(info.username) && user.host.equalsIgnoreCase(info.host))
                        .findFirst().orElseThrow(() -> new IllegalStateException(
                                "The saved account is missing from profile metadata."));
                savedPassword = existing.password == null ? "" : existing.password;
            }
            String effectivePassword = savedPassword;
            WizardBusy.edt(() -> {
                user.created = true;
                user.saveOutcomeUnknown = false;
                user.verificationFailed = false;
                user.password = effectivePassword;
                user.savedPassword = effectivePassword;
                user.savedGrants.clear();
                user.savedGrants.putAll(user.grants);
                applyUserStateOnEdt(user, RowState.CREATED, "saved");
            });
            return true;
        } catch (Exception ex) {
            LOG.warn("Unexpected provisioning failure for account '{}'.", user.account());
            applyUserState(user, RowState.FAILED, "Unexpected provisioning failure; check the application log.");
            return false;
        }
    }

    /** Records the primary connection: the first user + its first granted db. */
    private void recordPrimaryConnection(WizardContext context, UserRow user) {
        context.setPrimaryUser(user.name);
        context.setPrimaryUserHost(user.host);
        for (Map.Entry<String, String> entry : user.grants.entrySet()) {
            if (!GLOBAL_GRANT_KEY.equals(entry.getKey()) && hasPrivileges(entry.getValue())) {
                context.setPrimaryDatabase(entry.getKey());
                return;
            }
        }
        if (!databases().isEmpty()) {
            context.setPrimaryDatabase(databases().get(0));
        }
    }

    private static boolean hasPrivileges(String permissions) {
        return permissions != null && !permissions.isBlank() && !"USAGE".equalsIgnoreCase(permissions.trim());
    }

    private static void showMessage(Window parent, String text) {
        // Without a wizard parent (headless unit tests) the per-row status
        // labels already carry the message — a modal dialog would block.
        if (parent == null) {
            return;
        }
        try {
            JOptionPane.showMessageDialog(parent, text, "Users and permissions",
                    JOptionPane.INFORMATION_MESSAGE);
        } catch (java.awt.HeadlessException ex) {
            // Headless environment: the per-row status labels carry the message.
        }
    }

    /**
     * Guard for leaving this step with pending user rows (redesign plan §2.2).
     * <p>
     * When the step holds users that are still pending — not yet created, or
     * edited after the last save ({@link #hasUnsavedChanges()}) — the user is
     * offered Save / Discard / Cancel before the wizard navigates away. Save and
     * Discard both allow the wizard to leave this step; only Cancel keeps it here.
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
                "You have unsaved user changes.\n\n"
                        + "Save creates the accounts and privileges on the server; Discard reverts to the last saved state.",
                "Unsaved changes", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, choices, choices[0]);
        if (result == 0) {
            // "Save": commit the pending users to the server (the step's primary
            // action). performPrimaryAction returns true to stay (failure) and
            // false to advance (success), so invert it for the confirmExit contract.
            return !performPrimaryAction(parent, context);
        }
        if (result == 1) {
            // "Discard": revert the step's unsaved users to the last saved baseline.
            discardUnsavedUsers();
            return true;
        }
        // Cancel (index 2) blocks the navigation; the wizard stays on this step.
        return false;
    }

    /**
     * Reverts the step's unsaved user rows to the last saved baseline (redesign
     * plan §2.2, the "Discard" choice of {@link #confirmExit}).
     * <p>
     * Uncreated accounts are removed from the editor and created accounts are
     * restored to their saved password and grants, mirroring the "Reset to Saved"
     * action's core loop ({@link #resetToSaved()}) but without its confirmation
     * prompt — the §2.2 dialog already confirmed the discard.
     * </p>
     */
    private void discardUnsavedUsers() {
        for (UserRow user : new ArrayList<>(users)) {
            if (!user.created) {
                users.remove(user);
                userListPanel.remove(user.rowPanel);
            } else {
                restoreSaved(user);
            }
        }
        select(users.isEmpty() ? null : users.get(0));
        fireChangeListeners();
    }

    // Fields (declared after the helpers to keep the sections above readable)

    private final JPanel panel = new JPanel(new BorderLayout(0, 8)) {
        @Override
        public Dimension getPreferredSize() {
            return new Dimension(super.getMinimumSize().width, super.getPreferredSize().height);
        }
    };

    private final List<UserRow> users = new ArrayList<>();
    private record UserSearchMatch(UserRow user, int offset, int length) {}
    private final List<UserSearchMatch> searchMatches = new ArrayList<>();
    private final SearchMatchNavigator searchNavigator = new SearchMatchNavigator();
    private final List<java.util.function.Consumer<WizardContext>> changeListeners = new ArrayList<>();
    private final MariaDBDatabasesStep.ServiceFactory serviceFactory;
    private final boolean autoRefreshSavedGrants;
    private final Function<String, MariaDbUserReferences.Inspection> nodeInspector;
    private final Function<String, MariaDbConnectionReferences.Inspection> databaseInspector;

    private JPanel userListPanel;
    private JPanel grantEditorPanel;
    private JPanel grantSection;
    private JTextField addUserField;
    private JComboBox<String> addHostCombo;
    private JPasswordField addPasswordField;
    private JCheckBox unsavedBox;
    private JCheckBox savedBox;
    private CheckboxGroupPanel stateFilter;
    private boolean externalStateFilter;
    private SearchMatchPanel search;
    private JLabel addStatus;
    private UserRow selected;
    private WizardContext boundContext;
    private String boundProfileName;
    private boolean initialized;
    private String loadError;
    private WizardContext rowsContext;
    private String rowsProfileName;
}