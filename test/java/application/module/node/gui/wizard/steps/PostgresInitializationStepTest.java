package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProfile;
import application.module.node.gui.wizard.WizardContext;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.swing.SwingUtilities;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class PostgresInitializationStepTest {
    @Test
    void initializationIsRequiredAndSavedConnectionIsCollected() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mock(PostgresProfile.class);
            when(profile.getPort()).thenReturn("5544");
            when(profile.getAdminUsername()).thenReturn("admin");
            when(profile.getAdminPassword()).thenReturn("secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                assertNotNull(step.validate(context));
                assertEquals("Initialize Database", step.getPrimaryButtonLabel(context));
                when(profile.isStep2Completed()).thenReturn(true);
                assertNotNull(step.validate(context));
                assertEquals("Start Database", step.getPrimaryButtonLabel(context));
                step.addChangeListener(ignored -> {
                    if (step.getPrimaryButtonLabel(context) == null) {
                        assertNull(step.validate(context));
                        step.onExit(context);
                        assertEquals(5544, context.getDbPort());
                        assertEquals("admin", context.getAdminUsername());
                        assertEquals("secret", context.getAdminPassword());
                        started.countDown();
                    }
                });
                step.performPrimaryAction(null, context);
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
    }
}
