package application.module.node.gui.wizard.steps;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.gui.MariaDBLegacyProfilePanel;
import application.module.database.gui.PostgreSQLConfigurationPanel;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardTexts;
import application.module.node.gui.wizard.WizardStep;
import application.utils.gui.GuiFontManager;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import java.awt.BorderLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Wizard step 1.1 — database installation ("ha szükséges").
 * <p>
 * For server engines this step embeds the Database-module installer. Profile
 * wizards show only version selection and download; subsequent steps handle
 * instance configuration. An installed engine is detected via
 * {@link DatabaseConfigurationUtils#isDatabaseInstalled(DatabaseEngine)}; when the
 * engine is already installed the "Skip" option is pre-selected (the installation is
 * only mandatory when actually needed).
 * </p>
 * <p>
 * Auto-skipped for SQLite (file-based, nothing to install).
 * </p>
 * <p>
 * The embedded panel factory and the installed-check are injectable so headless unit
 * tests can drive the step without building the heavyweight real panels.
 * </p>
 */
public class DatabaseInstallationStep implements WizardStep {

    private final JPanel panel = new JPanel() {
        @Override
        public java.awt.Dimension getPreferredSize() {
            return new java.awt.Dimension(super.getMinimumSize().width, super.getPreferredSize().height);
        }
    };
    private final javax.swing.JEditorPane statusLabel;
    private final JCheckBox skipCheck = new JCheckBox("Skip — the database is already installed / I will install it manually");
    private final JPanel embeddedSlot = new JPanel(new BorderLayout());
    private final boolean showSkip;
    private final EmbeddedPanelFactory embeddedFactory;
    private final Function<DatabaseEngine, Boolean> installedCheck;

    private DatabaseEngine builtFor = null;
    private String builtForProfileName;
    private boolean builtForNewProfile;
    private DatabaseEngine currentEngine = null;
    /** The (in-progress) profile name from the context — the download/install target. */
    private String currentProfileName = null;
    private boolean initialized = false;
    /** The lazily-built embedded installer panel (SSOT) — kept so the primary action can drive it. */
    private JComponent embeddedPanel = null;
    /** Registered change listeners (the controller → dialog "Step X of Y"/button refresh). */
    private final List<Consumer<WizardContext>> changeListeners = new ArrayList<>();
    /** The latest shared context (from {@link #onEnter}) — passed to change listeners on state change. */
    private WizardContext context = null;

    /** Production wiring (node-setup wizard): real panels + disk check, with the Skip option. */
    public DatabaseInstallationStep() {
        this(true);
    }

    /**
     * Production wiring with a host-chosen Skip policy.
     *
     * @param showSkip whether to offer the "Skip — already installed / install manually"
     *                 option (the MariaDB profile wizard passes {@code false})
     */
    public DatabaseInstallationStep(boolean showSkip) {
        this(showSkip, DatabaseInstallationStep::defaultEmbeddedPanel, DatabaseConfigurationUtils::isDatabaseInstalled);
    }

    /**
     * @param showSkip        whether to offer the "Skip" option
     * @param embeddedFactory builds the installer UI for an engine and the (in-progress)
     *                        profile name (SSOT: Database module panels)
     * @param installedCheck  reports whether the engine already has an installed instance
     */
    public DatabaseInstallationStep(boolean showSkip, EmbeddedPanelFactory embeddedFactory,
                                    Function<DatabaseEngine, Boolean> installedCheck) {
        this.showSkip = showSkip;
        this.embeddedFactory = embeddedFactory;
        this.installedCheck = installedCheck;
        this.statusLabel = showSkip ? WizardTexts.responsiveInfo("") : WizardTexts.responsiveHeading("");

        // The dialog stretches this step's root panel to the full available height.
        // The content group goes in CENTER so the embedded installer fills the space
        // and its own SOUTH region ("Profile Directory") sits at the window bottom.
        panel.setLayout(new BorderLayout(0, showSkip ? 0 : 20));
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setOpaque(false);

        panel.add(statusLabel, BorderLayout.NORTH);

        embeddedSlot.setOpaque(false);
        embeddedSlot.setAlignmentX(0f);
        content.add(embeddedSlot);

        if (showSkip) {
            GuiFontManager.applyDefaultFont(skipCheck);
            skipCheck.addActionListener(e -> {
                embeddedSlot.setVisible(!skipCheck.isSelected());
                if (!skipCheck.isSelected()) {
                    ensureEmbeddedPanel(); // lazily build when the user (un)checks "skip"
                }
                updateInstallationHeading();
                content.revalidate();
                content.repaint();
                fireChangeListeners();
            });
            skipCheck.setAlignmentX(0f);
            content.add(skipCheck);
        }

        // CENTER (not NORTH): the embedded installer fills the full available height,
        // so the panel's own SOUTH region (the "Profile Directory" line) sits at the
        // bottom of the window — matching the reference layout (image 2).
        panel.add(content, BorderLayout.CENTER);
    }

    /** Test wiring (node-setup context): the Skip option is offered (the historical default). */
    public DatabaseInstallationStep(EmbeddedPanelFactory embeddedFactory,
                                    Function<DatabaseEngine, Boolean> installedCheck) {
        this(true, embeddedFactory, installedCheck);
    }

    /** Lazily builds the embedded installer panel for the current engine and profile. */
    private void ensureEmbeddedPanel() {
        if (currentEngine == null || (builtFor == currentEngine
                && Objects.equals(builtForProfileName, currentProfileName))) {
            return;
        }
        if (embeddedPanel instanceof MariaDBLegacyProfilePanel oldPanel) {
            oldPanel.setStateChangeCallback(null);
        }
        if (embeddedPanel instanceof PostgreSQLConfigurationPanel oldPanel) {
            oldPanel.setStateChangeCallback(null);
        }
        embeddedSlot.removeAll();
        // The embedded content panel already carries its own inner vertical scroll
        // surface (GuiUtils.createVerticalScrollPanel), so the outer scroll pane only
        // needs to fill the window: no fixed preferred size (which would force a
        // horizontal scrollbar) and the horizontal policy is NEVER. The border is
        // removed so the content is not in a separate bordered panel.
        Path profilePath = !showSkip
                && currentProfileName != null && !currentProfileName.isBlank()
                ? PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                        .resolve(currentEngine.toString()).resolve(currentProfileName) : null;
        boolean existed = profilePath != null && Files.exists(profilePath);
        JComponent content = embeddedFactory.create(currentEngine, currentProfileName);
        embeddedPanel = content;
        // When the embedded MariaDB installer finishes a download/install it flips its
        // installed state — notify the wizard (via the registered change listeners) so
        // the primary button re-labels ("Download & Install" → "Next") immediately.
        if (content instanceof MariaDBLegacyProfilePanel mariaDBPanel) {
            mariaDBPanel.setStateChangeCallback(() -> {
                updateInstallationHeading();
                fireChangeListeners();
            });
        }
        if (content instanceof PostgreSQLConfigurationPanel postgresPanel && currentProfileName != null
                && !currentProfileName.isBlank()) {
            postgresPanel.setStateChangeCallback(() -> {
                updateInstallationHeading();
                fireChangeListeners();
            });
        }
        JScrollPane scroll = new JScrollPane(content,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        embeddedSlot.add(scroll, BorderLayout.CENTER);
        builtFor = currentEngine;
        builtForProfileName = currentProfileName;
        builtForNewProfile = profilePath != null && !existed;
        panel.revalidate();
        panel.repaint();
    }

    /** The SSOT installer UI for a server engine (the Database module's own panel). */
    public static JComponent defaultEmbeddedPanel(DatabaseEngine engine, String profileName) {
        if (engine == DatabaseEngine.POSTGRESQL) {
            return profileName == null || profileName.isBlank()
                    ? new PostgreSQLConfigurationPanel() : PostgreSQLConfigurationPanel.downloadContent(profileName);
        }
        // MariaDB: the headerless download/install content (version selection +
        // Download & Install + path), bound to the profile being created — its folder
        // (./database/MariaDB/<name>/) is the download/install target (SSOT — no
        // duplicated installer UI, and no "create profile" CTA loop).
        return MariaDBLegacyProfilePanel.downloadContent(profileName);
    }

    @Override
    public String getId() {
        return "database-installation";
    }

    @Override
    public String getTitle() {
        return "Download and Install";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.DOWNLOAD;
    }

    @Override
    public JComponent getPanel() {
        return panel;
    }

    @Override
    public String validate(WizardContext context) {
        recordInstalledProfile();
        // Attach session (follow-up plan §2): the profile already exists — the
        // local install gate does not apply (we never install on selection).
        if (context != null && context.isAttachToExistingProfile()) {
            return null;
        }
        DatabaseEngine engine = context.getEngine() == null ? DatabaseEngine.SQLITE : context.getEngine();
        if (engine == DatabaseEngine.SQLITE || skipCheck.isSelected()) {
            return null;
        }
        boolean installed = embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel
                ? Objects.equals(builtForProfileName, context.getName()) && mariaDBPanel.isEngineInstalledForProfile()
                : embeddedPanel instanceof PostgreSQLConfigurationPanel postgresPanel
                        && builtForProfileName != null && !builtForProfileName.isBlank()
                        ? Objects.equals(builtForProfileName, context.getName())
                                && postgresPanel.isEngineInstalledForProfile()
                        : installedCheck.apply(engine);
        if (!installed) {
            return showSkip
                    ? "Complete the download & install below, or select 'Skip'."
                    : "Download and install the " + engine.getDisplayName() + " engine to continue.";
        }
        return null;
    }

    @Override
    public void onExit(WizardContext context) {
        DatabaseEngine engine = context.getEngine() == null ? DatabaseEngine.SQLITE : context.getEngine();
        context.setDbInstallSkipped(engine == DatabaseEngine.SQLITE || skipCheck.isSelected());
    }

    @Override
    public void onEnter(WizardContext context) {
        this.context = context;
        DatabaseEngine engine = context.getEngine() == null ? DatabaseEngine.SQLITE : context.getEngine();
        // The (in-progress) profile name is the download/install target for MariaDB —
        // capture it before the embedded panel is built (lazily below, or on skip-toggle).
        currentProfileName = context.getName();
        if (engine == DatabaseEngine.SQLITE) {
            return;
        }
        currentEngine = engine;
        boolean installed = installedCheck.apply(engine);
        if (!initialized) {
            if (showSkip) {
                // "ha szükséges": already installed → skip pre-selected; otherwise the installer is shown
                skipCheck.setSelected(installed);
                embeddedSlot.setVisible(!installed);
            }
            initialized = true;
        }
        if (!showSkip) {
            // No skip option: the download/install panel is always shown (the installed
            // state is conveyed by the panel's own status indicator).
            embeddedSlot.setVisible(true);
            ensureEmbeddedPanel();
            statusLabel.setText(WizardTexts.wrap(
                    "Select the " + engine.getDisplayName() + " version and download & install it into this profile."));
            updateInstallationHeading();
            panel.revalidate();
        } else {
            String status = installed
                    ? engine.getDisplayName() + " is already installed — you may review/reconfigure it below."
                    : engine.getDisplayName() + " is not installed yet — use the installer below.";
            statusLabel.setText(WizardTexts.wrap(status));
            panel.revalidate();
            if (!skipCheck.isSelected()) {
                ensureEmbeddedPanel();
            }
            updateInstallationHeading();
        }
    }

    private void updateInstallationHeading() {
        if (!showSkip) {
            statusLabel.setVisible(!(embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel)
                    || !mariaDBPanel.isEngineInstalledForProfile());
            if (embeddedPanel instanceof PostgreSQLConfigurationPanel postgresPanel
                    && builtForProfileName != null && !builtForProfileName.isBlank()) {
                statusLabel.setVisible(!postgresPanel.isEngineInstalledForProfile());
            }
            panel.revalidate();
            panel.repaint();
        } else if (skipCheck.isSelected() && currentEngine == DatabaseEngine.POSTGRESQL) {
            statusLabel.setText(WizardTexts.wrap(
                    "Skip selected. Configure the database connection in the next step."));
        } else if (!skipCheck.isSelected() && embeddedPanel instanceof PostgreSQLConfigurationPanel postgresPanel
                && builtForProfileName != null && !builtForProfileName.isBlank()) {
            String status = postgresPanel.isEngineInstalledForProfile()
                    ? "PostgreSQL is installed for this profile. Initialize it in the Database module before connecting."
                    : "PostgreSQL is not installed for this profile yet — use the installer below.";
            statusLabel.setText(WizardTexts.wrap(status));
        }
    }

    @Override
    public boolean autoSkip(WizardContext context) {
        return context.getEngine() == DatabaseEngine.SQLITE
                || (context.getEngine() == DatabaseEngine.POSTGRESQL && context.isAttachToExistingProfile());
    }

    /**
     * While the engine is not yet installed, the wizard's primary button becomes
     * "Download & Install" (pointing at the action that is still required). Once
     * the engine is installed the button reverts to the default "Next"/"Finish"
     * label (this method returns {@code null}).
     * <p>
     * The label is only offered when the embedded installer exposes a
     * programmatic download trigger.
     * </p>
     */
    @Override
    public String getPrimaryButtonLabel(WizardContext context) {
        // Attach session (follow-up plan §2): no download/install action — the
        // profile already exists, so normal navigation applies.
        if (context != null && context.isAttachToExistingProfile()) {
            return null;
        }
        if (autoSkip(context)) {
            return null;
        }
        if (showSkip && skipCheck.isSelected()) {
            return null;
        }
        if (embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel) {
            // Profile-specific check: does THIS profile have the engine installed?
            // (The system-level installedCheck would return true if ANY profile has
            // MariaDB, which is wrong for a new profile that hasn't downloaded yet.)
            return Objects.equals(builtForProfileName, context.getName()) && mariaDBPanel.isEngineInstalledForProfile()
                    ? null : "Download & Install";
        }
        if (embeddedPanel instanceof PostgreSQLConfigurationPanel postgresPanel
                && builtForProfileName != null && !builtForProfileName.isBlank()) {
            return Objects.equals(builtForProfileName, context.getName())
                    && postgresPanel.isEngineInstalledForProfile() ? null : "Download & Install";
        }
        // Non-MariaDB engines: use the system-level check (no profile-specific panel).
        DatabaseEngine engine = context.getEngine() == null ? DatabaseEngine.SQLITE : context.getEngine();
        if (installedCheck.apply(engine)) {
            return null;
        }
        return null; // no download trigger for non-MariaDB engines
    }

    /**
     * The primary "Download &amp; Install" action is actionable only once the
     * embedded installer has finished fetching the version list and the
     * selected version has a portable download for the current OS (the panel's
     * download button is the SSOT for that readiness). While the versions are
     * still loading the wizard's primary button stays disabled; the panel's
     * state-change callback (fired on the readiness flip) refreshes the dialog,
     * which re-evaluates this method and re-enables the button.
     */
    @Override
    public boolean isPrimaryActionEnabled(WizardContext context) {
        if (getPrimaryButtonLabel(context) == null) {
            return true; // no custom action — normal navigation stays available
        }
        if (embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel
                && Objects.equals(builtForProfileName, context.getName())) {
            return mariaDBPanel.isDownloadReady();
        }
        if (embeddedPanel instanceof PostgreSQLConfigurationPanel postgresPanel
                && Objects.equals(builtForProfileName, context.getName())) {
            return postgresPanel.isDownloadReady();
        }
        // Defensive fallback: the label is declared but the panel is not the
        // expected installer for this profile — keep the action reachable (the
        // normal fall-through behavior of performPrimaryAction).
        return true;
    }

    /**
     * Primary action while the engine is not yet installed: start the download
     * and stay on this step (the install runs in the embedded panel). Once the
     * engine is installed — or the embedded panel has no download trigger — the
     * method returns {@code false} so the wizard proceeds with normal navigation.
     */
    @Override
    public boolean performPrimaryAction(java.awt.Window parent, WizardContext context) {
        if (embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel
                && Objects.equals(builtForProfileName, context.getName())) {
            mariaDBPanel.triggerDownload();
            return true; // stay on the step until the install completes
        }
        if (embeddedPanel instanceof PostgreSQLConfigurationPanel postgresPanel
                && builtForProfileName != null && !builtForProfileName.isBlank()
                && Objects.equals(builtForProfileName, context.getName())) {
            postgresPanel.triggerDownload();
            return true;
        }
        return false;
    }

    /** Creates the initialization view for the same profile used by the installer. */
    public JComponent createInitializationPanel(String profileName) {
        if (!(embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel)
                || !Objects.equals(builtForProfileName, profileName)
                || !Objects.equals(mariaDBPanel.getMariaDBProfileName(), profileName)) {
            throw new IllegalStateException("MariaDB installer is not bound to profile: " + profileName);
        }
        return MariaDBLegacyProfilePanel.initializeContentForProfile(mariaDBPanel.getProfile());
    }

    /** Checks whether a cached initialization view still shares the current installer profile. */
    public boolean ownsInitializationPanel(MariaDBLegacyProfilePanel initializationPanel) {
        return embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel
                && mariaDBPanel.getProfile() == initializationPanel.getProfile();
    }

    @Override
    public void addChangeListener(Consumer<WizardContext> listener) {
        if (listener != null) {
            changeListeners.add(listener);
        }
    }

    /**
     * Notifies the registered change listeners (the wizard shell) that this step's
     * state may have changed — invoked by the embedded installer when a
     * download/install finishes, so the primary button re-labels.
     */
    private void fireChangeListeners() {
        recordInstalledProfile();
        for (Consumer<WizardContext> listener : changeListeners) {
            listener.accept(context);
        }
    }

    private void recordInstalledProfile() {
        if (builtForNewProfile && context != null
                && embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel
                && mariaDBPanel.isEngineInstalledForProfile()
                && Files.isDirectory(mariaDBPanel.getProfile().getProfileRootPath())) {
            context.markDbProfileCreated(builtForProfileName);
        }
        if (!showSkip && builtForNewProfile && context != null
                && embeddedPanel instanceof PostgreSQLConfigurationPanel postgresPanel
                && postgresPanel.isEngineInstalledForProfile()) {
            context.markDbProfileCreated(builtForProfileName);
        }
    }

    /**
     * Builds the installer UI for an engine and the (in-progress) profile name.
     * <p>
     * The profile name is the download/install target for the server engines
     * (e.g. MariaDB downloads into {@code ./database/MariaDB/<name>/}), so the
     * factory needs it in addition to the engine.
     * </p>
     */
    @FunctionalInterface
    public interface EmbeddedPanelFactory {

        /**
         * @param engine      the database engine being installed
         * @param profileName the profile whose folder is the download/install target
         * @return the installer UI to embed in the step
         */
        JComponent create(DatabaseEngine engine, String profileName);
    }
}