package application.module.node.gui.wizard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JPanel;
import java.awt.Component;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * GUI regression tests for the wizard's Back button (follow-up plan §2.2):
 * Back navigation consults the current step's {@link WizardStep#confirmExit}
 * hook — the same guard Next / Finish already use — so a step with pending
 * edits can offer save / discard / cancel before the wizard leaves it. A step
 * whose hook declines keeps the wizard on the step; one that allows proceeds.
 * The default hook allows the exit, so existing steps are unaffected.
 */
@DisplayName("SetupWizardDialog Back button consults confirmExit (§2.2)")
class SetupWizardDialogBackConfirmExitTest {

    private SetupWizardDialog dialog;

    @BeforeAll
    static void registerIconFont() {
        jiconfont.swing.IconFontSwing.register(
                jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @AfterEach
    void cleanup() {
        if (dialog != null) {
            dialog.dispose();
            dialog = null;
        }
    }

    @Test
    @DisplayName("Back is blocked when the current step's confirmExit declines")
    void backIsBlockedWhenConfirmExitDeclines() {
        WizardStep pending = mock(WizardStep.class);
        when(pending.getPanel()).thenReturn(new JPanel());
        when(pending.getTitle()).thenReturn("Pending");
        when(pending.confirmExit(any(), any())).thenReturn(false);

        WizardNavigation nav = mockNavigation(pending);
        dialog = new SetupWizardDialog(null, "Test", nav, ctx -> "done", null) {};
        back().doClick();
        verify(nav, never()).back();
    }

    @Test
    @DisplayName("Back proceeds when the current step's confirmExit allows")
    void backProceedsWhenConfirmExitAllows() {
        WizardStep clean = mock(WizardStep.class);
        when(clean.getPanel()).thenReturn(new JPanel());
        when(clean.getTitle()).thenReturn("Clean");
        when(clean.confirmExit(any(), any())).thenReturn(true);

        WizardNavigation nav = mockNavigation(clean);
        dialog = new SetupWizardDialog(null, "Test", nav, ctx -> "done", null) {};
        back().doClick();
        verify(nav, times(1)).back();
    }

    private static WizardNavigation mockNavigation(WizardStep step) {
        WizardNavigation nav = mock(WizardNavigation.class);
        when(nav.getSteps()).thenReturn(List.of(step));
        when(nav.currentStep()).thenReturn(step);
        when(nav.isFirstStep()).thenReturn(false);
        when(nav.isLastStep()).thenReturn(false);
        when(nav.getVisibleStepCount()).thenReturn(2);
        when(nav.getCurrentVisibleIndex()).thenReturn(1);
        when(nav.getContext()).thenReturn(new WizardContext());
        return nav;
    }

    private JButton back() {
        JButton b = findButton(dialog, "Back");
        assertNotNull(b, "Back button not found in the dialog");
        return b;
    }

    private static JButton findButton(java.awt.Container root, String text) {
        for (Component c : root.getComponents()) {
            if (c instanceof JButton b && text.equals(b.getText())) {
                return b;
            }
            if (c instanceof java.awt.Container container) {
                JButton found = findButton(container, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}