package application.module.node.gui.wizard;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.steps.DatabaseInstallationStep;
import application.module.node.gui.wizard.steps.PostgresDatabasesStep;
import application.module.node.gui.wizard.steps.PostgresInitializationStep;
import application.module.node.gui.wizard.steps.PostgresProfileNameStep;
import application.module.node.gui.wizard.steps.PostgresSummaryStep;
import application.module.node.gui.wizard.steps.PostgresUsersStep;
import application.module.node.profile.ProfileNameSuggester;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * State machine of the PostgreSQL profile wizard — the headless mirror of the
 * MariaDB {@link MariaDBProfileWizardController}.
 * <p>
 * Headless-safe: pure navigation + validation orchestration, no dialog logic.
 * {@link #next()} validates the current step, collects its state into the
 * shared {@link WizardContext}, then advances (auto-skipping steps whose
 * {@code autoSkip} matches the context). {@link #back()} goes back over the
 * visible sequence without collecting. {@link #finish()} validates + collects
 * the last step, leaving the context ready for the create action.
 * </p>
 * <p>
 * The engine is fixed to PostgreSQL for the whole session. The step list and
 * the "taken names" source are injectable so unit tests can drive the state
 * machine with fake steps or sandbox-bound real steps.
 * </p>
 */
public class PostgresProfileWizardController implements WizardNavigation {

    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresProfileWizardController.class);

    private final List<WizardStep> steps;
    private final WizardContext context = new WizardContext();
    private final List<Consumer<WizardContext>> changeListeners = new ArrayList<>();
    private final Supplier<Set<String>> takenNames;
    private int currentIndex = 0;

    /** The canonical wizard chain from profile name through summary. */
    public PostgresProfileWizardController() {
        this(defaultSteps());
    }

    /** @param steps ordered step list (must not be empty). */
    public PostgresProfileWizardController(List<WizardStep> steps) {
        this(steps, PostgresProfileWizardController::repositoryTakenNames);
    }

    /**
     * @param steps      ordered step list (must not be empty)
     * @param takenNames source of the existing PostgreSQL profile names for the
     *                   suggested-name resolution (null → the repository
     *                   discovery, the production SSOT)
     */
    public PostgresProfileWizardController(List<WizardStep> steps, Supplier<Set<String>> takenNames) {
        if (steps == null || steps.isEmpty()) {
            throw new IllegalArgumentException("Wizard steps must not be null/empty");
        }
        // The engine is FIXED for this wizard — prepare the context BEFORE the
        // steps bind to it.
        this.context.setEngine(DatabaseEngine.POSTGRESQL);
        this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
        this.takenNames = takenNames != null ? takenNames : PostgresProfileWizardController::repositoryTakenNames;
        refreshNamePreview(context);
        for (WizardStep step : this.steps) {
            step.bindContext(context);
            step.addChangeListener(this::fireChangeListeners);
        }
    }

    /** The default step chain (SSOT of the wizard flow). */
    public static List<WizardStep> defaultSteps() {
        DatabaseInstallationStep installation = new DatabaseInstallationStep(false);
        return Arrays.asList(
                new PostgresProfileNameStep(),
                // Download & install is this step's purpose (no "Skip" option).
                installation,
                new PostgresInitializationStep(),
                // Create the databases (admin test + provisioning).
                new PostgresDatabasesStep(),
                // Create the users + per-database grants (the node account is
                // the first row, ALL on the node database).
                new PostgresUsersStep(),
                new PostgresSummaryStep());
    }

    /** The production "taken names" source (SSOT: the database-module discovery). */
    private static Set<String> repositoryTakenNames() {
        return new HashSet<>(
                DatabaseConfigurationUtils.getProfileNames(null, DatabaseEngine.POSTGRESQL.toString()));
    }

    @Override
    public WizardContext getContext() {
        return context;
    }

    @Override
    public List<WizardStep> getSteps() {
        return steps;
    }

    @Override
    public WizardStep currentStep() {
        return steps.get(currentIndex);
    }

    /** @return the 0-based index of the current step within the full chain. */
    public int getCurrentIndex() {
        return currentIndex;
    }

    @Override
    public boolean isFirstStep() {
        return currentIndex == 0;
    }

    @Override
    public boolean isLastStep() {
        List<WizardStep> visible = effectiveSteps();
        return visible.get(visible.size() - 1) == currentStep();
    }

    /**
     * The steps actually visible for the current context: steps whose
     * {@link WizardStep#autoSkip(WizardContext)} matches the context are
     * filtered out. The first step is always kept (the navigation anchor).
     */
    public List<WizardStep> effectiveSteps() {
        List<WizardStep> visible = new ArrayList<>();
        for (WizardStep step : steps) {
            if (visible.isEmpty() || !step.autoSkip(context)) {
                visible.add(step);
            }
        }
        return visible;
    }

    @Override
    public int getVisibleStepCount() {
        return effectiveSteps().size();
    }

    @Override
    public int getCurrentVisibleIndex() {
        List<WizardStep> visible = effectiveSteps();
        for (int i = 0; i < visible.size(); i++) {
            if (visible.get(i) == currentStep()) {
                return i + 1;
            }
        }
        return getCurrentIndex() + 1; // defensive fallback; the current step is always visible
    }

    @Override
    public void addChangeListener(Consumer<WizardContext> listener) {
        changeListeners.add(listener);
    }

    private void fireChangeListeners(WizardContext changed) {
        refreshNamePreview(changed);
        for (Consumer<WizardContext> listener : changeListeners) {
            listener.accept(changed);
        }
    }

    /**
     * Re-resolves the context's profile name: a custom name (step 1) is used
     * as-is; otherwise the initial suggestion is retained for the session.
     */
    void refreshNamePreview(WizardContext ctx) {
        if (ctx.getCustomName() != null) {
            ctx.setName(ctx.getCustomName().trim());
            return;
        }
        if (ctx.getName() != null && !ctx.getName().isBlank()) {
            return;
        }
        try {
            Set<String> taken = new HashSet<>(takenNames.get());
            ctx.setName(ProfileNameSuggester.nextAvailableName(
                    PostgresProfileNameStep.SUGGESTED_NAME_BASE, taken));
        } catch (RuntimeException e) {
            LOGGER.warn("Could not refresh the suggested profile name", e);
        }
    }

    @Override
    public String next() {
        if (isLastStep()) {
            return null; // nothing to advance to — the dialog completes via finish()
        }
        String error = currentStep().validate(context);
        if (error != null) {
            return error;
        }
        currentStep().onExit(context);
        refreshNamePreview(context);
        while (currentIndex < steps.size() - 1) {
            currentIndex++;
            if (currentStep().autoSkip(context)) {
                continue;
            }
            currentStep().onEnter(context);
            break;
        }
        return null;
    }

    @Override
    public String back() {
        while (currentIndex > 0) {
            currentIndex--;
            if (!currentStep().autoSkip(context)) {
                currentStep().onEnter(context);
                break;
            }
        }
        return null;
    }

    @Override
    public String finish() {
        String error = currentStep().validate(context);
        if (error != null) {
            return error;
        }
        currentStep().onExit(context);
        refreshNamePreview(context);
        return null;
    }
}