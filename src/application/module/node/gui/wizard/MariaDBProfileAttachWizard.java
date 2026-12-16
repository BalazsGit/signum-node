package application.module.node.gui.wizard;

import application.module.node.gui.wizard.steps.MariaDBProfileChoiceStep;
import java.awt.Frame;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The MariaDB profile-attach wizard (follow-up plan §2): the SAME six-step
 * installation flow as {@link MariaDBProfileWizard} (same shell, same
 * appearance) whose FIRST step is the
 * {@link MariaDBProfileChoiceStep} — an editable combo that accepts either
 * a NEW profile name (the original creation flow, unchanged) or an EXISTING
 * MariaDB profile (the attach session).
 * <p>
 * Finish semantics (the single headless entry point {@link #finish}):
 * <ul>
 * <li><b>new profile</b> — delegates to the original
 *     {@link MariaDBProfileWizard#createProfile} (its installation gate and
 *     fresh write apply exactly as before);</li>
 * <li><b>existing profile</b> — the selective merge
 *     ({@link ServerDatabaseProfileWizard#upsertConnection}): only the
 *     chosen database entry + account are upserted into the profile's
 *     existing metadata; every other record (databases, users, passwords,
 *     unknown fields) is preserved. No installation gate applies — the
 *     profile already exists.</li>
 * </ul>
 *
 * <p>The original wizard and its callers are untouched: this class composes
 * fresh step instances and never reparents or mutates them.
 *
 * @see MariaDBProfileWizard
 * @see MariaDBProfileChoiceStep
 */
public class MariaDBProfileAttachWizard extends SetupWizardDialog {

    /** The wizard's state machine (same-package access for the GUI regression tests). */
    private final MariaDBProfileWizardController controller;

    /**
     * @param parent     the parent frame (may be {@code null})
     * @param onFinished called with the finished profile name after a
     *                   successful finish (may be {@code null})
     */
    public MariaDBProfileAttachWizard(Frame parent, Consumer<String> onFinished) {
        MariaDBProfileWizardController navigation = attachNavigation();
        super(parent, "MariaDB Profile", navigation,
                MariaDBProfileAttachWizard::finish, onFinished);
        this.controller = navigation;
    }

    /**
     * The attach wizard's step chain: the profile-choice step in place of
     * the creation wizard's name step, then the identical remaining steps
     * (installation, initialization, databases, users, summary).
     */
    static List<WizardStep> attachSteps() {
        List<WizardStep> base = MariaDBProfileWizardController.defaultSteps();
        List<WizardStep> steps = new ArrayList<>(base);
        steps.set(0, new MariaDBProfileChoiceStep());
        return steps;
    }

    /** The attach wizard's navigation (fresh controller over the attach chain). */
    static MariaDBProfileWizardController attachNavigation() {
        return new MariaDBProfileWizardController(attachSteps());
    }

    /** The wizard's state machine (same-package access for the GUI regression tests). */
    MariaDBProfileWizardController getController() {
        return controller;
    }

    /**
     * The finish action (SSOT): attach sessions run the selective merge,
     * new-profile sessions run the original creation flow.
     *
     * @param context the wizard's shared state (validated below)
     * @return the finished profile name
     * @throws IllegalArgumentException when the state is missing or the
     *         connection input is incomplete
     */
    static String finish(WizardContext context) {
        if (context == null) {
            throw new IllegalArgumentException("The wizard state is missing.");
        }
        if (context.isAttachToExistingProfile()) {
            return attachConnection(context);
        }
        return MariaDBProfileWizard.createProfile(context);
    }

    /**
     * The attach finish: merges the collected connection + account into the
     * selected existing profile (selective upsert — other records preserved).
     */
    static String attachConnection(WizardContext context) {
        String name = context.getName() == null ? "" : context.getName().trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Profile name is missing.");
        }
        String url = context.getDbJdbcUrl() == null ? "" : context.getDbJdbcUrl().trim();
        if (url.isEmpty()) {
            throw new IllegalArgumentException(
                    "The database connection is missing — select the database and user first.");
        }
        String database = notBlank(context.getPrimaryDatabase())
                .isEmpty()
                ? notBlank(context.getDbName())
                : notBlank(context.getPrimaryDatabase());
        String user = notBlank(context.getPrimaryUser())
                .isEmpty()
                ? notBlank(context.getDbUser())
                : notBlank(context.getPrimaryUser());
        if (user.isEmpty()) {
            throw new IllegalArgumentException(
                    "The database user is missing — select the user first.");
        }
        return ServerDatabaseProfileWizard.upsertConnection(
                "MariaDB", name, url, database, user,
                context.getDbPassword() == null ? "" : context.getDbPassword());
    }

    private static String notBlank(String value) {
        return value == null || value.isBlank() ? "" : value.trim();
    }

    /**
     * Shows the attach wizard modally and returns the finished profile name
     * (or {@code null} when the user cancelled). Marshals to the event
     * dispatch thread when called from another thread, so hosts may call it
     * from any thread.
     *
     * @param parent the parent component (may be {@code null} for a
     *               root-level dialog)
     * @return the finished profile name, or {@code null} when cancelled
     */
    public static String show(java.awt.Component parent) {
        return show(parent, null);
    }

    /**
     * Shows the attach wizard modally, prefilling the first step's choice
     * with the suggested profile name ({@code null}/blank: no prefill), and
     * returns the finished profile name (or {@code null} when the user
     * cancelled). Marshals to the event dispatch thread when called from
     * another thread, so hosts may call it from any thread.
     *
     * @param parent        the parent component (may be {@code null} for a
     *                      root-level dialog)
     * @param suggestedName the profile name to prefill, or {@code null}
     * @return the finished profile name, or {@code null} when cancelled
     */
    public static String show(java.awt.Component parent, String suggestedName) {
        java.awt.Window owner = ownerOf(parent);
        final String[] result = new String[1];
        Runnable task = () -> {
            MariaDBProfileAttachWizard wizard = new MariaDBProfileAttachWizard(
                    owner instanceof Frame ? (Frame) owner : null,
                    finished -> result[0] = finished);
            if (suggestedName != null && !suggestedName.isBlank()) {
                prefillChoice(wizard, suggestedName.trim());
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
                org.slf4j.LoggerFactory.getLogger(MariaDBProfileAttachWizard.class)
                        .warn("The MariaDB profile attach wizard failed", ex);
            }
        }
        return result[0];
    }

    /**
     * Prefills the first step (the profile choice) with the given name.
     * Package access for the GUI regression tests.
     *
     * @param wizard the attach wizard (must not be null)
     * @param name   the profile name to prefill (non-null, non-blank)
     */
    static void prefillChoice(MariaDBProfileAttachWizard wizard, String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("The prefilled name must not be blank");
        }
        for (WizardStep step : wizard.controller.getSteps()) {
            if (step instanceof application.module.node.gui.wizard.steps.MariaDBProfileChoiceStep choice) {
                choice.prefill(name);
                break;
            }
        }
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