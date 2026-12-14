package application.module.node.gui.wizard;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.node.gui.wizard.steps.DatabaseInstallationStep;
import application.module.node.gui.wizard.steps.MariaDBDatabasesStep;
import application.module.node.gui.wizard.steps.MariaDBInitializationStep;
import application.module.node.gui.wizard.steps.MariaDBProfileNameStep;
import application.module.node.gui.wizard.steps.MariaDBSummaryStep;
import application.module.node.gui.wizard.steps.MariaDBUsersStep;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless state-machine tests for the MariaDB profile wizard controller
 * (the node controller test pattern — fake steps for the navigation logic,
 * real steps + an injectable taken-names source for the name preview).
 */
@DisplayName("MariaDBProfileWizardController")
class MariaDBProfileWizardControllerTest {

    @BeforeAll
    static void registerIconFont() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    /** Minimal fake step for state-machine tests. */
    private static class FakeStep implements WizardStep {
        final String id;
        final String error;
        final boolean skip;
        final WizardContext touched;
        boolean exited;
        boolean entered;

        FakeStep(String id, String error, boolean skip, WizardContext touched) {
            this.id = id;
            this.error = error;
            this.skip = skip;
            this.touched = touched;
        }

        @Override public String getId() { return id; }
        @Override public String getTitle() { return id; }
        @Override public JComponent getPanel() { return null; }
        @Override public String validate(WizardContext context) { return error; }
        @Override public void onExit(WizardContext context) { exited = true; touched.setName("by-" + id); }
        @Override public void onEnter(WizardContext context) { entered = true; }
        @Override public boolean autoSkip(WizardContext context) { return skip; }
    }

    @Test
    @DisplayName("default wizard chain goes from users directly to summary")
    void defaultStepChain() {
        List<WizardStep> steps = MariaDBProfileWizardController.defaultSteps();
        assertEquals(6, steps.size());
        assertEquals("mariadb-profile-name", steps.get(0).getId());
        assertEquals("database-installation", steps.get(1).getId());
        assertEquals("mariadb-initialization", steps.get(2).getId());
        assertEquals("mariadb-databases", steps.get(3).getId());
        assertEquals("mariadb-users", steps.get(4).getId());
        assertEquals("mariadb-summary", steps.get(5).getId());
        assertTrue(steps.get(0) instanceof MariaDBProfileNameStep);
        assertTrue(steps.get(1) instanceof DatabaseInstallationStep);
        assertTrue(steps.get(2) instanceof MariaDBInitializationStep);
        assertTrue(steps.get(3) instanceof MariaDBDatabasesStep);
        assertTrue(steps.get(4) instanceof MariaDBUsersStep);
        assertTrue(steps.get(5) instanceof MariaDBSummaryStep);
    }

