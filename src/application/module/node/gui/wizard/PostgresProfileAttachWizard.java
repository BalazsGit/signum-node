package application.module.node.gui.wizard;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.steps.MariaDBProfileChoiceStep;
import application.module.node.gui.wizard.steps.PostgresAttachSummaryStep;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Frame;
import java.awt.Window;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** PostgreSQL profile creation or attachment, using the shared wizard shell. */
public class PostgresProfileAttachWizard extends SetupWizardDialog {
    public record Selection(String profileName, String url, String username) { }

    private final PostgresProfileWizardController controller;

    public PostgresProfileAttachWizard(Frame parent, Consumer<Selection> onFinished) {
        PostgresProfileWizardController navigation = new PostgresProfileWizardController(attachSteps());
        super(parent, "PostgreSQL Profile", navigation, PostgresProfileAttachWizard::finish, name -> {
            if (onFinished != null) {
                WizardContext state = navigation.getContext();
                onFinished.accept(new Selection(name, state.getDbJdbcUrl(), state.getDbUser()));
            }
        });
        controller = navigation;
    }

    static List<WizardStep> attachSteps() {
        List<WizardStep> steps = new ArrayList<>(PostgresProfileWizardController.defaultSteps());
        steps.set(0, new MariaDBProfileChoiceStep("PostgreSQL"));
        steps.add(new PostgresAttachSummaryStep());
        return steps;
    }

    static String finish(WizardContext context) {
        String error = PostgresProfileWizard.validateInput(context);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        if (!context.isAttachToExistingProfile()) {
            return PostgresProfileWizard.createProfile(context);
        }
        var profile = DatabaseConfigurationUtils.loadProfile(null, "PostgreSQL", context.getName());
        boolean found = profile != null && profile.databases.stream().anyMatch(database ->
                Objects.equals(database.url, context.getDbJdbcUrl()) && database.users.stream().anyMatch(user ->
                        Objects.equals(user.username, context.getDbUser())
                                && Objects.equals(user.password == null ? "" : user.password,
                                        context.getDbPassword() == null ? "" : context.getDbPassword())));
        if (!found) {
            throw new IllegalStateException("The selected connection is no longer available. Reopen the wizard.");
        }
        return context.getName();
    }

    public static Selection show(Component parent, String suggestedName) {
        Window owner = parent == null ? null : SwingUtilities.windowForComponent(parent);
        while (owner instanceof javax.swing.JDialog && owner.getOwner() != null) {
            owner = owner.getOwner();
        }
        Window finalOwner = owner;
        Selection[] result = new Selection[1];
        Runnable task = () -> {
            PostgresProfileAttachWizard wizard = new PostgresProfileAttachWizard(
                    finalOwner instanceof Frame ? (Frame) finalOwner : null, selected -> result[0] = selected);
            if (suggestedName != null && !suggestedName.isBlank()) {
                ((MariaDBProfileChoiceStep) wizard.controller.getSteps().get(0)).prefill(suggestedName.trim());
            }
            wizard.setVisible(true);
        };
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            try {
                SwingUtilities.invokeAndWait(task);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("The PostgreSQL profile wizard was interrupted.", ex);
            } catch (InvocationTargetException ex) {
                throw new IllegalStateException("The PostgreSQL profile wizard failed.", ex.getCause());
            }
        }
        return result[0];
    }
}
