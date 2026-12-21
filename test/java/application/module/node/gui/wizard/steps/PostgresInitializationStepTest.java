package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProfile;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Icon;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
 * passed to {@code configureInitialization}, the value-suggestion dropdowns,
 * the status icon and the wrapping of a long status error inside the step.
 */
class PostgresInitializationStepTest {

    @BeforeAll
    static void registerIconFont() {
        try {
            // The toolbar icons resolve FontAwesome through jiconfont, which
            // needs an explicit registration in a test JVM. In the full suite
            // an earlier test class (e.g. DatabaseActionIconTest) registers it
            // and the registration persists; a standalone run of this class
            // must do it itself.
            jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
        } catch (RuntimeException ex) {
            // Already registered by an earlier test class in the same JVM.
        }
    }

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
    void searchHighlightsMatchesAndNavigatesBetweenThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                JComponent panel = step.getPanel();

                JTextField search = named(panel, "initialization.search", JTextField.class);
                application.utils.gui.SearchMatchPanel searchPanel =
                        (application.utils.gui.SearchMatchPanel) search.getParent();
                search.setText("admin");

                assertEquals("1/2", searchPanel.getMatchIndicatorText());
                assertTrue(searchPanel.getPreviousMatchButton().isVisible());
                assertTrue(searchPanel.getNextMatchButton().isVisible());

                application.utils.gui.SearchMatchLabel adminLabel = labelFor(panel, "Admin user");
                application.utils.gui.SearchMatchLabel passwordLabel = labelFor(panel, "Admin password");
                assertNotNull(adminLabel);
                assertNotNull(passwordLabel);
                assertEquals(1, adminLabel.getHighlightBands().size());
                assertEquals(1, passwordLabel.getHighlightBands().size());
                assertEquals(GuiColors.getSearchActiveMatch(), adminLabel.getHighlightBands().get(0).color());
                assertEquals(GuiColors.getSearchMatch(), passwordLabel.getHighlightBands().get(0).color());
                assertEquals(0, adminLabel.getHighlightBands().get(0).start());
                assertEquals(5, adminLabel.getHighlightBands().get(0).length());

                searchPanel.getNextMatchButton().doClick();
                assertEquals("2/2", searchPanel.getMatchIndicatorText());
                assertEquals(GuiColors.getSearchMatch(), adminLabel.getHighlightBands().get(0).color());
                assertEquals(GuiColors.getSearchActiveMatch(), passwordLabel.getHighlightBands().get(0).color());

                searchPanel.getNextMatchButton().doClick();
                assertEquals("1/2", searchPanel.getMatchIndicatorText());
                assertEquals(GuiColors.getSearchActiveMatch(), adminLabel.getHighlightBands().get(0).color());

                searchPanel.getPreviousMatchButton().doClick();
                assertEquals("2/2", searchPanel.getMatchIndicatorText());
                assertEquals(GuiColors.getSearchActiveMatch(), passwordLabel.getHighlightBands().get(0).color());

