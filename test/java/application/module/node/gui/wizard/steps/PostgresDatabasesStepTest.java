package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProvisioningService;
import application.module.database.profile.PostgresProvisioningService.ProvisioningResult;
import application.module.database.profile.PostgresProvisioningService.Status;
import application.module.node.gui.wizard.WizardContext;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Behavior tests for {@link PostgresDatabasesStep}: the two-state row model,
 * the seeded node database, the <b>Save &amp; Next</b> primary action against a
 * mocked provisioning service, and the unsaved-change guard.
 */
@DisplayName("PostgresDatabasesStep")
class PostgresDatabasesStepTest {

    @Test
    void addDatabaseCarriesDescriptionIntoTheWizardDraft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            javax.swing.JTextField name = (javax.swing.JTextField) named(step.getPanel(), "databases.newName");
            javax.swing.JTextField description =
                    (javax.swing.JTextField) named(step.getPanel(), "databases.newDescription");
            javax.swing.JButton add = (javax.swing.JButton) named(step.getPanel(), "databases.add");
            name.setText("reporting");
            description.setText("Reporting data");
            add.doClick();
            step.onExit(context);
            assertEquals("Reporting data", context.getDatabasesDraft().get(1).description());
        });
    }

    private static java.awt.Component named(java.awt.Component component, String name) {
        if (name.equals(component.getName())) {
            return component;
        }
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                java.awt.Component match = named(child, name);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    private static final String PROFILE_NAME = "postgresql";

    private PostgresProvisioningService service;
    private PostgresDatabasesStep step;
    private WizardContext context;

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @BeforeEach
    void setUp() {
        service = mock(PostgresProvisioningService.class);
        when(service.createDatabases(anyList(), any()))
                .thenReturn(List.of(new ProvisioningResult(PROFILE_NAME, Status.CREATED, null)));
        step = new PostgresDatabasesStep(ctx -> service);
        context = new WizardContext();
        context.setName(PROFILE_NAME);
    }

    @Test
    @DisplayName("onEnter seeds the node database (the profile name) as an unsaved row")
    void onEnterSeedsTheNodeDatabase() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        assertEquals(List.of(PROFILE_NAME), step.getDatabaseNames(), "the seeded row is the profile name");
        assertTrue(step.hasUnsavedChanges(), "the freshly seeded row is unsaved");
    }

    @Test
    @DisplayName("the seeded row carries the profile name and passes validation")
    void theSeededRowIsValid() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        assertEquals(PROFILE_NAME, step.getDatabaseNames().get(0));
        assertNull(step.validate(context), "a valid node database row passes validation");
    }

    @Test
    @DisplayName("the primary button is labelled Save & Next while unsaved rows exist")
    void primaryButtonLabelPresentWhileUnsaved() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        assertEquals(PostgresDatabasesStep.PRIMARY_LABEL, step.getPrimaryButtonLabel(context),
                "the primary label is present while unsaved rows exist");
    }

    @Test
    @DisplayName("Save & Next provisions the seeded database and advances (returns false)")
    void saveAndNextProvisionsAndAdvances() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        boolean stayed = step.performPrimaryAction(null, context);
        assertFalse(stayed, "a successful save advances (performPrimaryAction returns false)");
        verify(service).createDatabases(eq(List.of(PROFILE_NAME)), any());
        assertFalse(step.hasUnsavedChanges(), "the row is saved after a successful save");
        assertEquals(PROFILE_NAME, context.getPrimaryDatabase(), "the first database is the primary");
    }

    @Test
    @DisplayName("a failed save keeps the user on the step (returns true) and keeps the row unsaved")
    void aFailedSaveKeepsTheUserHere() throws Exception {
        when(service.createDatabases(anyList(), any()))
                .thenReturn(List.of(new ProvisioningResult(PROFILE_NAME, Status.FAILED, "denied")));
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        boolean stayed = step.performPrimaryAction(null, context);
        assertTrue(stayed, "a failed save keeps the user on the step");
        assertTrue(step.hasUnsavedChanges(), "the row remains unsaved after a failure");
    }

    @Test
    @DisplayName("confirmExit allows leaving once the rows are saved (no dialog)")
    void confirmExitAllowsLeavingAfterSave() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        step.performPrimaryAction(null, context);
        assertTrue(step.confirmExit(null, context), "no unsaved rows after a save, so the step may leave");
    }

    @Test
    void returningToTheStepKeepsSavedRowsSaved() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            step.performPrimaryAction(null, context);
            step.onExit(context);
            step.onEnter(context);
            assertFalse(step.hasUnsavedChanges());
            assertEquals(List.of(PROFILE_NAME), step.getDatabaseNames());
        });
    }

    @Test
    void attachUsesTheDisplayedProfileSnapshotForSaving() throws Exception {
        application.module.database.profile.PostgresProfile profile =
                mock(application.module.database.profile.PostgresProfile.class);
        when(service.getProfile()).thenReturn(profile);
        java.util.concurrent.atomic.AtomicInteger loads = new java.util.concurrent.atomic.AtomicInteger();
        step = new PostgresDatabasesStep(ctx -> {
            loads.incrementAndGet();
            return service;
        });
        context.setAttachToExistingProfile(true);
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            ((javax.swing.JTextField) named(step.getPanel(), "databases.newName")).setText(PROFILE_NAME);
            ((javax.swing.JButton) named(step.getPanel(), "databases.add")).doClick();
            assertFalse(step.performPrimaryAction(null, context));
            step.onEnter(context);
            assertEquals(1, loads.get(), "the displayed metadata snapshot must also guard saves");
        });
    }

    @Test
    void databaseNamesDifferingOnlyInCaseRemainDistinct() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            assertFalse(step.performPrimaryAction(null, context));
            javax.swing.JPanel row = (javax.swing.JPanel) named(step.getPanel(), "databases.row");
            for (java.awt.Component component : row.getComponents()) {
                if (component instanceof javax.swing.JTextField field && PROFILE_NAME.equals(field.getText())) {
                    field.setText("Postgresql");
                    break;
                }
            }
            assertTrue(step.hasUnsavedChanges());
            javax.swing.JTextField name = (javax.swing.JTextField) named(step.getPanel(), "databases.newName");
            name.setText(PROFILE_NAME);
            ((javax.swing.JButton) named(step.getPanel(), "databases.add")).doClick();
            assertEquals(List.of("Postgresql", PROFILE_NAME), step.getDatabaseNames());
        });
    }
}