package application.module.node.gui.wizard;

import java.util.List;
import java.util.function.Consumer;

/**
 * The navigation surface a wizard dialog needs from its state machine.
 * <p>
 * Shared by the node setup wizard ({@link NodeSetupWizardController}) and the
 * MariaDB profile wizard ({@code MariaDBProfileWizardController}) so the common
 * {@link SetupWizardDialog} shell can drive either without knowing which one
 * it is (redesign plan D1 — the shell is extracted, the controllers stay
 * wizard-specific).
 * </p>
 */
public interface WizardNavigation {

    /** The full ordered step chain (auto-skip filtering is the navigation's job). */
    List<WizardStep> getSteps();

    /** The step currently shown (always a visible step). */
    WizardStep currentStep();

    /** @return {@code true} when the current step is the first of the chain. */
    boolean isFirstStep();

    /** @return {@code true} when the current step is the last <i>visible</i> step. */
    boolean isLastStep();

    /**
     * Validates the current step, collects its state into the shared context
     * and advances (auto-skipping steps that match the context).
     *
     * @return the error message when the current step is invalid (no advance),
     *         otherwise {@code null}
     */
    String next();

    /**
     * Goes back over the visible steps of the current context (no validation,
     * no state collection — the step re-collects when leaving again).
     *
     * @return always {@code null} (back navigation is never blocked)
     */
    String back();

    /**
     * Validates + collects the last step, completing the wizard state.
     *
     * @return the error message when invalid, otherwise {@code null}
     *         (the context is complete and ready for the create action)
     */
    String finish();

    /** @return the 1-based position of the current step within the visible sequence. */
    int getCurrentVisibleIndex();

    /** @return how many steps the user walks through for the current context. */
    int getVisibleStepCount();

    /** The shared mutable state carried across the steps. */
    WizardContext getContext();

    /**
     * Registers a callback fired when a live context change of a step may have
     * altered the visible step sequence (the "Step X of Y" indicator and the
     * title bar refresh without disturbing focus).
     *
     * @param listener notified with the (mutated) context (may be null)
     */
    void addChangeListener(Consumer<WizardContext> listener);
}
