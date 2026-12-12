package application.module.node.gui.wizard.steps;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.configuration.JdbcConfigurationPanel;
import application.module.node.gui.wizard.ServerDatabaseProfileWizard;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiUtils;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.FlowLayout;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;

/**
 * MariaDB profile wizard step 4 — the database connection (host / port /
 * database / user / password) of the profile being created.
 * <p>
 * The step embeds the <b>same</b> unified JDBC editor the node wizard and the
 * old {@link ServerDatabaseProfileWizard} use ({@link JdbcConfigurationPanel}
 * — one engine- and link-mode-aware panel for every engine: the identical
 * structure, URL-composition logic, value formats and the selectable,
 * borderless JDBC URL preview) — the SSOT editor, in <b>manual</b> mode, with
 * the engine combo locked to MariaDB (the profile's engine is fixed by this
 * wizard; changing it is not part of the flow). Server engines keep the
 * optional TCP reachability check (Test connection).
 * </p>
 * <p>
 * On exit the composed URL + user + password are collected into the shared
 * context ({@link WizardContext#getDbJdbcUrl()} etc.); the finish action
 * persists them through the server-database profile SSOT (
 * {@link ServerDatabaseProfileWizard#createProfile}).
 * </p>
 */
public class MariaDBConnectionStep implements WizardStep {

    private final JPanel panel = new JPanel(new MigLayout("fillx, wrap, insets 4", "[grow, fill]", "[]28[]8[]8[]8[]6[]")) {
        @Override
        public java.awt.Dimension getPreferredSize() {
            return new java.awt.Dimension(0, super.getPreferredSize().height);
        }
    };
    private final JdbcConfigurationPanel jdbcPanel;
    private final JButton testButton = new JButton("Test connection");
    private final javax.swing.JEditorPane testStatus = WizardTexts.info(" ");
    private final JLabel profileDirectory = new JLabel();
    private final javax.swing.JEditorPane status = WizardTexts.responsiveInfo(" ");
    private final Map<String, JdbcConfigurationPanel.JdbcState> profileConnections = new HashMap<>();
    private String currentProfileName;
    private long connectionTestGeneration;

    /** Live navigation context (bound by the controller; null in standalone use). */
    private WizardContext boundContext;

    /**
     * Production wiring: the unified connection editor in manual mode,
     * prefilled with the server defaults (localhost / the MariaDB default
     * port / the {@code signum} database and user).
     */
    public MariaDBConnectionStep() {
        this.jdbcPanel = new JdbcConfigurationPanel(null, this::updatePreviewAndStatus, (p, state) -> {
        }, Map.of(
                "Engine", "The database engine for this profile. This wizard creates a MariaDB profile.",
                "Database", "The name of the database the node will connect to. It must exist on the server.",
                "Host", "The hostname or IP address of the MariaDB server. Use localhost for this computer.",
                "Port", "The server's TCP port. The default MariaDB port is 3306.",
                "Suffix", "Optional JDBC connection parameters appended to the URL, for example ?connectTimeout=5000.",
                "Username", "The MariaDB account used by the node. It needs access to the selected database.",
                "Password", "The password for the selected MariaDB account. Leave it empty if the account has no password."));
        jdbcPanel.loadManual("jdbc:mariadb://localhost:"
                + DatabaseEngine.MARIADB.getDefaultPort() + "/signum", "signum", "");
        lockEngine();
        buildUi();
        updatePreviewAndStatus();
    }

    /** The wrapped connection editor (tests may inspect it through the step's panel). */
    public JdbcConfigurationPanel getJdbcPanel() {
        return jdbcPanel;
    }

    private void buildUi() {
        panel.setOpaque(false);

        javax.swing.JEditorPane heading = WizardTexts.responsiveHeading("Database connection");
        heading.setMinimumSize(new java.awt.Dimension(0, 0));
        panel.add(heading, "growx");

        javax.swing.JEditorPane intro = WizardTexts.responsiveInfo(
                "The profile stores the server connection — the host, port, database "
                        + "and user the node profiles will use to reach it.");
        intro.setMinimumSize(new java.awt.Dimension(0, 0));
        panel.add(intro, "growx");
        jdbcPanel.setMinimumSize(new java.awt.Dimension(0, 0));
        panel.add(jdbcPanel, "growx");

        testButton.setFocusable(false);
        testButton.addActionListener(e -> testConnection());
        JPanel testRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        testRow.setOpaque(false);
        testRow.add(testButton);
        testRow.add(javax.swing.Box.createHorizontalStrut(8));
        testRow.add(testStatus);
        panel.add(testRow, "growx");
        profileDirectory.setForeground(GuiColors.getFaintText());
        panel.add(GuiUtils.createHorizontalOverflowPanel(profileDirectory), "growx");
        status.setMinimumSize(new java.awt.Dimension(0, 0));
        panel.add(status, "growx");
    }

    /** Disables the editor's engine combo — the profile engine is fixed by this wizard. */
    private void lockEngine() {
        JComponent combo = jdbcPanel.getEngineComboComponent();
        if (combo instanceof javax.swing.JComboBox<?> box) {
            box.setEnabled(false);
            box.setToolTipText("The profile engine is fixed by this wizard (MariaDB).");
        }
    }

