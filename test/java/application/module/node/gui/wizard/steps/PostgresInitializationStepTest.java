package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProfile;
import application.module.node.gui.wizard.WizardContext;
import application.utils.gui.GuiColors;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Icon;
import java.awt.Component;
import java.awt.Container;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.argThat;

/**
 * Tests for the MariaDB-style parameter editor of the PostgreSQL initialization
 * step: the feature flags (default vs none), the saved/unsaved state tracking,
 * the reset actions, the search / Show values filters, the added parameters
 * passed to {@code configureInitialization} and the status icon.
 */
class PostgresInitializationStepTest {

    @Test
    void initializationIsRequiredAndSavedConnectionIsCollected() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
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

    @Test
    void featureFlagFactoriesCoverAllCombinations() {
        PostgresInitializationFeatures all = PostgresInitializationFeatures.all();
        assertTrue(all.showValues() && all.resetDefaults() && all.search() && all.rowHelp()
                && all.addParameter() && all.statusIcon() && all.openConfig());
        assertTrue(all.hasToolbarActions());
        PostgresInitializationFeatures none = PostgresInitializationFeatures.none();
        assertFalse(none.showValues() || none.resetDefaults() || none.search() || none.rowHelp()
                || none.addParameter() || none.statusIcon() || none.openConfig());
        assertFalse(none.hasToolbarActions());
        assertEquals(all, PostgresInitializationFeatures.defaults());
    }

