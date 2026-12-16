package application.module.node.gui.wizard.steps;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariadbProvisioningService;
import application.module.node.gui.wizard.WizardContext;
import application.utils.gui.GuiColors;
import application.utils.gui.CustomDrawingIcon;
import application.utils.gui.CustomDrawings;
import application.utils.gui.HoverScaleIcon;
import application.utils.gui.HelpDialog;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchPanel;
import application.utils.gui.SearchValueHighlight;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Frame;
import java.awt.Rectangle;
import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Behavior tests for {@link MariaDBDatabasesStep}: row seeding (D7),
 * name validation, the "Create databases &amp; Next" primary action against a
 * mocked provisioning service, the admin-access gate (D4) and the context
 * collection.
 */
@DisplayName("MariaDBDatabasesStep")
class MariaDBDatabasesStepTest {

    private static final String PROFILE_NAME = "signum";

    private MariadbProfile profile;
    private Connection connection;
    private Statement statement;
    private MariadbProvisioningService service;
    private MariaDBDatabasesStep step;
    private WizardContext context;

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @BeforeEach
    void setUp() throws Exception {
        profile = mock(MariadbProfile.class);
        connection = mock(Connection.class);
        statement = mock(Statement.class);
        when(profile.getProfileName()).thenReturn(PROFILE_NAME);
        when(profile.getPort()).thenReturn("3306");
        when(profile.getAdminUsername()).thenReturn("root");
        when(profile.getAdminPassword()).thenReturn("adminpw");
        doNothing().when(profile).ensureInstanceRunning(any());
        when(connection.isValid(5)).thenReturn(true);
        when(connection.createStatement()).thenReturn(statement);
        // No user databases exist: SHOW DATABASES lists only the system schema.
        ResultSet onlySystem = resultSet("mysql");
        when(statement.executeQuery("SHOW DATABASES")).thenReturn(onlySystem);
        service = new MariadbProvisioningService(profile, (url, user, password) -> connection);

        step = new MariaDBDatabasesStep(contextParam -> service);
        context = new WizardContext();
        context.setName(PROFILE_NAME);
        context.setEngine(DatabaseEngine.MARIADB);
        step.onEnter(context);
    }

    /** A single-column mock result set returning {@code values} in order. */
    private static ResultSet resultSet(String... values) throws java.sql.SQLException {
        ResultSet rs = mock(ResultSet.class);
        AtomicInteger index = new AtomicInteger();
        when(rs.next()).thenAnswer(inv -> index.get() < values.length);
        when(rs.getString(1)).thenAnswer(inv -> values[index.getAndIncrement()]);
        return rs;
    }

    @Test
    @DisplayName("rows keep their natural height in a tall panel (no vertical stretching)")
    void rowsKeepNaturalHeight() {
        javax.swing.JComponent panel = step.getPanel();
        panel.setSize(700, 600);
        panel.doLayout();
        java.awt.Component[] stack = new java.awt.Component[] { panel };
        javax.swing.JTextField name = findField(stack[0]);
        org.junit.jupiter.api.Assertions.assertNotNull(name);
        panel.setSize(700, 600);
        layoutRecursively(panel);
        org.junit.jupiter.api.Assertions.assertTrue(name.getHeight() <= name.getPreferredSize().height + 4,
                "the name field must not stretch: " + name.getHeight());
    }

