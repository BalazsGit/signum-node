package application.module.node.gui.wizard;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.steps.MariaDBProfileNameStep;
import application.utils.io.PathUtils;
import java.awt.Frame;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * The MariaDB profile creation wizard (redesign plan §3.4): the shared
 * {@link SetupWizardDialog} shell (D1) driven by the
 * {@link MariaDBProfileWizardController} state machine.
 * <p>
 * Step chain (SSOT: {@link MariaDBProfileWizardController#defaultSteps()}):
 * the profile name (suggested / custom), the database installation (the
 * reusable {@code DatabaseInstallationStep} — the Database module's own
 * installer UI), initialization, the databases (create them + the admin
 * access), the users (the node account + per-database grants), and the
 * read-only summary (which composes the node's JDBC URL + account).
 * </p>
 * <p>
 * <b>Headless core (AD-03)</b>: {@link #validateInput(WizardContext)} +
 * {@link #createProfile(WizardContext)} are the single headless entry points
 * for the file write — they delegate to the server-database profile SSOT
 * ({@link ServerDatabaseProfileWizard#createProfile}) so the
 * {@code ./database/MariaDB/&lt;name&gt;/profile.json} is written in exactly
 * one place. The GUI only validates and renders; the profile file is created
 * after the MariaDB binaries have been successfully installed. Finish adds the
 * connection settings to the existing profile.
 * </p>
 * <p>
 * The {@code onFinished} callback (e.g. {@code MariaDBPanel::addProfileTab})
 * is invoked after a successful finish, mirroring the node wizard's
 * {@code NodePanel::addProfileTab} wiring.
 * </p>
 */
public class MariaDBProfileWizard extends SetupWizardDialog {

    /** The wizard's state machine (same-package access for the GUI regression tests). */
    private final MariaDBProfileWizardController controller;

    /**
     * @param parent     parent frame (may be null)
     * @param onFinished called with the created profile name after a successful finish
     *                   (e.g. {@code MariaDBPanel::addProfileTab}; may be null)
     */
    public MariaDBProfileWizard(Frame parent, Consumer<String> onFinished) {
        MariaDBProfileWizardController navigation = new MariaDBProfileWizardController();
        super(parent, "Create MariaDB Profile", navigation,
                MariaDBProfileWizard::createProfile, onFinished);
        this.controller = navigation;
    }

    // ------------------------------------------------------------------
    // Headless creation core (AD-03 — the GUI validates + renders only)
    // ------------------------------------------------------------------

    /**
     * Validates the collected wizard state (name + connection) against the
     * server-database profile SSOT rules ({@link ServerDatabaseProfileWizard#validateInput}).
     *
     * @param context the wizard's shared state
     * @return {@code null} when the input is acceptable, otherwise a user-facing
     *         error message
     */
    static String validateInput(WizardContext context) {
        if (context == null) {
            return "The wizard state is missing.";
        }
        String name = context.getName();
        if (name == null || name.isBlank()) {
            return "Profile name is missing.";
        }
        if (context.getDbJdbcUrl() == null || context.getDbJdbcUrl().isBlank()) {
            return "The database connection is missing — set the host, port and database name.";
        }
        String error = ServerDatabaseProfileWizard.validateInput(
                name, context.getDbJdbcUrl(), context.getDbUser());
        if (error == null && !"MariaDB".equals(ServerDatabaseProfileWizard.engineForUrl(context.getDbJdbcUrl()))) {
            return "The connection must use MariaDB.";
        }
        return error;
    }

    /**
     * Creates (or updates) the named MariaDB profile — the single
     * file-write entry point, delegated to the server-database profile SSOT
     * ({@link ServerDatabaseProfileWizard#createProfile}):
     * {@code ./database/MariaDB/&lt;name&gt;/profile.json} in the generic
     * {@code databases} format, discoverable and linkable everywhere.
     *
     * @param context the wizard's shared state (validated caller-side)
     * @return the created profile name
     * @throws IllegalArgumentException when the input fails {@link #validateInput}
     * @throws IllegalStateException    when the profile.json cannot be written
     */
    static String createProfile(WizardContext context) {
        String error = validateInput(context);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        String name = context.getName().trim();
        Path metadata = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve("MariaDB").resolve(name).resolve("profile.json");
        if (!Files.isRegularFile(metadata) || !MariadbProfile.forInstallation(name).isStep1Completed()) {
            throw new IllegalStateException("MariaDB must be installed for profile '" + name + "' before finishing.");
        }
        return ServerDatabaseProfileWizard.createProfile(
                name,
                context.getDbJdbcUrl().trim(),
                context.getDbUser() == null ? "" : context.getDbUser().trim(),
                context.getDbPassword() == null ? "" : context.getDbPassword());
    }

    /** The wizard's state machine (same-package access for the GUI regression tests). */
    MariaDBProfileWizardController getController() {
        return controller;
    }

    /**
     * Shows the wizard modally, prefilling the profile name with the given
     * suggested name ({@code null}/blank: no prefill), and returns the created
     * profile name (or {@code null} when the user cancelled). Marshals to the
     * event dispatch thread when called from another thread, so hosts may call
     * it from any thread (the SSOT the node configuration's DB.Url "+" button
     * and the install wizard's step use for the MARIADB engine).
     *
     * @param parent        the parent component (its owner window is used for
     *                      modality; may be {@code null} for a root-level dialog)
     * @param suggestedName the profile name to prefill, or {@code null}
     * @return the created profile name, or {@code null} when cancelled
     */
    public static String show(java.awt.Component parent, String suggestedName) {
        java.awt.Window owner = ownerOf(parent);
        final String[] result = new String[1];
        Runnable task = () -> {
            MariaDBProfileWizard wizard = new MariaDBProfileWizard(
                    owner instanceof Frame ? (Frame) owner : null,
                    created -> result[0] = created);
            if (suggestedName != null && !suggestedName.isBlank()) {
                for (WizardStep step : wizard.controller.getSteps()) {
                    if (step instanceof MariaDBProfileNameStep nameStep) {
                        nameStep.prefillName(suggestedName.trim());
                        break;
                    }
                }
            }
            wizard.setVisible(true); // modal: blocks until the user finishes
        };
        if (javax.swing.SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            try {
                javax.swing.SwingUtilities.invokeAndWait(task);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(MariaDBProfileWizard.class)
                        .warn("The MariaDB profile wizard failed", ex);
            }
        }
        return result[0];
    }

    /** The modal owner window for the parent component (walking up past nested dialogs). */
    private static java.awt.Window ownerOf(java.awt.Component parent) {
        if (parent == null) {
            return null;
        }
        java.awt.Window owner = javax.swing.SwingUtilities.windowForComponent(parent);
        while (owner instanceof javax.swing.JDialog) {
            java.awt.Window next = ((javax.swing.JDialog) owner).getOwner();
            if (next == null) {
                break;
            }
            owner = next;
        }
        return owner;
    }
}