    @Test
    @DisplayName("constructor rejects an empty step list")
    void emptyStepsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new MariaDBProfileWizardController(List.of()));
    }

    @Test
    @DisplayName("the context's engine is fixed to MariaDB (the reused server-engine steps see it)")
    void engineFixedToMariaDb() {
        WizardContext ctx = new WizardContext();
        MariaDBProfileWizardController c = new MariaDBProfileWizardController(
                List.of(new FakeStep("x", null, false, ctx)), () -> Set.of());
        assertEquals(DatabaseEngine.MARIADB, c.getContext().getEngine());
    }

    @Test
    @DisplayName("next() blocks when the current step is invalid")
    void nextBlockedByValidation() {
        WizardContext ctx = new WizardContext();
        FakeStep bad = new FakeStep("bad", "invalid!", false, ctx);
        FakeStep ok = new FakeStep("ok", null, false, ctx);
        MariaDBProfileWizardController c =
                new MariaDBProfileWizardController(Arrays.asList(bad, ok), () -> Set.of());
        assertEquals("invalid!", c.next());
        assertTrue(c.isFirstStep());
        assertFalse(bad.exited);
    }

    @Test
    @DisplayName("next() collects state and advances; auto-skip steps are skipped")
    void nextCollectsAndAutoSkips() {
        WizardContext ctx = new WizardContext();
        FakeStep a = new FakeStep("a", null, false, ctx);
        FakeStep skipped = new FakeStep("skipped", null, true, ctx);
        FakeStep b = new FakeStep("b", null, false, ctx);
        MariaDBProfileWizardController c =
                new MariaDBProfileWizardController(Arrays.asList(a, skipped, b), () -> Set.of());
        assertNull(c.next());
        assertEquals("by-a", ctx.getName());
        assertTrue(a.exited);
        assertFalse(skipped.exited);
        assertFalse(skipped.entered);
        assertTrue(b.entered);
        assertEquals("b", c.currentStep().getId());
    }

    @Test
    @DisplayName("back() goes back over the visible sequence and is a no-op on the first step")
    void backNavigation() {
        WizardContext ctx = new WizardContext();
        FakeStep a = new FakeStep("a", null, false, ctx);
        FakeStep b = new FakeStep("b", null, false, ctx);
        FakeStep cc = new FakeStep("c", null, false, ctx);
        MariaDBProfileWizardController c =
                new MariaDBProfileWizardController(Arrays.asList(a, b, cc), () -> Set.of());
        assertNull(c.next());
        assertNull(c.next());
        assertEquals("c", c.currentStep().getId());
        assertNull(c.back());
        assertEquals("b", c.currentStep().getId());
        assertNull(c.back());
        assertEquals("a", c.currentStep().getId());
        assertNull(c.back(), "back on the first step is a no-op");
        assertEquals("a", c.currentStep().getId());
        assertTrue(c.isFirstStep());
    }

    @Test
    @DisplayName("finish() validates + collects the last step")
    void finishValidatesAndCollects() {
        WizardContext ctx = new WizardContext();
        FakeStep a = new FakeStep("a", null, false, ctx);
        FakeStep lastBad = new FakeStep("last", "not yet", false, ctx);
        MariaDBProfileWizardController c =
                new MariaDBProfileWizardController(Arrays.asList(a, lastBad), () -> Set.of());
        assertNull(c.next());
        assertEquals("not yet", c.finish());
        assertFalse(lastBad.exited);
    }

    @Test
    @DisplayName("suggested name: the 'mariadb' base, suffixed when taken (SSOT suffix convention)")
    void suggestedNameUniqueness() {
        WizardContext ctx = new WizardContext();
        MariaDBProfileNameStep name = new MariaDBProfileNameStep();
        MariaDBProfileWizardController c = new MariaDBProfileWizardController(
                Arrays.asList(name, new FakeStep("x", null, false, ctx)),
                () -> new HashSet<>(Set.of("mariadb", "mariadb_01")));
        assertEquals("mariadb_02", c.getContext().getName(),
                "taken 'mariadb' + 'mariadb_01' → the next free suffix");
    }

    @Test
    @DisplayName("a custom name is used as-is (never a suggested fallback)")
    void customNameAsIs() {
        WizardContext ctx = new WizardContext();
        MariaDBProfileNameStep name = new MariaDBProfileNameStep();
        MariaDBProfileWizardController c = new MariaDBProfileWizardController(
                Arrays.asList(name, new FakeStep("x", null, false, ctx)),
                () -> Set.of());
        // select the "Custom name" radio (in the top-anchored content sub-panel)
        javax.swing.JRadioButton custom = findRadioButton(name.getPanel(), "Custom name");
        custom.doClick();
        setTextField(name.getPanel(), "my-db");
        ctx.setCustomName("my-db");
        c.refreshNamePreview(ctx);
        assertEquals("my-db", ctx.getName());
    }

    private static javax.swing.JRadioButton findRadioButton(javax.swing.JComponent root, String text) {
        for (java.awt.Component comp : root.getComponents()) {
            if (comp instanceof javax.swing.JRadioButton r && text.equals(r.getText())) {
                return r;
            }
            if (comp instanceof java.awt.Container container) {
                javax.swing.JRadioButton found = findRadioButton((javax.swing.JComponent) container, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Sets the step's first text field (guarded against the listener loop by the step itself). */
    private static void setTextField(javax.swing.JComponent root, String text) {
        for (java.awt.Component comp : root.getComponents()) {
            if (comp instanceof javax.swing.JTextField field) {
                field.setText(text);
                return;
            }
            if (comp instanceof java.awt.Container container) {
                setTextField((javax.swing.JComponent) container, text);
            }
        }
    }
}