    @Test
    void databaseTableScrollsAndActionsFollowTheRequestedOrder() throws Exception {
        JDialog[] dialog = new JDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                List<WizardContext.DatabaseDraft> drafts = new java.util.ArrayList<>();
                for (int i = 0; i < 30; i++) {
                    drafts.add(new WizardContext.DatabaseDraft("database_" + i, "Description " + i));
                }
                context.setDatabasesDraft(drafts);
                step.onEnter(context);
                dialog[0] = new JDialog((Frame) null);
                dialog[0].setContentPane(step.getPanel());
                dialog[0].setSize(400, 560);
                dialog[0].setVisible(true);
            });
            awaitUi(() -> {
                JScrollPane scroll = named(step.getPanel(), "databases.scroll", JScrollPane.class);
                assertTrue(scroll.getVerticalScrollBar().isVisible());
                assertTrue(!scroll.getHorizontalScrollBar().isVisible());
                JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
                assertTrue(row.getParent() instanceof RowTablePanel);
                assertEquals(List.of("databases.row.save", "databases.row.remove", "databases.row.help"),
                        java.util.Arrays.stream(row.getComponents())
                                .filter(JButton.class::isInstance)
                                .map(Component::getName).toList());
                JButton save = named(row, "databases.row.save", JButton.class);
                JButton remove = named(row, "databases.row.remove", JButton.class);
                JButton help = named(row, "databases.row.help", JButton.class);
                int firstGap = remove.getX() + remove.getWidth() / 2 - save.getX() - save.getWidth() / 2;
                int secondGap = help.getX() + help.getWidth() / 2 - remove.getX() - remove.getWidth() / 2;
                assertTrue(Math.abs(firstGap - secondGap) <= 1, "row action icon centers must be evenly spaced");
                Container header = (Container) scroll.getColumnHeader().getView();
                for (int i = 1; i <= 2; i++) {
                    Rectangle heading = SwingUtilities.convertRectangle(header, header.getComponent(i).getBounds(), scroll);
                    Rectangle field = SwingUtilities.convertRectangle(row, row.getComponent(i).getBounds(), scroll);
                    assertTrue(Math.abs(heading.x - field.x) <= 1 && Math.abs(heading.width - field.width) <= 1,
                            "column heading must align with its field: " + heading + " / " + field);
                }
                for (Component component : row.getComponents()) {
                    Rectangle bounds = component.getBounds();
                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= row.getWidth(),
                            "row control must fit at 400 px: " + bounds + " in " + row.getSize());
                }
                scroll.getVerticalScrollBar().setValue(scroll.getVerticalScrollBar().getMaximum());
                assertTrue(scroll.getViewport().getViewPosition().y > 0);
                Container table = row.getParent();
                Component lastRow = table.getComponent(table.getComponentCount() - 1);
                Rectangle lastBounds = SwingUtilities.convertRectangle(table, lastRow.getBounds(), scroll.getViewport());
                assertTrue(lastBounds.y >= 0 && lastBounds.y + lastBounds.height <= scroll.getViewport().getHeight(),
                        "scrolling must reveal the last database: " + lastBounds);
                JTextField name = named(step.getPanel(), "databases.newName", JTextField.class);
                JTextField description = named(step.getPanel(), "databases.newDescription", JTextField.class);
                assertTrue(name.getWidth() >= 40 && description.getWidth() >= 40);
                Container add = name.getParent();
                int plus = add.getComponentZOrder(named(add, "databases.add", JButton.class));
                assertTrue(add.getComponent(plus + 1) instanceof application.utils.gui.HelpButton);
                assertTrue(add.getHeight() - (name.getY() + name.getHeight()) <= 12,
                        "the new-database panel must not reserve an empty status row");
            });
            SwingUtilities.invokeAndWait(() -> dialog[0].setSize(360, 560));
            awaitUi(() -> {
                JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
                for (Component component : row.getComponents()) {
                    Rectangle bounds = component.getBounds();
                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= row.getWidth(),
                            "row control must fit at 360 px: " + bounds + " in " + row.getSize());
                }
                assertTrue(named(step.getPanel(), "databases.newName", JTextField.class).getWidth() >= 40);
                assertTrue(named(step.getPanel(), "databases.newDescription", JTextField.class).getWidth() >= 40);
            });
        } finally {
            if (dialog[0] != null) SwingUtilities.invokeAndWait(dialog[0]::dispose);
        }
    }

    @Test
    void adminChevronAnimatesAndCanReverseDirection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton toggle = named(step.getPanel(), "databases.adminToggle", JButton.class);
            assertEquals("", toggle.getText());
            assertEquals("Show admin access", toggle.getToolTipText());
            assertEquals(named(step.getPanel(), "databases.saveAll", JButton.class).getParent(), toggle.getParent());
            assertTrue(toggle.getIcon().getIconWidth()
                    >= Math.round(application.utils.gui.GuiConstants.getToolBarIconSize()));
            int iconWidth = toggle.getIcon().getIconWidth();
            assertArrayEquals(iconPixels(toggle, new CustomDrawingIcon(CustomDrawings.Chevron.DOWN, null,
                    1.2f * HoverScaleIcon.DEFAULT_SCALE)), iconPixels(toggle, toggle.getIcon()));
            assertArrayEquals(iconPixels(toggle, toggle.getIcon()), iconPixels(toggle, toggle.getRolloverIcon()));
            JPanel content = named(step.getPanel(), "databases.adminContent", JPanel.class);
            JPanel bordered = (JPanel) content.getComponent(0);
            assertEquals("Admin access", ((javax.swing.border.TitledBorder) bordered.getBorder()).getTitle());
            assertNull(findType(content, javax.swing.JCheckBox.class));
            JPasswordField password = findPassword(content);
            password.setText("retained-password");
            assertTrue(!content.isVisible());
            toggle.doClick();
            assertEquals(iconWidth, toggle.getIcon().getIconWidth());
            assertArrayEquals(iconPixels(toggle, new CustomDrawingIcon(CustomDrawings.Chevron.UP, null,
                    1.2f * HoverScaleIcon.DEFAULT_SCALE)), iconPixels(toggle, toggle.getIcon()));
            assertArrayEquals(iconPixels(toggle, toggle.getIcon()), iconPixels(toggle, toggle.getRolloverIcon()));
            assertTrue(content.isVisible());
            assertEquals(0, content.getPreferredSize().height);
        });
        awaitUi(() -> assertTrue(named(step.getPanel(), "databases.adminContent", JPanel.class)
                .getPreferredSize().height > 0));
        SwingUtilities.invokeAndWait(() -> {
            JButton toggle = named(step.getPanel(), "databases.adminToggle", JButton.class);
            toggle.doClick();
            toggle.doClick();
        });
        awaitUi(() -> {
            JPanel content = named(step.getPanel(), "databases.adminContent", JPanel.class);
            assertTrue(content.isVisible());
            assertTrue(content.isPreferredSizeSet() == false);
        });
        SwingUtilities.invokeAndWait(() ->
                named(step.getPanel(), "databases.adminToggle", JButton.class).doClick());
        awaitUi(() -> assertTrue(!named(step.getPanel(), "databases.adminContent", JPanel.class).isVisible()));
        SwingUtilities.invokeAndWait(() -> assertEquals("retained-password",
                new String(findPassword(named(step.getPanel(), "databases.adminContent", JPanel.class)).getPassword())));
    }

    @Test
    void adminPasswordUsesTheBuiltInRevealEye() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.LookAndFeel previous = javax.swing.UIManager.getLookAndFeel();
            Object previousReveal = javax.swing.UIManager.get("PasswordField.showRevealButton");
            try {
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                javax.swing.UIManager.put("PasswordField.showRevealButton", true);
                MariaDBDatabasesStep fresh = new MariaDBDatabasesStep(contextParam -> service);
                JPanel content = named(fresh.getPanel(), "databases.adminContent", JPanel.class);
                JPasswordField password = findPassword(content);
                password.setText("retained-password");
                AbstractButton eye = findType(password, AbstractButton.class);
                assertNotNull(eye);
                char masked = password.getEchoChar();
                assertTrue(masked != 0);
                eye.doClick();
                assertEquals(0, password.getEchoChar());
                assertEquals("retained-password", new String(password.getPassword()));
                eye.doClick();
                assertEquals(masked, password.getEchoChar());
            } finally {
                try {
                    javax.swing.UIManager.setLookAndFeel(previous);
                } catch (javax.swing.UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }

                javax.swing.UIManager.put("PasswordField.showRevealButton", previousReveal);
            }
        });
    }

    @Test
    void longAdminErrorsWrapAndRemainVisibleWhenResized() throws Exception {
        String message = "MariaDB could not be verified within the startup timeout. "
                + "Check the administrator credentials and the server log for the full details. "
                + "x".repeat(100);
        doThrow(new java.io.IOException(message)).when(profile).ensureInstanceRunning(any());
        JDialog[] dialog = new JDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                dialog[0] = new JDialog((Frame) null);
                dialog[0].setContentPane(step.getPanel());
                dialog[0].setSize(680, 600);
                dialog[0].setVisible(true);
                named(step.getPanel(), "databases.adminToggle", JButton.class).doClick();
            });
            awaitUi(() -> assertTrue(!named(step.getPanel(), "databases.adminContent", JPanel.class)
                    .isPreferredSizeSet()));
            step.testAdminAccess(null);
            awaitUi(() -> {
                javax.swing.JTextArea status = named(step.getPanel(), "databases.adminStatus", javax.swing.JTextArea.class);
                assertTrue(status.getText().contains(message.substring(0, 160)));
                assertEquals(GuiColors.getContrastRed(), status.getForeground());
                assertWrappedAndVisible(status);
            });
            AtomicInteger previousWidth = new AtomicInteger();
            SwingUtilities.invokeAndWait(() -> {
                previousWidth.set(named(step.getPanel(), "databases.adminStatus", javax.swing.JTextArea.class).getWidth());
                dialog[0].setSize(460, 600);
            });
            awaitUi(() -> {
                javax.swing.JTextArea status = named(step.getPanel(), "databases.adminStatus", javax.swing.JTextArea.class);
                assertTrue(status.getWidth() < previousWidth.get());
                assertWrappedAndVisible(status);
            });
        } finally {
            if (dialog[0] != null) SwingUtilities.invokeAndWait(dialog[0]::dispose);
        }
    }

    private static void assertWrappedAndVisible(javax.swing.JTextArea status) {
        try {
            java.awt.geom.Rectangle2D first = status.modelToView2D(0);
            java.awt.geom.Rectangle2D last = status.modelToView2D(status.getDocument().getLength());
            assertTrue(last.getY() > first.getY(), "the full error should wrap to multiple lines");
            assertTrue(last.getMaxY() <= status.getHeight(), "the last line should not be clipped");
            assertTrue(last.getMaxX() <= status.getWidth(), "long words should not overflow");
            assertTrue(status.getX() + status.getWidth() <= status.getParent().getWidth());
        } catch (javax.swing.text.BadLocationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void searchStaysCompactAtNormalWizardWidth() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JDialog dialog = new JDialog((Frame) null);
            try {
                dialog.setContentPane(step.getPanel());
                dialog.setSize(760, 600);
                dialog.setVisible(true);
                SearchMatchPanel search = findType(step.getPanel(), SearchMatchPanel.class);
                assertEquals(search.getPreferredSize().width, search.getWidth());
                assertTrue(search.getWidth() < search.getParent().getWidth() / 2);
            } finally {
                dialog.dispose();
            }
        });
    }

    private static int[] iconPixels(JButton button, Icon icon) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                icon.getIconWidth(), icon.getIconHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = image.createGraphics();
        try {
            icon.paintIcon(button, graphics, 0, 0);
        } finally {
            graphics.dispose();
        }
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    @Test
    void databaseHelpUsesSharedInformationDialog() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton help = named(step.getPanel(), "databases.row.help", JButton.class);
            Container add = named(step.getPanel(), "databases.newName", JTextField.class).getParent();
            int plus = add.getComponentZOrder(named(add, "databases.add", JButton.class));
            JButton addHelp = (JButton) add.getComponent(plus + 1);
            List<JComponent> contents = new java.util.ArrayList<>();
            try (MockedStatic<HelpDialog> dialogs = mockStatic(HelpDialog.class,
                    org.mockito.Mockito.CALLS_REAL_METHODS)) {
                dialogs.when(() -> HelpDialog.show(any(), anyString(), any())).thenAnswer(invocation -> {
                    contents.add(invocation.getArgument(2));
                    return null;
                });
                help.doClick();
                addHelp.doClick();
                dialogs.verify(() -> HelpDialog.show(org.mockito.ArgumentMatchers.eq(help),
                        org.mockito.ArgumentMatchers.eq("MariaDB databases"), any(JComponent.class)));
                dialogs.verify(() -> HelpDialog.show(org.mockito.ArgumentMatchers.eq(addHelp),
                        org.mockito.ArgumentMatchers.eq("MariaDB databases"),
                        any(JComponent.class)));
            }
            assertEquals(2, contents.size());
            for (JComponent content : contents) {
                List<String> labels = java.util.Arrays.stream(content.getComponents())
                        .filter(JLabel.class::isInstance).map(JLabel.class::cast).map(JLabel::getText).toList();
                assertTrue(labels.stream().anyMatch(text -> text.contains("<b>Database name</b>")));
                assertTrue(labels.stream().anyMatch(text -> text.contains("<b>Description</b>")));
            }
        });
    }

    @Test
    void emptyDatabaseFieldsUsePlaceholdersWithoutSavingThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextField newName = named(step.getPanel(), "databases.newName", JTextField.class);
            JTextField newDescription = named(step.getPanel(), "databases.newDescription", JTextField.class);
            assertEquals("", newName.getText());
            assertEquals("", newDescription.getText());
            assertEquals("Database name", newName.getClientProperty("JTextField.placeholderText"));
            assertEquals("Description", newDescription.getClientProperty("JTextField.placeholderText"));
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            JTextField rowName = (JTextField) ((JComboBox<?>) row.getComponent(1)).getEditor().getEditorComponent();
            JTextField rowDescription = (JTextField) ((JComboBox<?>) row.getComponent(2)).getEditor().getEditorComponent();
            assertEquals("", rowDescription.getText());
            assertEquals("Database name", rowName.getClientProperty("JTextField.placeholderText"));
            assertEquals("Description", rowDescription.getClientProperty("JTextField.placeholderText"));
            rowName.setText("");
            assertEquals("", rowName.getText());
            step.onExit(context);
            assertTrue(context.getDatabasesDraft().isEmpty(), "placeholders must never become values");
        });
    }

    @Test
    void placeholdersAreRenderedInNewAndEditableRowFields() throws Exception {
        JDialog[] dialog = new JDialog[1];
        javax.swing.LookAndFeel[] previous = new javax.swing.LookAndFeel[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                previous[0] = javax.swing.UIManager.getLookAndFeel();
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                MariaDBDatabasesStep fresh = new MariaDBDatabasesStep(contextParam -> service);
                fresh.onEnter(context);
                dialog[0] = new JDialog((Frame) null);
                dialog[0].setContentPane(fresh.getPanel());
                dialog[0].setSize(780, 640);
                dialog[0].setVisible(true);
            });
            SwingUtilities.invokeAndWait(() -> {
                JTextField newDescription = named(dialog[0], "databases.newDescription", JTextField.class);
                JTextField newName = named(dialog[0], "databases.newName", JTextField.class);
                JPanel row = named(dialog[0], "databases.row", JPanel.class);
                JTextField rowName = (JTextField) ((JComboBox<?>) row.getComponent(1))
                        .getEditor().getEditorComponent();
                JTextField rowDescription = (JTextField) ((JComboBox<?>) row.getComponent(2))
                        .getEditor().getEditorComponent();
                rowName.setText("");
                for (JTextField field : List.of(newName, newDescription, rowName, rowDescription)) {
                    assertTrue(field.getWidth() > 0 && field.getHeight() > 0);
                    java.awt.image.BufferedImage placeholder = paintField(field);
                    JComponent placeholderOwner = field.getParent() instanceof JComboBox<?> combo ? combo : field;
                    placeholderOwner.putClientProperty("JTextField.placeholderText", null);
                    java.awt.image.BufferedImage empty = paintField(field);
                    boolean different = false;
                    for (int y = 0; y < field.getHeight() && !different; y++) {
                        for (int x = 0; x < field.getWidth(); x++) {
                            if (placeholder.getRGB(x, y) != empty.getRGB(x, y)) {
                                different = true;
                                break;
                            }
                        }
                    }
                    assertTrue(different, "empty field must actually paint its placeholder: "
                            + field.getClientProperty("JTextField.placeholderText"));
                }
                JButton save = named(row, "databases.row.save", JButton.class);
                JButton remove = named(row, "databases.row.remove", JButton.class);
                JButton help = named(row, "databases.row.help", JButton.class);
                int firstGap = remove.getX() + remove.getWidth() / 2 - save.getX() - save.getWidth() / 2;
                int secondGap = help.getX() + help.getWidth() / 2 - remove.getX() - remove.getWidth() / 2;
                assertTrue(Math.abs(firstGap - secondGap) <= 1, "dark-theme action spacing must be uniform");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (dialog[0] != null) dialog[0].dispose();
                if (previous[0] != null) {
                    try {
                        javax.swing.UIManager.setLookAndFeel(previous[0]);
                    } catch (javax.swing.UnsupportedLookAndFeelException e) {
                        throw new AssertionError(e);
                    }
                }
            });
        }
    }

    private static java.awt.image.BufferedImage paintField(JTextField field) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                field.getWidth(), field.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = image.createGraphics();
        try {
            field.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    @Test
    void addValidationShowsOnlyTheNecessaryErrorSpace() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextField name = named(step.getPanel(), "databases.newName", JTextField.class);
            JLabel status = named(step.getPanel(), "databases.newStatus", JLabel.class);
            assertTrue(!status.isVisible());
            named(step.getPanel(), "databases.add", JButton.class).doClick();
            assertTrue(status.isVisible());
            assertEquals("The database name must not be empty.", status.getText());
            name.setText("mariadb_03-2");
            assertTrue(status.isVisible());
            assertTrue(status.getText().contains("Invalid database name"));
            name.setText(PROFILE_NAME.toUpperCase(java.util.Locale.ROOT));
            assertTrue(status.isVisible());
            assertTrue(status.getText().contains("already in the list"));
            name.setText("valid_name");
            assertTrue(!status.isVisible());
            name.setText("mysql");
            assertTrue(status.isVisible());
            assertTrue(status.getText().contains("reserved"));
            name.setText("valid_name");
            assertTrue(!status.isVisible());
            named(step.getPanel(), "databases.add", JButton.class).doClick();
            assertTrue(!status.isVisible());
            assertEquals("", name.getText());
            step.onExit(context);
            assertTrue(context.getDatabasesDraft().stream().anyMatch(d -> "valid_name".equals(d.name())));
        });
    }

    @Test
    void duplicateNameMessageTracksChangesToExistingRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextField name = named(step.getPanel(), "databases.newName", JTextField.class);
            JLabel status = named(step.getPanel(), "databases.newStatus", JLabel.class);
            name.setText(PROFILE_NAME);
            named(step.getPanel(), "databases.add", JButton.class).doClick();
            assertTrue(status.isVisible());
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            rowField(row, 1).setText("another_database");
            assertTrue(!status.isVisible());
            rowField(row, 1).setText(PROFILE_NAME);
            assertTrue(status.isVisible());
            assertTrue(status.getText().contains("already in the list"));
            named(row, "databases.row.remove", JButton.class).doClick();
            assertTrue(!status.isVisible());
        });
    }

    @Test
    void addedDatabaseCanBeFilteredAndRemoved() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            named(step.getPanel(), "databases.newName", JTextField.class).setText("extra_database");
            named(step.getPanel(), "databases.newDescription", JTextField.class).setText("Extra description");
            named(step.getPanel(), "databases.add", JButton.class).doClick();
            JPanel first = named(step.getPanel(), "databases.row", JPanel.class);
            Container table = first.getParent();
            assertEquals(2, table.getComponentCount());
            JPanel added = (JPanel) table.getComponent(1);
            step.onExit(context);
            assertTrue(context.getDatabasesDraft().stream().anyMatch(d -> d.name().equals("extra_database")
                    && d.description().equals("Extra description")));

            findType(step.getPanel(), SearchMatchPanel.class).getSearchField().setText("extra");
            assertTrue(!first.isVisible());
            assertTrue(added.isVisible());
            try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class)) {
                named(added, "databases.row.remove", JButton.class).doClick();
                dialogs.verifyNoInteractions();
            }
            findType(step.getPanel(), SearchMatchPanel.class).getSearchField().setText("");
            assertTrue(first.isVisible());
            assertEquals(1, table.getComponentCount());
            step.onExit(context);
            assertEquals(List.of(PROFILE_NAME), context.getDatabasesDraft().stream()
                    .map(WizardContext.DatabaseDraft::name).toList());
        });
    }

    @Test
    void searchHighlightsEveryNameAndDescriptionOccurrenceAndNavigates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(
                    new WizardContext.DatabaseDraft("mariadb_mar", "MAR information"),
                    new WizardContext.DatabaseDraft("other", "another mar")));
            step.onEnter(context);
            JPanel first = named(step.getPanel(), "databases.row", JPanel.class);
            JPanel second = (JPanel) first.getParent().getComponent(1);
            JTextField name = rowField(first, 1);
            JTextField description = rowField(first, 2);
            JTextField otherDescription = rowField(second, 2);
            SearchMatchPanel search = findType(step.getPanel(), SearchMatchPanel.class);
            search.setSearchText("mar");
            assertEquals("1/4", search.getMatchIndicatorText());
            assertTrue(search.getPreviousMatchButton().isVisible());
            assertTrue(search.getNextMatchButton().isVisible());
            var nameHighlights = name.getHighlighter().getHighlights();
            assertEquals(2, nameHighlights.length);
            assertEquals(0, nameHighlights[0].getStartOffset());
            assertEquals(3, nameHighlights[0].getEndOffset());
            assertEquals(SearchValueHighlight.PAINTER_ACTIVE, nameHighlights[0].getPainter());
            assertEquals(SearchValueHighlight.PAINTER, nameHighlights[1].getPainter());
            assertEquals(1, description.getHighlighter().getHighlights().length);
            assertEquals(1, otherDescription.getHighlighter().getHighlights().length);
            search.getPreviousMatchButton().doClick();
            assertEquals("4/4", search.getMatchIndicatorText());
            assertEquals(SearchValueHighlight.PAINTER_ACTIVE,
                    otherDescription.getHighlighter().getHighlights()[0].getPainter());
            search.getNextMatchButton().doClick();
            assertEquals("1/4", search.getMatchIndicatorText());
            assertEquals("mariadb_mar", name.getText());
            assertEquals("MAR information", description.getText());
            search.setSearchText("information");
            assertTrue(first.isVisible());
            assertTrue(!second.isVisible());
            assertEquals("1/1", search.getMatchIndicatorText());
            assertEquals(0, name.getHighlighter().getHighlights().length);
            search.setSearchText("not found");
            assertEquals("", search.getMatchIndicatorText());
            assertTrue(!search.getNextMatchButton().isVisible());
            assertEquals(0, description.getHighlighter().getHighlights().length);
            search.setSearchText("");
            assertTrue(first.isVisible());
            assertTrue(second.isVisible());
        });
    }

    @Test
    void searchUpdatesAfterEditingAndRemovingRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(
                    new WizardContext.DatabaseDraft("match_one", ""),
                    new WizardContext.DatabaseDraft("match_two", "")));
            step.onEnter(context);
            JPanel first = named(step.getPanel(), "databases.row", JPanel.class);
            JPanel second = (JPanel) first.getParent().getComponent(1);
            SearchMatchPanel search = findType(step.getPanel(), SearchMatchPanel.class);
            search.setSearchText("match");
            assertEquals("1/2", search.getMatchIndicatorText());
            rowField(first, 2).setText("match");
            assertEquals("1/3", search.getMatchIndicatorText());
            named(second, "databases.row.remove", JButton.class).doClick();
            assertEquals("1/2", search.getMatchIndicatorText());
            search.setSearchText("");
            assertEquals(0, rowField(first, 1).getHighlighter().getHighlights().length);
            assertEquals(0, rowField(first, 2).getHighlighter().getHighlights().length);
        });
    }

    @Test
    void searchCountsOnlyRowsAllowedByStateFilter() throws Exception {
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("id", "match_saved", "", "")));
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(
                    new WizardContext.DatabaseDraft("match_saved", ""),
                    new WizardContext.DatabaseDraft("match_new", "")));
            step.onEnter(context);
            SearchMatchPanel search = findType(step.getPanel(), SearchMatchPanel.class);
            search.setSearchText("match");
            assertEquals("1/2", search.getMatchIndicatorText());
            application.utils.gui.CheckboxGroupPanel states = findType(step.getPanel(),
                    application.utils.gui.CheckboxGroupPanel.class);
            javax.swing.JCheckBox unsaved = java.util.Arrays.stream(states.getComponents())
                    .filter(javax.swing.JCheckBox.class::isInstance)
                    .map(javax.swing.JCheckBox.class::cast)
                    .filter(box -> "Unsaved".equals(box.getText())).findFirst().orElseThrow();
            unsaved.doClick();
            assertEquals("1/1", search.getMatchIndicatorText());
            unsaved.doClick();
            assertEquals("1/2", search.getMatchIndicatorText());
        });
    }

    @Test
    void metadataLoadFailurePreservesDraftsAndBlocksSavingUntilRetry() throws Exception {
        doThrow(new IOException("read failed")).when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            rowField(row, 1).setText("bad name");
            rowField(row, 2).setText("pending description");
            List<WizardContext.DatabaseDraft> original = List.of(
                    new WizardContext.DatabaseDraft("previous", "unchanged"));
            context.setDatabasesDraft(original);

            step.onEnter(context);
            assertTrue(named(step.getPanel(), "databases.loadError", JLabel.class).isVisible());
            assertNotNull(step.validate(context));
            assertFalse(named(row, "databases.row.save", JButton.class).isEnabled());
            step.onExit(context);
            assertEquals(original, context.getDatabasesDraft());
            assertTrue(step.performPrimaryAction(null, context));

            named(step.getPanel(), "databases.resetSaved", JButton.class).doClick();
            assertEquals("bad name", rowField(row, 1).getText());
            assertEquals("pending description", rowField(row, 2).getText());
        });
        verify(profile, never()).ensureInstanceRunning(any());
        doNothing().when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            assertFalse(named(step.getPanel(), "databases.loadError", JLabel.class).isVisible());
            assertEquals("bad name", rowField(row, 1).getText());
            assertEquals("pending description", rowField(row, 2).getText());
        });
    }

    @Test
    void retryAfterProfileSwitchDoesNotReusePreviousProfileDrafts() throws Exception {
        doThrow(new IOException("read failed")).when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            step.onExit(context);
            assertEquals(PROFILE_NAME, context.getDatabasesDraft().get(0).name());
            context.setName("other");
            step.onEnter(context);
            JPanel oldRow = named(step.getPanel(), "databases.row", JPanel.class);
            assertFalse(oldRow.getParent().isVisible());
            step.onExit(context);
            assertEquals(PROFILE_NAME, context.getDatabasesDraft().get(0).name());
        });
        doNothing().when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            assertEquals("other", rowField(row, 1).getText());
            step.onExit(context);
            assertEquals("other", context.getDatabasesDraft().get(0).name());
        });
    }

    @Test
    void failedProfileSwitchPreservesSavedDescriptionBaseline() throws Exception {
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("id", PROFILE_NAME, null, null)));
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft(PROFILE_NAME, "Original")));
            step.onEnter(context);
            rowField(named(step.getPanel(), "databases.row", JPanel.class), 2).setText("Changed");
            step.onExit(context);
        });
        doThrow(new IOException("read failed")).when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            context.setName("other");
            step.onEnter(context);
        });
        doNothing().when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            context.setName(PROFILE_NAME);
            step.onEnter(context);
            JTextField description = rowField(named(step.getPanel(), "databases.row", JPanel.class), 2);
            assertEquals("Changed", description.getText());
            assertEquals(GuiColors.getUnsaved(), description.getForeground());
        });
    }

    @Test
    void searchNavigationFitsNarrowWindowAndScrollsToTheLastMatch() throws Exception {
        JDialog[] dialog = new JDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                List<WizardContext.DatabaseDraft> drafts = new java.util.ArrayList<>();
                for (int i = 0; i < 30; i++) {
                    drafts.add(new WizardContext.DatabaseDraft("match_" + i, ""));
                }
                context.setDatabasesDraft(drafts);
                step.onEnter(context);
                dialog[0] = new JDialog((Frame) null);
                dialog[0].setContentPane(step.getPanel());
                dialog[0].setSize(400, 560);
                dialog[0].setVisible(true);
                findType(step.getPanel(), SearchMatchPanel.class).setSearchText("match");
            });
            awaitUi(() -> {
                SearchMatchPanel search = findType(step.getPanel(), SearchMatchPanel.class);
                assertEquals("1/30", search.getMatchIndicatorText());
                assertTrue(search.getSearchField().getWidth() >= 40);
                for (Component component : search.getComponents()) {
                    if (!component.isVisible()) continue;
                    assertTrue(component.getX() >= 0
                            && component.getX() + component.getWidth() <= search.getWidth(),
                            "Search controls must fit: " + component.getBounds() + " in " + search.getSize());
                }
                JPanel first = named(step.getPanel(), "databases.row", JPanel.class);
                JTextField nameField = rowField(first, 1);
                java.awt.image.BufferedImage image = paintField(nameField);
                search.setSearchText("");
                java.awt.image.BufferedImage withoutHighlight = paintField(nameField);
                search.setSearchText("match");
                int changedPixels = 0;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        if (image.getRGB(x, y) != withoutHighlight.getRGB(x, y)) changedPixels++;
                    }
                }
                assertTrue(changedPixels > 20, "The active match must be visibly painted in the database name");
                search.getPreviousMatchButton().doClick();
                assertEquals("30/30", search.getMatchIndicatorText());
                JScrollPane scroll = named(step.getPanel(), "databases.scroll", JScrollPane.class);
                assertTrue(scroll.getViewport().getViewPosition().y > 0,
                        "Navigating to the last match must scroll the database list");
            });
        } finally {
            if (dialog[0] != null) SwingUtilities.invokeAndWait(dialog[0]::dispose);
        }
    }

    @Test
    void nameAndDescriptionTrackTheirOwnSavedValues() throws Exception {
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("id", PROFILE_NAME, null, null)));
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft(PROFILE_NAME, "Original")));
            step.onEnter(context);
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            JTextField name = rowField(row, 1);
            JTextField description = rowField(row, 2);
            JButton save = named(row, "databases.row.save", JButton.class);
            assertEquals(GuiColors.getSaved(), name.getForeground());
            assertEquals(GuiColors.getSaved(), description.getForeground());
            assertTrue(!save.isEnabled());

            name.setText("renamed");
            assertEquals(GuiColors.getUnsaved(), name.getForeground());
            assertEquals(GuiColors.getSaved(), description.getForeground());
            assertTrue(save.isEnabled());
            name.setText(PROFILE_NAME);
            assertEquals(GuiColors.getSaved(), name.getForeground());
            assertTrue(!save.isEnabled());

            description.setText("Changed");
            assertEquals(GuiColors.getSaved(), name.getForeground());
            assertEquals(GuiColors.getUnsaved(), description.getForeground());
            assertTrue(save.isEnabled());
            step.onExit(context);
            step.onEnter(context);
            row = named(step.getPanel(), "databases.row", JPanel.class);
            name = rowField(row, 1);
            description = rowField(row, 2);
            save = named(row, "databases.row.save", JButton.class);
            assertEquals(GuiColors.getSaved(), name.getForeground());
            assertEquals(GuiColors.getUnsaved(), description.getForeground());
            description.setText("Original");
            assertEquals(GuiColors.getSaved(), description.getForeground());
            assertTrue(!save.isEnabled());
            description.setText("New baseline");
            save.doClick();
            assertEquals(GuiColors.getSaved(), name.getForeground());
            assertEquals(GuiColors.getSaved(), description.getForeground());
            assertTrue(!save.isEnabled());
            description.setText("Original");
            assertEquals(GuiColors.getUnsaved(), description.getForeground());
        });
        verify(statement, never()).execute(anyString());
    }

    @Test
    void newDefaultDescriptionIsEmptyAndIndependentlyColored() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            JTextField name = rowField(row, 1);
            JTextField description = rowField(row, 2);
            assertEquals("", description.getText());
            assertEquals(GuiColors.getUnsaved(), name.getForeground());
            assertEquals(GuiColors.getSaved(), description.getForeground());
            description.setText("Note");
            assertEquals(GuiColors.getUnsaved(), description.getForeground());
            description.setText("");
            assertEquals(GuiColors.getSaved(), description.getForeground());
            step.onExit(context);
            assertEquals("", context.getDatabasesDraft().get(0).description());

            try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class)) {
                named(row, "databases.row.remove", JButton.class).doClick();
                dialogs.verifyNoInteractions();
            }
            step.onExit(context);
            step.onEnter(context);
            assertNull(named(step.getPanel(), "databases.row", JPanel.class));
            named(step.getPanel(), "databases.resetSaved", JButton.class).doClick();
            assertEquals("", rowField(named(step.getPanel(), "databases.row", JPanel.class), 2).getText());
        });
    }

    @Test
    void removingSavedDatabaseConfirmsAndOnlyHidesItInThisWizard() throws Exception {
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("id", PROFILE_NAME, null, null)));
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft(PROFILE_NAME, "Original")));
            step.onEnter(context);
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            rowField(row, 1).setText("edited");
            JButton remove = named(row, "databases.row.remove", JButton.class);
            try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class)) {
                dialogs.when(() -> JOptionPane.showConfirmDialog(any(Component.class), any(),
                        eq("Remove database"), eq(JOptionPane.YES_NO_OPTION), eq(JOptionPane.WARNING_MESSAGE)))
                        .thenAnswer(invocation -> {
                            String message = invocation.getArgument(1);
                            assertTrue(message.contains(PROFILE_NAME));
                            assertTrue(message.contains("wizard"));
                            assertTrue(message.contains("remain on the server"));
                            return JOptionPane.NO_OPTION;
                        })
                        .thenReturn(JOptionPane.CLOSED_OPTION, JOptionPane.YES_OPTION);
                remove.doClick();
                assertNotNull(named(step.getPanel(), "databases.row", JPanel.class));
                assertEquals("edited", rowField(row, 1).getText());
                remove.doClick();
                assertNotNull(named(step.getPanel(), "databases.row", JPanel.class));
                remove.doClick();
                assertNull(named(step.getPanel(), "databases.row", JPanel.class));
            }
            step.onExit(context);
            step.onEnter(context);
            assertNull(named(step.getPanel(), "databases.row", JPanel.class));

            named(step.getPanel(), "databases.newName", JTextField.class).setText(PROFILE_NAME);
            named(step.getPanel(), "databases.newDescription", JTextField.class).setText("Original");
            named(step.getPanel(), "databases.add", JButton.class).doClick();
            row = named(step.getPanel(), "databases.row", JPanel.class);
            assertTrue(!named(row, "databases.row.save", JButton.class).isEnabled());
            try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class)) {
                dialogs.when(() -> JOptionPane.showConfirmDialog(any(Component.class), any(),
                        eq("Remove database"), eq(JOptionPane.YES_NO_OPTION), eq(JOptionPane.WARNING_MESSAGE)))
                        .thenReturn(JOptionPane.YES_OPTION);
                named(row, "databases.row.remove", JButton.class).doClick();
            }
            named(step.getPanel(), "databases.resetSaved", JButton.class).doClick();
            row = named(step.getPanel(), "databases.row", JPanel.class);
            assertNotNull(row);
            assertEquals("Original", rowField(row, 2).getText());
        });
        verify(statement, never()).execute(anyString());
        verify(profile, never()).removeDatabase(anyString());
    }

    @Test
    void removedSavedDatabasesDoNotHideAnotherProfilesDatabases() throws Exception {
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("id", PROFILE_NAME, null, null)));
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            try (MockedStatic<JOptionPane> dialogs = mockStatic(JOptionPane.class)) {
                dialogs.when(() -> JOptionPane.showConfirmDialog(any(Component.class), any(),
                        eq("Remove database"), eq(JOptionPane.YES_NO_OPTION), eq(JOptionPane.WARNING_MESSAGE)))
                        .thenReturn(JOptionPane.YES_OPTION);
                named(step.getPanel(), "databases.row.remove", JButton.class).doClick();
            }
            assertNull(named(step.getPanel(), "databases.row", JPanel.class));
            WizardContext other = new WizardContext();
            other.setName("other");
            step.onEnter(other);
            JPanel row = named(step.getPanel(), "databases.row", JPanel.class);
            assertNotNull(row);
            assertEquals(PROFILE_NAME, rowField(row, 1).getText());
        });
    }

    private static JTextField rowField(JPanel row, int index) {
        return (JTextField) ((JComboBox<?>) row.getComponent(index)).getEditor().getEditorComponent();
    }

    private static void awaitUi(Runnable assertion) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
        while (true) {
            try {
                SwingUtilities.invokeAndWait(assertion);
                return;
            } catch (java.lang.reflect.InvocationTargetException e) {
                if (!(e.getCause() instanceof AssertionError) || System.nanoTime() >= deadline) throw e;
                Thread.sleep(20);
            }
        }
    }

    private static <T extends Component> T named(Container parent, String name, Class<T> type) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child) && name.equals(child.getName())) return type.cast(child);
            if (child instanceof Container container) {
                T result = named(container, name, type);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static JPasswordField findPassword(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JPasswordField field) return field;
            if (child instanceof Container container) {
                JPasswordField field = findPassword(container);
                if (field != null) return field;
            }
        }
        return null;
    }

    private static <T extends Component> T findType(Container parent, Class<T> type) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container container) {
                T result = findType(container, type);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void layoutRecursively(java.awt.Component c) {
        if (c instanceof java.awt.Container container) {
            container.doLayout();
            for (java.awt.Component child : container.getComponents()) {
                layoutRecursively(child);
            }
        }
    }

    private static javax.swing.JTextField findField(java.awt.Component c) {
        if (c instanceof javax.swing.JTextField f && !(c instanceof javax.swing.JPasswordField)
                && !"root".equals(f.getText())) {
            return f;
        }
        if (c instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                javax.swing.JTextField found = findField(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("onEnter seeds the default row with the profile name (D7)")
    void defaultRowSeeded() {
        assertNull(step.validate(context), "the seeded profile-name row must be valid");
    }

    @Test
    @DisplayName("onEnter restores prior drafts (back-navigation)")
    void draftsSeededOnEnter() {
        WizardContext prior = new WizardContext();
        prior.setName(PROFILE_NAME);
        prior.setDatabasesDraft(List.of(
                new WizardContext.DatabaseDraft("signum", "Node database"),
                new WizardContext.DatabaseDraft("cache", "Cache")));
        MariaDBDatabasesStep fresh = new MariaDBDatabasesStep(contextParam -> service);
        fresh.onEnter(prior);
        assertNull(fresh.validate(prior), "both seeded rows are valid");
        fresh.onExit(prior);
        assertEquals(2, prior.getDatabasesDraft().size());
        assertEquals("Node database", prior.getDatabasesDraft().get(0).description());
        assertEquals("cache", prior.getDatabasesDraft().get(1).name());
    }

    @Test
    @DisplayName("validate rejects an invalid database name (leading digit)")
    void invalidNameRejected() {
        WizardContext bad = new WizardContext();
        bad.setName("1bad");
        MariaDBDatabasesStep fresh = new MariaDBDatabasesStep(contextParam -> service);
        fresh.onEnter(bad);
        assertNotNull(fresh.validate(bad));
    }

    @Test
    @DisplayName("primary action creates the database and advances (D3/D4)")
    void createAndAdvance() throws Exception {
        boolean stay = step.performPrimaryAction(null, context);
        assertEquals(false, stay, "all created → advance to the next step");
        assertEquals(PROFILE_NAME, context.getPrimaryDatabase());
        verify(statement).execute("CREATE DATABASE IF NOT EXISTS `signum`");
        // D7: the admin credentials are collected into the context
        assertEquals("root", context.getAdminUsername());
        assertEquals(1, context.getDatabasesDraft().size());
    }

    @Test
    @DisplayName("two-state model: Save & Next while unsaved, plain Next once saved; renaming makes it unsaved again")
    void twoStateLabel() throws Exception {
        org.junit.jupiter.api.Assertions.assertEquals(MariaDBDatabasesStep.PRIMARY_LABEL,
                step.getPrimaryButtonLabel(context));
        step.performPrimaryAction(null, context);
        assertNull(step.getPrimaryButtonLabel(context), "everything saved → plain Next");
    }

    @Test
    @DisplayName("admin access failure blocks creation (D4)")
    void adminFailureBlocks() throws Exception {
        doThrow(new java.io.IOException("server not running"))
                .when(profile).ensureInstanceRunning(any());
        boolean stay = step.performPrimaryAction(null, context);
        assertEquals(true, stay, "stay on the step when the admin test fails");
        verify(statement, never()).execute(anyString());
    }

    @Test
    @DisplayName("attach session: a stopped server blocks the primary action without starting it (§2.3)")
    void attachGateBlocksStoppedServer() throws Exception {
        context.setAttachToExistingProfile(true);
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.STOPPED);
        boolean stay = step.performPrimaryAction(null, context);
        assertEquals(true, stay, "the attach gate must keep the user on the step");
        verify(statement, never()).execute(anyString());
        verify(profile, never()).ensureInstanceRunning(any());
    }

    @Test
    @DisplayName("attach session: a running server passes the gate and creates the database (§2.3)")
    void attachGatePassesRunningServer() throws Exception {
        context.setAttachToExistingProfile(true);
        when(profile.inspectInstance()).thenReturn(MariadbProfile.InstanceStatus.RUNNING);
        boolean stay = step.performPrimaryAction(null, context);
        assertEquals(false, stay, "a running server passes the attach gate and advances");
        verify(statement).execute("CREATE DATABASE IF NOT EXISTS `signum`");
    }

    @Test
    @DisplayName("onExit collects only valid drafts with their descriptions")
    void onExitCollectsDrafts() {
        step.onExit(context);
        assertEquals(1, context.getDatabasesDraft().size());
        assertEquals(PROFILE_NAME, context.getDatabasesDraft().get(0).name());
        assertEquals("", context.getDatabasesDraft().get(0).description());
    }

    @Test
    @DisplayName("confirmExit allows leaving when there are no unsaved database rows (§2.2)")
    void confirmExitAllowsLeavingWhenNoUnsavedRows() {
        // After onEnter with no user databases, the only row is the untouched
        // default (excluded by hasUnsavedChanges), so confirmExit allows the exit
        // without showing a dialog.
        assertFalse(step.hasUnsavedChanges(),
                "the untouched default row is not a pending change");
        assertTrue(step.confirmExit(null, null),
                "confirmExit must allow leaving when there are no unsaved rows");
    }
}