package application.module.node.gui.wizard;

import application.module.node.gui.configuration.JdbcConfigurationPanel;
import application.module.node.gui.configuration.NodeLoggingPanel;
import application.module.database.api.MariaDbApiModels.MainVersionInfo;
import application.module.database.api.MariaDbApiModels.SubVersionInfo;
import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.gui.MariaDBLegacyProfilePanel;
import application.module.database.profile.PostgresProfile;
import application.module.node.gui.wizard.steps.DatabaseConnectionStep;
import application.module.node.gui.wizard.steps.MariaDBInitializationStep;
import application.module.node.gui.wizard.steps.MariaDBDatabasesStep;
import application.module.node.gui.wizard.steps.MariaDBProfileNameStep;
import application.module.node.gui.wizard.steps.MariaDBSummaryStep;
import application.module.node.gui.wizard.steps.NodeConfigurationStep;
import application.module.node.gui.wizard.steps.PostgresInitializationStep;
import application.module.node.profile.SqliteDatabasePaths;
import application.utils.gui.HelpButton;
import application.utils.gui.GuiConstants;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JButton;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JScrollBar;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Rectangle2D;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class SetupWizardDialogLayoutTest {

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @Test
    void mariaDbAdminAccessExpandsInTheActualWizard() throws Exception {
        SetupWizardDialog[] dialog = new SetupWizardDialog[1];
        List<Integer> observedHeights = new java.util.ArrayList<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                WizardContext context = new WizardContext();
                context.setName("wizard-layout-test");
                MariaDBDatabasesStep step = new MariaDBDatabasesStep();
                step.onEnter(context);
                WizardNavigation navigation = mock(WizardNavigation.class);
                when(navigation.getSteps()).thenReturn(List.of(step));
                when(navigation.currentStep()).thenReturn(step);
                when(navigation.getContext()).thenReturn(context);
                dialog[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                dialog[0].setModal(false);
                dialog[0].setSize(780, 640);
                dialog[0].setVisible(true);
                JPanel content = (JPanel) allComponents(dialog[0]).stream()
                        .filter(c -> "databases.adminContent".equals(c.getName())).findFirst().orElseThrow();
                content.addComponentListener(new java.awt.event.ComponentAdapter() {
                    @Override
                    public void componentResized(java.awt.event.ComponentEvent e) {
                        observedHeights.add(content.getHeight());
                    }
                });
                javax.swing.AbstractButton toggle = (javax.swing.AbstractButton) allComponents(dialog[0]).stream()
                        .filter(c -> "databases.adminToggle".equals(c.getName())).findFirst().orElseThrow();
                toggle.doClick(0);
            });
            assertEventually(() -> {
                JPanel content = (JPanel) allComponents(dialog[0]).stream()
                        .filter(c -> "databases.adminContent".equals(c.getName())).findFirst().orElseThrow();
                assertTrue(content.isShowing());
                assertTrue(content.getHeight() >= content.getComponent(0).getPreferredSize().height,
                        "credentials must have their full actual height, not just a changed preferred size: "
                                + content.getHeight() + " / " + content.getComponent(0).getPreferredSize().height);
                javax.swing.JPasswordField password = find(content, javax.swing.JPasswordField.class);
                assertNotNull(password);
                Rectangle bounds = SwingUtilities.convertRectangle(password.getParent(), password.getBounds(), content);
                assertTrue(bounds.y >= 0 && bounds.y + bounds.height <= content.getHeight(),
                        "password must be visible inside the expanded section");
                int fullHeight = content.getComponent(0).getPreferredSize().height;
                assertTrue(observedHeights.stream().anyMatch(height -> height > 0 && height < fullHeight),
                        "the section must visibly pass through intermediate heights");
            });
            SwingUtilities.invokeAndWait(() -> dialog[0].setSize(360, 420));
            assertEventually(() -> {
                JPanel content = (JPanel) allComponents(dialog[0]).stream()
                        .filter(c -> "databases.adminContent".equals(c.getName())).findFirst().orElseThrow();
                javax.swing.JPasswordField password = find(content, javax.swing.JPasswordField.class);
                Rectangle bounds = SwingUtilities.convertRectangle(password.getParent(), password.getBounds(), content);
                assertTrue(password.getWidth() >= 40 && bounds.x >= 0
                        && bounds.x + bounds.width <= content.getWidth(),
                        "password input must fit in the bordered admin section at the minimum width");
            });
            SwingUtilities.invokeAndWait(() -> {
                javax.swing.AbstractButton toggle = (javax.swing.AbstractButton) allComponents(dialog[0]).stream()
                        .filter(c -> "databases.adminToggle".equals(c.getName())).findFirst().orElseThrow();
                toggle.doClick(0);
            });
            assertEventually(() -> {
                JPanel content = (JPanel) allComponents(dialog[0]).stream()
                        .filter(c -> "databases.adminContent".equals(c.getName())).findFirst().orElseThrow();
                assertTrue(!content.isVisible());
            });
        } finally {
            if (dialog[0] != null) SwingUtilities.invokeAndWait(dialog[0]::dispose);
        }
    }

    @Test
    void mariaDbDatabaseControlsFitMinimumWizardWidth() throws Exception {
        SetupWizardDialog[] dialog = new SetupWizardDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                WizardContext context = new WizardContext();
                context.setName("wizard-layout-test");
                context.setDatabasesDraft(java.util.stream.IntStream.range(0, 20)
                        .mapToObj(i -> new WizardContext.DatabaseDraft("database_" + i, "Description " + i))
                        .toList());
                MariaDBDatabasesStep step = new MariaDBDatabasesStep();
                step.onEnter(context);
                WizardNavigation navigation = mock(WizardNavigation.class);
                when(navigation.getSteps()).thenReturn(List.of(step));
                when(navigation.currentStep()).thenReturn(step);
                when(navigation.getContext()).thenReturn(context);
                dialog[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                dialog[0].setModal(false);
                dialog[0].setSize(360, 420);
                dialog[0].setVisible(true);
            });
            assertEventually(() -> {
                List<Component> components = allComponents(dialog[0]);
                JScrollPane scroll = (JScrollPane) components.stream()
                        .filter(c -> "databases.scroll".equals(c.getName())).findFirst().orElseThrow();
                assertTrue(scroll.getVerticalScrollBar().isVisible());
                JPanel row = (JPanel) components.stream()
                        .filter(c -> "databases.row".equals(c.getName())).findFirst().orElseThrow();
                for (Component control : row.getComponents()) {
                    Rectangle bounds = control.getBounds();
                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= row.getWidth(),
                            "row controls must fit the minimum wizard width: " + bounds + " in " + row.getSize());
                }
                for (String name : List.of("databases.newName", "databases.newDescription", "databases.add")) {
                    Component control = components.stream().filter(c -> name.equals(c.getName()))
                            .findFirst().orElseThrow();
                    Rectangle bounds = control.getBounds();
                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= control.getParent().getWidth(),
                            name + " must fit the minimum wizard width");
                    assertTrue(bounds.width >= 24, name + " must remain usable");
                }
            });
        } finally {
            if (dialog[0] != null) SwingUtilities.invokeAndWait(dialog[0]::dispose);
        }
    }

    @Test
    void mariaDbSummaryControlsFitMinimumWizardWidth() throws Exception {
        SetupWizardDialog[] dialog = new SetupWizardDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                WizardContext context = new WizardContext();
                context.setName("summary-layout");
                context.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft("signum", "")));
                context.setUsersDraft(List.of(new WizardContext.UserDraft("node", "localhost", "",
                        List.of(new WizardContext.GrantDraft("signum", "ALL")))));
                MariaDBSummaryStep step = new MariaDBSummaryStep();
                step.onEnter(context);
                WizardNavigation navigation = mock(WizardNavigation.class);
                when(navigation.getSteps()).thenReturn(List.of(step));
                when(navigation.currentStep()).thenReturn(step);
                when(navigation.getContext()).thenReturn(context);
                dialog[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                dialog[0].setModal(false);
                dialog[0].setSize(360, 600);
                dialog[0].setVisible(true);
            });
            assertEventually(() -> {
                List<Component> components = allComponents(dialog[0]);
                for (String name : List.of("summary.database", "summary.user", "summary.testConnection",
                        "summary.testStatus", "summary.togglePasswords")) {
                    Component control = components.stream().filter(c -> name.equals(c.getName()))
                            .findFirst().orElseThrow();
                    Rectangle bounds = control.getBounds();
                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= control.getParent().getWidth(),
                            name + " must fit the minimum wizard width: " + bounds);
                    assertTrue(bounds.width > 0, name + " must remain visible");
                }
            });
        } finally {
            if (dialog[0] != null) SwingUtilities.invokeAndWait(dialog[0]::dispose);
        }
    }

    @Test
    void mariaDbStepHeadingsMatchNodeHeadingSeparation() throws Exception {
        List<SetupWizardDialog> dialogs = new java.util.ArrayList<>();
        javax.swing.LookAndFeel[] previousLookAndFeel = new javax.swing.LookAndFeel[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                previousLookAndFeel[0] = javax.swing.UIManager.getLookAndFeel();
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                NodeSetupWizardDialog node = new NodeSetupWizardDialog(null, null);
                dialogs.add(node);
                WizardContext context = new WizardContext();
                context.setName("wizard-layout-test");
                List<WizardStep> steps = List.of(new MariaDBProfileNameStep(java.util.Set::of),
                        new MariaDBDatabasesStep(), new MariaDBSummaryStep());
                for (WizardStep step : steps) {
                    step.onEnter(context);
                    WizardNavigation navigation = mock(WizardNavigation.class);
                    when(navigation.getSteps()).thenReturn(List.of(step));
                    when(navigation.currentStep()).thenReturn(step);
                    when(navigation.getContext()).thenReturn(context);
                    dialogs.add(new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null));
                }
                for (SetupWizardDialog dialog : dialogs) {
                    dialog.setModal(false);
                    dialog.setSize(780, 640);
                    dialog.setVisible(true);
                }
            });
            assertEventually(() -> {
                JEditorPane nodeHeading = findText(dialogs.get(0), "Name the profile");
                javax.swing.JTextArea nodeInfo = find(dialogs.get(0), javax.swing.JTextArea.class);
                assertNotNull(nodeHeading);
                assertNotNull(nodeInfo);
                int expected = verticalGap(nodeHeading, nodeInfo, dialogs.get(0));
                String[] headings = {"Name the profile", "Databases", "Summary"};
                for (int i = 1; i < dialogs.size(); i++) {
                    SetupWizardDialog dialog = dialogs.get(i);
                    JEditorPane heading = findText(dialog, headings[i - 1]);
                    JComponent content = i == 2 ? findText(dialog, "Create the databases this node needs")
                            : find(dialog, javax.swing.JTextArea.class);
                    if (i == 3) {
                        content = (JComponent) SwingUtilities.getAncestorOfClass(JScrollPane.class, content);
                    }
                    assertNotNull(heading);
                    assertNotNull(content);
                    int gap = verticalGap(heading, content, dialog);
                    assertTrue(Math.abs(gap - expected) <= 5,
                            headings[i - 1] + " gap " + gap + " must match node gap " + expected);
                }
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                dialogs.forEach(SetupWizardDialog::dispose);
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

    private static int verticalGap(JComponent heading, JComponent content, Container root) {
        return SwingUtilities.convertPoint(content, 0, 0, root).y
                - SwingUtilities.convertPoint(heading, 0, heading.getHeight(), root).y;
    }

    @Test
    void jdbcEditorWithoutHelpUsesTheSharedGap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JdbcConfigurationPanel jdbc = new JdbcConfigurationPanel(".", null, null);
            int previousX = -1;
            for (int width : new int[] {700, 400, 700}) {
                jdbc.setSize(width, jdbc.getPreferredSize().height);
                jdbc.doLayout();
                int labelRight = java.util.Arrays.stream(jdbc.getComponents())
                        .filter(component -> component instanceof JLabel && component.isVisible())
                        .mapToInt(component -> component.getX() + component.getWidth())
                        .max().orElseThrow();
                int inputX = jdbc.getEngineComboComponent().getX();
                assertEquals(GuiConstants.KEY_VALUE_GAP, inputX - labelRight);
                if (previousX >= 0) {
                    assertEquals(previousX, inputX, "the label column must not resize");
                }
                previousX = inputX;
            }
        });
    }


    @Test
    void nodeDatabaseHelpDescribesSqliteAndServerSettings() throws Exception {
        javax.swing.JDialog[] owner = new javax.swing.JDialog[1];
        java.nio.file.Path profile = java.nio.file.Files.createTempDirectory(
                SqliteDatabasePaths.conventionBase(), "wizard-help-");
        try {
            SwingUtilities.invokeAndWait(() -> {
                DatabaseConnectionStep step = new DatabaseConnectionStep();
                WizardContext context = new WizardContext();
                context.setEngine(DatabaseEngine.SQLITE);
                step.onEnter(context);
                owner[0] = new javax.swing.JDialog();
                owner[0].add(step.getPanel());
                owner[0].setSize(780, 640);
                owner[0].setVisible(true);
                JdbcConfigurationPanel jdbc = find(step.getPanel(), JdbcConfigurationPanel.class);
                assertNotNull(jdbc);
                for (String[] item : List.of(
                        new String[]{"Engine", "selected in the previous step"},
                        new String[]{"Path", "directory containing the SQLite database file"},
                        new String[]{"DB file", "SQLite"})) {
                    assertConnectionHelp(owner[0], jdbc, item[0], item[1]);
                }
                findRadio(step.getPanel(), "Linked Database Profile").doClick();
                assertTrue(jdbc.isLinkedMode());
                ((javax.swing.JComboBox<?>) jdbc.getProfileComboComponent())
                        .setSelectedItem(profile.getFileName().toString());
                owner[0].validate();
                assertConnectionHelp(owner[0], jdbc, "Profile", "database profile linked to this node");
                assertTrue(!findHelp(jdbc, "Path").isShowing(), "manual path help must be hidden in linked mode");
                findRadio(step.getPanel(), "Custom db.URL").doClick();
                owner[0].validate();
                assertTrue(!findHelp(jdbc, "Profile").isShowing(), "profile help must be hidden in manual mode");
                assertTrue(findHelp(jdbc, "Path").isShowing(), "path help must reappear in manual mode");
                context.setEngine(DatabaseEngine.POSTGRESQL);
                step.onEnter(context);
                owner[0].validate();
                for (String[] item : List.of(
                        new String[]{"Database", "server database"},
                        new String[]{"Host", "hostname or IP address"},
                        new String[]{"Port", "TCP port"},
                        new String[]{"Suffix", "JDBC connection parameters"},
                        new String[]{"Username", "database account"},
                        new String[]{"Password", "password for the selected"})) {
                    assertConnectionHelp(owner[0], jdbc, item[0], item[1]);
                }
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (owner[0] != null) {
                    owner[0].dispose();
                }
            });
            java.nio.file.Files.deleteIfExists(profile);
        }
    }

    private static void assertConnectionHelp(javax.swing.JDialog owner, JdbcConfigurationPanel jdbc,
            String key, String expected) {
        HelpButton help = findHelp(jdbc, key);
        assertNotNull(help, key);
        assertTrue(help.isShowing(), "help must be visible: " + key);
        StringBuilder content = new StringBuilder();
        javax.swing.Timer close = new javax.swing.Timer(50, event -> {
            for (java.awt.Window window : owner.getOwnedWindows()) {
                if (window instanceof javax.swing.JDialog dialog
                        && dialog.isShowing() && "Connection Information".equals(dialog.getTitle())) {
                    for (Component component : allComponents(dialog)) {
                        if (component instanceof JLabel label && label.getText() != null) {
                            content.append(label.getText());
                        }
                    }
                    dialog.dispose();
                }
            }
        });
        close.setRepeats(false);
        close.start();
        help.doClick();
        close.stop();
        assertTrue(content.toString().contains("<b>" + key + "</b>"), "missing title for " + key);
        assertTrue(content.toString().contains(expected), "incorrect description for " + key + ": " + content);
    }

    @Test
    void bothWizardsShowTheirFirstStepAtDefaultAndMinimumSize() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<Supplier<SetupWizardDialog>> factories = List.of(
                    () -> new NodeSetupWizardDialog(null, null), () -> new MariaDBProfileWizard(null, null));
            for (Supplier<SetupWizardDialog> factory : factories) {
                SetupWizardDialog dialog = factory.get();
                try {
                    dialog.setModal(false);
                    dialog.setVisible(true);
                    for (Dimension size : List.of(new Dimension(780, 640),
                            new Dimension(400, 420), new Dimension(360, 420))) {
                        dialog.setSize(size);
                        dialog.validate();
                        JRadioButton radio = find(dialog, JRadioButton.class);
                        assertNotNull(radio);
                        assertTrue(radio.isShowing() && radio.getWidth() > 0 && radio.getHeight() > 0,
                                "profile-name controls must be visible at " + size);
                        JScrollPane scroll = find(dialog, JScrollPane.class);
                        assertTrue(scroll.getViewport().getHeight() > 100, "the content row must grow");
                        JTextField field = find(dialog, JTextField.class);
                        assertNotNull(field);
                        assertTrue(field.getWidth() >= 80, "the name field must have a usable width");
                        assertTrue(field.getWidth() <= scroll.getViewport().getWidth(),
                                "the name field must fit in the viewport");
                        JButton cancel = findButton(dialog, "Cancel");
                        Rectangle cancelBounds = SwingUtilities.convertRectangle(
                                cancel.getParent(), cancel.getBounds(), dialog.getContentPane());
                        Rectangle scrollBounds = SwingUtilities.convertRectangle(
                                scroll.getParent(), scroll.getBounds(), dialog.getContentPane());
                        int rightGap = scrollBounds.x + scrollBounds.width - cancelBounds.x - cancelBounds.width;
                        assertTrue(rightGap >= 0 && rightGap <= 20,
                                "the buttons must be aligned with the right edge at " + size + ": " + rightGap);
                        assertHeaderGap(dialog);
                    }
                } finally {
                    dialog.dispose();
                }
            }
        });
    }

    @Test
    void mariaDbInstallerAlignsAndKeepsVersionControlsCompact() throws Exception {
        MariaDBProfileWizard[] holder = new MariaDBProfileWizard[1];
        javax.swing.LookAndFeel[] previousLookAndFeel = new javax.swing.LookAndFeel[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                previousLookAndFeel[0] = javax.swing.UIManager.getLookAndFeel();
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                holder[0] = new MariaDBProfileWizard(null, null);
                holder[0].setModal(false);
                holder[0].setVisible(true);
                findButton(holder[0], "Next").doClick();
            });
            int[][] widths = new int[3][3];
            List<Dimension> sizes = List.of(new Dimension(780, 640), new Dimension(1000, 640),
                    new Dimension(360, 420));
            for (int i = 0; i < sizes.size(); i++) {
                int index = i;
                Dimension size = sizes.get(i);
                SwingUtilities.invokeAndWait(() -> {
                    holder[0].setSize(size);
                    holder[0].validate();
                });
                assertEventually(() -> {
                    JScrollPane outerScroll = find(holder[0], JScrollPane.class);
                    assertTrue(outerScroll.getWidth() <= size.width - 15
                            && outerScroll.getWidth() >= size.width - 80);
                    assertTrue(!outerScroll.getHorizontalScrollBar().isVisible(),
                            "the installer must fit the window at " + size);
                    JEditorPane subtitle = findText(holder[0], "Select the MariaDB version");
                    JLabel label = findLabel(holder[0], "Select MariaDB version");
                    JLabel selected = findLabelStartingWith(holder[0], "Selected version:");
                    JLabel path = findLabelStartingWith(holder[0], "Profile Directory:");
                    assertNotNull(subtitle);
                    assertNotNull(label);
                    assertNotNull(selected);
                    assertNotNull(path);
                    assertTextFits(outerScroll, subtitle);
                    assertTrue(subtitle.getFont().isBold() && subtitle.getFont().getSize2D()
                            > label.getFont().getSize2D(), "the subtitle must use the wizard heading style");
                    assertEquals(javax.swing.UIManager.getFont("Label.font"), label.getFont(),
                            "the version field label must use the body style");
                    Container root = holder[0].getContentPane();
                    Point subtitlePos = SwingUtilities.convertPoint(subtitle, 0, 0, root);
                    Point labelPos = SwingUtilities.convertPoint(label, 0, 0, root);
                    Point selectedPos = SwingUtilities.convertPoint(selected, 0, 0, root);
                    Point pathPos = SwingUtilities.convertPoint(path, 0, 0, root);
                    assertEquals(subtitlePos.x, labelPos.x, "the selector must align with the subtitle");
                    assertEquals(labelPos.x, selectedPos.x, "the selected version must align with the label");
                    assertEquals(labelPos.x, pathPos.x, "the profile directory must align with the content");
                    int gap = labelPos.y - subtitlePos.y - subtitle.getHeight();
                    assertTrue(gap >= 23 && gap <= 33,
                            "the version controls must have the node-style heading gap: " + gap);
                    List<Component> combos = allComponents(holder[0]).stream()
                            .filter(javax.swing.JComboBox.class::isInstance)
                            .filter(Component::isShowing).toList();
                    assertEquals(3, combos.size());
                    Point firstComboPos = SwingUtilities.convertPoint(combos.get(0), 0, 0, root);
                    assertEquals(labelPos.x, firstComboPos.x, "the selector must align with its label");
                    assertTrue(selectedPos.y >= firstComboPos.y + combos.get(0).getHeight(),
                            "the selected version must appear below the selector");
                    for (int j = 0; j < combos.size(); j++) {
                        Component combo = combos.get(j);
                        widths[index][j] = combo.getWidth();
                        assertTrue(widths[index][j] > 25 && widths[index][j] < 100,
                                "version selectors must stay compact");
                        Component view = outerScroll.getViewport().getView();
                        for (Component child = combo; child != view; child = child.getParent()) {
                            Point position = SwingUtilities.convertPoint(combo, 0, 0, child.getParent());
                            assertTrue(position.x >= 0
                                    && position.x + combo.getWidth() <= child.getParent().getWidth(),
                                    "version selectors must not be clipped at " + size + ": "
                                            + child.getClass().getName() + " " + child.getBounds()
                                            + " inside " + child.getParent().getClass().getName()
                                            + " " + child.getParent().getSize());
                        }
                    }
                });
            }
            assertTrue(java.util.Arrays.equals(widths[0], widths[1])
                    && java.util.Arrays.equals(widths[0], widths[2]),
                    "version selector widths must not grow with the window");

            String longPath = "Profile Directory: C:\\database\\MariaDB\\"
                    + "a-long-profile-directory-name-that-needs-horizontal-scrolling";
            SwingUtilities.invokeAndWait(() ->
                    findLabelStartingWith(holder[0], "Profile Directory:").setText(longPath));
            assertEventually(() -> {
                JLabel path = findLabel(holder[0], longPath);
                JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, path);
                JScrollBar bar = overflowBar(scroll);
                assertTrue(bar.isVisible(), "a long profile directory must be scrollable");
                assertTrue(scroll.getViewport().getHeight() >= path.getPreferredSize().height,
                        "the full path text must remain visible above the scrollbar");
                assertTrue(bar.getHeight() > 0, "the scrollbar must have a usable height");
                Container root = holder[0].getContentPane();
                Rectangle barBounds = SwingUtilities.convertRectangle(bar.getParent(), bar.getBounds(), root);
                assertTrue(barBounds.x >= 0 && barBounds.y >= 0
                        && barBounds.x + barBounds.width <= root.getWidth()
                        && barBounds.y + barBounds.height <= root.getHeight(),
                        "the entire directory scrollbar must be accessible");
                bar.setValue(0);
                assertEquals(0, scroll.getViewport().getViewPosition().x);
                bar.setValue(bar.getMaximum());
                assertTrue(scroll.getViewport().getViewPosition().x > 0);
                int end = SwingUtilities.convertPoint(path, path.getWidth(), 0, scroll.getViewport()).x;
                assertTrue(end >= 0 && end <= scroll.getViewport().getWidth(),
                        "scrolling must reveal the end of the directory");
            });
            SwingUtilities.invokeAndWait(() ->
                    findLabel(holder[0], longPath).setText("Profile Directory: C:\\db"));
            assertEventually(() -> {
                JLabel path = findLabel(holder[0], "Profile Directory: C:\\db");
                JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, path);
                assertTrue(!overflowBar(scroll).isVisible(), "a short directory must not show a scrollbar");
                assertEquals(0, scroll.getViewport().getViewPosition().x);
            });
            SwingUtilities.invokeAndWait(() -> {
                findLabel(holder[0], "Profile Directory: C:\\db").setText(longPath);
                holder[0].setSize(1600, 640);
                holder[0].validate();
            });
            assertEventually(() -> {
                JLabel path = findLabel(holder[0], longPath);
                JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, path);
                assertTrue(!overflowBar(scroll).isVisible(), "the scrollbar must disappear when the directory fits");
            });
            SwingUtilities.invokeAndWait(() -> {
                holder[0].setSize(360, 420);
                holder[0].validate();
            });
            assertEventually(() -> {
                JLabel path = findLabel(holder[0], longPath);
                JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, path);
                assertTrue(overflowBar(scroll).isVisible(), "the scrollbar must return when narrowed");
            });

            SwingUtilities.invokeAndWait(() -> {
                MariaDBLegacyProfilePanel installer = find(holder[0], MariaDBLegacyProfilePanel.class);
                try {
                    java.lang.reflect.Field versions = MariaDBLegacyProfilePanel.class.getDeclaredField("allVersionsMap");
                    versions.setAccessible(true);
                    MainVersionInfo main = new MainVersionInfo();
                    main.name = "10.11";
                    for (String value : List.of("10.11.20", "10.11.21")) {
                        SubVersionInfo patch = new SubVersionInfo();
                        patch.name = value;
                        main.subVersions.add(patch);
                    }
                    MainVersionInfo older = new MainVersionInfo();
                    older.name = "10.6";
                    SubVersionInfo olderPatch = new SubVersionInfo();
                    olderPatch.name = "10.6.18";
                    older.subVersions.add(olderPatch);
                    MainVersionInfo newer = new MainVersionInfo();
                    newer.name = "11.4";
                    SubVersionInfo newerPatch = new SubVersionInfo();
                    newerPatch.name = "11.4.5";
                    newer.subVersions.add(newerPatch);
                    versions.set(installer, new java.util.HashMap<>(
                            java.util.Map.of(main.name, main, older.name, older, newer.name, newer)));
                    @SuppressWarnings("unchecked")
                    javax.swing.JComboBox<String> major = (javax.swing.JComboBox<String>) allComponents(installer)
                            .stream().filter(javax.swing.JComboBox.class::isInstance)
                            .filter(Component::isShowing).findFirst().orElseThrow();
                    major.removeAllItems();
                    major.addItem("10");
                    major.addItem("11");
                    JLabel selected = findLabelStartingWith(installer, "Selected version:");
                    assertEquals("Selected version: 10.11.20", selected.getText());
                    @SuppressWarnings("unchecked")
                    javax.swing.JComboBox<String> patch = (javax.swing.JComboBox<String>) allComponents(installer)
                            .stream().filter(javax.swing.JComboBox.class::isInstance)
                            .filter(Component::isShowing).skip(2).findFirst().orElseThrow();
                    patch.setSelectedItem("21");
                    assertEquals("Selected version: 10.11.21", selected.getText());
                    patch.removeAllItems();
                    assertEquals("Selected version: 10.11 (unavailable)", selected.getText());
                    patch.addItem("Loading...");
                    assertEquals("Selected version: 10.11 (loading...)", selected.getText());
                    @SuppressWarnings("unchecked")
                    javax.swing.JComboBox<String> minor = (javax.swing.JComboBox<String>) allComponents(installer)
                            .stream().filter(javax.swing.JComboBox.class::isInstance)
                            .filter(Component::isShowing).skip(1).findFirst().orElseThrow();
                    minor.setSelectedItem("6");
                    assertEquals("Selected version: 10.6.18", selected.getText());
                    major.setSelectedItem("11");
                    assertEquals("Selected version: 11.4.5", selected.getText());
                    major.removeAllItems();
                    assertEquals("Selected version: not selected", selected.getText());
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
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

    @Test
    void postgresInstallerScrollsLongProfileDirectoryWhenNarrowed() throws Exception {
        PostgresProfileWizard[] holder = new PostgresProfileWizard[1];
        javax.swing.LookAndFeel[] previousLookAndFeel = new javax.swing.LookAndFeel[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                previousLookAndFeel[0] = javax.swing.UIManager.getLookAndFeel();
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                holder[0] = new PostgresProfileWizard(null, null);
                holder[0].setModal(false);
                holder[0].setVisible(true);
                findButton(holder[0], "Next").doClick();
            });
            String longPath = "Profile Directory: C:\\database\\PostgreSQL\\"
                    + "a-long-profile-directory-name-that-needs-horizontal-scrolling";
            SwingUtilities.invokeAndWait(() -> {
                findLabelStartingWith(holder[0], "Profile Directory:").setText(longPath);
                holder[0].setSize(360, 420);
                holder[0].validate();
            });
            assertEventually(() -> {
                JScrollPane outerScroll = find(holder[0], JScrollPane.class);
                assertTrue(!outerScroll.getHorizontalScrollBar().isVisible(),
                        "the installer must fit the window when narrowed");
                JLabel path = findLabel(holder[0], longPath);
                assertNotNull(path);
                JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, path);
                JScrollBar bar = overflowBar(scroll);
                assertTrue(bar.isVisible(), "a long profile directory must be scrollable");
                assertTrue(scroll.getViewport().getHeight() >= path.getPreferredSize().height,
                        "the full path text must remain visible above the scrollbar");
                assertTrue(bar.getHeight() > 0, "the scrollbar must have a usable height");
                Container root = holder[0].getContentPane();
                Rectangle barBounds = SwingUtilities.convertRectangle(bar.getParent(), bar.getBounds(), root);
                assertTrue(barBounds.x >= 0 && barBounds.y >= 0
                        && barBounds.x + barBounds.width <= root.getWidth()
                        && barBounds.y + barBounds.height <= root.getHeight(),
                        "the entire directory scrollbar must be accessible");
                bar.setValue(0);
                assertEquals(0, scroll.getViewport().getViewPosition().x);
                bar.setValue(bar.getMaximum());
                assertTrue(scroll.getViewport().getViewPosition().x > 0);
                int end = SwingUtilities.convertPoint(path, path.getWidth(), 0, scroll.getViewport()).x;
                assertTrue(end >= 0 && end <= scroll.getViewport().getWidth(),
                        "scrolling must reveal the end of the directory");
            });
            SwingUtilities.invokeAndWait(() ->
                    findLabel(holder[0], longPath).setText("Profile Directory: C:\\db"));
            assertEventually(() -> {
                JLabel path = findLabel(holder[0], "Profile Directory: C:\\db");
                JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, path);
                assertTrue(!overflowBar(scroll).isVisible(), "a short directory must not show a scrollbar");
                assertEquals(0, scroll.getViewport().getViewPosition().x);
            });
            SwingUtilities.invokeAndWait(() -> {
                findLabel(holder[0], "Profile Directory: C:\\db").setText(longPath);
                holder[0].setSize(1600, 640);
                holder[0].validate();
            });
            assertEventually(() -> {
                JLabel path = findLabel(holder[0], longPath);
                JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, path);
                assertTrue(!overflowBar(scroll).isVisible(), "the scrollbar must disappear when the directory fits");
            });
            SwingUtilities.invokeAndWait(() -> {
                holder[0].setSize(360, 420);
                holder[0].validate();
            });
            assertEventually(() -> {
                JLabel path = findLabel(holder[0], longPath);
                JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, path);
                assertTrue(overflowBar(scroll).isVisible(), "the scrollbar must return when narrowed");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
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

    @Test
    void mariaDbInitializationHelpOpensForDefaultAndAddedParameters() throws Exception {
        SetupWizardDialog[] holder = new SetupWizardDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                WizardContext context = new WizardContext();
                context.setName("wizard-help-test");
                MariaDBInitializationStep step = new MariaDBInitializationStep();
                step.onEnter(context);
                MariaDBLegacyProfilePanel embedded = find(step.getPanel(), MariaDBLegacyProfilePanel.class);
                assertNotNull(embedded);
                WizardNavigation navigation = mock(WizardNavigation.class);
                when(navigation.getSteps()).thenReturn(List.of(step));
                when(navigation.currentStep()).thenReturn(step);
                when(navigation.getContext()).thenReturn(context);
                holder[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                holder[0].setModal(false);
                holder[0].setSize(780, 640);
                holder[0].setVisible(true);

                assertMariaDbHelp(holder[0], findHelp(embedded, "port"), "port", "TCP port");
                assertMariaDbHelp(holder[0], findHelp(embedded, "datadir"), "datadir", "database files");
                JButton add = allComponents(embedded).stream()
                        .filter(JButton.class::isInstance).map(JButton.class::cast)
                        .filter(button -> "initialization.add".equals(button.getName()))
                        .findFirst().orElseThrow();
                assertNotNull(add.getIcon());
                assertEquals("", add.getText());
                Container addPanel = add.getParent();
                HelpButton addHelp = allComponents(addPanel).stream()
                        .filter(HelpButton.class::isInstance).map(HelpButton.class::cast)
                        .findFirst().orElseThrow();
                assertMariaDbHelp(holder[0], addHelp, "Add Parameter", "Select or type");

                javax.swing.JComboBox<?> parameter = find(addPanel, javax.swing.JComboBox.class);
                assertNotNull(parameter);
                parameter.setSelectedItem("custom_server_option");
                add.doClick();
                assertMariaDbHelp(holder[0], findHelp(embedded, "custom_server_option"),
                        "custom_server_option", "MariaDB documentation");
                assertMariaDbHelp(holder[0], findHelp(embedded, "port"), "port", "TCP port");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
            });
        }
    }

    private static void assertMariaDbHelp(javax.swing.JDialog owner, HelpButton help, String key, String expected) {
        assertNotNull(help, key);
        assertTrue(help.isShowing(), "help must be visible: " + key);
        StringBuilder content = new StringBuilder();
        java.awt.Window[] dialogOwner = new java.awt.Window[1];
        javax.swing.Timer close = new javax.swing.Timer(50, event -> {
            for (java.awt.Window window : java.awt.Window.getWindows()) {
                if (window instanceof javax.swing.JDialog dialog
                        && dialog.isShowing() && "MariaDB Parameter Information".equals(dialog.getTitle())) {
                    dialogOwner[0] = dialog.getOwner();
                    for (Component component : allComponents(dialog)) {
                        if (component instanceof JLabel label && label.getText() != null) {
                            content.append(label.getText());
                        }
                    }
                    dialog.dispose();
                }
            }
        });
        close.setRepeats(false);
        close.start();
        help.doClick();
        close.stop();
        assertSame(owner, dialogOwner[0], "help must belong to the wizard: " + key);
        assertTrue(content.toString().contains("<b>" + key + "</b>"), "missing title for " + key);
        assertTrue(content.toString().contains(expected), "incorrect description for " + key + ": " + content);
    }

    @Test
    void mariaDbInitializationShowsStateAndFitsTheWizard() throws Exception {
        SetupWizardDialog[] holder = new SetupWizardDialog[1];
        MariaDBLegacyProfilePanel[] embedded = new MariaDBLegacyProfilePanel[1];
        javax.swing.LookAndFeel[] previousLookAndFeel = new javax.swing.LookAndFeel[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                previousLookAndFeel[0] = javax.swing.UIManager.getLookAndFeel();
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                WizardContext context = new WizardContext();
                context.setName("wizard-layout-test");
                MariaDBInitializationStep step = new MariaDBInitializationStep();
                step.onEnter(context);
                embedded[0] = find(step.getPanel(), MariaDBLegacyProfilePanel.class);
                assertNotNull(embedded[0]);
                embedded[0].getProfile().setInstalledVersion(null);
                embedded[0].updateUIFromData();
                WizardNavigation navigation = mock(WizardNavigation.class);
                when(navigation.getSteps()).thenReturn(List.of(step));
                when(navigation.currentStep()).thenReturn(step);
                when(navigation.getContext()).thenReturn(context);
                holder[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                holder[0].setModal(false);
                holder[0].setSize(780, 640);
                holder[0].setVisible(true);

                JLabel status = findLabel(holder[0], "Install MariaDB before initialization.");
                assertNotNull(status);
                for (String key : List.of("port", "datadir")) {
                    JComponent field = embedded[0].getPropertyComponents().get(key);
                    assertNotNull(field);
                    assertTrue(field.isShowing() && field.isEnabled(),
                            key + " must remain editable before installation");
                }
                JButton initialize = findButton(embedded[0], "Initialize Database");
                assertTrue(!initialize.isShowing() && !initialize.isEnabled(),
                        "initialization must not be available before installation");
                assertEquals("Save & Initialize Database", step.getPrimaryButtonLabel(context));
                JLabel icon = (JLabel) status.getParent().getComponent(2);
                assertTrue(icon.isVisible());
                javax.swing.Icon incomplete = icon.getIcon();
                assertNotNull(incomplete);
                embedded[0].getProfile().setInstalledVersion("11.4");
                embedded[0].updateUIFromData();
                assertEquals("MariaDB instance not initialized.", status.getText());
                assertSame(incomplete, icon.getIcon());
                assertTrue(findButton(embedded[0], "Initialize Database").isEnabled(),
                        "an installed profile must not depend on version-list loading to initialize");
                embedded[0].getProfile().addVisibleProperty("log_bin", "0");
                embedded[0].getProfile().addVisibleProperty("server_id", "1");
                embedded[0].getProfile().addVisibleProperty("read_only", "0");
                embedded[0].updateUIFromData();
                embedded[0].getProfile().setInstanceInitialized(true);
                embedded[0].updateUIFromData();
                assertEquals("MariaDB instance initialized.", status.getText());
                assertNotSame(incomplete, icon.getIcon());
                assertTrue(!findButton(embedded[0], "Initialize Database").isEnabled(),
                        "an initialized profile must not be initialized again");
                embedded[0].getProfile().setInstanceInitialized(false);
                embedded[0].updateUIFromData();
                assertEquals("MariaDB instance not initialized.", status.getText());
                assertSame(incomplete, icon.getIcon());
            });
            int[] heights = new int[2];
            int[] previousInputX = {-1};
            List<Dimension> sizes = List.of(new Dimension(780, 640), new Dimension(360, 420));
            for (int i = 0; i < sizes.size(); i++) {
                int index = i;
                Dimension size = sizes.get(i);
                SwingUtilities.invokeAndWait(() -> {
                    holder[0].setSize(size);
                    holder[0].validate();
                });
                assertEventually(() -> {
                    JScrollPane outer = find(holder[0], JScrollPane.class);
                    JEditorPane heading = findText(holder[0], "Initialize the database");
                    JEditorPane description = findText(holder[0], "Configure the port");
                    JLabel status = findLabel(holder[0], "MariaDB instance not initialized.");
                    JLabel port = findLabelStartingWith(embedded[0], "port");
                    assertNotNull(heading);
                    assertNotNull(description);
                    assertNotNull(status);
                    assertNotNull(port);
                    Container propertyRows = port.getParent();
                    int labelRight = java.util.stream.Stream.of("port", "datadir", "log_bin", "server_id", "read_only")
                            .map(key -> findLabelStartingWith(propertyRows, key))
                            .mapToInt(label -> label.getX() + label.getWidth())
                            .max().orElseThrow();
                    int inputX = embedded[0].getPropertyComponents().get("port").getX();
                    assertEquals(GuiConstants.KEY_VALUE_GAP, inputX - labelRight,
                            "MariaDB initialization uses the shared key/value gap");
                    if (previousInputX[0] >= 0) {
                        assertEquals(previousInputX[0], inputX, "the property column must not move on resize");
                    }
                    previousInputX[0] = inputX;
                    int headingGap = verticalGap(heading, description, holder[0]);
                    assertTrue(headingGap >= 23 && headingGap <= 33,
                            "the description must have the node-style heading gap: " + headingGap);
                    if (size.width == 360) {
                        // Below the content's minimum the wizard surfaces a
                        // horizontal scrollbar; the intro texts keep their full
                        // width inside the step (reachable by scrolling).
                        assertTrue(outer.getHorizontalScrollBar().isVisible(),
                                "below the content minimum the horizontal scrollbar must appear");
                    } else {
                        assertTrue(!outer.getHorizontalScrollBar().isVisible(),
                                "the initialization step must fit the default width");
                        assertTextFits(outer, heading);
                        assertTextFits(outer, description);
                    }
                    int headingX = SwingUtilities.convertPoint(heading, 0, 0, holder[0]).x;
                    int statusX = SwingUtilities.convertPoint(status, 0, 0, holder[0]).x;
                    int portX = SwingUtilities.convertPoint(port, 0, 0, holder[0]).x;
                    assertTrue(Math.abs(headingX - statusX) <= 2 && Math.abs(headingX - portX) <= 2,
                            "heading, status and fields must share a left edge");
                    int descriptionBottom = SwingUtilities.convertPoint(description, 0, description.getHeight(),
                            holder[0]).y;
                    int statusY = SwingUtilities.convertPoint(status, 0, 0, holder[0]).y;
                    JButton open = findButton(embedded[0], "Open my.ini");
                    int openY = SwingUtilities.convertPoint(open, 0, 0, holder[0]).y;
                    assertTrue(statusY >= SwingUtilities.convertPoint(port, 0, port.getHeight(), holder[0]).y
                            && (!open.isVisible() || statusY + status.getHeight() <= openY),
                            "initialization status must follow the fields and precede the open button");
                    assertTrue(SwingUtilities.convertPoint(port, 0, 0, holder[0]).y >= descriptionBottom,
                            "fields must follow the introduction");
                    heights[index] = description.getHeight();
                    JScrollPane inner = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, port);
                    assertNotNull(inner);
                    assertTrue(inner.getViewport().getView().getMinimumSize().width <= inner.getViewport().getWidth(),
                            "minimum width: " + inner.getViewport().getView().getMinimumSize()
                                    + ", extent: " + inner.getViewport().getExtentSize());
                    for (String key : List.of("port", "datadir")) {
                        JComponent field = embedded[0].getPropertyComponents().get(key);
                        Rectangle bounds = SwingUtilities.convertRectangle(field.getParent(), field.getBounds(),
                                inner.getViewport().getView());
                        assertTrue(field.getWidth() >= 40 && bounds.x + bounds.width <= inner.getViewport().getWidth(),
                                key + " must remain usable at " + size + ": " + bounds);
                    }
                    for (String buttonText : List.of("Save All to my.ini", "Open my.ini")) {
                        JButton button = findButton(embedded[0], buttonText);
                        Rectangle bounds = SwingUtilities.convertRectangle(button.getParent(), button.getBounds(),
                                inner.getViewport().getView());
                        assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= inner.getViewport().getWidth(),
                                buttonText + " must be accessible at " + size + ": " + bounds);
                    }
                    JLabel addParameter = findLabel(embedded[0], "Add Parameter:");
                    assertNotNull(addParameter);
                    for (Component control : addParameter.getParent().getComponents()) {
                        Rectangle bounds = SwingUtilities.convertRectangle(control.getParent(), control.getBounds(),
                                inner.getViewport().getView());
                        assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= inner.getViewport().getWidth(),
                                "parameter control must be accessible at " + size + ": " + bounds
                                        + ", extent " + inner.getViewport().getExtentSize()
                                        + ", view " + inner.getViewport().getView().getSize()
                                        + ", group " + addParameter.getParent().getSize()
                                        + ", control " + control.getClass());
                    }
                    if (size.width == 360) {
                        JScrollPane scroll = inner.getVerticalScrollBar().isVisible() ? inner : outer;
                        assertTrue(scroll.getVerticalScrollBar().isVisible(),
                                "the initialization controls must remain vertically scrollable");
                        scroll.getVerticalScrollBar().setValue(scroll.getVerticalScrollBar().getMaximum());
                        assertTrue(scroll.getViewport().getViewPosition().y > 0,
                                "the initialization controls must scroll");
                    }
                });
            }
            assertTrue(heights[1] > heights[0], "the description must wrap when narrowed");
            String longParameter = "a_very_long_custom_parameter_name_that_cannot_fit_in_the_narrow_wizard";
            SwingUtilities.invokeAndWait(() -> {
                embedded[0].getProfile().addVisibleProperty(longParameter, "1");
                embedded[0].updateUIFromData();
                holder[0].validate();
            });
            assertEventually(() -> {
                JLabel parameter = findLabelStartingWith(embedded[0], longParameter);
                assertNotNull(parameter);
                JLabel status = findLabel(embedded[0], "MariaDB instance not initialized.");
                assertNotNull(status, "status must survive a property-list rebuild");
                JButton save = findButton(embedded[0], "Save All to my.ini");
                int buttonBottom = SwingUtilities.convertPoint(save, 0, save.getHeight(), embedded[0]).y;
                assertTrue(SwingUtilities.convertPoint(status, 0, 0, embedded[0]).y >= buttonBottom,
                        "the rebuilt status must remain below the configuration action");
                // The horizontal scrollbar now lives on the outermost scroll
                // surface of the step (the embedded pane anchors its minimum).
                JScrollPane scroll = null;
                for (Component c = parameter; c != null && scroll == null; c = c.getParent()) {
                    if (c instanceof JScrollPane s && s.getHorizontalScrollBar().isVisible()) {
                        scroll = s;
                    }
                }
                assertNotNull(scroll,
                        "long, unbreakable parameter names must remain accessible");
                JComponent field = embedded[0].getPropertyComponents().get(longParameter);
                Rectangle fieldBounds = SwingUtilities.convertRectangle(field.getParent(), field.getBounds(),
                        scroll.getViewport().getView());
                assertTrue(field.getWidth() > 0 && fieldBounds.x + fieldBounds.width
                        <= scroll.getViewport().getView().getWidth());
                scroll.getHorizontalScrollBar().setValue(scroll.getHorizontalScrollBar().getMaximum());
                assertTrue(scroll.getViewport().getViewPosition().x > 0,
                        "the parameter row must be horizontally scrollable");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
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

    @Test
    void postgresInitializationFitsTheWizardWithoutScrollbars() throws Exception {
        SetupWizardDialog[] holder = new SetupWizardDialog[1];
        PostgresInitializationStep[] stepHolder = new PostgresInitializationStep[1];
        javax.swing.LookAndFeel[] previousLookAndFeel = new javax.swing.LookAndFeel[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                previousLookAndFeel[0] = javax.swing.UIManager.getLookAndFeel();
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                WizardContext context = new WizardContext();
                context.setName("wizard-layout-test");
                PostgresProfile profile = mock(PostgresProfile.class);
                when(profile.getPort()).thenReturn("5544");
                when(profile.getAdminUsername()).thenReturn("admin");
                when(profile.getAdminPassword()).thenReturn("secret");
                when(profile.getVisibleProperties()).thenReturn(new java.util.LinkedHashSet<>());
                when(profile.getConfiguration()).thenReturn(new java.util.LinkedHashMap<>());
                try (org.mockito.MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                    loader.when(() -> PostgresProfile.loadExisting("wizard-layout-test")).thenReturn(profile);
                    stepHolder[0] = new PostgresInitializationStep();
                    stepHolder[0].onEnter(context);
                }
                PostgresInitializationStep step = stepHolder[0];
                WizardNavigation navigation = mock(WizardNavigation.class);
                when(navigation.getSteps()).thenReturn(List.of(step));
                when(navigation.currentStep()).thenReturn(step);
                when(navigation.getContext()).thenReturn(context);
                holder[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                holder[0].setModal(false);
                holder[0].setSize(780, 640);
                holder[0].setVisible(true);
            });
            assertEventually(() -> {
                JScrollPane outer = find(holder[0], JScrollPane.class);
                assertTrue(!outer.getHorizontalScrollBar().isVisible(),
                        "the initialization step must not force a horizontal scrollbar");
                assertTrue(!outer.getVerticalScrollBar().isVisible(),
                        "the initialization step must fit the default wizard height");
                JEditorPane status = findText(holder[0], "PostgreSQL instance not initialized.");
                assertNotNull(status);
                JLabel icon = (JLabel) allComponents(holder[0]).stream()
                        .filter(c -> "initialization.statusIcon".equals(c.getName())).findFirst().orElseThrow();
                assertEquals(status.getX() + status.getWidth() + 4, icon.getX(),
                        "the status icon must sit 4 px after the status text");
                JComponent port = (JComponent) allComponents(holder[0]).stream()
                        .filter(c -> "initialization.port".equals(c.getName())).findFirst().orElseThrow();
                assertTrue(port.isShowing() && port.getWidth() >= 40, "the port field must remain usable");
                Rectangle portBounds = SwingUtilities.convertRectangle(port.getParent(), port.getBounds(),
                        outer.getViewport().getView());
                assertTrue(portBounds.x >= 0 && portBounds.x + portBounds.width <= outer.getViewport().getWidth(),
                        "the port field must fit in the viewport");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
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

    @Test
    void postgresInitializationSearchBarStaysFixedAndWizardScrollsAtMinimumWidth() throws Exception {
        SetupWizardDialog[] holder = new SetupWizardDialog[1];
        javax.swing.LookAndFeel[] previousLookAndFeel = new javax.swing.LookAndFeel[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                previousLookAndFeel[0] = javax.swing.UIManager.getLookAndFeel();
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                WizardContext context = new WizardContext();
                context.setName("wizard-layout-test");
                PostgresProfile profile = mock(PostgresProfile.class);
                when(profile.getPort()).thenReturn("5544");
                when(profile.getAdminUsername()).thenReturn("admin");
                when(profile.getAdminPassword()).thenReturn("secret");
                when(profile.getVisibleProperties()).thenReturn(new java.util.LinkedHashSet<>());
                when(profile.getConfiguration()).thenReturn(new java.util.LinkedHashMap<>());
                try (org.mockito.MockedStatic<PostgresProfile> loader = mockStatic(PostgresProfile.class)) {
                    loader.when(() -> PostgresProfile.loadExisting("wizard-layout-test")).thenReturn(profile);
                    PostgresInitializationStep step = new PostgresInitializationStep();
                    step.onEnter(context);
                    WizardNavigation navigation = mock(WizardNavigation.class);
                    when(navigation.getSteps()).thenReturn(List.of(step));
                    when(navigation.currentStep()).thenReturn(step);
                    when(navigation.getContext()).thenReturn(context);
                    holder[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                    holder[0].setModal(false);
                    holder[0].setSize(780, 640);
                    holder[0].setVisible(true);
                }
            });
            // The search bar keeps the configuration panel's fixed 16-column
            // width at every dialog width (it neither stretches nor shrinks).
            int wide = fieldWidthAt(holder[0], 700);
            int narrow = fieldWidthAt(holder[0], 360);
            assertEquals(wide, narrow,
                    "the search bar must keep its fixed width, was " + wide + " -> " + narrow);
            assertTrue(wide >= 100, "the search bar must keep the shared field width, was " + wide);
            // Below the step's minimum the wizard offers a horizontal scrollbar;
            // the full status line and its icon must stay visible above it,
            // scrolling right must reveal the rightmost help icon, and the
            // dialog's minimum width must keep all action buttons visible.
            assertEventually(() -> {
                JScrollPane outer = find(holder[0], JScrollPane.class);
                assertTrue(outer.getHorizontalScrollBar().isVisible(),
                        "below the step minimum the horizontal scrollbar must appear");
                JEditorPane status = findText(holder[0], "PostgreSQL instance not initialized.");
                assertNotNull(status);
                JLabel icon = (JLabel) allComponents(holder[0]).stream()
                        .filter(c -> "initialization.statusIcon".equals(c.getName())).findFirst().orElseThrow();
                assertEquals(status.getX() + status.getWidth() + 4, icon.getX(),
                        "the full status line must be visible at the minimum width");

                JScrollBar hbar = outer.getHorizontalScrollBar();
                hbar.setValue(hbar.getMaximum());
                Container view = (Container) outer.getViewport().getView();
                HelpButton rightmostHelp = allComponents(view).stream()
                        .filter(HelpButton.class::isInstance)
                        .map(HelpButton.class::cast)
                        .filter(Component::isShowing)
                        .max(java.util.Comparator.comparingInt(button ->
                                SwingUtilities.convertPoint(button, button.getWidth(), 0, view).x))
                        .orElseThrow();
                int helpRight = SwingUtilities.convertPoint(rightmostHelp, rightmostHelp.getWidth(), 0,
                        outer.getViewport()).x;
                assertTrue(helpRight <= outer.getViewport().getWidth(),
                        "scrolling right must reveal the rightmost help button: right=" + helpRight
                                + " viewport=" + outer.getViewport().getWidth());

                holder[0].setSize(holder[0].getMinimumSize());
                holder[0].validate();
                Container root = holder[0].getContentPane();
                JButton cancel = findButton(holder[0], "Cancel");
                Rectangle cancelBounds = SwingUtilities.convertRectangle(
                        cancel.getParent(), cancel.getBounds(), root);
                assertTrue(cancelBounds.x >= 0 && cancelBounds.x + cancelBounds.width <= root.getWidth(),
                        "Cancel must stay fully visible at the dialog minimum width: " + cancelBounds
                                + " in " + root.getSize());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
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

    @Test
    void mariaDbInitializationSearchBarStaysFixedAndWizardScrollsAtMinimumWidth() throws Exception {
        SetupWizardDialog[] holder = new SetupWizardDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                WizardContext context = new WizardContext();
                context.setName("wizard-layout-test");
                MariaDBInitializationStep step = new MariaDBInitializationStep();
                step.onEnter(context);
                WizardNavigation navigation = mock(WizardNavigation.class);
                when(navigation.getSteps()).thenReturn(List.of(step));
                when(navigation.currentStep()).thenReturn(step);
                when(navigation.getContext()).thenReturn(context);
                holder[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                holder[0].setModal(false);
                holder[0].setSize(780, 640);
                holder[0].setVisible(true);
            });
            // The search bar keeps the configuration panel's fixed 16-column
            // width at every dialog width (it neither stretches nor shrinks).
            int wide = fieldWidthAt(holder[0], 700);
            int narrow = fieldWidthAt(holder[0], 360);
            assertEquals(wide, narrow,
                    "the search bar must keep its fixed width, was " + wide + " -> " + narrow);
            assertTrue(wide >= 100, "the search bar must keep the shared field width, was " + wide);
            // Below the content's minimum the step's scroll pane offers a
            // horizontal scrollbar; the full status line must stay visible.
            assertEventually(() -> {
                JScrollPane outer = find(holder[0], JScrollPane.class);
                assertTrue(outer.getHorizontalScrollBar().isVisible(),
                        "below the content minimum the horizontal scrollbar must appear");
                Component search = allComponents(holder[0]).stream()
                        .filter(c -> "initialization.search".equals(c.getName())).findFirst().orElseThrow();
                JScrollPane inner = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, search);
                assertNotNull(inner, "the initialization content must scroll in its own pane");
                Component view = inner.getViewport().getView();
                JLabel status = allComponents(holder[0]).stream()
                        .filter(c -> c instanceof JLabel label
                                && label.getText() != null
                                && label.getText().toLowerCase(java.util.Locale.ROOT).contains("initialization"))
                        .map(c -> (JLabel) c)
                        .findFirst()
                        .orElse(null);
                assertNotNull(status, "the status line must be visible");
                Rectangle bounds = SwingUtilities.convertRectangle(
                        status.getParent(), status.getBounds(), view);
                assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= view.getWidth(),
                        "the full status line must be visible at the minimum width: " + bounds
                                + " in view " + view.getSize());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
            });
        }
    }

    /** Resizes the dialog to the given width (EDT) and returns the search bar's laid-out width. */
    private static int fieldWidthAt(SetupWizardDialog dialog, int width) throws Exception {
        int[] result = new int[1];
        SwingUtilities.invokeAndWait(() -> {
            dialog.setSize(width, 640);
            dialog.validate();
        });
        assertEventually(() -> {
            Component search = allComponents(dialog).stream()
                    .filter(c -> "initialization.search".equals(c.getName())).findFirst().orElseThrow();
            result[0] = search.getWidth();
            assertTrue(result[0] > 0, "the search bar must be laid out");
        });
        return result[0];
    }

    @Test
    void tallStepRemainsScrollableAfterLayout() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel panel = new JPanel();
            panel.setPreferredSize(new Dimension(300, 1600));
            WizardStep step = mock(WizardStep.class);
            when(step.getId()).thenReturn("tall");
            when(step.getTitle()).thenReturn("Tall");
            when(step.getPanel()).thenReturn(panel);
            JPanel nextPanel = new JPanel();
            nextPanel.setPreferredSize(new Dimension(300, 1600));
            WizardStep nextStep = mock(WizardStep.class);
            when(nextStep.getId()).thenReturn("next");
            when(nextStep.getTitle()).thenReturn("Next");
            when(nextStep.getPanel()).thenReturn(nextPanel);
            WizardNavigation navigation = mock(WizardNavigation.class);
            when(navigation.getSteps()).thenReturn(List.of(step, nextStep));
            when(navigation.currentStep()).thenReturn(step);
            when(navigation.getContext()).thenReturn(new WizardContext());

            SetupWizardDialog dialog = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
            try {
                dialog.setModal(false);
                dialog.setVisible(true);
                dialog.validate();
                JScrollPane scroll = find(dialog, JScrollPane.class);
                assertNotNull(scroll);
                assertTrue(scroll.getVerticalScrollBar().isVisible(), "tall content must be scrollable");
                scroll.getViewport().setViewPosition(new Point(0, 200));
                scroll.getViewport().doLayout();
                assertTrue(scroll.getViewport().getViewPosition().y > 0, "layout must retain scroll position");
                when(navigation.currentStep()).thenReturn(nextStep);
                dialog.showStep();
                dialog.validate();
                assertEquals(0, scroll.getViewport().getViewPosition().y, "a new step must start at the top");
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    void databaseSelectionReflowsWhenResizedAndWhenEngineChanges() throws Exception {
        NodeSetupWizardDialog[] holder = new NodeSetupWizardDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                holder[0] = new NodeSetupWizardDialog(null, null);
                holder[0].setModal(false);
                holder[0].setVisible(true);
                findButton(holder[0], "Next").doClick();
            });
            for (String engine : List.of("SQLite", "MariaDB", "PostgreSQL")) {
                for (Dimension size : List.of(new Dimension(1000, 640),
                        new Dimension(400, 420), new Dimension(360, 420), new Dimension(780, 640))) {
                    SwingUtilities.invokeAndWait(() -> {
                        findRadio(holder[0], engine).doClick();
                        holder[0].setSize(size);
                        holder[0].validate();
                    });
                    assertEventually(() -> assertDatabaseSelectionFits(holder[0], engine, size));
                }

            }
        } finally {
            if (holder[0] != null) {
                SwingUtilities.invokeAndWait(holder[0]::dispose);
            }
        }
    }

    @Test
    void changingDatabaseDoesNotScrollTheCurrentStep() throws Exception {
        NodeSetupWizardDialog[] holder = new NodeSetupWizardDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                holder[0] = new NodeSetupWizardDialog(null, null);
                holder[0].setModal(false);
                holder[0].setSize(360, 420);
                holder[0].setVisible(true);
                findButton(holder[0], "Next").doClick();
            });
            waitForLayout();
            for (int position : List.of(0, 40)) {
                if (position == 40) {
                    SwingUtilities.invokeAndWait(() -> SwingUtilities.updateComponentTreeUI(holder[0]));
                    waitForLayout();
                }
                for (String engine : List.of("MariaDB", "PostgreSQL", "SQLite")) {
                    SwingUtilities.invokeAndWait(() -> {
                        JScrollPane scroll = find(holder[0], JScrollPane.class);
                        scroll.getViewport().setViewPosition(new Point(0, position));
                        findRadio(holder[0], engine).doClick();
                    });
                    waitForLayout();
                    SwingUtilities.invokeAndWait(() -> {
                        JScrollPane scroll = find(holder[0], JScrollPane.class);
                        assertEquals(position, scroll.getViewport().getViewPosition().y,
                                "switching to " + engine + " must keep the scroll position");
                        assertTrue(findRadio(holder[0], engine).isSelected());
                    });
                }
            }
            SwingUtilities.invokeAndWait(() -> {
                JEditorPane description = findText(holder[0], "file-based");
                assertNotNull(description);
                description.selectAll();
                assertTrue(description.getSelectedText().contains("file-based"),
                        "the description must remain selectable");
                JScrollPane scroll = find(holder[0], JScrollPane.class);
                scroll.getVerticalScrollBar().setValue(50);
                assertEquals(50, scroll.getViewport().getViewPosition().y,
                        "manual scrolling must still work");
            });
        } finally {
            if (holder[0] != null) {
                SwingUtilities.invokeAndWait(holder[0]::dispose);
            }
        }
    }

    private static void waitForLayout() throws Exception {
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.Timer timer = new javax.swing.Timer(300, e -> latch.countDown());
            timer.setRepeats(false);
            timer.start();
        });
        assertTrue(latch.await(2, java.util.concurrent.TimeUnit.SECONDS), "Swing layout did not settle");
    }

    @Test
    void nodeConfigurationAndLoggingFitWhenResized() throws Exception {
        NodeSetupWizardDialog[] holder = new NodeSetupWizardDialog[1];
        int[] infoHeights = new int[2];
        int[] previousInput = {-1, -1, -1};
        try {
            SwingUtilities.invokeAndWait(() -> {
                holder[0] = new NodeSetupWizardDialog(null, null);
                holder[0].setModal(false);
                holder[0].setVisible(true);
                findButton(holder[0], "Next").doClick();
                findButton(holder[0], "Next").doClick();
                findButton(holder[0], "Next").doClick();
            });
            for (Dimension size : List.of(new Dimension(780, 640), new Dimension(400, 420),
                    new Dimension(360, 420), new Dimension(780, 640))) {
                SwingUtilities.invokeAndWait(() -> {
                    holder[0].setSize(size);
                    holder[0].validate();
                });
                assertEventually(() -> {
                    JScrollPane scroll = find(holder[0], JScrollPane.class);
                    assertTrue(scroll.getWidth() <= size.width - 15 && scroll.getWidth() >= size.width - 80,
                            "node configuration viewport must follow the window at " + size);
                    assertTrue(!scroll.getHorizontalScrollBar().isVisible(),
                            "node configuration must fit horizontally at " + size);
                    JEditorPane info = findText(holder[0], "This is the node profile");
                    assertNotNull(info);
                    assertTextFits(scroll, info);
                    assertTrue(info.getWidth() >= scroll.getViewport().getWidth() - 30,
                            "node description must follow the viewport width");
                    assertEquals(info.getPreferredSize().height, info.getHeight(),
                            "node description must settle at its reflowed height");
                    if (size.width == 780) {
                        infoHeights[0] = info.getHeight();
                    } else if (size.width == 360) {
                        infoHeights[1] = info.getHeight();
                        assertTrue(scroll.getVerticalScrollBar().isVisible(),
                                "tall node settings must remain vertically scrollable");
                    }
                    JComponent stepPanel = holder[0].getNavigation().currentStep().getPanel();
                    application.utils.gui.CheckboxGroupPanel valueFilter =
                            find(stepPanel, application.utils.gui.CheckboxGroupPanel.class);
                    application.utils.gui.SearchMatchPanel search =
                            find(stepPanel, application.utils.gui.SearchMatchPanel.class);
                    assertEquals(valueFilter.getParent(), search.getParent());
                    assertEquals(valueFilter.getY(), search.getY(), "value filter and search share one row");
                    assertTrue(valueFilter.getX() + valueFilter.getWidth() <= search.getX(),
                            "search follows the value filter");
                    JLabel label = findLabel(stepPanel, "Database URL");
                    assertNotNull(label, "the database key must not have a colon");
                    Container rows = label.getParent();
                    List<JTextField> fields = new java.util.ArrayList<>();
                    for (String key : List.of("Database URL", "API port", "P2P port", "WebSocket port")) {
                        JLabel rowLabel = findLabel(stepPanel, key);
                        assertNotNull(rowLabel, key);
                        int index = java.util.Arrays.asList(rows.getComponents()).indexOf(rowLabel);
                        fields.add(find((Container) rows.getComponent(index + 1), JTextField.class));
                    }
                    Rectangle first = SwingUtilities.convertRectangle(fields.get(0).getParent(),
                            fields.get(0).getBounds(), rows);
                    int labelRight = java.util.stream.Stream.of("Database URL", "API port", "P2P port", "WebSocket port")
                            .map(key -> findLabel(stepPanel, key))
                            .mapToInt(rowLabel -> rowLabel.getX() + rowLabel.getWidth())
                            .max().orElseThrow();
                    assertEquals(GuiConstants.KEY_VALUE_GAP, first.x - labelRight,
                            "node configuration must use the shared key/value gap");
                    for (JTextField field : fields) {
                        assertNotNull(field);
                        Rectangle bounds = SwingUtilities.convertRectangle(field.getParent(), field.getBounds(), rows);
                        assertEquals(first.x, bounds.x, "node inputs must share their left edge");
                        assertEquals(first.x + first.width, bounds.x + bounds.width,
                                "node inputs must share their right edge");
                    }
                    if (previousInput[0] >= 0) {
                        assertEquals(previousInput[0], first.x, "node labels must not move on resize");
                        assertEquals(Integer.compare(size.width, previousInput[2]),
                                Integer.compare(first.width, previousInput[1]), "node inputs must resize");
                    }
                    for (String value : List.of("8125", "8123", "8126")) {
                        JTextField field = allComponents(holder[0]).stream()
                                .filter(JTextField.class::isInstance)
                                .map(JTextField.class::cast)
                                .filter(f -> value.equals(f.getText()))
                                .findFirst().orElseThrow();
                        Rectangle bounds = SwingUtilities.convertRectangle(
                                field.getParent(), field.getBounds(), scroll.getViewport().getView());
                        assertTrue(field.getWidth() >= 60 && bounds.x + bounds.width
                                <= scroll.getViewport().getWidth(), "port field must fit at " + size);
                    }
                    for (Component component : allComponents(holder[0].getNavigation().currentStep().getPanel())) {
                        if (component.isVisible()
                                && (component instanceof application.utils.gui.HelpButton
                                || component instanceof JTextField)) {
                            Rectangle bounds = SwingUtilities.convertRectangle(
                                    component.getParent(), component.getBounds(), scroll.getViewport().getView());
                            assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= scroll.getViewport().getWidth(),
                                    "node configuration control must fit at " + size + ": " + component.getClass());
                        }
                    }
                    previousInput[0] = first.x;
                    previousInput[1] = first.width;
                    previousInput[2] = size.width;
                });
            }
            assertTrue(infoHeights[1] > infoHeights[0], "node description must wrap when narrowed: "
                    + java.util.Arrays.toString(infoHeights));
            SwingUtilities.invokeAndWait(() -> {
                JTextField apiPort = allComponents(holder[0]).stream()
                        .filter(JTextField.class::isInstance)
                        .map(JTextField.class::cast)
                        .filter(f -> "8125".equals(f.getText()))
                        .findFirst().orElseThrow();
                apiPort.setText("12345");
                javax.swing.JComboBox<?> combo = (javax.swing.JComboBox<?>)
                        SwingUtilities.getAncestorOfClass(javax.swing.JComboBox.class, apiPort);
                combo.setPopupVisible(true);
                assertTrue(combo.isPopupVisible(), "baseline choices remain open after rebuilding the model");
                assertEquals("12345", combo.getItemAt(0));
                assertEquals("8125", combo.getItemAt(1));
                combo.setSelectedItem("8125");
                combo.setPopupVisible(false);
                assertEquals("8125", apiPort.getText());
            });
            SwingUtilities.invokeAndWait(() -> {
                holder[0].setSize(360, 420);
                JTextField apiPort = allComponents(holder[0]).stream()
                        .filter(JTextField.class::isInstance)
                        .map(JTextField.class::cast)
                        .filter(f -> "8125".equals(f.getText()))
                        .findFirst().orElseThrow();
                apiPort.setText("invalid");
            });
            assertEventually(() -> {
                JScrollPane scroll = find(holder[0], JScrollPane.class);
                JLabel error = allComponents(holder[0]).stream()
                        .filter(JLabel.class::isInstance)
                        .map(JLabel.class::cast)
                        .filter(l -> l.isVisible() && l.getText().startsWith("Invalid API.Port:"))
                        .findFirst().orElseThrow();
                Rectangle bounds = SwingUtilities.convertRectangle(
                        error.getParent(), error.getBounds(), scroll.getViewport().getView());
                assertTrue(bounds.x + error.getPreferredSize().width <= scroll.getViewport().getView().getWidth(),
                        "the complete validation message must remain reachable");
                assertTrue(scroll.getHorizontalScrollBar().isVisible(),
                        "content wider than its minimum must remain horizontally scrollable");
                scroll.getHorizontalScrollBar().setValue(scroll.getHorizontalScrollBar().getMaximum());
                int end = SwingUtilities.convertPoint(error, error.getPreferredSize().width, 0,
                        scroll.getViewport()).x;
                assertTrue(end <= scroll.getViewport().getWidth(), "scrolling must reveal the validation message");
            });
            SwingUtilities.invokeAndWait(() -> {
                JTextField apiPort = allComponents(holder[0]).stream()
                        .filter(JTextField.class::isInstance)
                        .map(JTextField.class::cast)
                        .filter(f -> "invalid".equals(f.getText()))
                        .findFirst().orElseThrow();
                apiPort.setText("8125");
                findButton(holder[0], "Next").doClick();
                @SuppressWarnings("unchecked")
                javax.swing.JComboBox<String> combo = find(holder[0], javax.swing.JComboBox.class);
                combo.addItem("a-very-long-logging-profile-name-that-should-not-expand-the-wizard-window");
                combo.setSelectedIndex(combo.getItemCount() - 1);
            });
            for (Dimension size : List.of(new Dimension(780, 640), new Dimension(400, 420),
                    new Dimension(360, 420), new Dimension(780, 640))) {
                SwingUtilities.invokeAndWait(() -> {
                    holder[0].setSize(size);
                    holder[0].validate();
                });
                assertEventually(() -> {
                    JScrollPane scroll = find(holder[0], JScrollPane.class);
                    assertTrue(scroll.getWidth() <= size.width - 15 && scroll.getWidth() >= size.width - 80,
                            "logging viewport must follow the window at " + size);
                    assertTrue(!scroll.getHorizontalScrollBar().isVisible(),
                            "logging must fit horizontally at " + size);
                    JEditorPane info = findText(holder[0], "Choose the logging profile");
                    assertNotNull(info);
                    assertTextFits(scroll, info);
                    javax.swing.JComboBox<?> combo = find(holder[0], javax.swing.JComboBox.class);
                    assertNotNull(combo);
                    Rectangle bounds = SwingUtilities.convertRectangle(
                            combo.getParent(), combo.getBounds(), scroll.getViewport().getView());
                    assertTrue(combo.getWidth() >= 80 && bounds.x + bounds.width
                            <= scroll.getViewport().getWidth(), "logging selector must fit at " + size);
                    assertEquals("a-very-long-logging-profile-name-that-should-not-expand-the-wizard-window",
                            combo.getSelectedItem());
                });
            }
        } finally {
            if (holder[0] != null) {
                SwingUtilities.invokeAndWait(holder[0]::dispose);
            }
        }
    }

    @Test
    void longNodeSettingLabelRemainsReadableAndScrollable() throws Exception {
        SetupWizardDialog[] holder = new SetupWizardDialog[1];
        String key = "test." + "long_property_name_".repeat(12);
        try {
            SwingUtilities.invokeAndWait(() -> {
                WizardContext context = new WizardContext();
                context.setName("wizard-layout-long-setting");
                context.setEngine(DatabaseEngine.SQLITE);
                NodeConfigurationStep step = new NodeConfigurationStep();
                step.onEnter(context);
                context.getVirtualProfile().getProperties().setProperty(key, "test");
                step.onEnter(context);
                WizardNavigation navigation = mock(WizardNavigation.class);
                when(navigation.getSteps()).thenReturn(List.of(step));
                when(navigation.currentStep()).thenReturn(step);
                when(navigation.getContext()).thenReturn(context);
                holder[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                holder[0].setModal(false);
                holder[0].setSize(360, 420);
                holder[0].setVisible(true);
            });
            assertEventually(() -> {
                JLabel label = findLabel(holder[0], key);
                assertNotNull(label);
                assertTrue(label.getWidth() >= label.getPreferredSize().width, "the long key must not be clipped");
                JScrollPane scroll = find(holder[0], JScrollPane.class);
                assertTrue(scroll.getHorizontalScrollBar().isVisible(), "the long key must remain scrollable");
                scroll.getHorizontalScrollBar().setValue(scroll.getHorizontalScrollBar().getMaximum());
                Component field = label.getParent().getComponent(
                        java.util.Arrays.asList(label.getParent().getComponents()).indexOf(label) + 1);
                assertTrue(field instanceof javax.swing.JComboBox<?> combo && combo.isEditable());
                int rightEdge = SwingUtilities.convertPoint(field, field.getWidth(), 0, scroll.getViewport()).x;
                assertTrue(rightEdge <= scroll.getViewport().getWidth(), "scrolling must reveal the input");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) {
                    holder[0].dispose();
                }
            });
        }
    }

    @Test
    void sqliteDatabaseFieldsFollowTheWindowWidth() throws Exception {
        NodeSetupWizardDialog[] holder = new NodeSetupWizardDialog[1];
        int[] widths = new int[3];
        int[] inputX = {-1};
        try {
            SwingUtilities.invokeAndWait(() -> {
                holder[0] = new NodeSetupWizardDialog(null, null);
                holder[0].setModal(false);
                holder[0].setVisible(true);
                findButton(holder[0], "Next").doClick();
                findButton(holder[0], "Next").doClick();
                JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                assertNotNull(jdbc);
                javax.swing.JComboBox<?> path = (javax.swing.JComboBox<?>) jdbc.getPathFieldComponent();
                path.getEditor().setItem("./database/SQLite/a-very-long-database-path-that-must-not-expand-the-wizard");
            });
            List<Dimension> sizes = List.of(new Dimension(780, 640),
                    new Dimension(400, 420), new Dimension(360, 420));
            for (int i = 0; i < sizes.size(); i++) {
                Dimension size = sizes.get(i);
                int index = i;
                SwingUtilities.invokeAndWait(() -> {
                    holder[0].setSize(size);
                    holder[0].validate();
                });
                assertEventually(() -> {
                    NodeSetupWizardDialog dialog = holder[0];
                    JScrollPane scroll = find(dialog, JScrollPane.class);
                    JdbcConfigurationPanel jdbc = find(dialog, JdbcConfigurationPanel.class);
                    assertNotNull(scroll);
                    assertNotNull(jdbc);
                    assertHeaderGap(dialog);
                    assertTrue(!scroll.getHorizontalScrollBar().isVisible(), "database fields must fit at " + size);
                    for (JComponent field : List.of(jdbc.getEngineComboComponent(), jdbc.getPathFieldComponent(),
                            jdbc.getDbFileComboComponent(), previewScroll(jdbc))) {
                        Rectangle bounds = SwingUtilities.convertRectangle(
                                field.getParent(), field.getBounds(), scroll.getViewport().getView());
                        assertTrue(field.getWidth() >= 80, "field must remain usable");
                        assertTrue(bounds.x + bounds.width <= scroll.getViewport().getExtentSize().width,
                                "field must not extend past the viewport: " + field.getClass() + " " + bounds
                                        + ", field min " + field.getMinimumSize() + ", panel " + jdbc.getSize()
                                        + ", viewport " + scroll.getViewport().getExtentSize());
                    }
                    Rectangle first = SwingUtilities.convertRectangle(jdbc.getEngineComboComponent().getParent(),
                            jdbc.getEngineComboComponent().getBounds(), jdbc);
                    for (JComponent field : List.of(jdbc.getPathFieldComponent(), jdbc.getDbFileComboComponent())) {
                        Rectangle bounds = SwingUtilities.convertRectangle(field.getParent(), field.getBounds(), jdbc);
                        assertEquals(first.x, bounds.x, "SQLite inputs must share their left edge");
                        assertEquals(first.x + first.width, bounds.x + bounds.width,
                                "SQLite inputs must share their right edge");
                    }
                    if (inputX[0] >= 0) {
                        assertEquals(inputX[0], first.x, "SQLite labels must not move on resize");
                    }
                    for (String label : List.of("Engine", "Path", "DB file", "JDBC URL")) {
                        assertNotNull(findLabel(jdbc, label), "missing colon-free SQLite label " + label);
                    }
                    for (String key : List.of("Engine", "Path", "DB file")) {
                        HelpButton help = findHelp(jdbc, key);
                        assertNotNull(help, key);
                        assertTrue(help.isShowing(), "SQLite help must be visible: " + key);
                    }
                    JEditorPane description = findText(dialog, "SQLite is a file-based database engine");
                    assertNotNull(description);
                    assertTextFits(scroll, description);
                    javax.swing.JComboBox<?> path = (javax.swing.JComboBox<?>) jdbc.getPathFieldComponent();
                    assertEquals("./database/SQLite/a-very-long-database-path-that-must-not-expand-the-wizard",
                            path.getEditor().getItem());
                    assertTrue(((JTextField) path.getEditor().getEditorComponent()).isEditable());
                    widths[index] = jdbc.getPathFieldComponent().getWidth();
                    inputX[0] = first.x;
                });
            }
            assertTrue(widths[1] < widths[0], "the fields must shrink with the window");
            assertTrue(widths[2] < widths[1], "the fields must keep shrinking at the minimum width");
        } finally {
            if (holder[0] != null) {
                SwingUtilities.invokeAndWait(holder[0]::dispose);
            }
        }
    }

    @Test
    void serverDatabaseFieldsFitNarrowWizard() throws Exception {
        for (DatabaseEngine engine : List.of(DatabaseEngine.MARIADB, DatabaseEngine.POSTGRESQL)) {
            SetupWizardDialog[] holder = new SetupWizardDialog[1];
            try {
                SwingUtilities.invokeAndWait(() -> {
                    WizardContext context = new WizardContext();
                    context.setEngine(engine);
                    DatabaseConnectionStep step = new DatabaseConnectionStep();
                    step.onEnter(context);
                    WizardNavigation navigation = mock(WizardNavigation.class);
                    when(navigation.getSteps()).thenReturn(List.of(step));
                    when(navigation.currentStep()).thenReturn(step);
                    when(navigation.getContext()).thenReturn(context);
                    holder[0] = new SetupWizardDialog(null, "Test", navigation, ctx -> "test", null);
                    holder[0].setModal(false);
                    holder[0].setSize(360, 420);
                    holder[0].setVisible(true);
                    JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                    ((JTextField) jdbc.getHostField()).setText("a-very-long-hostname-for-testing-field-sizing.example");
                });
                assertEventually(() -> {
                    SetupWizardDialog dialog = holder[0];
                    JScrollPane scroll = find(dialog, JScrollPane.class);
                    JdbcConfigurationPanel jdbc = find(dialog, JdbcConfigurationPanel.class);
                    assertTrue(!scroll.getHorizontalScrollBar().isVisible(), engine + " must fit horizontally");
                    Rectangle first = SwingUtilities.convertRectangle(jdbc.getEngineComboComponent().getParent(),
                            jdbc.getEngineComboComponent().getBounds(), jdbc);
                    for (JComponent field : List.of(jdbc.getEngineComboComponent(), jdbc.getHostField(),
                            jdbc.getPortField(), jdbc.getDatabaseField(), jdbc.getSuffixField(),
                            jdbc.getUserEditComponent(), jdbc.getPassField(), previewScroll(jdbc))) {
                        Rectangle bounds = SwingUtilities.convertRectangle(
                                field.getParent(), field.getBounds(), scroll.getViewport().getView());
                        assertTrue(field.getWidth() >= 80, "field must remain usable: " + field.getClass());
                        assertTrue(bounds.x + bounds.width <= scroll.getViewport().getExtentSize().width,
                                engine + " field must fit: " + bounds);
                        if (field != previewScroll(jdbc)) {
                            Rectangle rowBounds = SwingUtilities.convertRectangle(field.getParent(), field.getBounds(), jdbc);
                            assertEquals(first.x, rowBounds.x, engine + " inputs must share their left edge");
                            assertEquals(first.x + first.width, rowBounds.x + rowBounds.width,
                                    engine + " inputs must share their right edge");
                        }
                    }
                    for (String key : List.of("Engine", "Database", "Host", "Port", "Suffix", "Username", "Password")) {
                        assertNotNull(findLabel(jdbc, key), "missing colon-free server label " + key);
                        HelpButton help = findHelp(jdbc, key);
                        assertNotNull(help, key);
                        assertTrue(help.isShowing(), "server help must be visible: " + key);
                    }
                    assertEquals("a-very-long-hostname-for-testing-field-sizing.example",
                            ((JTextField) jdbc.getHostField()).getText());
                });
            } finally {
                if (holder[0] != null) {
                    SwingUtilities.invokeAndWait(holder[0]::dispose);
                }
            }
        }
    }

    @Test
    void jdbcUrlPreviewScrollsOnlyWhenItDoesNotFit() throws Exception {
        NodeSetupWizardDialog[] holder = new NodeSetupWizardDialog[1];
        String path = "./database/SQLite/a-very-long-database-path-that-must-not-expand-the-wizard";
        try {
            SwingUtilities.invokeAndWait(() -> {
                holder[0] = new NodeSetupWizardDialog(null, null);
                holder[0].setModal(false);
                holder[0].setVisible(true);
                findButton(holder[0], "Next").doClick();
                findButton(holder[0], "Next").doClick();
                JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                ((javax.swing.JComboBox<?>) jdbc.getPathFieldComponent()).getEditor().setItem(path);
                holder[0].setSize(360, 640);
                holder[0].validate();
                jdbc.scrollRectToVisible(jdbc.getPreviewField().getBounds());
            });
            assertEventually(() -> {
                assertTrue(holder[0].getMinimumSize().width <= 360, "the wizard must be narrower than before");
                JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                JTextField preview = (JTextField) jdbc.getPreviewField();
                JScrollPane previewScroll = previewScroll(jdbc);
                JScrollBar bar = previewBar(jdbc);
                JLabel label = find(preview.getParent(), JLabel.class);
                assertNotNull(bar, "the preview must provide its own scrollbar");
                assertNotNull(label, "the label must be part of the scrollable row");
                assertEquals("JDBC URL", label.getText());
                assertEquals(label.getY() + label.getBaseline(label.getWidth(), label.getHeight()),
                        preview.getY() + preview.getBaseline(preview.getWidth(), preview.getHeight()),
                        "the label and URL must share a text baseline");
                assertTrue(bar.isVisible(), "a long URL must be scrollable");
                assertTrue(previewScroll.getViewport().getHeight() >= preview.getPreferredSize().height,
                        "the complete text row must remain visible above the scrollbar");
                assertEquals(jdbc.getJdbcUrl(), preview.getText());
                assertTrue(preview.getText().contains(path));
                assertTrue(!preview.isEditable() && preview.isFocusable());
                preview.selectAll();
                assertEquals(preview.getText(), preview.getSelectedText());
                assertTrue(bar.getHeight() > 0, "the scrollbar must have a usable height");
                assertEquals(previewScroll.getWidth(), bar.getWidth(), "the scrollbar must span the entire row");
                Component view = find(holder[0], JScrollPane.class).getViewport().getView();
                for (Component child = bar; child != view; child = child.getParent()) {
                    assertTrue(child.getY() + child.getHeight() <= child.getParent().getHeight(),
                            "the scrollbar must not be clipped");
                }
                bar.setValue(0);
                assertEquals(0, previewScroll.getViewport().getViewPosition().x);
                bar.setValue(bar.getMaximum());
                assertTrue(previewScroll.getViewport().getViewPosition().x > 0,
                        "the scrollbar must move the entire row");
                assertTrue(SwingUtilities.convertPoint(label, 0, 0, previewScroll.getViewport()).x < 0,
                        "the label must scroll with the URL");
                try {
                    Rectangle2D end = preview.modelToView2D(preview.getDocument().getLength());
                    int endX = SwingUtilities.convertPoint(preview, (int) end.getX(), 0,
                            previewScroll.getViewport()).x;
                    assertTrue(endX >= 0 && endX <= previewScroll.getViewport().getWidth(),
                            "scrolling must reveal the end of the URL");
                } catch (javax.swing.text.BadLocationException e) {
                    throw new AssertionError(e);
                }
            });
            SwingUtilities.invokeAndWait(() -> {
                JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                ((javax.swing.JComboBox<?>) jdbc.getPathFieldComponent()).getEditor().setItem("./a");
            });
            assertEventually(() -> {
                JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                assertTrue(!previewBar(jdbc).isVisible(),
                        "the scrollbar must disappear when the URL is shortened");
                JTextField preview = (JTextField) jdbc.getPreviewField();
                JLabel label = find(preview.getParent(), JLabel.class);
                assertEquals(label.getY() + label.getBaseline(label.getWidth(), label.getHeight()),
                        preview.getY() + preview.getBaseline(preview.getWidth(), preview.getHeight()),
                        "the label and URL must remain aligned without a scrollbar");
                assertEquals(0, previewScroll(jdbc).getViewport().getViewPosition().x);
            });
            SwingUtilities.invokeAndWait(() -> {
                JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                ((javax.swing.JComboBox<?>) jdbc.getPathFieldComponent()).getEditor().setItem(path);
            });
            assertEventually(() -> {
                JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                assertTrue(previewBar(jdbc).isVisible(),
                        "the scrollbar must return when the URL grows");
            });
            SwingUtilities.invokeAndWait(() -> {
                holder[0].setSize(1200, 640);
                holder[0].validate();
            });
            assertEventually(() -> {
                JdbcConfigurationPanel jdbc = find(holder[0], JdbcConfigurationPanel.class);
                JTextField preview = (JTextField) jdbc.getPreviewField();
                JScrollBar bar = previewBar(jdbc);
                assertNotNull(bar);
                assertTrue(!bar.isVisible(), "the scrollbar must disappear when the URL fits");
                assertEquals(jdbc.getJdbcUrl(), preview.getText());
            });
        } finally {
            if (holder[0] != null) {
                SwingUtilities.invokeAndWait(holder[0]::dispose);
            }
        }
    }

    private static JScrollPane previewScroll(JdbcConfigurationPanel jdbc) {
        return (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, jdbc.getPreviewField());
    }

    private static JScrollBar previewBar(JdbcConfigurationPanel jdbc) {
        return overflowBar(previewScroll(jdbc));
    }

    private static JScrollBar overflowBar(JScrollPane scroll) {
        for (Component component : scroll.getParent().getComponents()) {
            if (component instanceof JScrollBar bar) {
                return bar;
            }
        }
        throw new AssertionError("The preview scrollbar is missing");
    }

    private static void assertHeaderGap(Container dialog) {
        for (Component component : allComponents(dialog)) {
            if (component instanceof JLabel label && label.getText() != null
                    && label.getText().startsWith("Step ")) {
                JLabel icon = (JLabel) label.getParent().getComponent(0);
                assertNotNull(icon.getIcon());
                assertTrue(label.getX() - icon.getX() - icon.getIcon().getIconWidth() >= 8,
                        "the step icon and text must be separated");
                if (dialog instanceof javax.swing.JDialog window) {
                    Rectangle bounds = SwingUtilities.convertRectangle(
                            label.getParent(), label.getBounds(), window.getContentPane());
                    assertTrue(bounds.x + bounds.width <= window.getContentPane().getWidth(),
                            "the step indicator must fit in the window");
                }
                return;
            }
        }
        throw new AssertionError("step indicator not found");
    }

    private static void assertDatabaseSelectionFits(NodeSetupWizardDialog dialog, String engine, Dimension size) {
        JScrollPane scroll = find(dialog, JScrollPane.class);
        assertNotNull(scroll);
        assertTrue(!scroll.getHorizontalScrollBar().isVisible(), engine + " must fit horizontally at " + size);
        for (String text : List.of("Select the database engine", "Description", "Setup required", "Best for")) {
            JEditorPane heading = findText(dialog, text);
            assertNotNull(heading, text);
            assertTextFits(scroll, heading);
        }
        int bodyCount = 0;
        for (Component component : allComponents(dialog)) {
            if (component instanceof JEditorPane pane && pane.getDocument().getLength() > 80) {
                assertTextFits(scroll, pane);
                if (size.width == 1000) {
                    assertTrue(pane.getWidth() > WizardTexts.STEP_WRAP_WIDTH,
                            "text must expand when more width is available");
                }
                if (size.width <= 400) {
                    try {
                        assertTrue(pane.modelToView2D(pane.getDocument().getLength() - 1).getY() > 0,
                                "long text must wrap to multiple lines");
                    } catch (javax.swing.text.BadLocationException e) {
                        throw new AssertionError(e);
                    }
                }
                bodyCount++;
            }
        }
        assertEquals(3, bodyCount);
        if (size.height == 420) {
            assertTrue(scroll.getVerticalScrollBar().isVisible(), "long content must remain scrollable");
        }
    }

    private static void assertTextFits(JScrollPane scroll, JEditorPane pane) {
        Component view = scroll.getViewport().getView();
        Rectangle bounds = SwingUtilities.convertRectangle(pane.getParent(), pane.getBounds(), view);
        assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= scroll.getViewport().getExtentSize().width,
                "text must fit viewport horizontally: " + bounds);
        assertTrue(bounds.y + bounds.height <= view.getHeight(), "text must fit inside the scrollable view");
        for (Component child = pane; child != view; child = child.getParent()) {
            assertTrue(child.getY() + child.getHeight() <= child.getParent().getHeight(),
                    "text must not be clipped by an ancestor: " + child.getParent().getClass());
        }
        try {
            Rectangle2D last = pane.modelToView2D(pane.getDocument().getLength() - 1);
            assertNotNull(last);
            assertTrue(last.getMaxY() <= pane.getHeight(),
                    "wrapped text must fit vertically: " + last + " in " + pane.getSize() + ": " + pane.getText());
        } catch (javax.swing.text.BadLocationException e) {
            throw new AssertionError(e);
        }
    }

    private static void assertEventually(Runnable assertion) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
        while (true) {
            try {
                SwingUtilities.invokeAndWait(assertion);
                return;
            } catch (java.lang.reflect.InvocationTargetException e) {
                if (!(e.getCause() instanceof AssertionError) || System.nanoTime() >= deadline) {
                    throw e;
                }
                Thread.sleep(25);
            }
        }
    }

    private static List<Component> allComponents(Container root) {
        java.util.ArrayList<Component> result = new java.util.ArrayList<>();
        for (Component child : root.getComponents()) {
            result.add(child);
            if (child instanceof Container container) {
                result.addAll(allComponents(container));
            }
        }
        return result;
    }

    private static JEditorPane findText(Container root, String text) {
        for (Component component : allComponents(root)) {
            if (component instanceof JEditorPane pane && pane.getText().contains(text)) {
                return pane;
            }
        }
        return null;
    }

    private static JLabel findLabel(Container root, String text) {
        return allComponents(root).stream().filter(JLabel.class::isInstance)
                .map(JLabel.class::cast).filter(label -> text.equals(label.getText())).findFirst().orElse(null);
    }

    private static JLabel findLabelStartingWith(Container root, String text) {
        return allComponents(root).stream().filter(JLabel.class::isInstance)
                .map(JLabel.class::cast)
                .filter(label -> label.getText() != null && label.getText().startsWith(text)).findFirst().orElse(null);
    }

    private static JButton findButton(Container root, String text) {
        for (Component component : allComponents(root)) {
            if (component instanceof JButton button && text.equals(button.getText())) {
                return button;
            }
        }
        throw new AssertionError("button not found: " + text);
    }

    private static HelpButton findHelp(Container root, String key) {
        for (Component component : allComponents(root)) {
            if (component instanceof HelpButton button
                    && ("Information about " + key).equals(button.getToolTipText())) {
                return button;
            }
        }
        return null;
    }

    private static int[] paintedHorizontalEdges(java.awt.image.BufferedImage image, Rectangle bounds) {
        int y = bounds.y + bounds.height / 2;
        int background = image.getRGB(bounds.x + bounds.width / 2, y);
        int left = bounds.x;
        while (left < bounds.x + 12 && image.getRGB(left, y) != background) {
            left++;
        }
        int right = bounds.x + bounds.width - 1;
        while (right > bounds.x + bounds.width - 12 && image.getRGB(right, y) != background) {
            right--;
        }
        return new int[]{left, right};
    }

    private static JRadioButton findRadio(Container root, String text) {
        for (Component component : allComponents(root)) {
            if (component instanceof JRadioButton radio && text.equals(radio.getText())) {
                return radio;
            }
        }
        throw new AssertionError("radio not found: " + text);
    }

    private static <T extends JComponent> T find(Container root, Class<T> type) {
        for (Component component : root.getComponents()) {
            if (type.isInstance(component)) {
                return type.cast(component);
            }
            if (component instanceof Container child) {
                T found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
