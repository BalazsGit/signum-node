package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.steps.MariaDBInitializationStep;
import application.utils.io.PathUtils;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.HelpDialog;
import application.utils.gui.GuiColors;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchPanel;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
import javax.swing.JList;
import javax.swing.plaf.basic.ComboPopup;
import java.awt.Component;
import java.awt.Container;
import java.awt.Frame;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MariaDBInitializationPanelTest {
    @Test
    void initializationSearchHighlightsMatchesAndNavigatesBetweenThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            IconFontSwing.register(FontAwesome.getIconFont());
            MariadbProfile profile = MariadbProfile.forInstallation("search-highlight-" + UUID.randomUUID());
            MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
            JTextField search = named(panel, "initialization.search", JTextField.class);
            SearchMatchPanel searchPanel = (SearchMatchPanel) search.getParent();
            // "datadir" and "pid_file" both contain "d" — guaranteed multi-match in default rows.
            search.setText("d");
            String indicator = searchPanel.getMatchIndicatorText();
            assertTrue(indicator.matches("1/\\d+"), "expected 1/N indicator, got '" + indicator + "'");
            int total = Integer.parseInt(indicator.substring(2));
            assertTrue(total >= 2, "expected at least 2 matches for 'd', got " + total);
            assertTrue(searchPanel.getNextMatchButton().isVisible());
            assertTrue(searchPanel.getPreviousMatchButton().isVisible());

            long activeBands = panel.getAllPropertyRows().stream()
                    .map(row -> row.label)
                    .filter(application.utils.gui.SearchMatchLabel.class::isInstance)
                    .map(application.utils.gui.SearchMatchLabel.class::cast)
                    .flatMap(label -> label.getHighlightBands().stream())
                    .filter(band -> GuiColors.getSearchActiveMatch().equals(band.color()))
                    .count();
            assertEquals(1, activeBands, "exactly one match must carry the active highlight color");

            searchPanel.getNextMatchButton().doClick();
            assertEquals("2/" + total, searchPanel.getMatchIndicatorText());
            searchPanel.getPreviousMatchButton().doClick();
            assertEquals("1/" + total, searchPanel.getMatchIndicatorText());
            searchPanel.getPreviousMatchButton().doClick();
            assertEquals(total + "/" + total, searchPanel.getMatchIndicatorText());

            search.setText("");
            assertEquals("", searchPanel.getMatchIndicatorText());
            assertFalse(searchPanel.getNextMatchButton().isVisible());
            long remainingBands = panel.getAllPropertyRows().stream()
                    .map(row -> row.label)
                    .filter(application.utils.gui.SearchMatchLabel.class::isInstance)
                    .map(application.utils.gui.SearchMatchLabel.class::cast)
                    .mapToLong(label -> label.getHighlightBands().size())
                    .sum();
            assertEquals(0, remainingBands, "clearing search must clear all highlight bands");
        });
    }

    @Test
    void initializationHoverFollowsThePropertyRowIncludingAfterFiltering(@TempDir Path root) throws Exception {
        JDialog[] dialog = new JDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("hover-test");
                    profile.setInstalledVersion("11.4");
                    profile.addVisibleProperty("bind-address", "127.0.0.1");
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    dialog[0] = new JDialog((Frame) null);
                    dialog[0].setContentPane(panel);
                    dialog[0].setSize(760, 600);
                    dialog[0].setVisible(true);
                    RowTablePanel table = named(panel, "initialization.properties", RowTablePanel.class);
                    var port = panel.getAllPropertyRows().stream()
                            .filter(row -> "port".equals(row.propertyKey)).findFirst().orElseThrow();
                    var data = panel.getAllPropertyRows().stream()
                            .filter(row -> "datadir".equals(row.propertyKey)).findFirst().orElseThrow();
                    var extra = panel.getAllPropertyRows().stream()
                            .filter(row -> "bind-address".equals(row.propertyKey)).findFirst().orElseThrow();
                    hover(port.input);
                    int activePort = hoverPixels(table, port.label);
                    int inactiveData = hoverPixels(table, data.label);
                    hover(data.input);
                    assertTrue(activePort > hoverPixels(table, port.label));
                    assertTrue(hoverPixels(table, data.label) > inactiveData);
                    hover(extra.extra);
                    assertEquals(inactiveData, hoverPixels(table, data.label));
                    int activeExtra = hoverPixels(table, extra.label);
                    named(panel, "initialization.search", JTextField.class).setText("datadir");
                    dialog[0].validate();
                    hover(data.input);
                    assertTrue(activeExtra > 5);
                    assertTrue(hoverPixels(table, data.label) > 5);
                }
            });
        } finally {
            if (dialog[0] != null) SwingUtilities.invokeAndWait(dialog[0]::dispose);
        }
    }

    private static void hover(Component component) {
        component.dispatchEvent(new MouseEvent(component, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(),
                0, 3, 3, 0, false));
    }

    private static int hoverPixels(RowTablePanel table, Component label) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                table.getWidth(), table.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = image.createGraphics();
        try {
            table.paint(graphics);
            int matches = 0;
            int y = label.getY() + label.getHeight() / 2;
            for (int x = 0; x < table.getWidth(); x++) {
                if (image.getRGB(x, y) == GuiColors.getHoverRow().getRGB()) matches++;
            }
            return matches;
        } finally {
            graphics.dispose();
        }
    }

    @Test
    void parameterSelectionClosesThePopupAndSuggestionsFollowAddAndRemove(@TempDir Path root) throws Exception {
        JDialog[] dialog = new JDialog[1];
        MariaDBLegacyProfilePanel[] panel = new MariaDBLegacyProfilePanel[1];
        javax.swing.LookAndFeel[] previousLookAndFeel = new javax.swing.LookAndFeel[1];
        CountDownLatch focused = new CountDownLatch(1);
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    previousLookAndFeel[0] = javax.swing.UIManager.getLookAndFeel();
                    assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setInstalledVersion("11.4");
                    panel[0] = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    JComboBox<?> combo = named(panel[0], "initialization.addName", JComboBox.class);
                    JTextField editor = (JTextField) combo.getEditor().getEditorComponent();
                    editor.addFocusListener(new FocusAdapter() {
                        @Override public void focusGained(FocusEvent event) { focused.countDown(); }
                    });
                    dialog[0] = new JDialog((Frame) null);
                    dialog[0].setContentPane(panel[0]);
                    dialog[0].setSize(760, 600);
                    dialog[0].setVisible(true);
                    editor.requestFocusInWindow();
                    if (editor.isFocusOwner()) focused.countDown();
                }
            });
            assertTrue(focused.await(5, TimeUnit.SECONDS), "parameter editor must receive focus");
            SwingUtilities.invokeAndWait(() -> {
                JComboBox<?> combo = named(panel[0], "initialization.addName", JComboBox.class);
                ((JTextField) combo.getEditor().getEditorComponent()).setText("max_all");
            });
            SwingUtilities.invokeAndWait(() -> {
                JComboBox<?> combo = named(panel[0], "initialization.addName", JComboBox.class);
                int index = comboItemIndex(combo, "max_allowed_packet");
                assertTrue(index >= 0, "partial input must still offer the matching parameter");
                assertTrue(combo.isPopupVisible());
                ComboPopup popup = (ComboPopup) combo.getUI().getAccessibleChild(combo, 0);
                JList<?> list = popup.getList();
                list.setSelectedIndex(index);
                Rectangle cell = list.getCellBounds(index, index);
                list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(),
                        0, cell.x + cell.width / 2, cell.y + cell.height / 2, 1, false, MouseEvent.BUTTON1));
                assertEquals("max_allowed_packet", combo.getSelectedItem());
                assertEquals("max_allowed_packet", ((JTextField) combo.getEditor().getEditorComponent()).getText());
            });
            SwingUtilities.invokeAndWait(() -> {
                JComboBox<?> combo = named(panel[0], "initialization.addName", JComboBox.class);
                JTextField editor = (JTextField) combo.getEditor().getEditorComponent();
                assertEquals("max_allowed_packet", editor.getText());
                assertEquals("max_allowed_packet", combo.getSelectedItem());
                assertEquals(-1, comboItemIndex(combo, "max_allowed_packet"));
                assertFalse(combo.isPopupVisible());
                combo.showPopup();
                assertTrue(combo.isPopupVisible());
                assertEquals(-1, comboItemIndex(combo, "max_allowed_packet"));
                assertTrue(comboItemIndex(combo, "max_connections") >= 0);
                assertEquals("max_allowed_packet", editor.getText());
                combo.hidePopup();
                editor.setText("max_all");
            });
            SwingUtilities.invokeAndWait(() -> {
                JComboBox<?> combo = named(panel[0], "initialization.addName", JComboBox.class);
                assertTrue(comboItemIndex(combo, "max_allowed_packet") >= 0);
                assertTrue(combo.isPopupVisible());
                combo.setSelectedIndex(comboItemIndex(combo, "max_allowed_packet"));
                assertFalse(combo.isPopupVisible(), "selecting a suggestion must immediately close the popup");
            });
            SwingUtilities.invokeAndWait(() -> {
                named(panel[0], "initialization.addValue", JTextField.class).setText("1024");
                named(panel[0], "initialization.add", JButton.class).doClick();
                assertEquals("1024", field(panel[0], "max_allowed_packet").getText());
                JComboBox<?> combo = named(panel[0], "initialization.addName", JComboBox.class);
                assertEquals(-1, comboItemIndex(combo, "max_allowed_packet"),
                        "an added parameter must not be suggested again");
                named(panel[0], "initialization.remove.max_allowed_packet", JButton.class).doClick();
                combo = named(panel[0], "initialization.addName", JComboBox.class);
                assertTrue(comboItemIndex(combo, "max_allowed_packet") >= 0,
                        "a removed parameter must become available again");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (dialog[0] != null) dialog[0].dispose();
                if (previousLookAndFeel[0] != null) {
                    try {
                        javax.swing.UIManager.setLookAndFeel(previousLookAndFeel[0]);
                    } catch (javax.swing.UnsupportedLookAndFeelException e) {
                        throw new AssertionError(e);
                    }
                }
            });
        }
    }

    private static int comboItemIndex(JComboBox<?> combo, String value) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (value.equals(combo.getItemAt(i))) return i;
        }
        return -1;
    }

    @Test
    void removingSavedParameterMakesItAvailableAgain(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(root);
                IconFontSwing.register(FontAwesome.getIconFont());
                MariadbProfile profile = MariadbProfile.forInstallation("test");
                profile.setInstalledVersion("11.4");
                profile.addVisibleProperty("max_connections", "200");
                profile.writeConfigFile();
                MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                JComboBox<?> combo = named(panel, "initialization.addName", JComboBox.class);
                assertEquals(-1, comboItemIndex(combo, "max_connections"));

                named(panel, "initialization.remove.max_connections", JButton.class).doClick();
                combo = named(panel, "initialization.addName", JComboBox.class);
                assertTrue(comboItemIndex(combo, "max_connections") >= 0);
                assertFalse(Files.readString(profile.getConfigPath()).contains("max_connections="));

                addParameter(panel, "max_connections", "300");
                combo = named(panel, "initialization.addName", JComboBox.class);
                assertEquals(-1, comboItemIndex(combo, "max_connections"));
                assertEquals("300", field(panel, "max_connections").getText());
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void removingParameterPreservesFileValuesAndPendingEdits(boolean savedParameter) throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setInstalledVersion("11.4");
                    Path config = profile.getConfigPath();
                    Files.createDirectories(config.getParent());
                    String original = "[mysqld]\nport=4506\ndatadir=\"./existing-data\"\n"
                            + "keep_setting=old\n" + (savedParameter ? "extra_setting=old\n" : "")
                            + "[client]\nport=9999\n";
                    Files.writeString(config, original);
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);

                    assertEquals("4506", field(panel, "port").getText());
                    assertEquals("./existing-data", field(panel, "datadir").getText());
                    if (!savedParameter) addParameter(panel, "extra_setting", "new");
                    field(panel, "port").setText("5506");
                    field(panel, "datadir").setText("./pending-data");
                    field(panel, "keep_setting").setText("pending");
                    named(panel, "initialization.search", JTextField.class).setText("extra_setting");

                    named(panel, "initialization.remove.extra_setting", JButton.class).doClick();

                    assertNull(panel.getPropertyComponents().get("extra_setting"));
                    assertEquals("5506", field(panel, "port").getText());
                    assertEquals("./pending-data", field(panel, "datadir").getText());
                    assertEquals("pending", field(panel, "keep_setting").getText());
                    assertTrue(panel.hasUnsavedInitializationValues());
                    assertEquals(original.replace("extra_setting=old\n", ""), Files.readString(config));
                    named(panel, "initialization.search", JTextField.class).setText("");
                    named(panel, "initialization.resetSaved", JButton.class).doClick();
                    assertEquals("4506", field(panel, "port").getText());
                    assertEquals("./existing-data", field(panel, "datadir").getText());
                    assertEquals("old", field(panel, "keep_setting").getText());
                    assertFalse(panel.hasUnsavedInitializationValues());
                    field(panel, "port").setText("5506");
                    field(panel, "datadir").setText("./pending-data");
                    field(panel, "keep_setting").setText("pending");
                    assertTrue(panel.saveInitializationValues());
                    MariaDBLegacyProfilePanel reopened =
                            MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    assertEquals("5506", field(reopened, "port").getText());
                    assertEquals("./pending-data", field(reopened, "datadir").getText());
                    assertEquals("pending", field(reopened, "keep_setting").getText());
                    assertNull(reopened.getPropertyComponents().get("extra_setting"));
                    assertFalse(reopened.hasUnsavedInitializationValues());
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
    void removingNewParameterWithoutConfigPreservesDefaultValues() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setInstalledVersion("11.4");
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    addParameter(panel, "extra_setting", "new");
                    named(panel, "initialization.remove.extra_setting", JButton.class).doClick();
                    assertEquals(MariadbProfile.DEFAULT_PORT, field(panel, "port").getText());
                    assertEquals(MariadbProfile.DEFAULT_DATA_DIR_RELATIVE, field(panel, "datadir").getText());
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
    void initializationUsesPlusButtonAndRemovesExtraParametersFromMyIni() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setInstalledVersion("11.4");
                    profile.addVisibleProperty("extra_setting", "remove-me");
                    profile.addVisibleProperty("keep_setting", "keep-me");
                    profile.writeConfigFile();
                    Files.writeString(profile.getConfigPath(), "[client]\nport=3307\n",
                            StandardOpenOption.APPEND);
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);

                    JButton add = named(panel, "initialization.add", JButton.class);
                    assertNotNull(add.getIcon());
                    assertEquals("", add.getText());
                    JButton standardPlus = new JButton();
                    ConfigurationUtils.styleNewProfileButton(standardPlus);
                    assertEquals(standardPlus.isContentAreaFilled(), add.isContentAreaFilled());
                    assertNotNull(add.getRolloverIcon());
                    assertArrayEquals(iconPixels(standardPlus), iconPixels(add));
                    JButton remove = named(panel, "initialization.remove.extra_setting", JButton.class);
                    assertNotNull(remove);
                    assertNotNull(findButton(panel, "Information about extra_setting", true));

                    remove.doClick();

                    assertFalse(profile.getVisibleProperties().contains("extra_setting"));
                    assertNull(panel.getPropertyComponents().get("extra_setting"));
                    String config = Files.readString(profile.getConfigPath());
                    assertFalse(config.contains("extra_setting="));
                    assertTrue(config.contains("keep_setting=keep-me"));
                    assertTrue(config.contains("[client]\nport=3307"));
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
    void filteredSaveAndResetPreserveHiddenEditsAndNewParameters() throws Exception {
        Path root = Path.of("build", "mariadb-panel-test", UUID.randomUUID().toString()).toAbsolutePath();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                    paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                            .thenReturn(root);
                    IconFontSwing.register(FontAwesome.getIconFont());
                    MariadbProfile profile = MariadbProfile.forInstallation("test");
                    profile.setInstalledVersion("11.4");
                    profile.setInstanceInitialized(true);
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
                    profile.setInstalledVersion("11.4");
                    profile.setInstanceInitialized(true);
                    profile.writeConfigFile();
                    MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                    JTextField search = named(panel, "initialization.search", JTextField.class);
                    assertInstanceOf(SearchMatchPanel.class, search.getParent());
                    SearchMatchPanel searchPanel = (SearchMatchPanel) search.getParent();
                    // The search field keeps its fixed shared 16-column width:
                    // the panel is not compressed below it (a narrow wizard
                    // offers a horizontal scrollbar instead of squashing it).
                    int fixedWidth = search.getPreferredSize().width;
                    searchPanel.setSize(150, searchPanel.getPreferredSize().height);
                    searchPanel.doLayout();
                    assertEquals(fixedWidth, search.getWidth(),
                            "the search field must keep its fixed width, was " + search.getWidth());
                    assertTrue(searchPanel.getMinimumSize().width >= fixedWidth,
                            "the search box must not compress below the field's fixed width");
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
                    profile.setInstalledVersion(null);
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
                    profile.setInstalledVersion("11.4");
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
                    profile.setInstalledVersion("11.4");
                    profile.setInstanceInitialized(true);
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
                    profile.setInstalledVersion("11.4");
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
                    profile.setInstalledVersion("11.4");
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
                    assertFalse(profile.isInstanceInitialized());
                    assertNotNull(step.validate(context));
                    assertEquals("Save & Initialize Database", step.getPrimaryButtonLabel(context));
                    assertTrue(Files.exists(profile.getProfileRootPath().resolve("profile.json")));
                    assertTrue(panel.saveInitializationValues());
                    assertFalse(panel.hasUnsavedInitializationValues());
                    assertFalse(profile.isInstanceInitialized());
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
                    profile.setInstalledVersion("11.4");
                    profile.setInstanceInitialized(initialized);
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
                    assertEquals(initialized, profile.isInstanceInitialized());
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
                    profile.setInstalledVersion("11.4");
                    profile.setInstanceInitialized(initialized);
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
                    doThrow(new IOException("write denied")).when(profile).updateConfigFileValues(anyMap(), anyMap());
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

    @Test
    void externalEditIsNotOverwrittenAndDraftRemainsUnsaved(@TempDir Path root) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(root);
                IconFontSwing.register(FontAwesome.getIconFont());
                MariadbProfile profile = MariadbProfile.forInstallation("test");
                profile.setInstalledVersion("11.4");
                profile.writeConfigFile();
                MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                field(panel, "port").setText("4406");
                Files.writeString(profile.getConfigPath(), "[mysqld]\nport=5506\n");
                assertFalse(saveWithErrorDialog(panel));
                assertEquals("4406", field(panel, "port").getText());
                assertTrue(panel.hasEditedInitializationValues());
                assertEquals("5506", profile.readConfigFileValues().get("port"));
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void savingAnotherRowDoesNotAdoptAnExternalChangeAsTheHiddenRowsBaseline(@TempDir Path root)
            throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(root);
                IconFontSwing.register(FontAwesome.getIconFont());
                MariadbProfile profile = MariadbProfile.forInstallation("test");
                profile.setInstalledVersion("11.4");
                Files.createDirectories(profile.getConfigPath().getParent());
                Files.writeString(profile.getConfigPath(), "[mysqld]\nport=3306\nmax_connections=100\n");
                profile.addVisibleProperty("max_connections", "100");
                MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.initializeContentForProfile(profile);
                field(panel, "port").setText("4406");
                field(panel, "max_connections").setText("150");
                Files.writeString(profile.getConfigPath(), "[mysqld]\nport=3306\nmax_connections=200\n");
                named(panel, "initialization.search", JTextField.class).setText("port");
                named(panel, "initialization.saveDisplayed", JButton.class).doClick();
                assertEquals("4406", profile.readConfigFileValues().get("port"));
                named(panel, "initialization.search", JTextField.class).setText("max_connections");
                runWithErrorDialog(() -> named(panel, "initialization.saveDisplayed", JButton.class).doClick());
                assertEquals("200", profile.readConfigFileValues().get("max_connections"));
                assertEquals("150", field(panel, "max_connections").getText());
                assertTrue(panel.hasEditedInitializationValues());
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static int[] iconPixels(JButton button) {
        var icon = button.getIcon();
        var image = new java.awt.image.BufferedImage(icon.getIconWidth(), icon.getIconHeight(),
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            icon.paintIcon(button, graphics, 0, 0);
        } finally {
            graphics.dispose();
        }
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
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
