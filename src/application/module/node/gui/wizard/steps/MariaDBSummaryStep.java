package application.module.node.gui.wizard.steps;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.FlatIconButton;
import application.utils.gui.GuiConstants;
import application.utils.gui.IconFontCache;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.ListCellRenderer;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Final MariaDB wizard step — review the configured profile and connection.
 * <p>
 * A structured, mostly read-only view of the final context: the profile name,
 * the target directory, the {@code my.ini} (path + the managed values, read
 * from the profile — an "Open my.ini" button when the file exists), the
 * databases (name + state), the users ({@code user@host}, masked password,
 * grants) and a live "Node connection" editor: database combo + user combo
 * (users that hold a grant on the chosen database), a JDBC URL preview and a
 * read-only JDBC connection check.
 * </p>
 * <p>
 * Passwords are masked by default (a fixed-length bullet string, so the real
 * length never leaks) and one "Show passwords / Hide passwords" toggle reveals
 * them all. {@link #onExit(WizardContext)} writes the chosen node connection
 * ({@code primaryDatabase/primaryUser} + {@code dbJdbcUrl/dbUser/dbPassword})
 * into the shared context, so {@code createProfile} persists it.
 * </p>
 */
public class MariaDBSummaryStep implements WizardStep {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(MariaDBSummaryStep.class);
    /** Fixed mask length: identical for every non-empty password (no length leak). */
    private static final int PASSWORD_MASK_BULLETS = 8;
    private final JPanel panel = new JPanel(new BorderLayout(0, 28)) {
        @Override
        public Dimension getPreferredSize() {
            return new Dimension(super.getMinimumSize().width, super.getPreferredSize().height);
        }
    };
    private final JTextArea info = new JTextArea(12, 52);
    private final JButton togglePasswordsBtn = new FlatIconButton();
    private final JButton openMyIniBtn = new JButton("Open my.ini");
    private final JComboBox<String> dbCombo = new JComboBox<>();
    private final JComboBox<String> userCombo = new JComboBox<>();
    private final JButton testBtn = new JButton("Test connection");
    private final JTextArea testStatus = new JTextArea();
    private final ConnectionFactory connectionFactory;

    private WizardContext boundContext;
    private boolean passwordsVisible;
    private boolean rebuilding;
    private long connectionTestGeneration;

    public MariaDBSummaryStep() {
        this(DriverManager::getConnection);
    }

    @FunctionalInterface
    interface ConnectionFactory {
        Connection open(String url, String user, String password) throws SQLException;
    }

    MariaDBSummaryStep(ConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        javax.swing.JEditorPane title = WizardTexts.responsiveHeading("Summary — review the configured MariaDB profile");
        title.setMinimumSize(new Dimension(0, 0));
        panel.add(title, BorderLayout.NORTH);

        info.setEditable(false);
        info.setLineWrap(false);
        info.setFont(new Font(Font.MONOSPACED, Font.PLAIN, info.getFont().getSize()));
        info.setText(" ");
        javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(info);
        scroll.setPreferredSize(new Dimension(480, 190));
        scroll.setMinimumSize(new Dimension(0, 0));
        panel.add(scroll, BorderLayout.CENTER);

        togglePasswordsBtn.setFocusable(false);
        togglePasswordsBtn.setRolloverEnabled(false);
        togglePasswordsBtn.setName("summary.togglePasswords");
        updatePasswordButton();
        togglePasswordsBtn.addActionListener(e -> togglePasswords());
        openMyIniBtn.setFocusable(false);
        openMyIniBtn.addActionListener(e -> openMyIni());
        installSelectedColor(dbCombo);
        installSelectedColor(userCombo);
        dbCombo.addActionListener(e -> onDatabaseSelectionChanged());
        userCombo.addActionListener(e -> selectionChanged());
        dbCombo.setName("summary.database");
        userCombo.setName("summary.user");
        testBtn.setFocusable(false);
        testBtn.setName("summary.testConnection");
        testBtn.addActionListener(e -> testConnection());
        testStatus.setName("summary.testStatus");
        testStatus.setEditable(false);
        testStatus.setFocusable(false);
        testStatus.setOpaque(false);
        testStatus.setLineWrap(true);
        testStatus.setWrapStyleWord(true);
        testStatus.setFont(javax.swing.UIManager.getFont("Label.font"));
        testStatus.setMinimumSize(new Dimension(0, 0));

        JPanel actionRow = new JPanel(new MigLayout("insets 0, gap 8 0", "[][]"));
        actionRow.setOpaque(false);
        actionRow.add(togglePasswordsBtn);
        actionRow.add(openMyIniBtn);

        JPanel connectionRow = new JPanel(new MigLayout("fillx, wrap 2, insets 8, gap 8 6, hidemode 3",
                "[][0::,grow,fill]", "[][][][]"));
        connectionRow.setOpaque(false);
        connectionRow.setBorder(BorderFactory.createTitledBorder("Node database connection"));
        connectionRow.add(new JLabel("Database:"));
        connectionRow.add(dbCombo, "growx");
        connectionRow.add(new JLabel("User:"));
        connectionRow.add(userCombo, "growx");
        connectionRow.add(testBtn, "span 2, alignx left");
        connectionRow.add(testStatus, "span 2, w 0::, growx");
        testBtn.setToolTipText("Connects to the selected database using this account. No data is written; write permissions are not tested.");
        userCombo.setToolTipText("The server selects the effective account based on the client host; "
                + "a direct grant does not guarantee effective access.");

        JPanel south = new javax.swing.JPanel();
        south.setOpaque(false);
        south.setLayout(new javax.swing.BoxLayout(south, javax.swing.BoxLayout.Y_AXIS));
        actionRow.setAlignmentX(0f);
        connectionRow.setAlignmentX(0f);
        south.add(actionRow);
        south.add(javax.swing.Box.createVerticalStrut(8));
        south.add(connectionRow);
        panel.add(south, BorderLayout.SOUTH);
    }

    private static void installSelectedColor(JComboBox<String> combo) {
        ListCellRenderer<? super String> base = combo.getRenderer();
        combo.setRenderer((list, value, index, highlighted, focused) -> {
            Component cell = base.getListCellRendererComponent(list, value, index, highlighted, focused);
            if (!ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR || !combo.isEnabled() || combo.isEditable()) {
                return cell;
            }
            Color foreground = highlighted ? list.getSelectionForeground() : UIManager.getColor("List.foreground");
            cell.setForeground(ConfigurationUtils.selectedComboColor(combo, value, foreground, false));
            return cell;
        });
        combo.addActionListener(e -> refreshSelectedColor(combo));
        combo.addPropertyChangeListener("enabled", e -> refreshSelectedColor(combo));
        combo.addPropertyChangeListener("editable", e -> refreshSelectedColor(combo));
        combo.addPropertyChangeListener("UI", e -> refreshSelectedColor(combo));
        refreshSelectedColor(combo);
    }

    private static void refreshSelectedColor(JComboBox<String> combo) {
        combo.setForeground(ConfigurationUtils.selectedComboColor(combo, combo.getSelectedItem(),
                UIManager.getColor("ComboBox.foreground"), false));
    }

    /** Re-renders the summary from the context (called by the controller on entry). */
    @Override
    public void onEnter(WizardContext context) {
        boundContext = context;
        rebuild(context);
    }

    /**
     * Rebuilds every part of the step for the given context: the read-only
     * text block, the action buttons' visibility, and the node-connection
     * combos (defaulting to the recorded primary pair when present).
     */
    private void rebuild(WizardContext context) {
        rebuilding = true;
        refreshSelectedColor(dbCombo);
        refreshSelectedColor(userCombo);
        connectionTestGeneration++;
        passwordsVisible = false;
        updatePasswordButton();

        Path configPath = myIniPath(context);
        openMyIniBtn.setVisible(configPath != null);

        List<String> databases = databaseNames(context);
        dbCombo.removeAllItems();
        for (String db : databases) {
            dbCombo.addItem(db);
        }
        String preferredDb = preferred(context.getPrimaryDatabase(), databases);
        if (preferredDb != null) {
            dbCombo.setSelectedItem(preferredDb);
        }
        fillUserCombo(context, currentDatabase());
        String preferredUser = context.getPrimaryUser() == null ? null
                : context.getPrimaryUser() + "@" + context.getPrimaryUserHost();
        if (context.getPrimaryUser() != null && context.getPrimaryUserHost() == null) {
            preferredUser = context.getUsersDraft().stream()
                    .filter(user -> context.getPrimaryUser().equals(user.name()))
                    .map(MariaDBSummaryStep::account).filter(id -> userIndex(userCombo, id) >= 0)
                    .findFirst().orElse(null);
        }
        if (preferredUser != null && userIndex(userCombo, preferredUser) >= 0) {
            userCombo.setSelectedItem(preferredUser);
        }
        rebuilding = false;
        selectionChanged();
    }

    private void togglePasswords() {
        passwordsVisible = !passwordsVisible;
        updatePasswordButton();
        if (boundContext != null) {
            renderInfo(boundContext);
        }
    }

    private void updatePasswordButton() {
        String text = passwordsVisible ? "Hide passwords" : "Show passwords";
        togglePasswordsBtn.setIcon(IconFontCache.buildIcon(
                passwordsVisible ? FontAwesome.EYE_SLASH : FontAwesome.EYE,
                GuiConstants.getButtonIconSize(), GuiColors.getButtonIcon()));
        togglePasswordsBtn.setToolTipText(text);
        togglePasswordsBtn.getAccessibleContext().setAccessibleName(text);
    }

    /** Opens the profile's {@code my.ini} with the system file handler. */
    private void openMyIni() {
        Path path = boundContext == null ? null : myIniPath(boundContext);
        if (path == null) {
            return;
        }
        try {
            if (!java.awt.Desktop.isDesktopSupported()
                    || !java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.OPEN)) {
                throw new IOException("Opening files is not supported on this system.");
            }
            java.awt.Desktop.getDesktop().open(path.toFile());
        } catch (IOException | SecurityException ex) {
            javax.swing.JOptionPane.showMessageDialog(panel,
                    "Could not open the configuration file: " + ex.getMessage(),
                    "Open configuration", javax.swing.JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Re-renders the read-only text block (passwords masked or shown). */
    private void renderInfo(WizardContext context) {
        info.setText(render(context, passwordsVisible, currentDatabase()));
    }

    /**
     * Composes the full summary text for the given context (D6).
     *
     * @param context          the shared wizard state (non-null)
     * @param passwordsVisible when {@code true} the real passwords are shown
     * @return the rendered text
     */
    public static String render(WizardContext context, boolean passwordsVisible) {
        return render(context, passwordsVisible, context.getPrimaryDatabase());
    }

    private static String render(WizardContext context, boolean passwordsVisible, String selectedDatabase) {
        StringBuilder sb = new StringBuilder();
        sb.append("Profile name : ").append(nvl(context.getName())).append('\n');
        sb.append("Engine       : MariaDB (fixed)").append('\n');
        sb.append("Directory    : ").append(profileDirectory(context)).append('\n');
        appendMyIni(sb, context);

        List<WizardContext.DatabaseDraft> databases = context.getDatabasesDraft();
        String database = preferred(selectedDatabase, databaseNames(context));
        if (database == null && !databases.isEmpty()) database = databases.get(0).name();
        if (databases.isEmpty()) {
            sb.append("Databases (0) : (none — add at least the node database)").append('\n');
        } else {
            sb.append("Databases (").append(databases.size()).append(") :").append('\n');
            for (int i = 0; i < databases.size(); i++) {
                sb.append("  ").append(databases.get(i).name());
                if (databases.get(i).name().equals(database)) {
                    sb.append("   [node database]");
                }
                sb.append('\n');
            }
        }

        List<WizardContext.UserDraft> users = context.getUsersDraft();
        if (users.isEmpty()) {
            sb.append("Users (0) : (none — add at least the node account)").append('\n');
        } else {
            sb.append("Users (").append(users.size()).append(") :").append('\n');
            for (WizardContext.UserDraft user : users) {
                sb.append("  ").append(user.name()).append('@').append(user.host())
                        .append("   password: ").append(passwordDisplay(user.password(), passwordsVisible))
                        .append('\n');
                for (WizardContext.GrantDraft grant : user.grants()) {
                    sb.append("      ").append(grant.database()).append(" : ").append(grant.permissions()).append('\n');
                }
            }
        }

        if (database == null) database = "<node database>";
        sb.append("Node connection: jdbc:mariadb://localhost:").append(nodePort(context))
                .append('/').append(database).append('\n');
        return sb.toString();
    }

    /** Convenience overload: the masked view (tests and external callers). */
    public static String render(WizardContext context) {
        return render(context, false);
    }

    /**
     * The my.ini section: the config path (when resolvable) + the managed
     * values (port, datadir, buffer pool, max connections, binary log) read
     * from the profile's config file.
     */
    private static void appendMyIni(StringBuilder sb, WizardContext context) {
        MariadbProfile profile = profileOf(context);
        if (profile == null) {
            return;
        }
        Path path = profile.getConfigPath();
        sb.append("my.ini       : ").append(path == null ? "(not initialized)" : path.toString()).append('\n');
        Map<String, String> values;
        try {
            values = profile.readConfigFileValues();
        } catch (IOException ex) {
            values = null;
        }
        if (values == null || values.isEmpty()) {
            return;
        }
        for (String key : MY_INI_DISPLAY_KEYS) {
            String value = values.get(key);
            if (value == null) {
                continue;
            }
            if ("log_bin".equals(key)) {
                value = "1".equals(value) || "on".equalsIgnoreCase(value) ? "on" : "off";
            }
            sb.append("  ").append(pad(key, 24)).append(value).append('\n');
        }
    }

    /** The {@code my.ini} keys surfaced in the summary (display order). */
    private static final String[] MY_INI_DISPLAY_KEYS = {
            "port", "datadir", "innodb_buffer_pool_size", "max_connections", "log_bin"};

    private static MariadbProfile profileOf(WizardContext context) {
        String name = context.getName();
        if (name == null || name.isBlank()) {
            return null;
        }
        try {
            return MariadbProfile.forInstallation(name.trim());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static Path myIniPath(WizardContext context) {
        MariadbProfile profile = profileOf(context);
        Path path = profile == null ? null : profile.getConfigPath();
        if (path == null || !java.nio.file.Files.isRegularFile(path)) {
            return null;
        }
        return path;
    }

    private static List<String> databaseNames(WizardContext context) {
        List<String> names = new ArrayList<>();
        for (WizardContext.DatabaseDraft draft : context.getDatabasesDraft()) {
            names.add(draft.name());
        }
        return names;
    }

    /** The user names with a direct database or global grant (context order). */
    public static Set<String> usersWithGrantOn(WizardContext context, String database) {
        Set<String> granted = new LinkedHashSet<>();
        for (WizardContext.UserDraft user : context.getUsersDraft()) {
            if (hasGrantOn(user, database)) granted.add(user.name());
        }
        return granted;
    }

    private static boolean hasGrantOn(WizardContext.UserDraft user, String database) {
        return database != null && user.grants().stream().anyMatch(grant ->
                grant.database() != null && grant.permissions() != null && !grant.permissions().isBlank()
                        && !"USAGE".equalsIgnoreCase(grant.permissions().trim())
                        && ("*".equals(grant.database()) || grant.database().equalsIgnoreCase(database)));
    }

    private static String account(WizardContext.UserDraft user) {
        return user.name() + "@" + user.host();
    }

    private void fillUserCombo(WizardContext context, String database) {
        userCombo.removeAllItems();
        for (WizardContext.UserDraft user : context.getUsersDraft()) {
            if (hasGrantOn(user, database)) userCombo.addItem(account(user));
        }
    }

    private void onDatabaseSelectionChanged() {
        if (boundContext == null || rebuilding) {
            return;
        }
        rebuilding = true;
        String previous = userCombo.getSelectedItem() == null ? null : userCombo.getSelectedItem().toString();
        fillUserCombo(boundContext, currentDatabase());
        if (previous != null && userIndex(userCombo, previous) >= 0) {
            userCombo.setSelectedItem(previous);
        }
        rebuilding = false;
        selectionChanged();
    }

    private void selectionChanged() {
        if (rebuilding || boundContext == null) return;
        connectionTestGeneration++;
        testBtn.setEnabled(currentDatabase() != null && userCombo.getSelectedItem() != null);
        testStatus.setForeground(GuiColors.getFaintText());
        testStatus.setText("Tests login and database access only; no data is written and write permissions are not checked.");
        onExit(boundContext);
        renderInfo(boundContext);
    }

    private static int userIndex(JComboBox<String> combo, String item) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (combo.getItemAt(i).equals(item)) {
                return i;
            }
        }
        return -1;
    }

    private String currentDatabase() {
        Object db = dbCombo.getSelectedItem();
        return db == null ? null : db.toString();
    }

    private String currentPassword() {
        Object user = userCombo.getSelectedItem();
        if (boundContext == null || user == null) {
            return "";
        }
        for (WizardContext.UserDraft draft : boundContext.getUsersDraft()) {
            if (account(draft).equals(user)) {
                return draft.password() == null ? "" : draft.password();
            }
        }
        return "";
    }

    private static String preferred(String preferred, List<String> candidates) {
        for (String candidate : candidates) {
            if (candidate.equalsIgnoreCase(preferred)) {
                return candidate;
            }
        }
        return null;
    }

    private static int nodePort(WizardContext context) {
        MariadbProfile profile = profileOf(context);
        if (profile != null) {
            try {
                Map<String, String> values = profile.readConfigFileValues();
                String port = values.get("port");
                if (port != null) {
                    return Integer.parseInt(port.trim());
                }
            } catch (IOException | NumberFormatException ex) {
                // fall through to the engine default
            }
        }
        return DatabaseEngine.MARIADB.getDefaultPort();
    }

    private static String passwordDisplay(String password, boolean visible) {
        if (password == null || password.isEmpty()) {
            return "(no password)";
        }
        if (visible) {
            return password;
        }
        StringBuilder mask = new StringBuilder();
        for (int i = 0; i < PASSWORD_MASK_BULLETS; i++) {
            mask.append('•');
        }
        return mask.toString();
    }

    private static String profileDirectory(WizardContext context) {
        String name = context.getName() == null || context.getName().isBlank()
                ? "<name>" : context.getName().trim();
        return PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve("MariaDB").resolve(name)
                .toString();
    }

    /**
     * Checks the selected credentials and database without modifying data.
     */
    private void testConnection() {
        if (boundContext == null || currentDatabase() == null || userCombo.getSelectedItem() == null) {
            testStatus.setForeground(GuiColors.getContrastRed());
            testStatus.setText("No node database to test.");
            return;
        }
        int port = nodePort(boundContext);
        String database = currentDatabase();
        String selected = userCombo.getSelectedItem().toString();
        WizardContext.UserDraft user = boundContext.getUsersDraft().stream()
                .filter(draft -> account(draft).equals(selected) && hasGrantOn(draft, database))
                .findFirst().orElseThrow(() -> new IllegalStateException("Selected database user is unavailable."));
        String url = "jdbc:mariadb://localhost:" + port + "/" + database
                + "?connectTimeout=2500&socketTimeout=5000";
        String password = user.password() == null ? "" : user.password();
        testStatus.setForeground(GuiColors.getFaintText());
        testStatus.setText("Testing database login...");
        testBtn.setEnabled(false);
        long generation = ++connectionTestGeneration;
        Thread worker = new Thread(() -> {
            String failure = null;
            try (Connection connection = connectionFactory.open(url, user.name(), password)) {
                if (!connection.isValid(5)) {
                    failure = "The database connection could not be validated.";
                }
            } catch (SQLException ex) {
                failure = "Database login failed. Check the server, selected database and account credentials.";
            } catch (RuntimeException ex) {
                LOG.warn("Unexpected database connection test failure ({})", ex.getClass().getSimpleName());
                failure = "The database connection test failed unexpectedly.";
            }
            final String result = failure;
            javax.swing.SwingUtilities.invokeLater(() -> {
                if (generation != connectionTestGeneration) {
                    return;
                }
                testBtn.setEnabled(true);
                if (result == null) {
                    testStatus.setForeground(GuiColors.getStatusConsistent());
                    testStatus.setText("Connected to the selected database. Write permissions were not tested.");
                } else {
                    testStatus.setForeground(GuiColors.getContrastRed());
                    testStatus.setText(result);
                }
            });
        }, "mariadb-profile-wizard-test");
        worker.setDaemon(true);
        worker.start();
    }

    private static String pad(String key, int width) {
        if (key.length() >= width) {
            return key + " : ";
        }
        StringBuilder sb = new StringBuilder(key);
        while (sb.length() < width) {
            sb.append(' ');
        }
        return sb.append(" : ").toString();
    }

    private static String nvl(String s) {
        return s == null || s.isBlank() ? "(unset)" : s.trim();
    }

    @Override
    public String getId() {
        return "mariadb-summary";
    }

    @Override
    public String getTitle() {
        return "Summary";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.CHECK;
    }

    @Override
    public JComponent getPanel() {
        return panel;
    }

    @Override
    public String validate(WizardContext context) {
        if (context.getName() == null || context.getName().isBlank()) {
            return "Profile name is missing.";
        }
        if (context.getDatabasesDraft().isEmpty()) {
            return "Add at least one database (the node database).";
        }
        if (context.getUsersDraft().isEmpty()) {
            return "Add at least one user (the node account).";
        }
        if (context == boundContext && (currentDatabase() == null || userCombo.getSelectedItem() == null)) {
            return "Select a database with a user that has a direct database or global grant.";
        }
        return null;
    }

    @Override
    public void onExit(WizardContext context) {
        if (context == null || context.getDatabasesDraft().isEmpty()) {
            return;
        }
        // The old connection step is gone — compose the node connection here
        // from the summary's own combos (the chosen database + user), so
        // createProfile's SSOT (dbJdbcUrl / dbUser / dbPassword) is filled.
        String database = currentDatabase();
        Object user = userCombo.getSelectedItem();
        if (database == null || user == null) {
            return;
        }
        WizardContext.UserDraft selectedUser = context.getUsersDraft().stream()
                .filter(draft -> account(draft).equals(user.toString()) && hasGrantOn(draft, database))
                .findFirst().orElse(null);
        if (selectedUser == null) return;
        context.setDbJdbcUrl("jdbc:mariadb://localhost:" + nodePort(context) + "/" + database);
        context.setDbUser(selectedUser.name());
        context.setDbPassword(currentPassword());
        context.setPrimaryDatabase(database);
        context.setPrimaryUser(selectedUser.name());
        context.setPrimaryUserHost(selectedUser.host());
    }
}
