package application.module.node.gui.wizard.steps;

import application.module.node.gui.wizard.WizardContext;
import application.module.database.profile.MariadbProfile;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.awt.Component;
import java.awt.Container;
import java.awt.Color;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

/**
 * Tests the summary step of the MariaDB profile wizard (D6): it renders the
 * final context (name, databases, users with masked passwords + grants, the
 * composed node connection) and composes the node connection into the shared
 * context so {@code createProfile} persists it.
 */
class MariaDBSummaryStepTest {

    @BeforeAll
    static void registerIconFont() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    private static WizardContext completeContext() {
        WizardContext ctx = new WizardContext();
        ctx.setName("mariadb");
        ctx.setDatabasesDraft(List.of(
                new WizardContext.DatabaseDraft("signum", "Node database"),
                new WizardContext.DatabaseDraft("audit", "Audit logs")));
        ctx.setUsersDraft(List.of(
                new WizardContext.UserDraft("node_signum", "localhost", "secret123",
                        List.of(new WizardContext.GrantDraft("signum", "ALL"),
                                new WizardContext.GrantDraft("audit", "SELECT"))),
                new WizardContext.UserDraft("reader", "%", "",
                        List.of(new WizardContext.GrantDraft("audit", "SELECT")))));
        return ctx;
    }

    @Test
    @DisplayName("renders the profile, databases, users and node connection (D6)")
    void rendersFullSummary() {
        String rendered = MariaDBSummaryStep.render(completeContext());
        assertTrue(rendered.contains("Profile name : mariadb"), rendered);
        assertTrue(rendered.contains("Engine       : MariaDB (fixed)"), rendered);
        assertTrue(rendered.contains("signum   [node database]"), "the first database is the node database: " + rendered);
        assertTrue(rendered.contains("  audit"), "the second database is listed: " + rendered);
        assertTrue(rendered.contains("node_signum@localhost"), rendered);
        assertTrue(rendered.contains("reader@"), rendered);
        assertTrue(rendered.contains("signum : ALL"), "the grant is listed: " + rendered);
        assertTrue(rendered.contains("audit : SELECT"), rendered);
        assertTrue(rendered.contains("jdbc:mariadb://localhost:3306/signum"), rendered);
    }

    @Test
    @DisplayName("masks the password: bullets for a set one, a note for an empty one (D6)")
    void masksPasswords() {
        String rendered = MariaDBSummaryStep.render(completeContext());
        assertTrue(!rendered.contains("secret123"), "the real password must never be rendered: " + rendered);
        assertTrue(rendered.contains("password: ••••••••"), "a set password is masked: " + rendered);
        assertTrue(rendered.contains("(no password)"), "an empty password is noted: " + rendered);
    }

    @Test
    @DisplayName("an empty context renders the placeholder lines and validates with a clear error")
    void emptyContextShowsPlaceholders() {
        WizardContext ctx = new WizardContext();
        ctx.setName("mariadb");
        String rendered = MariaDBSummaryStep.render(ctx);
        assertTrue(rendered.contains("Databases (0)"), rendered);
        assertTrue(rendered.contains("Users (0)"), rendered);
        assertTrue(rendered.contains("<node database>"), "the node URL keeps a placeholder: " + rendered);

        MariaDBSummaryStep step = new MariaDBSummaryStep();
        assertNotNull(step.validate(ctx), "a context without users must be rejected");
    }

    @Test
    @DisplayName("validate: missing name, databases, or users are each rejected with a distinct message")
    void validateRejectsEachMissingPart() {
        MariaDBSummaryStep step = new MariaDBSummaryStep();

        WizardContext noName = completeContext();
        noName.setName("");
        assertEquals("Profile name is missing.", step.validate(noName));

        WizardContext noDatabases = completeContext();
        noDatabases.setDatabasesDraft(List.of());
        assertEquals("Add at least one database (the node database).", step.validate(noDatabases));

        WizardContext noUsers = completeContext();
        noUsers.setUsersDraft(List.of());
        assertEquals("Add at least one user (the node account).", step.validate(noUsers));
    }