                search.setText("");
                assertEquals("", searchPanel.getMatchIndicatorText());
                assertFalse(searchPanel.getNextMatchButton().isVisible());
                assertTrue(adminLabel.getHighlightBands().isEmpty());
                assertTrue(passwordLabel.getHighlightBands().isEmpty());
            }
        });
    }

    @Test
    void shortStatusTextFitsOnOneLineWithoutClipping() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                JEditorPane status = named(step.getPanel(), "initialization.status", JEditorPane.class);
                assertNotNull(status);
                Dimension pref = status.getPreferredSize();
                javax.swing.text.View view = status.getUI().getRootView(status);
                view.setSize(Float.MAX_VALUE, Float.MAX_VALUE);
                float naturalX = view.getPreferredSpan(javax.swing.text.View.X_AXIS);
                assertTrue(pref.width >= Math.ceil(naturalX),
                        "status pane width " + pref.width + " must fit rendered text width " + naturalX);
                view.setSize(pref.width, Integer.MAX_VALUE);
                float renderedY = view.getPreferredSpan(javax.swing.text.View.Y_AXIS);
                assertTrue(pref.height >= Math.ceil(renderedY),
                        "status pane height " + pref.height + " must fit rendered text height " + renderedY);
            }
        });
    }

    private static application.utils.gui.SearchMatchLabel labelFor(JComponent root, String text) {
        if (root instanceof application.utils.gui.SearchMatchLabel label && text.equals(label.getText())) {
            return label;
        }
        if (root instanceof javax.swing.JLayer<?> layer && layer.getView() instanceof JComponent view) {
            application.utils.gui.SearchMatchLabel found = labelFor(view, text);
            if (found != null) {
                return found;
            }
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (child instanceof JComponent component) {
                    application.utils.gui.SearchMatchLabel found = labelFor(component, text);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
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

    @Test
    void quickAddNameFieldStaysEditableAfterDuplicateAdd() throws Exception {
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
                // The L&F may wrap the editor field in a panel — find it like the app does.
                JTextField editor = ConfigurationUtils.findEditorTextField(
                        (java.awt.Component) combo.getEditor().getEditorComponent());

                // Add the parameter once (typed, selected, then click +)
                editor.setText("effective_cache_size");
                pumpEdt();
                combo.setSelectedItem("effective_cache_size");
                named(panel, "initialization.addValue", JTextField.class).setText("1GB");
                named(panel, "initialization.add", JButton.class).doClick();
                pumpEdt();

                // A successful add leaves the quick-add name field empty: the
                // stale model selection must not resurrect the just-added key.
                assertEquals("", editor.getText());
                assertNotNull(named(panel, "initialization.effective_cache_size", JTextField.class));

                // A rejected duplicate keeps the key in the field (MariaDB
                // parity) — but the text must stay deletable. Before the fix,
                // every deletion was undone because the stale selection was
                // re-applied to the editor on each contents-changed event.
                editor.setText("effective_cache_size");
                pumpEdt();
                assertEquals("effective_cache_size", editor.getText());
                editor.setText("effective_c");
                pumpEdt();
                assertEquals("effective_c", editor.getText());
                editor.setText("");
                pumpEdt();
                assertEquals("", editor.getText());

                // Removing the row (trash icon) must not resurrect the key either
                named(panel, "initialization.remove.effective_cache_size", JButton.class).doClick();
                pumpEdt();
                assertNull(named(panel, "initialization.effective_cache_size", JTextField.class));
                assertEquals("", editor.getText());
            }
        });
    }

    @Test
    void valueComboOffersSavedAndDefaultSuggestions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                JComponent panel = step.getPanel();

                // Non-password rows get the MariaDB-style suggestion dropdown,
                // the password row keeps its plain masked field.
                JComboBox<?> portCombo = named(panel, "initialization.value.port", JComboBox.class);
                assertNotNull(portCombo, "the port row offers value suggestions");
                assertNotNull(named(panel, "initialization.value.adminUsername", JComboBox.class),
                        "the admin row offers value suggestions");
                assertNull(named(panel, "initialization.value.adminPassword", JComboBox.class),
                        "the password row keeps its plain field");

                // The popup offers the current, the saved and the documented default value.
                javax.swing.event.PopupMenuEvent event = new javax.swing.event.PopupMenuEvent(portCombo);
                for (javax.swing.event.PopupMenuListener listener : portCombo.getPopupMenuListeners()) {
                    listener.popupMenuWillBecomeVisible(event);
                }
                java.util.List<String> items = new java.util.ArrayList<>();
                for (int i = 0; i < portCombo.getItemCount(); i++) {
                    items.add(String.valueOf(portCombo.getItemAt(i)));
                }
                assertTrue(items.contains("5544"), "the saved value is a candidate: " + items);
                assertTrue(items.contains("5432"), "the documented default is a candidate: " + items);

                // Selecting a suggestion writes it to the field (which stays the
                // source of truth) and marks the row unsaved.
                portCombo.setSelectedItem("5432");
                JTextField port = named(panel, "initialization.port", JTextField.class);
                assertEquals("5432", port.getText());
                assertTrue(step.hasUnsavedChanges());
            }
        });
    }

    @Test
    void longStatusErrorWrapsInsideTheStep() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // The repro: the PostgreSQL startup failure carries the full
            // server message (long, no line breaks) — it used to overflow
            // the dialog on a single truncated line.
            String serverMessage = "FATAL: configuration file \"C:/Private/Develop/Repository/PostgreSQL/data/postgresql.conf\" (No such file or directory)";
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture"))
                        .thenThrow(new java.io.IOException("PostgreSQL did not start (exit code 1): " + serverMessage));
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);

                JEditorPane status = named(step.getPanel(), "initialization.status", JEditorPane.class);
                assertNotNull(status, "the status is the wizard's display-text pane");
                Dimension pref = status.getPreferredSize();
                Dimension oneLine = WizardTexts.info("short").getPreferredSize();
                assertTrue(pref.width <= WizardTexts.STEP_WRAP_WIDTH,
                        "the long error must wrap at the step width instead of overflowing the dialog: " + pref);
                assertTrue(pref.height > oneLine.height,
                        "the wrapped error must render on more than one line: " + pref + " vs one line " + oneLine);
                assertTrue(status.getText().contains("configuration file"),
                        "the full message stays inside the pane: " + status.getText());
            }
        });
    }

    @Test
    void statusIconSitsInlineAfterTheStatusText() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                JComponent panel = step.getPanel();
                JEditorPane status = named(panel, "initialization.status", JEditorPane.class);
                JLabel icon = named(panel, "initialization.statusIcon", JLabel.class);
                assertNotNull(status);
                assertNotNull(icon);
                // Lay out the status row alone (its own layout, deterministic).
                JComponent statusRow = (JComponent) status.getParent();
                statusRow.setSize(400, 40);
                statusRow.doLayout();
                // MariaDB's inline status look: the icon sits right after the
                // text with the 4 px gap — not at the row's right edge.
                int gap = icon.getX() - (status.getX() + status.getWidth());
                assertEquals(4, gap, "the status icon must sit 4 px after the status text");
                assertTrue(status.getWidth() > 0, "the status text must have its natural width");
                assertTrue(statusRow.getWidth() - icon.getX() - icon.getWidth() > 20,
                        "the status icon must stay left-aligned with the text, not at the row's right edge");
            }
        });
    }

    @Test
    void stepWidthCompressesInsteadOfForcingAScrollbar() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PostgresProfile profile = mockProfile("5544", "admin", "secret");
            try (MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                loader.when(() -> PostgresProfile.loadExisting("fixture")).thenReturn(profile);
                WizardContext context = new WizardContext();
                context.setName("fixture");
                PostgresInitializationStep step = new PostgresInitializationStep();
                step.onEnter(context);
                // The MariaDB initialization-step pattern: the step reports its
                // MINIMUM width as its preferred width, so the wizard's scroll
                // pane never gains a horizontal scrollbar from it — the step's
                // content compresses instead (the display texts wrap).
                JComponent panel = step.getPanel();
                assertEquals(panel.getMinimumSize().width, panel.getPreferredSize().width,
                        "the step must not demand more width than its content's minimum");
            }
        });
    }

    @Test
    void quickAddCandidatesFollowTheTypedText() throws Exception {
        JComboBox<?>[] comboHolder = new JComboBox<?>[1];
        JTextField[] editorHolder = new JTextField[1];
        int[] allCandidates = new int[1];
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
                assertNotNull(combo);
                // The L&F may wrap the editor field in a panel — find it like the app does.
                JTextField editor = ConfigurationUtils.findEditorTextField(
                        (java.awt.Component) combo.getEditor().getEditorComponent());
                assertNotNull(editor);
                comboHolder[0] = combo;
                editorHolder[0] = editor;
                allCandidates[0] = combo.getModel().getSize();
                assertTrue(allCandidates[0] >= 10, "the known parameters must be offered");
                // A partial match filters the offered candidates (deferred on the EDT).
                editor.setText("max_conn");
            }
        });
        SwingUtilities.invokeAndWait(() -> { }); // flush the deferred re-filter on the EDT
        javax.swing.ComboBoxModel<?> model = comboHolder[0].getModel();
        assertEquals(1, model.getSize(), "the partial match must filter the candidates");
        assertEquals("max_connections", model.getElementAt(0));
        SwingUtilities.invokeAndWait(() -> editorHolder[0].setText("max_connections"));
        SwingUtilities.invokeAndWait(() -> { }); // flush the deferred re-filter on the EDT
        assertEquals(0, model.getSize(), "the exact match must not suggest itself");
        // Opening the popup with an exact match offers every other candidate (MariaDB parity).
        SwingUtilities.invokeAndWait(() -> {
            for (javax.swing.event.PopupMenuListener listener : comboHolder[0].getPopupMenuListeners()) {
                listener.popupMenuWillBecomeVisible(
                        new javax.swing.event.PopupMenuEvent(comboHolder[0]));
            }
        });
        assertEquals(allCandidates[0] - 1, model.getSize(),
                "an exact match must offer the other candidates");
        for (int i = 0; i < model.getSize(); i++) {
            assertNotEquals("max_connections", model.getElementAt(i));
        }
    }

    private static void pumpEdt() {
        for (int i = 0; i < 3; i++) {
            CountDownLatch latch = new CountDownLatch(1);
            SwingUtilities.invokeLater(latch::countDown);
            try {
                latch.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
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
        // A JLayer wraps its view without adding it as a child component, so reach through it.
        if (root instanceof javax.swing.JLayer<?> layer && layer.getView() instanceof JComponent view) {
            T found = named(view, name, type);
            if (found != null) {
                return found;
            }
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
        return input != null && input.isVisible();
    }
}
