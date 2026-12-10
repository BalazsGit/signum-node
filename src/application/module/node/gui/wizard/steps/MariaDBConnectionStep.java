package application.module.node.gui.wizard.steps;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.configuration.JdbcConfigurationPanel;
import application.module.node.gui.wizard.ServerDatabaseProfileWizard;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.GuiColors;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.FlowLayout;
import java.io.IOException;
import java.util.regex.Matcher;

/**
 * MariaDB profile wizard step 3 — the database connection (host / port /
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

    /** The wrap width of the step's preview/status text panes (selectable, wraps inside the dialog). */
    private static final int TEXT_WRAP_WIDTH = 560;

    private final JPanel panel = new JPanel();
    private final JdbcConfigurationPanel jdbcPanel;
    private final JButton testButton = new JButton("Test connection");
    private final javax.swing.JEditorPane testStatus = WizardTexts.info(" ");
    private final javax.swing.JEditorPane preview = WizardTexts.info("", TEXT_WRAP_WIDTH);
    private final javax.swing.JEditorPane status = WizardTexts.info(" ", TEXT_WRAP_WIDTH);

    /** Live navigation context (bound by the controller; null in standalone use). */
    private WizardContext boundContext;

    /**
     * Production wiring: the unified connection editor in manual mode,
     * prefilled with the server defaults (localhost / the MariaDB default
     * port / the {@code signum} database and user).
     */
    public MariaDBConnectionStep() {
        this.jdbcPanel = new JdbcConfigurationPanel(null, this::updatePreviewAndStatus, (p, state) -> {
        });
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
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        javax.swing.JEditorPane heading = WizardTexts.heading("Database connection");
        heading.setAlignmentX(0f);
        panel.add(heading);

        javax.swing.JEditorPane intro = WizardTexts.info(
                "The profile stores the server connection — the host, port, database "
                        + "and user the node profiles will use to reach it.");
        intro.setAlignmentX(0f);
        panel.add(intro);
        panel.add(Box.createVerticalStrut(8));

        panel.add(jdbcPanel);
        panel.add(Box.createVerticalStrut(8));

        testButton.setFocusable(false);
        testButton.addActionListener(e -> testConnection());
        JPanel testRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        testRow.setOpaque(false);
        testRow.setAlignmentX(0f);
        testRow.add(testButton);
        testRow.add(testStatus);
        panel.add(testRow);
        panel.add(Box.createVerticalStrut(8));

        preview.setAlignmentX(0f);
        panel.add(preview);
        panel.add(Box.createVerticalStrut(6));

        status.setAlignmentX(0f);
        panel.add(status);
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
     * Refreshes the live preview (profile directory + composed URL) and the
     * status line (validation error / "already exists" note) from the current
     * field values (the same live feedback the old single-form wizard had).
     */
    private void updatePreviewAndStatus() {
        String name = boundContext == null ? null : boundContext.getName();
        String url = jdbcPanel.getJdbcUrl();
        String engineName = ServerDatabaseProfileWizard.engineForUrl(url);

        if (engineName != null) {
            String displayDir = DatabaseConfigurationUtils.DATABASE_BASE_DIR
                    + "/" + engineName + "/" + (name == null || name.isEmpty() ? "<name>" : name);
            preview.setText(WizardTexts.wrap(
                    "Profile directory: <b>" + WizardTexts.escape(displayDir) + "</b><br>"
                            + "Database URL: " + WizardTexts.escape(url)));
        } else {
            preview.setText(WizardTexts.wrap(" "));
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
                && ServerDatabaseProfileWizard.profileExists(engineName, name)) {
            status.setForeground(GuiColors.getUnsaved());
            status.setText(WizardTexts.wrap(WizardTexts.escape(
                    "Profile '" + name + "' already exists — creating will update its connection.")));
        } else {
            status.setForeground(GuiColors.getFaintText());
            status.setText(WizardTexts.wrap("Ready to create."));
        }
        preview.revalidate();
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
                testButton.setEnabled(true);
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
        updatePreviewAndStatus();
    }

    @Override
    public void bindContext(WizardContext context) {
        this.boundContext = context;
    }
}


