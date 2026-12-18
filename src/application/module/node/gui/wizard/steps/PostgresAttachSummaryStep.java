package application.module.node.gui.wizard.steps;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.DatabaseConfigurationUtils.DbInstance;
import application.module.database.utils.DatabaseConfigurationUtils.DbProfile;
import application.module.database.utils.DatabaseConfigurationUtils.DbUser;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.module.node.gui.wizard.ServerDatabaseProfileWizard;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.FlatIconButton;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.IconFontCache;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.Objects;
import java.util.function.Function;

/** Selects an exact saved connection without rewriting the attached profile. */
public class PostgresAttachSummaryStep implements WizardStep {
    private final JPanel panel = new JPanel(new BorderLayout(0, 28));
    private final JTextArea info = new JTextArea(12, 52);
    private final JComboBox<DbInstance> databases = new JComboBox<>();
    private final JComboBox<DbUser> users = new JComboBox<>();
    private final JButton togglePasswords = new FlatIconButton();
    private final JButton testConnection = new JButton("Test connection");
    private final JTextArea testStatus = new JTextArea();
    private final Function<String, DbProfile> loader;
    private WizardContext context;
    private DbProfile loadedProfile;
    private String loadError;
    private boolean rebuilding;
    private boolean passwordsVisible;
    private long connectionTestGeneration;

    public PostgresAttachSummaryStep() {
        this(name -> DatabaseConfigurationUtils.loadProfile(null, "PostgreSQL", name));
    }

