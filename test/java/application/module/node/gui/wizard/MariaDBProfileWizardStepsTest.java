package application.module.node.gui.wizard;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.node.gui.configuration.JdbcConfigurationPanel;
import application.module.node.gui.wizard.steps.DatabaseInstallationStep;
import application.module.node.gui.wizard.steps.MariaDBConnectionStep;
import application.module.node.gui.wizard.steps.MariaDBProfileNameStep;
import application.module.node.gui.wizard.steps.MariaDBSummaryStep;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Step-level tests for the MariaDB profile wizard's new steps
 * (the {@code DatabaseStepsTest} pattern) + a full real-step controller
 * walk (name → installation → connection → summary → finish).
 */
@DisplayName("MariaDBProfileWizard steps")
class MariaDBProfileWizardStepsTest {

    @BeforeAll
    static void registerIconFont() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    @DisplayName("name step: the suggested name is the 'mariadb' base (free) and suffixed when taken")
    void nameStepSuggestion() {
        MariaDBProfileNameStep free = new MariaDBProfileNameStep(() -> Set.of());
        assertEquals("mariadb", free.resolveSuggested(new WizardContext()));

        MariaDBProfileNameStep taken = new MariaDBProfileNameStep(
                () -> new HashSet<>(Set.of("mariadb", "mariadb_01")));
        assertEquals("mariadb_02", taken.resolveSuggested(new WizardContext()));
    }

    @Test
    @DisplayName("name step: an invalid custom name is rejected, a valid one passes")
    void nameStepValidation() {
        MariaDBProfileNameStep step = new MariaDBProfileNameStep(() -> Set.of("exists"));
        WizardContext ctx = new WizardContext();
        // suggested mode: the name is 'mariadb' (free) → valid
        assertNull(step.validate(ctx), "the suggested name must be valid");
        // switch to custom mode and type a TAKEN name → rejected
        selectCustom(step);
        setTextField(step, "exists");
        assertNotNull(step.validate(ctx), "a taken name must be rejected");
        // a valid free name passes
        setTextField(step, "my-db");
        assertNull(step.validate(ctx), "a valid free name must pass");
        // an invalid (digit-start) name is rejected by the SSOT format rule
        setTextField(step, "1bad");
        assertNotNull(step.validate(ctx), "an invalid name must be rejected");
    }

    private static void selectCustom(MariaDBProfileNameStep step) {
        for (java.awt.Component comp : step.getPanel().getComponents()) {
            if (comp instanceof java.awt.Container container) {
                for (java.awt.Component inner : container.getComponents()) {
                    if (inner instanceof javax.swing.JRadioButton r && "Custom name".equals(r.getText())) {
                        r.doClick();
                        return;
                    }
                }
            }
        }
        throw new IllegalStateException("the 'Custom name' radio must exist");
    }

    private static void setTextField(MariaDBProfileNameStep step, String text) {
        for (java.awt.Component comp : step.getPanel().getComponents()) {
            if (comp instanceof javax.swing.JTextField field) {
                field.setText(text);
                return;
            }
            if (comp instanceof java.awt.Container container) {
                for (java.awt.Component inner : container.getComponents()) {
                    if (inner instanceof javax.swing.JTextField field) {
                        field.setText(text);
                        return;
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("connection step: defaults are the MariaDB server defaults (manual mode, engine locked)")
    void connectionStepDefaults() {
        MariaDBConnectionStep step = new MariaDBConnectionStep();
        JdbcConfigurationPanel panel = step.getJdbcPanel();
        String url = panel.getJdbcUrl();
        assertTrue(url.startsWith("jdbc:mariadb://"), "the URL must be a MariaDB URL: " + url);
        assertEquals("signum", panel.getUsername());
        assertEquals("", panel.getPassword());
        // the engine combo is locked (the profile engine is fixed by this wizard)
        JComponent combo = panel.getEngineComboComponent();
        if (combo instanceof JComboBox<?> box) {
            assertFalse(box.isEnabled(), "the engine combo must be locked");
        }
        // the default setup validates (the name is supplied separately by the name step)
        WizardContext ctx = new WizardContext();
        ctx.setName("wiz");
        assertNull(step.validate(ctx), "the default connection must be valid");
    }

    @Test
    @DisplayName("connection step: onExit collects url + user + password into the context")
    void connectionStepCollects() {
        MariaDBConnectionStep step = new MariaDBConnectionStep();
        WizardContext ctx = new WizardContext();
        step.onExit(ctx);
        assertNotNull(ctx.getDbJdbcUrl(), "the composed URL must be collected");
        assertTrue(ctx.getDbJdbcUrl().startsWith("jdbc:mariadb://"));
        assertEquals("signum", ctx.getDbUser());
        assertEquals("", ctx.getDbPassword());
    }

    @Test
    @DisplayName("summary step: renders the final context; validate catches a missing connection")
    void summaryStepRenders() {
        MariaDBSummaryStep step = new MariaDBSummaryStep();
        WizardContext incomplete = new WizardContext();
        incomplete.setName("alpha");
        assertNotNull(step.validate(incomplete), "a missing connection must be caught");

        WizardContext complete = new WizardContext();
        complete.setName("alpha");
        complete.setDbJdbcUrl("jdbc:mariadb://localhost:3306/signum");
        complete.setDbUser("signum");
        step.onEnter(complete);
        assertNull(step.validate(complete), "a complete context must pass");
    }

    @Test
    @DisplayName("full real-step walk: name → installation (skip) → connection → summary → finish")
    void fullWalkWithRealSteps() {
        // The installation step reports "already installed" → its Skip
        // pre-selects (headless-safe: no real installer UI is built).
        DatabaseInstallationStep installation =
                new DatabaseInstallationStep(engine -> null, engine -> true);
        MariaDBProfileWizardController c = new MariaDBProfileWizardController(
                java.util.Arrays.asList(
                        new MariaDBProfileNameStep(() -> Set.of()),
                        installation,
                        new MariaDBConnectionStep(),
                        new MariaDBSummaryStep()),
                () -> Set.of());
        WizardContext ctx = c.getContext();

        assertEquals("mariadb", ctx.getName(), "the suggested name must be live from the start");
        assertEquals("mariadb-profile-name", c.currentStep().getId());

        assertNull(c.next(), "name step → installation");
        assertEquals("database-installation", c.currentStep().getId());

        assertNull(c.next(), "installation (skipped) → connection");
        assertEquals("mariadb-connection", c.currentStep().getId());

        assertNull(c.next(), "connection → summary");
        assertEquals("mariadb-summary", c.currentStep().getId());
        assertTrue(c.isLastStep());

        assertNull(c.finish(), "finish must complete the wizard");
        assertEquals("mariadb", ctx.getName());
        assertNotNull(ctx.getDbJdbcUrl(), "the connection must be collected at finish");
        assertEquals("signum", ctx.getDbUser());
        assertTrue(ctx.isDbInstallSkipped(), "the installation was skipped in the walk");
        assertEquals(DatabaseEngine.MARIADB, ctx.getEngine());
    }
}

