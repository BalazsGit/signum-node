package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProvisioningService;
import application.module.database.profile.PostgresProfile;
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
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Behavior tests for {@link PostgresUsersStep}: the two-state account model,
 * the seeded node account, the <b>Create users &amp; Next</b> primary action
 * against a mocked provisioning service, and the pending-change guard.
 */
@DisplayName("PostgresUsersStep")
class PostgresUsersStepTest {

    @Test
    void searchFiltersAccountsWithoutMatchingPasswords() throws Exception {
        context.setUsersDraft(List.of(new WizardContext.UserDraft("alice", "localhost", "private-password", List.of())));
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            application.utils.gui.SearchMatchPanel search =
                    find(step.getPanel(), application.utils.gui.SearchMatchPanel.class);
            javax.swing.JPanel row = findNamed(step.getPanel(), "users.row");
            search.getSearchField().setText("alice");
            assertTrue(row.isVisible());
            search.getSearchField().setText("private-password");
            assertFalse(row.isVisible());
            search.getSearchField().setText("");
            assertTrue(row.isVisible());
        });
    }

    private static <T extends java.awt.Component> T find(java.awt.Component component, Class<T> type) {
        if (type.isInstance(component)) return type.cast(component);
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                T found = find(child, type);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static javax.swing.JPanel findNamed(java.awt.Component component, String name) {
        if (component instanceof javax.swing.JPanel panel && name.equals(panel.getName())) return panel;
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                javax.swing.JPanel found = findNamed(child, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static final String PROFILE_NAME = "postgresql";

    private PostgresProvisioningService service;
    private PostgresUsersStep step;
    private WizardContext context;

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @BeforeEach
    void setUp() {
        service = mock(PostgresProvisioningService.class);
        when(service.provisionUser(anyString(), anyString(), anyString(), anyMap(), any()))
                .thenReturn(new ProvisioningResult(PROFILE_NAME, Status.CREATED, null));
        step = new PostgresUsersStep(ctx -> service);
        context = new WizardContext();
        context.setName(PROFILE_NAME);
    }

    @Test
    @DisplayName("onEnter seeds the node account (the profile name) as a pending row")
    void onEnterSeedsTheNodeAccount() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        assertEquals(List.of(PROFILE_NAME), step.getUserNames(), "the seeded row is the profile name");
        assertTrue(step.hasUnsavedChanges(), "the freshly seeded row is pending");
    }

    @Test
    @DisplayName("the seeded account carries the profile name and passes validation")
    void theSeededAccountIsValid() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        assertEquals(PROFILE_NAME, step.getUserNames().get(0));
        assertNull(step.validate(context), "a valid node account row passes validation");
    }

    @Test
    @DisplayName("Create users & Next provisions the seeded account and advances (returns false)")
    void createUsersAndNextProvisionsAndAdvances() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        boolean stayed = step.performPrimaryAction(null, context);
        assertFalse(stayed, "a successful provisioning advances (performPrimaryAction returns false)");
        verify(service).provisionUser(eq(PROFILE_NAME), eq("localhost"), eq(""), anyMap(), any());
        assertFalse(step.hasUnsavedChanges(), "the row is created after a successful save");
        assertEquals(PROFILE_NAME, context.getPrimaryUser(), "the first account is the primary user");
    }

    @Test
    @DisplayName("a failed provisioning keeps the user on the step (returns true) and keeps the row pending")
    void aFailedProvisioningKeepsTheUserHere() throws Exception {
        when(service.provisionUser(anyString(), anyString(), anyString(), anyMap(), any()))
                .thenReturn(new ProvisioningResult(PROFILE_NAME, Status.FAILED, "denied"));
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        boolean stayed = step.performPrimaryAction(null, context);
        assertTrue(stayed, "a failed provisioning keeps the user on the step");
        assertTrue(step.hasUnsavedChanges(), "the row remains pending after a failure");
        javax.swing.JLabel status = (javax.swing.JLabel) namedComponent(step.getPanel(), "users.row.status");
        assertEquals("denied", status.getToolTipText());
    }

    @Test
    @DisplayName("confirmExit allows leaving once the accounts are created (no dialog)")
    void confirmExitAllowsLeavingAfterSave() throws Exception {
        SwingUtilities.invokeAndWait(() -> step.onEnter(context));
        step.performPrimaryAction(null, context);
        assertTrue(step.confirmExit(null, context), "no pending rows after a save, so the step may leave");
    }

    @Test
    void returningToTheStepKeepsCreatedUsersCreated() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            step.performPrimaryAction(null, context);
            step.onExit(context);
            step.onEnter(context);
            assertFalse(step.hasUnsavedChanges());
            assertEquals(List.of(PROFILE_NAME), step.getUserNames());
        });
    }

    @Test
    void selectedDatabaseIsUsedForProvisioningAndSummaryGrants() throws Exception {
        context.setPrimaryDatabase("app_data");
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            assertFalse(step.performPrimaryAction(null, context));
            step.onExit(context);
            assertEquals("app_data", context.getUsersDraft().get(0).grants().get(0).database());
        });
        verify(service).provisionUser(eq(PROFILE_NAME), eq("localhost"), eq(""),
                eq(java.util.Map.of("app_data", "ALL")), any());
    }

    @Test
    void changingCreatedUsersPasswordRequiresSavingAgain() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            assertFalse(step.performPrimaryAction(null, context));
            assertFalse(findGrant(step.getPanel(), PROFILE_NAME).isEnabled());
            step.setSelectedPassword("new-password");
            assertTrue(step.hasUnsavedChanges());
            step.setSelectedPassword("");
            assertFalse(step.hasUnsavedChanges());
        });
    }

    @Test
    void discardingAnEditedSavedUserRestoresItsPasswordAndKeepsTheRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            assertFalse(step.performPrimaryAction(null, context));
            step.setSelectedPassword("changed");
            step.discardUnsavedUsers();
            step.onExit(context);
            assertEquals("", context.getUsersDraft().get(0).password());
            assertEquals(List.of(PROFILE_NAME), step.getUserNames());
            assertFalse(step.hasUnsavedChanges());
        });
    }

    @Test
    void userAndPermissionListsFitInTheWizardContentArea() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            javax.swing.JComponent panel = step.getPanel();
            panel.setSize(740, 460);
            layoutTree(panel);
            java.awt.Component users = namedComponent(panel, "users.scroll");
            java.awt.Component grants = namedComponent(panel, "users.grants.scroll");
            java.awt.Rectangle usersBounds = javax.swing.SwingUtilities.convertRectangle(
                    users.getParent(), users.getBounds(), panel);
            java.awt.Rectangle grantsBounds = javax.swing.SwingUtilities.convertRectangle(
                    grants.getParent(), grants.getBounds(), panel);
            assertTrue(usersBounds.height >= 40);
            assertTrue(grantsBounds.height >= 40);
            assertTrue(usersBounds.y + usersBounds.height <= grantsBounds.y);
            assertTrue(grantsBounds.y + grantsBounds.height <= panel.getHeight());
        });
    }

    private static void layoutTree(java.awt.Container container) {
        container.invalidate();
        container.doLayout();
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof java.awt.Container nested) layoutTree(nested);
        }
    }

    @Test
    void attachProtectsConnectionOnlyAccountsAndUsesManagedDatabaseForNewGrants() throws Exception {
        PostgresProfile profile = mock(PostgresProfile.class);
        PostgresProfile.UserInfo local = new PostgresProfile.UserInfo("u1", "local", "current", "localhost");
        local.grants.add(new PostgresProfile.UserGrant("a", "CONNECT"));
        local.grants.add(new PostgresProfile.UserGrant("b", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(local));
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new PostgresProfile.DatabaseInfo("a", "first", "", ""),
                new PostgresProfile.DatabaseInfo("b", "second", "", "")));
        when(service.getProfile()).thenReturn(profile);
        java.util.concurrent.atomic.AtomicInteger loads = new java.util.concurrent.atomic.AtomicInteger();
        step = new PostgresUsersStep(ctx -> {
            loads.incrementAndGet();
            return service;
        });
        context.setAttachToExistingProfile(true);
        context.setPrimaryDatabase("remote");
        context.setUsersDraft(List.of(
                new WizardContext.UserDraft("local", "localhost", "outdated", List.of()),
                new WizardContext.UserDraft("remote", "other-host", "secret", List.of())));
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            java.util.List<javax.swing.JPanel> rows = new java.util.ArrayList<>();
            collectRows(step.getPanel(), rows);
            assertEquals(2, rows.size());
            assertTrue(namedComponent(rows.get(0), "users.row.password").isEnabled());
            assertFalse(namedComponent(rows.get(1), "users.row.password").isEnabled());
            assertEquals("CONNECT", findGrant(step.getPanel(), "first").getSelectedItem());
            assertEquals("ALL PRIVILEGES", findGrant(step.getPanel(), "second").getSelectedItem());
            assertFalse(findGrant(step.getPanel(), "first").isEnabled());
            assertFalse(step.hasUnsavedChanges());
            step.setSelectedPassword("changed");
            assertFalse(step.performPrimaryAction(null, context));
            step.onEnter(context);
            assertEquals(1, loads.get(), "the displayed metadata snapshot must also guard saves");
        });
        verify(service).provisionUser(eq("local"), eq("localhost"), eq("changed"), eq(java.util.Map.of()), any());
    }

    @Test
    void newUserCanReceiveDifferentGrantsOnSeveralDatabases() throws Exception {
        context.setPrimaryDatabase("first");
        context.setDatabasesDraft(List.of(
                new WizardContext.DatabaseDraft("first", ""),
                new WizardContext.DatabaseDraft("second", "")));
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            assertEquals("ALL PRIVILEGES", findGrant(step.getPanel(), "first").getSelectedItem());
            assertEquals("No direct grant", findGrant(step.getPanel(), "second").getSelectedItem());
            findGrant(step.getPanel(), "second").setSelectedItem("CONNECT");
            assertFalse(step.performPrimaryAction(null, context));
            step.onExit(context);
            assertEquals(List.of(
                    new WizardContext.GrantDraft("first", "ALL"),
                    new WizardContext.GrantDraft("second", "CONNECT")),
                    context.getUsersDraft().get(0).grants());
        });
        verify(service).provisionUser(eq(PROFILE_NAME), eq("localhost"), eq(""),
                eq(java.util.Map.of("first", "ALL", "second", "CONNECT")), any());
    }

    @Test
    void anExplicitEmptyGrantDraftDoesNotAcquireDefaultPrivileges() throws Exception {
        context.setUsersDraft(List.of(new WizardContext.UserDraft("alice", "localhost", "", List.of())));
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            assertEquals("No direct grant", findGrant(step.getPanel(), PROFILE_NAME).getSelectedItem());
            assertFalse(step.performPrimaryAction(null, context));
        });
        verify(service).provisionUser(eq("alice"), eq("localhost"), eq(""), eq(java.util.Map.of()), any());
    }

    @Test
    void attachedNewUserCanReceiveGrantsOnSeveralManagedDatabases() throws Exception {
        PostgresProfile profile = mock(PostgresProfile.class);
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new PostgresProfile.DatabaseInfo("a", "first", "", ""),
                new PostgresProfile.DatabaseInfo("b", "second", "", "")));
        when(profile.getCreatedUsers()).thenReturn(List.of());
        when(service.getProfile()).thenReturn(profile);
        context.setAttachToExistingProfile(true);
        context.setPrimaryDatabase("remote");
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            ((javax.swing.JTextField) namedComponent(step.getPanel(), "users.newName")).setText("newrole");
            ((javax.swing.JButton) namedComponent(step.getPanel(), "users.add")).doClick();
            findGrant(step.getPanel(), "second").setSelectedItem("CONNECT");
            assertFalse(step.performPrimaryAction(null, context));
        });
        verify(service).provisionUser(eq("newrole"), eq("localhost"), eq(""),
                eq(java.util.Map.of("first", "ALL", "second", "CONNECT")), any());
    }

    @Test
    void managedUserLoadsLiveGrantsCanDiscardAndSaveWithoutChangingPassword() throws Exception {
        PostgresProfile profile = mock(PostgresProfile.class);
        PostgresProfile.UserInfo local = new PostgresProfile.UserInfo("u1", "local", "current", "localhost");
        local.grants.add(new PostgresProfile.UserGrant("a", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(local));
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new PostgresProfile.DatabaseInfo("a", "first", "", ""),
                new PostgresProfile.DatabaseInfo("b", "second", "", "")));
        when(service.getProfile()).thenReturn(profile);
        var snapshot = new PostgresProvisioningService.GrantSnapshot("local", "u1", List.of(
                new PostgresProvisioningService.DatabaseGrantState("a", "first", 10, 1, 2,
                        java.util.Set.of(new PostgresProvisioningService.DirectGrant(1, "CONNECT", false))),
                new PostgresProvisioningService.DatabaseGrantState("b", "second", 11, 1, 2,
                        java.util.Set.of(new PostgresProvisioningService.DirectGrant(3, "CONNECT", false)))));
        when(service.loadDirectGrants("local")).thenReturn(snapshot);
        when(service.updateDirectGrants(eq(snapshot), anyMap()))
                .thenReturn(new ProvisioningResult("local", Status.EXISTED, null, false));
        context.setAttachToExistingProfile(true);
        context.setUsersDraft(List.of(new WizardContext.UserDraft("local", "localhost", "", List.of())));

        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            assertFalse(findGrant(step.getPanel(), "first").isEnabled());
            ((javax.swing.JButton) namedComponent(step.getPanel(), "users.grants.load")).doClick();
        });
        awaitEditableGrant("first");
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("CONNECT", findGrant(step.getPanel(), "first").getSelectedItem());
            assertFalse(findGrant(step.getPanel(), "second").isEnabled());
            javax.swing.JPanel status = (javax.swing.JPanel) namedComponent(step.getPanel(), "users.grants.status");
            assertEquals("Server and profile permissions differ.", find(status, javax.swing.JLabel.class).getText());
            step.getPanel().setSize(360, 460);
            layoutTree(step.getPanel());
            layoutTree(step.getPanel());
            javax.swing.JScrollPane scroll = (javax.swing.JScrollPane) namedComponent(step.getPanel(),
                    "users.grants.scroll");
            assertTrue(status.getWidth() > 0 && status.getWidth() <= scroll.getViewport().getWidth(),
                    () -> "status width " + status.getWidth() + ", viewport " + scroll.getViewport().getWidth());
            assertTrue(status.getHeight() >= status.getPreferredSize().height,
                    () -> "status height " + status.getHeight() + ", preferred " + status.getPreferredSize().height);
            for (java.awt.Component line : status.getComponents()) {
                assertTrue(line.getWidth() >= line.getPreferredSize().width,
                        () -> "status text is clipped: " + ((javax.swing.JLabel) line).getText());
            }
            findGrant(step.getPanel(), "first").setSelectedItem("CREATE");
            assertTrue(step.hasUnsavedChanges());
            step.discardUnsavedUsers();
            assertFalse(step.hasUnsavedChanges());
            assertEquals("CONNECT", findGrant(step.getPanel(), "first").getSelectedItem());
            findGrant(step.getPanel(), "first").setSelectedItem("CREATE");
            assertFalse(step.performPrimaryAction(null, context));
            assertFalse(findGrant(step.getPanel(), "first").isEnabled());
        });
        verify(service).updateDirectGrants(snapshot, java.util.Map.of("first", "CREATE"));
        verify(service, never()).provisionUser(anyString(), anyString(), anyString(), anyMap(), any());
    }

    private void awaitEditableGrant(String database) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            java.util.concurrent.atomic.AtomicBoolean editable = new java.util.concurrent.atomic.AtomicBoolean();
            SwingUtilities.invokeAndWait(() -> editable.set(findGrant(step.getPanel(), database).isEnabled()));
            if (editable.get()) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Live permissions did not finish loading.");
    }

    @Test
    void selectingUsersKeepsTheirGrantChoicesSeparate() throws Exception {
        context.setPrimaryDatabase("first");
        context.setDatabasesDraft(List.of(
                new WizardContext.DatabaseDraft("first", ""),
                new WizardContext.DatabaseDraft("second", "")));
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            findGrant(step.getPanel(), "second").setSelectedItem("TEMPORARY");
            ((javax.swing.JTextField) namedComponent(step.getPanel(), "users.newName")).setText("other");
            ((javax.swing.JButton) namedComponent(step.getPanel(), "users.add")).doClick();
            findGrant(step.getPanel(), "first").setSelectedItem("No direct grant");
            findGrant(step.getPanel(), "second").setSelectedItem("CONNECT, CREATE");
            java.util.List<javax.swing.JPanel> rows = new java.util.ArrayList<>();
            collectRows(step.getPanel(), rows);
            ((javax.swing.JButton) namedComponent(rows.get(0), "users.row.account")).doClick();
            assertEquals("ALL PRIVILEGES", findGrant(step.getPanel(), "first").getSelectedItem());
            assertEquals("TEMPORARY", findGrant(step.getPanel(), "second").getSelectedItem());
            assertFalse(step.performPrimaryAction(null, context));
        });
        verify(service).provisionUser(eq(PROFILE_NAME), eq("localhost"), eq(""),
                eq(java.util.Map.of("first", "ALL", "second", "TEMPORARY")), any());
        verify(service).provisionUser(eq("other"), eq("localhost"), eq(""),
                eq(java.util.Map.of("second", "CONNECT, CREATE")), any());
    }

    @Test
    void userNamesDifferingOnlyInCaseRemainDistinct() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            ((javax.swing.JTextField) namedComponent(step.getPanel(), "users.newName")).setText("Postgresql");
            ((javax.swing.JButton) namedComponent(step.getPanel(), "users.add")).doClick();
            assertEquals(List.of("postgresql", "Postgresql"), step.getUserNames());
        });
    }

    private static java.awt.Component namedComponent(java.awt.Component component, String name) {
        if (name.equals(component.getName())) return component;
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                java.awt.Component found = namedComponent(child, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void collectRows(java.awt.Component component, java.util.List<javax.swing.JPanel> rows) {
        if (component instanceof javax.swing.JPanel panel && "users.row".equals(panel.getName())) {
            rows.add(panel);
            return;
        }
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) collectRows(child, rows);
        }
    }

    private static javax.swing.JComboBox<?> findGrant(java.awt.Component component, String database) {
        if (component instanceof javax.swing.JComboBox<?> combo
                && database.equals(combo.getClientProperty("postgresql.grantScope"))) return combo;
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                javax.swing.JComboBox<?> found = findGrant(child, database);
                if (found != null) return found;
            }
        }
        return null;
    }
}