    @Test
    void noFeaturesPreservesTheClassicForm() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresInitializationStep step = new PostgresInitializationStep(PostgresInitializationFeatures.none());
            JComponent panel = step.getPanel();
            assertNotNull(named(panel, "initialization.port", JTextField.class));
            assertNotNull(named(panel, "initialization.adminUsername", JTextField.class));
            assertNotNull(named(panel, "initialization.adminPassword", JPasswordField.class));
            assertNull(named(panel, "initialization.resetDefaults", JButton.class));
            assertNull(named(panel, "initialization.resetSaved", JButton.class));
            assertNull(named(panel, "initialization.openConfig", JButton.class));
            assertNull(named(panel, "initialization.valuesHelp", JButton.class));
            assertNull(named(panel, "initialization.search", JTextField.class));
            assertNull(named(panel, "initialization.addName", JComboBox.class));
            assertNull(named(panel, "initialization.add", JButton.class));
            assertNull(named(panel, "initialization.statusIcon", JLabel.class));
        });
    }

    @Test
    void defaultFeaturesExposeTheParameterEditor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresInitializationStep step = new PostgresInitializationStep();
            JComponent panel = step.getPanel();
            assertNotNull(named(panel, "initialization.resetDefaults", JButton.class));
            assertNotNull(named(panel, "initialization.resetSaved", JButton.class));
            assertNotNull(named(panel, "initialization.openConfig", JButton.class));
            assertNotNull(named(panel, "initialization.valuesHelp", JButton.class));
            assertNotNull(named(panel, "initialization.search", JTextField.class));
            assertNotNull(named(panel, "initialization.addName", JComboBox.class));
            assertNotNull(named(panel, "initialization.addValue", JTextField.class));
            assertNotNull(named(panel, "initialization.add", JButton.class));
            assertNotNull(named(panel, "initialization.statusIcon", JLabel.class));
            assertNotNull(named(panel, "initialization.port", JTextField.class));
            assertNotNull(named(panel, "initialization.adminUsername", JTextField.class));
            assertNotNull(named(panel, "initialization.adminPassword", JPasswordField.class));
        });
    }

    @Test
    void unsavedTrackingResetsAndDefaults() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                JComponent panel = step.getPanel();
                JTextField port = named(panel, "initialization.port", JTextField.class);
                JTextField admin = named(panel, "initialization.adminUsername", JTextField.class);

                // Loaded values are saved: no unsaved changes, plain labels
                assertEquals(GuiColors.getSaved(), port.getForeground());
                assertFalse(step.hasUnsavedChanges());
                assertEquals("Initialize Database", step.getPrimaryButtonLabel(context));

                // Editing marks the row unsaved (color + asterisk) and the button "Save & ..."
                port.setText("5499");
                assertEquals(GuiColors.getUnsaved(), port.getForeground());
                assertTrue(step.hasUnsavedChanges());
                assertEquals("Save & Initialize Database", step.getPrimaryButtonLabel(context));

                // Adding a parameter is unsaved until reset
                JComboBox<?> combo = named(panel, "initialization.addName", JComboBox.class);
                ((JTextField) combo.getEditor().getEditorComponent()).setText("max_connections");
                named(panel, "initialization.addValue", JTextField.class).setText("200");
                named(panel, "initialization.add", JButton.class).doClick();
                assertNotNull(named(panel, "initialization.max_connections", JTextField.class));
                assertNotNull(named(panel, "initialization.remove.max_connections", JButton.class));
                assertEquals(GuiColors.getUnsaved(),
                        named(panel, "initialization.max_connections", JTextField.class).getForeground());

                // Reset to saved: restores values, removes the added parameter
                named(panel, "initialization.resetSaved", JButton.class).doClick();
                assertEquals("5544", port.getText());
                assertEquals(GuiColors.getSaved(), port.getForeground());
                assertNull(named(panel, "initialization.max_connections", JTextField.class));
                assertFalse(step.hasUnsavedChanges());
                assertEquals("Initialize Database", step.getPrimaryButtonLabel(context));

                // Reset to defaults: documented port + admin defaults
                port.setText("5499");
                admin.setText("custom_admin");
                named(panel, "initialization.resetDefaults", JButton.class).doClick();
                assertEquals("5432", port.getText());
                assertEquals("postgres", admin.getText());
            }
        });
    }

    @Test
    void searchAndShowValuesFilterRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                JComponent panel = step.getPanel();

                // Search matches row names (not values)
                JTextField search = named(panel, "initialization.search", JTextField.class);
                search.setText("port");
                assertTrue(rowVisible(panel, "initialization.port"));
                assertFalse(rowVisible(panel, "initialization.adminUsername"));
                assertFalse(rowVisible(panel, "initialization.adminPassword"));
                search.setText("");
                assertTrue(rowVisible(panel, "initialization.adminPassword"));

                // Unchecking "Saved" hides the saved rows
                JCheckBox saved = checkbox(panel, "Saved");
                assertNotNull(saved);
                saved.doClick();
                assertFalse(rowVisible(panel, "initialization.port"));
                saved.doClick();
                assertTrue(rowVisible(panel, "initialization.port"));

                // An unsaved row stays visible when only "Unsaved" is shown
                named(panel, "initialization.port", JTextField.class).setText("5499");
                saved.doClick();
                assertTrue(rowVisible(panel, "initialization.port"));
            }
        });
    }

    @Test
    void addedParameterIsPassedToConfigureInitialization() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                JComponent panel = step.getPanel();
                JComboBox<?> combo = named(panel, "initialization.addName", JComboBox.class);
                ((JTextField) combo.getEditor().getEditorComponent()).setText("shared_buffers");
                named(panel, "initialization.addValue", JTextField.class).setText("256MB");
                named(panel, "initialization.add", JButton.class).doClick();

                step.performPrimaryAction(null, context);
                try {
                    verify(profile).configureInitialization(eq("admin"), eq("secret"), argThat(settings ->
                            "5544".equals(settings.get("port")) && "256MB".equals(settings.get("shared_buffers"))));
                } catch (java.io.IOException ex) {
                    throw new AssertionError("unexpected checked exception from the mock", ex);
                }
            }
        });
    }

    @Test
    void statusIconReflectsInitializationState() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                Icon notInitialized = named(step.getPanel(), "initialization.statusIcon", JLabel.class).getIcon();
                assertNotNull(notInitialized);

                when(profile.isStep2Completed()).thenReturn(true);
                PostgresInitializationStep initialized = new PostgresInitializationStep();
                initialized.onEnter(context);
                Icon done = named(initialized.getPanel(), "initialization.statusIcon", JLabel.class).getIcon();
                assertNotNull(done);
                assertNotSame(notInitialized, done);
            }
        });
    }

    private static PostgresProfile mockProfile(String port, String admin, String password) {
        PostgresProfile profile = mock(PostgresProfile.class);
        when(profile.getPort()).thenReturn(port);
        when(profile.getAdminUsername()).thenReturn(admin);
        when(profile.getAdminPassword()).thenReturn(password);
        when(profile.getVisibleProperties()).thenReturn(new LinkedHashSet<>());
        when(profile.getConfiguration()).thenReturn(new LinkedHashMap<>());
        return profile;
    }

    @SuppressWarnings("unchecked")
    private static <T extends JComponent> T named(JComponent root, String name, Class<T> type) {
        if (type.isInstance(root) && name.equals(root.getName())) {
            return (T) root;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (child instanceof JComponent component) {
                    T found = named(component, name, type);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private static JCheckBox checkbox(JComponent root, String text) {
        if (root instanceof JCheckBox box && text.equals(box.getText())) {
            return box;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (child instanceof JComponent component) {
                    JCheckBox found = checkbox(component, text);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private static boolean rowVisible(JComponent root, String inputName) {
        JComponent input = named(root, inputName, JComponent.class);
        return input != null && input.getParent() != null && input.getParent().isVisible();
    }
}
