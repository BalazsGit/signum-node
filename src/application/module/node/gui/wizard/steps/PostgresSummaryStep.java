package application.module.node.gui.wizard.steps;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.ListCellRenderer;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Final PostgreSQL wizard step — review the configured profile and connection.
 * <p>
 * A structured, mostly read-only view of the final context (mirrors
 * {@link MariaDBSummaryStep}): the profile name, the target directory
 * ({@code ./database/PostgreSQL/<name>/}), the databases, the users
 * ({@code name@host}, masked password, grants) and a live "Node connection"
 * editor: database combo + user combo (users holding a grant on the chosen
 * database), a JDBC URL preview and a read-only JDBC connection check.
 * </p>
 * <p>
 * Passwords are masked by default (a fixed-length bullet string) and one
 * "Show passwords" toggle reveals them. {@link #onExit(WizardContext)} writes
 * the chosen node connection into the shared context, so
 * {@code PostgresProfileWizard#createProfile} persists it. The static
 * {@link #render}/{@link #usersWithGrantOn} logic is unit-testable headlessly.
 * </p>
 */
public class PostgresSummaryStep implements WizardStep {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresSummaryStep.class);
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
    private final JComboBox<String> dbCombo = new JComboBox<>();
    private final JComboBox<String> userCombo = new JComboBox<>();
    private final JButton testBtn = new JButton("Test connection");
    private final JTextArea testStatus = new JTextArea();
    private final ConnectionFactory connectionFactory;

    private WizardContext boundContext;
    private boolean passwordsVisible;
    private boolean rebuilding;
    private long connectionTestGeneration;

    public PostgresSummaryStep() {
        this(DriverManager::getConnection);
    }

    @FunctionalInterface
    interface ConnectionFactory {
        Connection open(String url, String user, String password) throws SQLException;
    }

    PostgresSummaryStep(ConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        javax.swing.JEditorPane title = WizardTexts.responsiveHeading("Summary — review the configured PostgreSQL profile");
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
        testStatus.setFont(UIManager.getFont("Label.font"));
        testStatus.setMinimumSize(new Dimension(0, 0));
        JPanel actionRow = new JPanel(new MigLayout("insets 0, gap 8 0", "[]"));
        actionRow.setOpaque(false);
        actionRow.add(togglePasswordsBtn);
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
        JPanel south = new JPanel();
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

    /**
     * Composes the full summary text for the given context (read-only view).
     *
     * @param context          the shared wizard state (non-null)
     * @param passwordsVisible when {@code true} the real passwords are shown
     * @return the rendered text
     */
    public static String render(WizardContext context, boolean passwordsVisible) {
        StringBuilder sb = new StringBuilder();
        sb.append("Profile name : ").append(nvl(context.getName())).append('\n');
        sb.append("Engine       : PostgreSQL (fixed)").append('\n');
        sb.append("Directory    : ").append(profileDirectory(context)).append('\n');

        List<WizardContext.DatabaseDraft> databases = context.getDatabasesDraft();
        String database = context.getPrimaryDatabase();
        if (database == null && !databases.isEmpty()) database = databases.get(0).name();
        if (databases.isEmpty()) {
            sb.append("Databases (0) : (none — add at least the node database)").append('\n');
        } else {
            sb.append("Databases (").append(databases.size()).append(") :").append('\n');
            for (WizardContext.DatabaseDraft draft : databases) {
                sb.append("  ").append(draft.name());
                if (draft.name().equals(database)) sb.append("   [node database]");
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
        sb.append("Node connection: jdbc:postgresql://localhost:").append(nodePort(context))
                .append('/').append(database).append('\n');
        return sb.toString();
    }

    /** Convenience overload: the masked view (tests and external callers). */
    public static String render(WizardContext context) {
        return render(context, false);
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

    private static int nodePort(WizardContext context) {
        return context.getDbPort() > 0 ? context.getDbPort() : DatabaseEngine.POSTGRESQL.getDefaultPort();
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
            mask.append('\u2022');
        }
        return mask.toString();
    }

    private static String profileDirectory(WizardContext context) {
        String name = context.getName() == null || context.getName().isBlank()
                ? "<name>" : context.getName().trim();
        return PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve("PostgreSQL").resolve(name)
                .toString();
    }

    private static String nvl(String s) {
        return s == null || s.isBlank() ? "(unset)" : s.trim();
    }

    /** Re-renders the summary from the context (called by the controller on entry). */
    @Override
    public void onEnter(WizardContext context) {
        boundContext = context;
        rebuild(context);
    }

    private void rebuild(WizardContext context) {
        rebuilding = true;
        refreshSelectedColor(dbCombo);
        refreshSelectedColor(userCombo);
        connectionTestGeneration++;
        passwordsVisible = false;
        updatePasswordButton();
        List<String> databases = new ArrayList<>();
        for (WizardContext.DatabaseDraft draft : context.getDatabasesDraft()) {
            databases.add(draft.name());
        }
        dbCombo.removeAllItems();
        for (String db : databases) {
            dbCombo.addItem(db);
        }
        String preferredDb = preferred(context.getPrimaryDatabase(), databases);
        if (preferredDb == null && !databases.isEmpty()) {
            preferredDb = databases.get(0);
        }
        if (preferredDb != null) {
            dbCombo.setSelectedItem(preferredDb);
        }
        fillUserCombo(context, currentDatabase());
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

    private void renderInfo(WizardContext context) {
        info.setText(render(context, passwordsVisible, currentDatabase()));
    }

    private static String render(WizardContext context, boolean passwordsVisible, String selectedDatabase) {
        StringBuilder sb = new StringBuilder();
        sb.append("Profile name : ").append(nvl(context.getName())).append('\n');
        sb.append("Engine       : PostgreSQL (fixed)").append('\n');
        sb.append("Directory    : ").append(profileDirectory(context)).append('\n');
        List<WizardContext.DatabaseDraft> databases = context.getDatabasesDraft();
        if (databases.isEmpty()) {
            sb.append("Databases (0) : (none)").append('\n');
        } else {
            sb.append("Databases (").append(databases.size()).append(") :\n");
            for (WizardContext.DatabaseDraft draft : databases) {
                sb.append("  ").append(draft.name()).append('\n');
            }
        }
        List<WizardContext.UserDraft> users = context.getUsersDraft();
        sb.append("Users (").append(users.size()).append(") :\n");
        for (WizardContext.UserDraft user : users) {
            sb.append("  ").append(user.name()).append('@').append(user.host())
                    .append("   password: ").append(passwordDisplay(user.password(), passwordsVisible)).append('\n');
            for (WizardContext.GrantDraft grant : user.grants()) {
                sb.append("      ").append(grant.database()).append(" : ").append(grant.permissions()).append('\n');
            }
        }
        sb.append("Node connection: jdbc:postgresql://localhost:").append(nodePort(context))
                .append('/').append(selectedDatabase).append('\n');
        return sb.toString();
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

    /** Checks the selected credentials and database without modifying data. */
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
        String url = "jdbc:postgresql://localhost:" + port + "/" + database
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
            SwingUtilities.invokeLater(() -> {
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
        }, "postgresql-profile-wizard-test");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public String getId() {
        return "postgresql-summary";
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
    public boolean autoSkip(WizardContext context) {
        return context != null && context.isAttachToExistingProfile();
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
        String database = currentDatabase();
        Object user = userCombo.getSelectedItem();
        if (database == null || user == null) {
            return;
        }
        WizardContext.UserDraft selectedUser = context.getUsersDraft().stream()
                .filter(draft -> account(draft).equals(user.toString()) && hasGrantOn(draft, database))
                .findFirst().orElse(null);
        if (selectedUser == null) return;
        context.setDbJdbcUrl("jdbc:postgresql://localhost:" + nodePort(context) + "/" + database);
        context.setDbUser(selectedUser.name());
        context.setDbPassword(currentPassword());
        context.setPrimaryDatabase(database);
        context.setPrimaryUser(selectedUser.name());
        context.setPrimaryUserHost(selectedUser.host());
    }
}