    PostgresAttachSummaryStep(Function<String, DbProfile> loader) {
        this.loader = loader;
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        JComponent title = WizardTexts.responsiveHeading("Summary — review the configured PostgreSQL profile");
        title.setMinimumSize(new Dimension(0, 0));
        panel.add(title, BorderLayout.NORTH);
        info.setEditable(false);
        info.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, info.getFont().getSize()));
        JScrollPane scroll = new JScrollPane(info);
        scroll.setPreferredSize(new Dimension(480, 190));
        scroll.setMinimumSize(new Dimension(0, 0));
        panel.add(scroll, BorderLayout.CENTER);

        databases.setName("summary.database");
        users.setName("summary.user");
        ConfigurationUtils.styleInputComponent(databases);
        ConfigurationUtils.styleInputComponent(users);
        databases.setRenderer((list, value, index, selected, focused) -> {
            javax.swing.DefaultListCellRenderer renderer = new javax.swing.DefaultListCellRenderer();
            String text = value == null ? "" : value.name + " — " + value.url;
            return renderer.getListCellRendererComponent(list, text, index, selected, focused);
        });
        databases.addActionListener(event -> databaseChanged());
        users.addActionListener(event -> selectionChanged());
        togglePasswords.setName("summary.togglePasswords");
        togglePasswords.setFocusable(false);
        togglePasswords.addActionListener(event -> {
            passwordsVisible = !passwordsVisible;
            updatePasswordButton();
            renderInfo();
        });
        updatePasswordButton();
        testConnection.setName("summary.testConnection");
        testConnection.addActionListener(event -> testSelectedConnection());
        testStatus.setEditable(false);
        testStatus.setFocusable(false);
        testStatus.setOpaque(false);
        testStatus.setLineWrap(true);
        testStatus.setWrapStyleWord(true);
        testStatus.setFont(javax.swing.UIManager.getFont("Label.font"));
        testStatus.setMinimumSize(new Dimension(0, 0));
        JPanel connection = new JPanel(new MigLayout("fillx, wrap 2, insets 8, gap 8 6, hidemode 3",
                "[][0::,grow,fill]", "[][][][]"));
        connection.setOpaque(false);
        connection.setBorder(BorderFactory.createTitledBorder("Node database connection"));
        connection.add(new JLabel("Database:"));
        connection.add(databases, "growx");
        connection.add(new JLabel("User:"));
        connection.add(users, "growx");
        connection.add(testConnection, "span 2, alignx left");
        connection.add(testStatus, "span 2, w 0::, growx");
        JPanel actions = new JPanel(new MigLayout("insets 0, gap 8 0", "[]"));
        actions.setOpaque(false);
        actions.add(togglePasswords);
        JPanel south = new JPanel();
        south.setOpaque(false);
        south.setLayout(new javax.swing.BoxLayout(south, javax.swing.BoxLayout.Y_AXIS));
        actions.setAlignmentX(0f);
        connection.setAlignmentX(0f);
        south.add(actions);
        south.add(javax.swing.Box.createVerticalStrut(8));
        south.add(connection);
        panel.add(south, BorderLayout.SOUTH);
    }

    @Override public String getId() { return "postgresql-attach-summary"; }
    @Override public String getTitle() { return "Summary"; }
    @Override public FontAwesome getHeaderIcon() { return FontAwesome.CHECK; }
    @Override public JComponent getPanel() { return panel; }
    @Override public boolean autoSkip(WizardContext state) { return !state.isAttachToExistingProfile(); }

    @Override
    public void onEnter(WizardContext state) {
        context = state;
        passwordsVisible = false;
        updatePasswordButton();
        connectionTestGeneration++;
        String previousUrl = state.getDbJdbcUrl();
        String previousUser = state.getDbUser();
        rebuilding = true;
        databases.removeAllItems();
        users.removeAllItems();
        DbProfile profile = loader.apply(state.getName());
        loadedProfile = profile;
        loadError = profile == null ? "Cannot load the PostgreSQL profile. Reopen it and retry." : null;
        if (profile != null) {
            for (DbInstance instance : profile.databases) {
                if (instance != null && instance.url != null && !instance.url.isBlank()) {
                    databases.addItem(instance);
                    if (instance.url.equals(previousUrl)) {
                        databases.setSelectedItem(instance);
                    }
                }
            }
        }
        rebuilding = false;
        databaseChanged();
        if (previousUser != null) {
            for (int i = 0; i < users.getItemCount(); i++) {
                if (previousUser.equals(users.getItemAt(i).username)) {
                    users.setSelectedIndex(i);
                    break;
                }
            }
        }
        selectionChanged();
    }

    private void databaseChanged() {
        if (rebuilding) return;
        rebuilding = true;
        users.removeAllItems();
        DbInstance instance = (DbInstance) databases.getSelectedItem();
        if (instance != null) {
            for (DbUser user : instance.users) {
                if (user != null && user.username != null && !user.username.isBlank()) {
                    users.addItem(user);
                }
            }
        }
        rebuilding = false;
        selectionChanged();
    }

    private void selectionChanged() {
        if (rebuilding || context == null) return;
        DbInstance instance = (DbInstance) databases.getSelectedItem();
        DbUser user = (DbUser) users.getSelectedItem();
        connectionTestGeneration++;
        testConnection.setEnabled(instance != null && user != null);
        testStatus.setForeground(GuiColors.getFaintText());
        testStatus.setText("Tests login and database access only; no data is written and write permissions are not checked.");
        renderInfo();
    }

    private void updatePasswordButton() {
        String text = passwordsVisible ? "Hide passwords" : "Show passwords";
        togglePasswords.setIcon(IconFontCache.buildIcon(
                passwordsVisible ? FontAwesome.EYE_SLASH : FontAwesome.EYE,
                GuiConstants.getButtonIconSize(), GuiColors.getButtonIcon()));
        togglePasswords.setToolTipText(text);
        togglePasswords.getAccessibleContext().setAccessibleName(text);
    }

    private void renderInfo() {
        if (context == null) return;
        StringBuilder text = new StringBuilder("Profile name : ").append(context.getName())
                .append("\nEngine       : PostgreSQL\n");
        if (loadedProfile != null) {
            for (DbInstance database : loadedProfile.databases) {
                text.append("\nDatabase: ").append(database.name).append(" — ").append(database.url).append('\n');
                for (DbUser user : database.users) {
                    String password = user.password == null || user.password.isEmpty() ? "(no password)"
                            : passwordsVisible ? user.password : "••••••••";
                    text.append("  ").append(user.username).append("   password: ").append(password).append('\n');
                }
            }
        }
        DbInstance selected = (DbInstance) databases.getSelectedItem();
        text.append("\nNode connection: ").append(selected == null ? "(none)" : selected.url);
        info.setText(text.toString());
    }

    private void testSelectedConnection() {
        DbInstance instance = (DbInstance) databases.getSelectedItem();
        DbUser user = (DbUser) users.getSelectedItem();
        if (instance == null || user == null || !"PostgreSQL".equals(ServerDatabaseProfileWizard.engineForUrl(instance.url))) {
            testStatus.setText("Select a valid PostgreSQL connection.");
            return;
        }
        String url = instance.url;
        java.util.Properties properties = new java.util.Properties();
        properties.setProperty("user", user.username);
        properties.setProperty("password", user.password == null ? "" : user.password);
        properties.setProperty("connectTimeout", "3");
        properties.setProperty("socketTimeout", "5");
        long generation = ++connectionTestGeneration;
        testConnection.setEnabled(false);
        testStatus.setText("Testing database login...");
        Thread worker = new Thread(() -> {
            boolean valid = false;
            try (java.sql.Connection connection = java.sql.DriverManager.getConnection(url, properties)) {
                valid = connection.isValid(5);
            } catch (java.sql.SQLException ex) {
                org.slf4j.LoggerFactory.getLogger(PostgresAttachSummaryStep.class)
                        .warn("PostgreSQL connection test failed ({})", ex.getClass().getSimpleName());
            }
            boolean success = valid;
            SwingUtilities.invokeLater(() -> {
                if (generation != connectionTestGeneration) return;
                testConnection.setEnabled(true);
                testStatus.setForeground(success ? GuiColors.getStatusConsistent() : GuiColors.getContrastRed());
                testStatus.setText(success
                        ? "Connected to the selected database. Write permissions were not tested."
                        : "Database login failed. Check the server and selected account credentials.");
            });
        }, "postgresql-attach-test");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public String validate(WizardContext state) {
        if (loadError != null) return loadError;
        DbInstance selected = (DbInstance) databases.getSelectedItem();
        DbUser user = (DbUser) users.getSelectedItem();
        if (selected == null || user == null) return "Select a database and an available user.";
        if (!"PostgreSQL".equals(ServerDatabaseProfileWizard.engineForUrl(selected.url))) {
            return "The selected connection must use PostgreSQL.";
        }
        DbProfile current = loader.apply(state.getName());
        if (current == null || current.databases.stream().noneMatch(instance ->
                Objects.equals(instance.url, selected.url) && instance.users.stream().anyMatch(account ->
                        Objects.equals(account.username, user.username)
                                && Objects.equals(account.password, user.password)))) {
            return "The selected connection changed. Go back and reopen the summary.";
        }
        return null;
    }

    @Override
    public void onExit(WizardContext state) {
        DbInstance selected = (DbInstance) databases.getSelectedItem();
        DbUser user = (DbUser) users.getSelectedItem();
        if (selected == null || user == null) return;
        state.setDbJdbcUrl(selected.url);
        state.setDbName(selected.name);
        state.setDbUser(user.username);
        state.setDbPassword(user.password == null ? "" : user.password);
        state.setPrimaryDatabase(selected.name);
        state.setPrimaryUser(user.username);
        state.setPrimaryUserHost(user.host);
    }
}