    @Test
    @DisplayName("onExit composes the node connection from the chosen database + user (D6)")
    void onExitComposesNodeConnection() {
        MariaDBSummaryStep step = new MariaDBSummaryStep();
        WizardContext ctx = completeContext();
        step.onEnter(ctx);
        step.onExit(ctx);
        assertEquals("jdbc:mariadb://localhost:3306/signum", ctx.getDbJdbcUrl());
        assertEquals("node_signum", ctx.getDbUser());
        assertEquals("secret123", ctx.getDbPassword());
        assertEquals("signum", ctx.getPrimaryDatabase());
        assertEquals("node_signum", ctx.getPrimaryUser());
    }

    @Test
    @DisplayName("onExit with no databases leaves the connection untouched")
    void onExitWithoutDatabasesKeepsContext() {
        MariaDBSummaryStep step = new MariaDBSummaryStep();
        WizardContext ctx = new WizardContext();
        ctx.setName("mariadb");
        ctx.setDbJdbcUrl("existing-url");
        step.onExit(ctx);
        assertEquals("existing-url", ctx.getDbJdbcUrl(), "the connection must not be clobbered");
    }

    @Test
    void sameUsernameDifferentHostsKeepSelectedPasswordAndGlobalGrant() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WizardContext ctx = completeContext();
            ctx.setUsersDraft(List.of(
                    new WizardContext.UserDraft("node", "localhost", "local", List.of(
                            new WizardContext.GrantDraft("signum", "SELECT"))),
                    new WizardContext.UserDraft("node", "%", "remote", List.of(
                            new WizardContext.GrantDraft("*", "SELECT")))));
            ctx.setPrimaryUser("node");
            ctx.setPrimaryUserHost("%");
            ctx.setPrimaryDatabase("audit");
            MariaDBSummaryStep step = new MariaDBSummaryStep();
            step.onEnter(ctx);
            step.onExit(ctx);
            assertEquals("audit", ctx.getPrimaryDatabase());
            assertEquals("node", ctx.getDbUser());
            assertEquals("%", ctx.getPrimaryUserHost());
            assertEquals("remote", ctx.getDbPassword());
        });
    }

    @Test
    void noGrantHasNoFallbackConnection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            WizardContext ctx = completeContext();
            ctx.setUsersDraft(List.of(new WizardContext.UserDraft("node", "localhost", "pw", List.of())));
            ctx.setDbJdbcUrl("unchanged");
            MariaDBSummaryStep step = new MariaDBSummaryStep();
            step.onEnter(ctx);
            assertTrue(MariaDBSummaryStep.usersWithGrantOn(ctx, "signum").isEmpty());
            assertNotNull(step.validate(ctx));
            step.onExit(ctx);
            assertEquals("unchanged", ctx.getDbJdbcUrl());
            ctx.setUsersDraft(List.of(new WizardContext.UserDraft("node", "localhost", "pw",
                    List.of(new WizardContext.GrantDraft("*", "USAGE")))));
            step.onEnter(ctx);
            assertTrue(MariaDBSummaryStep.usersWithGrantOn(ctx, "signum").isEmpty());
            assertNotNull(step.validate(ctx));
        });
    }

    @Test
    void connectionSelectorsRespectSelectedColorFlagAndPreserveSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            boolean previous = ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR;
            try (MockedStatic<MariadbProfile> profiles = mockStatic(MariadbProfile.class)) {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                WizardContext ctx = completeContext();
                ctx.setName("isolated-color-test");
                MariaDBSummaryStep step = new MariaDBSummaryStep();
                step.onEnter(ctx);
                JComboBox<?> database = named(step.getPanel(), "summary.database", JComboBox.class);
                JComboBox<?> user = named(step.getPanel(), "summary.user", JComboBox.class);
                database.setSelectedItem("audit");
                user.setSelectedItem("reader@%");
                String tooltip = user.getToolTipText();
                assertEquals(GuiColors.getSelected(), database.getForeground());
                assertEquals(GuiColors.getSelected(), user.getForeground());
                assertEquals(GuiColors.getSelected(), popupColor(database, database.getSelectedIndex(), false));
                assertEquals(GuiColors.getSelected(), popupColor(user, user.getSelectedIndex(), false));
                assertEquals(new JList<>().getSelectionForeground(), popupColor(database, 0, true));

                database.updateUI();
                assertEquals(GuiColors.getSelected(), database.getForeground());
                assertEquals(GuiColors.getSelected(), popupColor(database, database.getSelectedIndex(), false));
                database.setSelectedIndex(-1);
                assertEquals(UIManager.getColor("ComboBox.foreground"), database.getForeground());
                assertEquals(UIManager.getColor("ComboBox.foreground"), user.getForeground());
                database.setSelectedItem("audit");
                user.setSelectedItem("reader@%");
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = false;
                step.onEnter(ctx);
                assertEquals("audit", database.getSelectedItem());
                assertEquals("reader@%", user.getSelectedItem());
                assertEquals(UIManager.getColor("ComboBox.foreground"), database.getForeground());
                assertEquals(UIManager.getColor("List.foreground"),
                        popupColor(database, database.getSelectedIndex(), false));
                assertEquals(tooltip, user.getToolTipText());

                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                user.setEnabled(false);
                assertEquals(UIManager.getColor("ComboBox.foreground"), user.getForeground());
                assertEquals(UIManager.getColor("List.foreground"),
                        popupColor(user, user.getSelectedIndex(), false));
                user.setEnabled(true);
                assertEquals(GuiColors.getSelected(), user.getForeground());
                user.setEditable(true);
                assertEquals(UIManager.getColor("ComboBox.foreground"), user.getForeground());
                assertEquals(UIManager.getColor("List.foreground"),
                        popupColor(user, user.getSelectedIndex(), false));
                user.setEditable(false);
                assertEquals(GuiColors.getSelected(), user.getForeground());
            } finally {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = previous;
            }
        });
    }

    private static <T> Color popupColor(JComboBox<T> combo, int index, boolean highlighted) {
        return combo.getRenderer().getListCellRendererComponent(
                new JList<>(), combo.getItemAt(index), index, highlighted, false).getForeground();
    }

    @Test
    void connectionTestUsesSelectedCredentialsAndDoesNotWrite() throws Exception {
        Connection connection = mock(Connection.class);
        when(connection.isValid(5)).thenReturn(true);
        CountDownLatch closed = new CountDownLatch(1);
        doAnswer(invocation -> { closed.countDown(); return null; }).when(connection).close();
        AtomicReference<String> request = new AtomicReference<>();
        MariaDBSummaryStep step = new MariaDBSummaryStep((url, user, password) -> {
            request.set(url + "|" + user + "|" + password);
            return connection;
        });
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(completeContext());
            named(step.getPanel(), "summary.testConnection", JButton.class).doClick();
        });
        assertTrue(closed.await(5, TimeUnit.SECONDS));
        awaitStatus(step, "Connected to the selected database");
        assertEquals("jdbc:mariadb://localhost:3306/signum?connectTimeout=2500&socketTimeout=5000|node_signum|secret123",
                request.get());
        verify(connection).isValid(5);
        verify(connection).close();
        verifyNoMoreInteractions(connection);
    }

    @Test
    void connectionFailureDoesNotExposePasswordAndSelectionClearsResult() throws Exception {
        MariaDBSummaryStep step = new MariaDBSummaryStep((url, user, password) -> {
            throw new SQLException("password=" + password);
        });
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(completeContext());
            named(step.getPanel(), "summary.testConnection", JButton.class).doClick();
        });
        awaitStatus(step, "Database login failed");
        SwingUtilities.invokeAndWait(() -> {
            JTextArea status = named(step.getPanel(), "summary.testStatus", JTextArea.class);
            assertFalse(status.getText().contains("secret123"));
            named(step.getPanel(), "summary.database", JComboBox.class).setSelectedItem("audit");
            assertTrue(status.getText().contains("not checked"));
            JTextArea summary = findSummary(step.getPanel());
            assertTrue(summary.getText().contains("audit   [node database]"));
            assertTrue(summary.getText().contains("localhost:3306/audit"));
        });
    }

    @Test
    void connectionTestUsesTheNewlySelectedDatabaseAndAccount() throws Exception {
        CountDownLatch called = new CountDownLatch(1);
        AtomicReference<String> request = new AtomicReference<>();
        MariaDBSummaryStep step = new MariaDBSummaryStep((url, user, password) -> {
            request.set(url + "|" + user + "|" + password);
            called.countDown();
            throw new SQLException("test rejection");
        });
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(completeContext());
            named(step.getPanel(), "summary.database", JComboBox.class).setSelectedItem("audit");
            named(step.getPanel(), "summary.user", JComboBox.class).setSelectedItem("reader@%");
            named(step.getPanel(), "summary.testConnection", JButton.class).doClick();
        });
        assertTrue(called.await(5, TimeUnit.SECONDS));
        assertEquals("jdbc:mariadb://localhost:3306/audit?connectTimeout=2500&socketTimeout=5000|reader|",
                request.get());
        awaitStatus(step, "Database login failed");
    }

    @Test
    void unexpectedConnectionFailureIsReportedWithoutDisablingRetry() throws Exception {
        MariaDBSummaryStep step = new MariaDBSummaryStep((url, user, password) -> {
            throw new IllegalStateException(password);
        });
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(completeContext());
            named(step.getPanel(), "summary.testConnection", JButton.class).doClick();
        });
        awaitStatus(step, "failed unexpectedly");
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(named(step.getPanel(), "summary.testConnection", JButton.class).isEnabled());
            assertFalse(named(step.getPanel(), "summary.testStatus", JTextArea.class).getText().contains("secret123"));
        });
    }

    @Test
    void passwordIconRevealsAndMasksSummary() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MariaDBSummaryStep step = new MariaDBSummaryStep();
            step.onEnter(completeContext());
            JButton toggle = named(step.getPanel(), "summary.togglePasswords", JButton.class);
            assertNotNull(toggle.getIcon());
            toggle.setSize(32, 32);
            BufferedImage before = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
            BufferedImage after = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
            var beforeGraphics = before.createGraphics();
            toggle.paint(beforeGraphics);
            beforeGraphics.dispose();
            toggle.dispatchEvent(new MouseEvent(toggle, MouseEvent.MOUSE_ENTERED,
                    System.currentTimeMillis(), 0, 10, 10, 0, false));
            var afterGraphics = after.createGraphics();
            toggle.paint(afterGraphics);
            afterGraphics.dispose();
            assertArrayEquals(before.getRGB(0, 0, 32, 32, null, 0, 32),
                    after.getRGB(0, 0, 32, 32, null, 0, 32));
            assertFalse(findSummary(step.getPanel()).getText().contains("secret123"));
            toggle.doClick();
            assertTrue(findSummary(step.getPanel()).getText().contains("secret123"));
            toggle.doClick();
            assertFalse(findSummary(step.getPanel()).getText().contains("secret123"));
        });
    }

    @Test
    void changingSelectionDiscardsInFlightResultAndSurvivesReentry() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        Connection connection = mock(Connection.class);
        when(connection.isValid(5)).thenReturn(true);
        doAnswer(invocation -> { finished.countDown(); return null; }).when(connection).close();
        MariaDBSummaryStep step = new MariaDBSummaryStep((url, user, password) -> {
            started.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new SQLException("Timed out");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted", ex);
            }
            return connection;
        });
        WizardContext context = completeContext();
        try {
            SwingUtilities.invokeAndWait(() -> {
                step.onEnter(context);
                named(step.getPanel(), "summary.testConnection", JButton.class).doClick();
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                named(step.getPanel(), "summary.database", JComboBox.class).setSelectedItem("audit");
                step.onEnter(context);
            });
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("audit", named(step.getPanel(), "summary.database", JComboBox.class).getSelectedItem());
                assertTrue(named(step.getPanel(), "summary.testStatus", JTextArea.class)
                        .getText().contains("not checked"));
            });
        } finally {
            release.countDown();
        }
    }

    private static void awaitStatus(MariaDBSummaryStep step, String text) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            AtomicReference<String> status = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> status.set(
                    named(step.getPanel(), "summary.testStatus", JTextArea.class).getText()));
            if (status.get().contains(text)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for status: " + text);
    }

    private static JTextArea findSummary(Container parent) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JTextArea area && area.getFont().getFamily().equals(java.awt.Font.MONOSPACED)) {
                return area;
            }
            if (component instanceof Container child) {
                JTextArea found = findSummary(child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static <T extends Component> T named(Container parent, String name, Class<T> type) {
        for (Component component : parent.getComponents()) {
            if (name.equals(component.getName()) && type.isInstance(component)) return type.cast(component);
            if (component instanceof Container child) {
                T found = named(child, name, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test
    @DisplayName("the step identity matches the wizard chain slot")
    void stepIdentity() {
        MariaDBSummaryStep step = new MariaDBSummaryStep();
        assertEquals("mariadb-summary", step.getId());
        assertEquals("Summary", step.getTitle());
        assertNotNull(step.getPanel());
    }
}