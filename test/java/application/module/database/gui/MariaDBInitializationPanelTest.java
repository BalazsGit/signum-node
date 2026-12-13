package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.steps.MariaDBInitializationStep;
import application.utils.io.PathUtils;
import application.utils.gui.HelpDialog;
import application.utils.gui.GuiColors;
import application.utils.gui.SearchMatchPanel;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.JDialog;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MariaDBInitializationPanelTest {
    @Test
    void filteredSaveAndResetPreserveHiddenEditsAndNewParameters() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setStep1Completed(true);
                    profile.setStep2Completed(true);
                    profile.addVisibleProperty("max_connections", "100");
                    profile.writeConfigFile();
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);

                    JTextField port = field(panel, "port");
                    JTextField max = field(panel, "max_connections");
                    assertTrue(port.getFont().isBold());
                    assertTrue(port.getFont().isItalic());
                    port.setText("4406");
                    max.setText("200");
                    panel.refreshUIColors();
                    assertTrue(panel.hasUnsavedInitializationValues());
                    assertFalse(port.getFont().isBold());
                    assertFalse(port.getFont().isItalic());

                    addParameter(panel, "custom_setting", "new-value");
                    assertEquals("4406", field(panel, "port").getText());
                    assertEquals("200", field(panel, "max_connections").getText());
                    addParameter(panel, "discard_me", "temporary");
                    JTextField search = named(panel, "initialization.search", JTextField.class);
                    search.setText("discard_me");
                    named(panel, "initialization.resetSaved", JButton.class).doClick();
                    assertNull(panel.getPropertyComponents().get("discard_me"));
                    assertEquals("new-value", field(panel, "custom_setting").getText());
                    search = named(panel, "initialization.search", JTextField.class);
                    search.setText("port");
                    assertTrue(visible(panel, "port"));
                    assertFalse(visible(panel, "max_connections"));
                    named(panel, "initialization.saveDisplayed", JButton.class).doClick();
                    String written = Files.readString(profile.getConfigPath());
                    assertTrue(written.contains("port=4406"));
                    assertTrue(written.contains("max_connections=100"));
                    assertFalse(written.contains("custom_setting="));
                    assertEquals("200", field(panel, "max_connections").getText());
                    assertEquals("new-value", field(panel, "custom_setting").getText());
                    assertTrue(panel.hasUnsavedInitializationValues());

                    search = named(panel, "initialization.search", JTextField.class);
                    search.setText("max_connections");
                    named(panel, "initialization.resetSaved", JButton.class).doClick();
                    assertEquals("100", field(panel, "max_connections").getText());
                    assertEquals("new-value", field(panel, "custom_setting").getText());
                    assertTrue(panel.saveInitializationValues());
                    written = Files.readString(profile.getConfigPath());
                    assertTrue(written.contains("custom_setting=new-value"));
                    assertFalse(panel.hasUnsavedInitializationValues());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    @Test
    void liveFiltersAndRefreshKeepPendingEdits() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setStep1Completed(true);
                    profile.setStep2Completed(true);
                    profile.writeConfigFile();
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    JTextField search = named(panel, "initialization.search", JTextField.class);
                    assertInstanceOf(SearchMatchPanel.class, search.getParent());
                    SearchMatchPanel searchPanel = (SearchMatchPanel) search.getParent();
                    searchPanel.setSize(150, searchPanel.getPreferredSize().height);
                    searchPanel.doLayout();
                    assertTrue(search.getWidth() > 0 && search.getX() + search.getWidth() <= 150);
                    search.setText("3306");
                    assertFalse(visible(panel, "port"), "search matches names, not values");
                    search.setText("");
                    JButton valuesHelp = named(panel, "initialization.valuesHelp", JButton.class);
                    try (MockedStatic<HelpDialog> help = mockStatic(HelpDialog.class)) {
                        valuesHelp.doClick();
                        help.verify(() -> HelpDialog.showValues(eq(valuesHelp),
                                contains("when this editor opened"), anyList()));
                    }
                    field(panel, "port").setText("4406");
                    panel.refreshUIColors();
                    findCheckBox(panel, "Saved").doClick();
                    assertTrue(visible(panel, "port"));
                    assertFalse(visible(panel, "datadir"));
                    panel.updateUIFromData();
                    assertEquals("4406", field(panel, "port").getText());
                    assertTrue(visible(panel, "port"));
                    profile.setStep1Completed(false);
                    panel.refreshInitializationState();
                    assertEquals("4406", field(panel, "port").getText());
                    assertTrue(visible(panel, "port"));
                    findCheckBox(panel, "Unsaved").doClick();
                    assertFalse(visible(panel, "port"));
                    findCheckBox(panel, "Saved").doClick();
                    assertTrue(visible(panel, "datadir"));
                    assertFalse(visible(panel, "port"));
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    @Test
    void initialValuesUseParsedFileAndLabelsReflectSavedState() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setStep1Completed(true);
                    Files.createDirectories(profile.getConfigPath().getParent());
                    Files.writeString(profile.getConfigPath(), "[mysqld]\nport=3306 # comment\n"
                            + "datadir=\"./data\" # directory\n");
                    profile.loadSettingsFromConfig();
                    assertEquals("3306 # comment", profile.getConfiguration().get("port"));
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    assertEquals("3306", field(panel, "port").getText());
                    assertEquals("./data", field(panel, "datadir").getText());
                    assertFalse(panel.hasUnsavedInitializationValues());
                    var row = panel.getAllPropertyRows().stream()
                            .filter(r -> "port".equals(r.propertyKey)).findFirst().orElseThrow();
                    assertEquals(GuiColors.getSaved(), row.label.getForeground());
                    assertEquals("port", row.label.getText());
                    assertTrue(field(panel, "port").getFont().isBold());
                    assertTrue(field(panel, "port").getFont().isItalic());
                    field(panel, "port").setText("4406");
                    panel.refreshUIColors();
                    assertEquals(GuiColors.getUnsaved(), row.label.getForeground());
                    assertEquals("port *", row.label.getText());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    @Test
    void fullModeRetainsLegacySaveAndRowActions() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariaDBLegacyProfilePanel panel =
                            new MariaDBLegacyProfilePanel("test", false, MariaDBLegacyProfilePanel.Mode.FULL);
                    MariadbProfile profile = panel.getProfile();
                    profile.setStep1Completed(true);
                    profile.setStep2Completed(true);
                    profile.writeConfigFile();
                    panel.updateUIFromData();
                    assertNull(named(panel, "initialization.search", JTextField.class));
                    assertNull(named(panel, "initialization.saveDisplayed", JButton.class));
                    assertNotNull(findButton(panel, "Save All to my.ini", false));
                    assertNotNull(findButton(panel, "Sync this property to my.ini immediately", true));
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    @Test
    void resetBeforeInitializationRetainsRequiredDefaultRows() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setStep1Completed(true);
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    assertTrue(named(panel, "initialization.saveDisplayed", JButton.class).isEnabled());
                    field(panel, "port").setText("4406");
                    addParameter(panel, "new_parameter", "value");
                    JTextField search = named(panel, "initialization.search", JTextField.class);
                    search.setText("port");
                    named(panel, "initialization.resetSaved", JButton.class).doClick();
                    assertEquals(MariadbProfile.DEFAULT_PORT, field(panel, "port").getText());
                    assertEquals("value", field(panel, "new_parameter").getText());
                    search = named(panel, "initialization.search", JTextField.class);
                    search.setText("new_parameter");
                    named(panel, "initialization.resetSaved", JButton.class).doClick();
                    assertEquals(MariadbProfile.DEFAULT_DATA_DIR_RELATIVE, field(panel, "datadir").getText());
                    assertNull(panel.getPropertyComponents().get("new_parameter"));
                    assertTrue(panel.hasUnsavedInitializationValues());
                    assertFalse(Files.exists(profile.getConfigPath()));
                }
            });
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    @Test
    void saveDisplayedBeforeInitializationKeepsHiddenEditsAndStillRequiresInitialization() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setStep1Completed(true);
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    MariaDBInitializationStep step = new MariaDBInitializationStep(name -> panel);
                    WizardContext context = new WizardContext();
                    context.setName("test");
                    step.onEnter(context);
                    field(panel, "port").setText("4406");
                    field(panel, "datadir").setText("./other-data");
                    addParameter(panel, "hidden_parameter", "pending");
                    named(panel, "initialization.search", JTextField.class).setText("port");
                    assertTrue(named(panel, "initialization.saveDisplayed", JButton.class).isEnabled());
                    named(panel, "initialization.saveDisplayed", JButton.class).doClick();
                    String written = Files.readString(profile.getConfigPath());
                    assertTrue(written.contains("port=4406"));
                    assertFalse(written.contains("datadir="));
                    assertFalse(written.contains("hidden_parameter="));
                    assertEquals("./other-data", field(panel, "datadir").getText());
                    assertEquals("pending", field(panel, "hidden_parameter").getText());
                    assertTrue(panel.hasUnsavedInitializationValues());
                    assertFalse(profile.isStep2Completed());
                    assertNotNull(step.validate(context));
                    assertEquals("Save & Initialize Database", step.getPrimaryButtonLabel(context));
                    assertTrue(Files.exists(profile.getProfileRootPath().resolve("profile.json")));
                    assertTrue(panel.saveInitializationValues());
                    assertFalse(panel.hasUnsavedInitializationValues());
                    assertFalse(profile.isStep2Completed());
                    assertNotNull(step.validate(context));
                    assertEquals("Initialize Database", step.getPrimaryButtonLabel(context));
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void displayedSavePreservesFileAndHiddenEdits(boolean initialized) throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setStep1Completed(true);
                    profile.setStep2Completed(initialized);
                    String original = "# Header\r\n[client]\r\nport=9999\r\n"
                            + "[mysqld] # server options\r\n# keep me\r\nskip-networking # flag=on\r\n"
                            + "port = 3306  # keep inline\r\nmax_connections=100\r\n"
                            + "[mariadb]\r\nother=value\r\n";
                    Files.createDirectories(profile.getConfigPath().getParent());
                    Files.writeString(profile.getConfigPath(), original);
                    profile.addVisibleProperty("max_connections", "100");
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    field(panel, "port").setText("4406");
                    field(panel, "max_connections").setText("200");
                    addParameter(panel, "hidden_parameter", "pending");
                    named(panel, "initialization.search", JTextField.class).setText("port");
                    named(panel, "initialization.saveDisplayed", JButton.class).doClick();
                    assertEquals(original.replace("port = 3306", "port = 4406"),
                            Files.readString(profile.getConfigPath()));
                    assertEquals("200", field(panel, "max_connections").getText());
                    assertEquals("pending", field(panel, "hidden_parameter").getText());
                    assertTrue(profile.isKeyInConfigFile("skip-networking"));
                    assertFalse(profile.isKeyInConfigFile("hidden_parameter"));
                    assertTrue(panel.hasUnsavedInitializationValues());
                    assertEquals(initialized, profile.isStep2Completed());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void missingPathAndWriteFailureRemainUnsaved(boolean initialized) throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = spy(MariadbProfile.forInstallation("test"));
                    profile.setStep1Completed(true);
                    profile.setStep2Completed(initialized);
                    profile.writeConfigFile();
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    field(panel, "port").setText("4406");
                    addParameter(panel, "hidden_parameter", "pending");
                    named(panel, "initialization.search", JTextField.class).setText("port");
                    Path configPath = profile.getConfigPath();
                    doReturn(null).when(profile).getConfigPath();
                    panel.updateUIFromData();
                    assertFalse(named(panel, "initialization.saveDisplayed", JButton.class).isEnabled());
                    assertFalse(saveWithErrorDialog(panel));
                    assertTrue(panel.hasUnsavedInitializationValues());
                    assertEquals("4406", field(panel, "port").getText());
                    doReturn(configPath).when(profile).getConfigPath();
                    panel.updateUIFromData();
                    doThrow(new IOException("write denied")).when(profile).updateConfigFileValues(anyMap());
                    runWithErrorDialog(() -> named(panel, "initialization.saveDisplayed", JButton.class).doClick());
                    assertTrue(panel.hasUnsavedInitializationValues());
                    assertTrue(Files.readString(configPath).contains("port=3306"));
                    assertFalse(Files.readString(configPath).contains("hidden_parameter="));
                    assertEquals("4406", field(panel, "port").getText());
                    assertEquals("pending", field(panel, "hidden_parameter").getText());
                    Files.delete(configPath);
                    Files.createDirectory(configPath);
                    assertFalse(saveWithErrorDialog(panel));
                    assertTrue(panel.hasUnsavedInitializationValues());
                    assertEquals("4406", field(panel, "port").getText());
                    assertEquals(MariadbProfile.DEFAULT_PORT, profile.getPort());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        }
    }

    private static boolean saveWithErrorDialog(MariaDBLegacyProfilePanel panel) {
        AtomicBoolean result = new AtomicBoolean(true);
        runWithErrorDialog(() -> result.set(panel.saveInitializationValues()));
        return result.get();
    }

    private static void runWithErrorDialog(Runnable action) {
        AtomicBoolean shown = new AtomicBoolean(false);
        Timer closeError = new Timer(50, e -> {
            for (Window window : Window.getWindows()) {
                if (window instanceof JDialog dialog && dialog.isShowing() && "Error".equals(dialog.getTitle())) {
                    shown.set(true);
                    dialog.dispose();
                }
            }
        });
        closeError.start();
        try {
            action.run();
        } finally {
            closeError.stop();
        }
        assertTrue(shown.get(), "save failure must display an error");
    }

    private static boolean visible(MariaDBLegacyProfilePanel panel, String key) {
        return ((java.awt.Component) panel.getPropertyComponents().get(key)).isVisible();
    }

    private static JTextField field(MariaDBLegacyProfilePanel panel, String key) {
        Object component = panel.getPropertyComponents().get(key);
        if (component instanceof JComboBox<?> combo) {
            return (JTextField) combo.getEditor().getEditorComponent();
        }
        return (JTextField) component;
    }

    private static void addParameter(MariaDBLegacyProfilePanel panel, String key, String value) {
        named(panel, "initialization.addName", JComboBox.class).setSelectedItem(key);
        named(panel, "initialization.addValue", JTextField.class).setText(value);
        named(panel, "initialization.add", JButton.class).doClick();
    }

    private static JCheckBox findCheckBox(Container root, String text) {
        for (Component component : root.getComponents()) {
            if (component instanceof JCheckBox box && text.equals(box.getText())) return box;
            if (component instanceof Container child) {
                JCheckBox found = findCheckBox(child, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JButton findButton(Container root, String text, boolean tooltip) {
        for (Component component : root.getComponents()) {
            if (component instanceof JButton button
                    && text.equals(tooltip ? button.getToolTipText() : button.getText())) return button;
            if (component instanceof Container child) {
                JButton found = findButton(child, text, tooltip);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T extends JComponent> T named(Container root, String name, Class<T> type) {
        for (Component component : root.getComponents()) {
            if (type.isInstance(component) && name.equals(component.getName())) return type.cast(component);
            if (component instanceof Container child) {
                T found = named(child, name, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