    /**
     * Refreshes the profile directory and the
     * status line (validation error / "already exists" note) from the current
     * field values (the same live feedback the old single-form wizard had).
     */
    private void updatePreviewAndStatus() {
        String name = boundContext == null ? null : boundContext.getName();
        String url = jdbcPanel.getJdbcUrl();
        String engineName = ServerDatabaseProfileWizard.engineForUrl(url);

        if (engineName != null) {
            String displayDir = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                    .resolve(engineName).toAbsolutePath()
                    + java.io.File.separator + (name == null || name.isEmpty() ? "<name>" : name);
            profileDirectory.setText("Profile Directory: " + displayDir);
        } else {
            profileDirectory.setText("Profile Directory: —");
        }

        String user = jdbcPanel.getUsername();
        String error = ServerDatabaseProfileWizard.validateInput(
                name == null || name.isEmpty() ? "<name>" : name, url, user);
        if (error != null) {
            // A missing NAME is not this step's fault (the name step collects
            // it) — do not paint the connection step red for it.
            if (name == null || name.isEmpty()) {
                status.setForeground(GuiColors.getFaintText());
                status.setText(WizardTexts.wrap(" "));
            } else {
                status.setForeground(GuiColors.getContrastRed());
                status.setText(WizardTexts.wrap(WizardTexts.escape(error)));
            }
        } else if (engineName != null && name != null && !name.isEmpty()
                && (boundContext == null || !boundContext.getSessionDbProfilesCreated().contains(name))
                && ServerDatabaseProfileWizard.profileExists(engineName, name)) {
            status.setForeground(GuiColors.getUnsaved());
            status.setText(WizardTexts.wrap(WizardTexts.escape(
                    "Profile '" + name + "' already exists — creating will update its connection.")));
        } else {
            status.setForeground(GuiColors.getFaintText());
            status.setText(WizardTexts.wrap("Ready to create."));
        }
        profileDirectory.revalidate();
        status.revalidate();
    }

    /**
     * Optional reachability check: a plain TCP connect to the URL's host/port
     * (a background thread, so the dialog stays responsive). It never blocks
     * creation.
     */
    private void testConnection() {
        String url = jdbcPanel.getJdbcUrl();
        Matcher m = DatabaseConfigurationUtils.JDBC_URL_PATTERN.matcher(url == null ? "" : url.trim());
        if (!m.matches()) {
            testStatus.setForeground(GuiColors.getContrastRed());
            testStatus.setText("No valid host/port to test.");
            return;
        }
        String host = m.group(2);
        int port;
        try {
            port = m.group(3) != null ? Integer.parseInt(m.group(3)) : DatabaseEngine.MARIADB.getDefaultPort();
        } catch (NumberFormatException ex) {
            testStatus.setForeground(GuiColors.getContrastRed());
            testStatus.setText("Invalid port: " + m.group(3));
            return;
        }
        testStatus.setForeground(GuiColors.getFaintText());
        testStatus.setText("Testing " + host + ":" + port + " ...");
        testButton.setEnabled(false);
        long generation = ++connectionTestGeneration;
        new Thread(() -> {
            final String[] outcome = new String[2]; // [0] = "ok" | "error", [1] = detail
            try (java.net.Socket socket = new java.net.Socket()) {
                socket.connect(new java.net.InetSocketAddress(host, port), 2500);
                outcome[0] = "ok";
                outcome[1] = "";
            } catch (IOException ex) {
                outcome[0] = "error";
                outcome[1] = ex.getMessage() == null ? "unreachable" : ex.getMessage();
            }
            SwingUtilities.invokeLater(() -> {
                if (generation != connectionTestGeneration) {
                    return;
                }
                testButton.setEnabled(true);
                if (!Objects.equals(url, jdbcPanel.getJdbcUrl())) {
                    testStatus.setText(" ");
                    return;
                }
                if ("ok".equals(outcome[0])) {
                    testStatus.setForeground(GuiColors.getStatusConsistent());
                    testStatus.setText("Reachable: " + host + ":" + port);
                } else {
                    testStatus.setForeground(GuiColors.getContrastRed());
                    testStatus.setText("Unreachable (" + outcome[1] + ")");
                }
            });
        }, "mariadb-profile-wizard-test").start();
    }

    @Override
    public String getId() {
        return "mariadb-connection";
    }

    @Override
    public String getTitle() {
        return "Database connection";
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
    public String validate(WizardContext context) {
        String name = context == null ? null : context.getName();
        if (name == null || name.isBlank()) {
            return "The profile name is missing — go back and name the profile.";
        }
        return ServerDatabaseProfileWizard.validateInput(name, jdbcPanel.getJdbcUrl(), jdbcPanel.getUsername());
    }

    @Override
    public void onExit(WizardContext context) {
        JdbcConfigurationPanel.JdbcState state = jdbcPanel.getState();
        context.setDbJdbcUrl(state != null && state.url() != null ? state.url() : jdbcPanel.getJdbcUrl());
        context.setDbUser(jdbcPanel.getUsername());
        context.setDbPassword(jdbcPanel.getPassword());
    }

    @Override
    public void onEnter(WizardContext context) {
        String name = context == null ? null : context.getName();
        if (!Objects.equals(name, currentProfileName)) {
            connectionTestGeneration++;
            testStatus.setText(" ");
            testButton.setEnabled(true);
            if (currentProfileName != null) {
                profileConnections.put(currentProfileName, jdbcPanel.getState());
            }
            currentProfileName = name;
            JdbcConfigurationPanel.JdbcState saved = profileConnections.get(name);
            if (saved == null) {
                jdbcPanel.loadManual("jdbc:mariadb://localhost:"
                        + DatabaseEngine.MARIADB.getDefaultPort() + "/signum", "signum", "");
            } else {
                jdbcPanel.loadManual(saved.url(), saved.username(), saved.password());
            }
        }
        boundContext = context;
        updatePreviewAndStatus();
    }

    @Override
    public void bindContext(WizardContext context) {
        this.boundContext = context;
    }
}


