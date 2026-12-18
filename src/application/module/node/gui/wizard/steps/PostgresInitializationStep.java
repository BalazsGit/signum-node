package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProfile;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Window;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.function.Consumer;

/** Configures and initializes the newly installed PostgreSQL instance. */
public class PostgresInitializationStep implements WizardStep {
    private static final Logger LOG = LoggerFactory.getLogger(PostgresInitializationStep.class);
    private final JPanel panel = new JPanel(new BorderLayout(0, 8));
    private final JTextField port = new JTextField();
    private final JTextField admin = new JTextField();
    private final JPasswordField password = new JPasswordField();
    private final JLabel status = new JLabel();
    private final List<Consumer<WizardContext>> listeners = new ArrayList<>();
    private WizardContext context;
    private PostgresProfile profile;
    private String profileName;
    private String loadError;
    private boolean running;
    private boolean started;

    public PostgresInitializationStep() {
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        JPanel header = new JPanel(new MigLayout("fillx, wrap, insets 0", "[grow]", "[]28[]"));
        header.setOpaque(false);
        JComponent heading = WizardTexts.responsiveHeading("Initialize the database");
        heading.setMinimumSize(new Dimension(0, 0));
        JComponent intro = WizardTexts.responsiveInfo(
                "Configure the port and administrator for this PostgreSQL instance.<br>"
                + "Initialize the database when ready. An existing data directory is never overwritten.");
        intro.setMinimumSize(new Dimension(0, 0));
        header.add(heading, "growx");
        header.add(intro, "growx");
        panel.add(header, BorderLayout.NORTH);
        JPanel fields = new JPanel(new MigLayout("fillx, wrap 2, insets 0, gap 6 6", "[::150][grow,fill]", ""));
        fields.setOpaque(false);
        fields.add(new JLabel("Port"));
        fields.add(port, "growx");
        fields.add(new JLabel("Admin user"));
        fields.add(admin, "growx");
        fields.add(new JLabel("Admin password"));
        fields.add(password, "growx");
        fields.add(status, "span, growx");
        panel.add(fields, BorderLayout.CENTER);
    }

    @Override public String getId() { return "postgresql-initialization"; }
    @Override public String getTitle() { return "Initialize the database"; }
    @Override public FontAwesome getHeaderIcon() { return FontAwesome.COG; }
    @Override public JComponent getPanel() { return panel; }

    @Override
    public boolean autoSkip(WizardContext context) {
        return context != null && context.isAttachToExistingProfile();
    }

    @Override
    public void onEnter(WizardContext context) {
        this.context = context;
        String name = context == null ? null : context.getName();
        if (profile != null && Objects.equals(profileName, name)) {
            return;
        }
        profile = null;
        started = false;
        profileName = name;
        try {
            profile = PostgresProfile.loadExisting(name);
            loadError = null;
            port.setText(profile.getPort());
            admin.setText(profile.getAdminUsername());
            password.setText(profile.getAdminPassword());
            status.setText(profile.isStep2Completed() ? "Database initialized." : "Database not initialized.");
            setFieldsEnabled(!profile.isStep2Completed());
        } catch (IOException | IllegalArgumentException ex) {
            LOG.warn("Cannot load PostgreSQL profile for initialization", ex);
            loadError = "Cannot load the PostgreSQL profile: " + ex.getMessage();
            status.setText(loadError);
            setFieldsEnabled(false);
        }
        fireChanged();
    }

    @Override
    public String validate(WizardContext context) {
        if (loadError != null) return loadError;
        if (context == null || profile == null || !Objects.equals(profileName, context.getName())) {
            return "The PostgreSQL profile is not loaded.";
        }
        if (!profile.isStep2Completed()) return "Initialize the database before continuing.";
        if (!started) return "Start this PostgreSQL instance before continuing.";
        return null;
    }

    @Override
    public String getPrimaryButtonLabel(WizardContext context) {
        if (profile == null || !profile.isStep2Completed()) return "Initialize Database";
        return started ? null : "Start Database";
    }

    @Override
    public boolean isPrimaryActionEnabled(WizardContext context) {
        return profile != null && !running && loadError == null;
    }

    @Override
    public boolean performPrimaryAction(Window parent, WizardContext context) {
        if (!isPrimaryActionEnabled(context)) return true;
        if (profile.isStep2Completed()) {
            startInstance();
            return true;
        }
        final String secret = new String(password.getPassword());
        PostgresProfile target = profile;
        try {
            target.configureInitialization(admin.getText(), secret, Map.of(PostgresProfile.CFG_PORT, port.getText()));
        } catch (IllegalArgumentException | IllegalStateException | IOException ex) {
            status.setText(ex.getMessage());
            return true;
        }
        running = true;
        setFieldsEnabled(false);
        status.setText("Initializing database...");
        fireChanged();
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                target.initializeInstance((message, progress) -> { });
                return null;
            }
            @Override protected void done() {
                running = false;
                try {
                    get();
                    status.setText("Database initialized. Start this instance to continue.");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    status.setText("Initialization was interrupted; inspect the data directory.");
                } catch (java.util.concurrent.ExecutionException ex) {
                    LOG.error("PostgreSQL initialization failed", ex.getCause());
                    status.setText("Initialization failed: " + ex.getCause().getMessage());
                    setFieldsEnabled(true);
                }
                fireChanged();
            }
        }.execute();
        return true;
    }

    private void startInstance() {
        PostgresProfile target = profile;
        running = true;
        status.setText("Starting database...");
        fireChanged();
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                target.startProfileInstance((message, progress) -> { });
                return null;
            }
            @Override protected void done() {
                running = false;
                try {
                    get();
                    started = true;
                    status.setText("Database started.");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    status.setText("Starting the database was interrupted; check its state.");
                } catch (java.util.concurrent.ExecutionException ex) {
                    LOG.error("PostgreSQL startup failed", ex.getCause());
                    status.setText("Could not start the database: " + ex.getCause().getMessage());
                }
                fireChanged();
            }
        }.execute();
    }

    @Override
    public boolean confirmExit(Window parent, WizardContext context) {
        return !running;
    }

    @Override
    public void onExit(WizardContext context) {
        if (profile != null && profile.isStep2Completed()) {
            context.setAdminUsername(profile.getAdminUsername());
            context.setAdminPassword(profile.getAdminPassword());
            context.setDbPort(Integer.parseInt(profile.getPort()));
        }
    }

    @Override public void bindContext(WizardContext context) { this.context = context; }
    @Override public void addChangeListener(Consumer<WizardContext> listener) { listeners.add(listener); }

    private void setFieldsEnabled(boolean enabled) {
        port.setEnabled(enabled);
        admin.setEnabled(enabled);
        password.setEnabled(enabled);
    }

    private void fireChanged() {
        for (Consumer<WizardContext> listener : listeners) listener.accept(context);
    }
}
