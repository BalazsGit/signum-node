package application.module.node.gui.wizard.steps;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.node.gui.wizard.WizardContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The attach session (follow-up plan §2) must not be gated by the
 * installation / initialization steps, nor offer their download / initialize
 * primary actions — the profile already exists, so selection must never
 * install or initialize. The creation flow keeps its gates (the attach flag
 * is {@code false} there).
 */
@DisplayName("Attach session: install / init steps are not gated")
class AttachSessionStepGateTest {

    private static DatabaseInstallationStep uninstalledInstallStep() {
        // The engine is never installed; the embedded panel is never built in
        // these tests (the attach path returns before touching it).
        return new DatabaseInstallationStep(false,
                (engine, profileName) -> new javax.swing.JPanel(),
                engine -> false);
    }

    @Test
    @DisplayName("attach: the install gate and the download action are bypassed")
    void attachSessionBypassesTheInstallGate() {
        DatabaseInstallationStep step = uninstalledInstallStep();
        WizardContext attach = new WizardContext();
        attach.setEngine(DatabaseEngine.MARIADB);
        attach.setName("existing");
        attach.setAttachToExistingProfile(true);
        assertNull(step.validate(attach), "attach: the profile already exists — no install gate");
        assertNull(step.getPrimaryButtonLabel(attach), "attach: no Download & Install action");
    }

    @Test
    @DisplayName("creation: the install gate is still enforced")
    void creationSessionKeepsTheInstallGate() {
        DatabaseInstallationStep step = uninstalledInstallStep();
        WizardContext create = new WizardContext();
        create.setEngine(DatabaseEngine.MARIADB);
        create.setName("fresh");
        create.setAttachToExistingProfile(false);
        assertNotNull(step.validate(create), "creation: the engine must be installed (or skipped)");
    }

    @Test
    @DisplayName("attach: the init gate and the initialize action are bypassed")
    void attachSessionBypassesTheInitGate() {
        MariaDBInitializationStep step =
                new MariaDBInitializationStep(profileName -> new javax.swing.JPanel());
        WizardContext attach = new WizardContext();
        attach.setName("existing");
        attach.setAttachToExistingProfile(true);
        assertNull(step.validate(attach), "attach: the profile already exists — no init gate");
        assertNull(step.getPrimaryButtonLabel(attach), "attach: no Initialize action");
    }

    @Test
    @DisplayName("creation: the init gate is still enforced")
    void creationSessionKeepsTheInitGate() {
        MariaDBInitializationStep step =
                new MariaDBInitializationStep(profileName -> new javax.swing.JPanel());
        WizardContext create = new WizardContext();
        create.setName("fresh");
        create.setAttachToExistingProfile(false);
        assertNotNull(step.validate(create), "creation: the database must be initialized");
    }
}