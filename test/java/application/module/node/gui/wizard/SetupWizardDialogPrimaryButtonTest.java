package application.module.node.gui.wizard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The wizard's primary-button gating: when the current step declares a
 * step-specific primary action ("Download &amp; Install"), the button stays
 * disabled until the step reports the action as actionable, and the
 * change-listener refresh (the panel's state-callback path) re-enables it.
 */
@DisplayName("SetupWizardDialog primary button gating")
class SetupWizardDialogPrimaryButtonTest {

    private SetupWizardDialog dialog;

    @BeforeAll
    static void registerIconFont() {
        // The application registers the icon font at startup (AppearanceModule#init);
        // do the same here so the dialog's header icon resolves.
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @AfterEach
    void cleanup() {
        if (dialog != null) {
            dialog.dispose();
            dialog = null;
        }
    }

    @Test
    @DisplayName("a gated 'Download & Install' stays disabled until the step reports readiness")
    void gatedPrimaryButtonStaysDisabledUntilActionable() {
        GatedStep step = new GatedStep(true);
        SingleStepNavigation navigation = new SingleStepNavigation(step);
        dialog = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);

        JButton primary = findButton("Download & Install");
        assertFalse(primary.isEnabled(),
                "while the step's action is not yet actionable the button must be disabled");
        primary.doClick();
        assertEquals(0, navigation.nextCount,
                "a disabled primary button must not navigate");

        // The step reports readiness → the change-listener refresh re-evaluates
        // (the same path the panel's state callback flows through).
        step.actionable = true;
        refresh(navigation);
        assertTrue(primary.isEnabled(), "a ready step must re-enable the primary button");
        primary.doClick();
        assertEquals(1, navigation.nextCount, "a ready primary button must navigate");
    }

    @Test
    @DisplayName("a step without a custom action keeps the default button enabled regardless of readiness")
    void defaultPrimaryButtonStaysEnabledRegardlessOfReadiness() {
        GatedStep step = new GatedStep(false);
        SingleStepNavigation navigation = new SingleStepNavigation(step);
        dialog = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);

        JButton next = findButton("Next");
        assertTrue(next.isEnabled(), "normal navigation is always available");
    }

    // ── helpers ────────────────────────────────────────────────────────

    /** Invokes the dialog's registered navigation change listener (the refresh path). */
    private static void refresh(SingleStepNavigation navigation) {
        for (Consumer<WizardContext> listener : navigation.listeners) {
            listener.accept(navigation.context);
        }
    }

    private JButton findButton(String text) {
        List<Component> out = new ArrayList<>();
        collectChildren(dialog, out);
        for (Component c : out) {
            if (c instanceof JButton b && text.equals(b.getText())) {
                return b;
            }
        }
        throw new IllegalStateException("button not found: " + text);
    }

    private static void collectChildren(Container root, List<Component> out) {
        for (Component c : root.getComponents()) {
            if (c instanceof Container container) {
                out.add(container);
                collectChildren(container, out);
            }
        }
    }

    // ── fakes ──────────────────────────────────────────────────────────

    /** A step with a controllable "Download &amp; Install" primary action. */
    private static final class GatedStep implements WizardStep {
        private final boolean customLabel;
        private volatile boolean actionable;
        private final JComponent panel = new JPanel();

        private GatedStep(boolean customLabel) {
            this.customLabel = customLabel;
        }

        @Override
        public String getId() {
            return "gated";
        }

        @Override
        public String getTitle() {
            return "Gated step";
        }

        @Override
        public JComponent getPanel() {
            return panel;
        }

        @Override
        public String validate(WizardContext context) {
            return null;
        }

        @Override
        public String getPrimaryButtonLabel(WizardContext context) {
            return customLabel ? "Download & Install" : null;
        }

        @Override
        public boolean isPrimaryActionEnabled(WizardContext context) {
            return actionable;
        }

        @Override
        public boolean performPrimaryAction(java.awt.Window parent, WizardContext context) {
            // false → the dialog falls through to the normal navigation (the test
            // then observes the navigation advance, proving the click got through).
            return false;
        }
    }

    /** A minimal single-step navigation host capturing the dialog's change listener. */
    private static final class SingleStepNavigation implements WizardNavigation {
        final WizardContext context = new WizardContext();
        final List<Consumer<WizardContext>> listeners = new ArrayList<>();
        final WizardStep step;
        int nextCount = 0;

        private SingleStepNavigation(WizardStep step) {
            this.step = step;
        }

        @Override
        public List<WizardStep> getSteps() {
            return List.of(step);
        }

        @Override
        public WizardStep currentStep() {
            return step;
        }

        @Override
        public boolean isFirstStep() {
            return false;
        }

        @Override
        public boolean isLastStep() {
            return false;
        }

        @Override
        public String next() {
            nextCount++;
            return null;
        }

        @Override
        public String back() {
            return null;
        }

        @Override
        public String finish() {
            return null;
        }

        @Override
        public int getCurrentVisibleIndex() {
            return 1;
        }

        @Override
        public int getVisibleStepCount() {
            return 1;
        }

        @Override
        public WizardContext getContext() {
            return context;
        }

        @Override
        public void addChangeListener(Consumer<WizardContext> listener) {
            if (listener != null) {
                listeners.add(listener);
            }
        }
    }
}