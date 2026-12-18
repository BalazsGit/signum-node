package application.module.node.gui.wizard;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.node.gui.wizard.steps.DatabaseInstallationStep;
import application.module.node.gui.wizard.steps.PostgresDatabasesStep;
import application.module.node.gui.wizard.steps.PostgresInitializationStep;
import application.module.node.gui.wizard.steps.PostgresProfileNameStep;
import application.module.node.gui.wizard.steps.PostgresSummaryStep;
import application.module.node.gui.wizard.steps.PostgresUsersStep;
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
 * Headless state-machine tests for the PostgreSQL profile wizard controller
 * (the node controller test pattern — fake steps for the navigation logic,
 * real steps + an injectable taken-names source for the name preview).
 */
@DisplayName("PostgresProfileWizardController")
class PostgresProfileWizardControllerTest {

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
    @DisplayName("default wizard chain: name → install → initialize → databases → users → summary")
    void defaultStepChain() {
        List<WizardStep> steps = PostgresProfileWizardController.defaultSteps();
        assertEquals(6, steps.size());
        assertEquals("postgresql-profile-name", steps.get(0).getId());
        assertEquals("database-installation", steps.get(1).getId());
        assertEquals("postgresql-initialization", steps.get(2).getId());
        assertEquals("postgresql-databases", steps.get(3).getId());
        assertEquals("postgresql-users", steps.get(4).getId());
        assertEquals("postgresql-summary", steps.get(5).getId());
        assertTrue(steps.get(0) instanceof PostgresProfileNameStep);
        assertTrue(steps.get(1) instanceof DatabaseInstallationStep);
        assertTrue(steps.get(2) instanceof PostgresInitializationStep);
        assertTrue(steps.get(3) instanceof PostgresDatabasesStep);
        assertTrue(steps.get(4) instanceof PostgresUsersStep);
        assertTrue(steps.get(5) instanceof PostgresSummaryStep);
    }

    @Test
    @DisplayName("constructor rejects an empty step list")
    void emptyStepsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new PostgresProfileWizardController(List.of()));
    }

    @Test
    @DisplayName("the context's engine is fixed to PostgreSQL (the reused server-engine steps see it)")
    void engineFixedToPostgres() {
        WizardContext ctx = new WizardContext();
        PostgresProfileWizardController c = new PostgresProfileWizardController(
                List.of(new FakeStep("x", null, false, ctx)), () -> Set.of());
        assertEquals(DatabaseEngine.POSTGRESQL, c.getContext().getEngine());
    }

    @Test
    @DisplayName("next() blocks when the current step is invalid")
    void nextBlockedByValidation() {
        WizardContext ctx = new WizardContext();
        FakeStep bad = new FakeStep("bad", "invalid!", false, ctx);
        FakeStep ok = new FakeStep("ok", null, false, ctx);
        PostgresProfileWizardController c =
                new PostgresProfileWizardController(Arrays.asList(bad, ok), () -> Set.of());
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
        PostgresProfileWizardController c =
                new PostgresProfileWizardController(Arrays.asList(a, skipped, b), () -> Set.of());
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
        PostgresProfileWizardController c =
                new PostgresProfileWizardController(Arrays.asList(a, b, cc), () -> Set.of());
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
        PostgresProfileWizardController c =
                new PostgresProfileWizardController(Arrays.asList(a, lastBad), () -> Set.of());
        assertNull(c.next());
        assertEquals("not yet", c.finish());
        assertFalse(lastBad.exited);
    }

    @Test
    @DisplayName("suggested name: the 'postgresql' base, suffixed when taken (SSOT suffix convention)")
    void suggestedNameUniqueness() {
        WizardContext ctx = new WizardContext();
        PostgresProfileNameStep name = new PostgresProfileNameStep();
        PostgresProfileWizardController c = new PostgresProfileWizardController(
                Arrays.asList(name, new FakeStep("x", null, false, ctx)),
                () -> new HashSet<>(Set.of("postgresql", "postgresql_01")));
        assertEquals("postgresql_02", c.getContext().getName(),
                "taken 'postgresql' + 'postgresql_01' → the next free suffix");
    }

    @Test
    @DisplayName("a custom name is used as-is (never a suggested fallback)")
    void customNameAsIs() {
        WizardContext ctx = new WizardContext();
        PostgresProfileNameStep name = new PostgresProfileNameStep();
        PostgresProfileWizardController c = new PostgresProfileWizardController(
                Arrays.asList(name, new FakeStep("x", null, false, ctx)),
                () -> Set.of());
        ctx.setCustomName("my-pg-db");
        c.refreshNamePreview(ctx);
        assertEquals("my-pg-db", ctx.getName());
    }
}