package application.module.node.gui.wizard;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.steps.PostgresProfileNameStep;
import application.utils.io.PathUtils;
import java.awt.Frame;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * The PostgreSQL profile creation wizard: the shared {@link SetupWizardDialog}
 * shell driven by the {@link PostgresProfileWizardController} state machine.
 * <p>
 * Step chain (SSOT: {@link PostgresProfileWizardController#defaultSteps()}):
 * the profile name (suggested / custom), the database installation (the
 * reusable {@code DatabaseInstallationStep} — the Database module's own
 * installer UI), initialization, the databases (create them + the admin access), the users
 * (the node account + per-database grants), and the read-only summary (which
 * composes the node's JDBC URL + account).
 * </p>
 * <p>
 * <b>Headless core:</b> {@link #validateInput(WizardContext)} +
 * {@link #createProfile(WizardContext)} are the single headless entry points
 * for the file write — they delegate to the server-database profile SSOT
 * ({@link ServerDatabaseProfileWizard#upsertConnection}) so the
 * {@code ./database/PostgreSQL/<name>/profile.json} is written in exactly one
 * place. The GUI only validates and renders.
 * </p>
 */
public class PostgresProfileWizard extends SetupWizardDialog {

    /** The wizard's state machine (same-package access for the GUI regression tests). */
    private final PostgresProfileWizardController controller;

    /**
     * @param parent     parent frame (may be null)
     * @param onFinished called with the created profile name after a successful finish
     *                   (may be null)
     */
    public PostgresProfileWizard(Frame parent, Consumer<String> onFinished) {
        PostgresProfileWizardController navigation = new PostgresProfileWizardController();
        super(parent, "Create PostgreSQL Profile", navigation,
                PostgresProfileWizard::createProfile, onFinished);
        this.controller = navigation;
    }

    // ------------------------------------------------------------------
    // Headless creation core — the GUI validates + renders only
    // ------------------------------------------------------------------

    /**
     * Validates the collected wizard state (name + connection) against the
     * server-database profile SSOT rules
     * ({@link ServerDatabaseProfileWizard#validateInput}).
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
        if (error == null && !"PostgreSQL".equals(ServerDatabaseProfileWizard.engineForUrl(context.getDbJdbcUrl()))) {
            return "The connection must use PostgreSQL.";
        }
        return error;
    }

    /**
     * Creates (or updates) the named PostgreSQL profile — the single
     * file-write entry point, delegated to the selective server-database profile
     * merge ({@link ServerDatabaseProfileWizard#upsertConnection}):
     * {@code ./database/PostgreSQL/<name>/profile.json} in the generic
     * {@code databases} format, discoverable and linkable everywhere.
     *
     * @param context the wizard's shared state (validated caller-side)
     * @return the created profile name
     * @throws IllegalArgumentException when the input fails {@link #validateInput}
     * @throws IllegalStateException    when the profile has not been installed
     */
    static String createProfile(WizardContext context) {
        String error = validateInput(context);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        String name = context.getName().trim();
        Path metadata = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve("PostgreSQL").resolve(name).resolve("profile.json");
        if (!Files.isRegularFile(metadata)) {
            throw new IllegalStateException("PostgreSQL must be installed for profile '" + name + "' before finishing.");
        }
        return ServerDatabaseProfileWizard.upsertConnection(
                "PostgreSQL", name,
                context.getDbJdbcUrl().trim(),
                ServerDatabaseProfileWizard.databaseForUrl(context.getDbJdbcUrl()),
                context.getDbUser() == null ? "" : context.getDbUser().trim(),
                context.getDbPassword() == null ? "" : context.getDbPassword());
    }

    /** The wizard's state machine (same-package access for the GUI regression tests). */
    PostgresProfileWizardController getController() {
        return controller;
    }

    /**
     * Shows the wizard modally, prefilling the profile name with the given
     * suggested name ({@code null}/blank: no prefill), and returns the created
     * profile name (or {@code null} when the user cancelled). Marshals to the
     * event dispatch thread when called from another thread, so hosts may call
     * it from any thread.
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
            PostgresProfileWizard wizard = new PostgresProfileWizard(
                    owner instanceof Frame ? (Frame) owner : null,
                    created -> result[0] = created);
            if (suggestedName != null && !suggestedName.isBlank()) {
                for (WizardStep step : wizard.controller.getSteps()) {
                    if (step instanceof PostgresProfileNameStep nameStep) {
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
                org.slf4j.LoggerFactory.getLogger(PostgresProfileWizard.class)
                        .warn("The PostgreSQL profile wizard failed", ex);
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