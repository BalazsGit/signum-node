package application.module.node.gui.wizard.steps;

import application.module.database.profile.MariadbProfile;
import application.module.database.profile.MariaDbConnectionReferences;
import application.module.database.profile.MariadbProvisioningService;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.profile.MariaDbUserReferences;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchPanel;
import application.utils.gui.HelpDialog;
import application.utils.gui.GuiColors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.JOptionPane;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Behavior tests for {@link MariaDBUsersStep}: the default node account,
 * adding / duplicate-rejecting users, the generated password charset,
 * the preset → token mapping (D4), provisioning with per-user states and
 * partial failure (D5), and the primary-connection recording.
 */
@DisplayName("MariaDBUsersStep")
class MariaDBUsersStepTest {

    private static final String PROFILE_NAME = "signum";

    @BeforeAll
    static void registerIcons() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    private MariadbProfile profile;
    private MariadbProvisioningService service;
    private MariaDBUsersStep step;
    private WizardContext context;

    @BeforeEach
    void setUp() throws Exception {
        profile = mock(MariadbProfile.class);
        when(profile.getProfileName()).thenReturn(PROFILE_NAME);
        service = mock(MariadbProvisioningService.class);
        when(service.getProfile()).thenReturn(profile);
        when(service.flushPrivileges(any())).thenReturn(true);
        when(service.inspectDefiners(anyString(), anyString(), any())).thenReturn(
                new MariadbProvisioningService.DefinerInspection(List.of(), List.of()));
        when(service.deleteUser(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenAnswer(inv -> new MariadbProvisioningService.ProvisioningResult(
                        inv.getArgument(0), MariadbProvisioningService.Status.EXISTED, null, false));
        when(service.refreshProfileDirectGrants(anyString(), anyString(),
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.isNull())).thenAnswer(inv -> {
                    String name = inv.getArgument(0);
                    String host = inv.getArgument(1);
                    MariadbProfile.UserInfo info = profile.getCreatedUsers().stream()
                            .filter(user -> user.username.equals(name) && user.host.equalsIgnoreCase(host))
                            .findFirst().orElseThrow();
                    java.util.Map<String, String> grants = new java.util.LinkedHashMap<>();
                    for (MariadbProfile.UserGrant grant : info.grants) {
                        String target = "global".equals(grant.databaseId) ? "*"
                                : profile.getCreatedDatabases().stream().filter(db -> db.id.equals(grant.databaseId))
                                        .map(db -> db.name).findFirst().orElse(grant.databaseId);
                        grants.put(target, grant.permissions);
                    }
                    return new MariadbProvisioningService.DirectGrantInspection(List.of(), List.of(), grants, List.of());
                });
        when(service.provisionUser(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any()))
                .thenAnswer(inv -> new MariadbProvisioningService.ProvisioningResult(
                        inv.getArgument(0), MariadbProvisioningService.Status.CREATED, null));
        step = new MariaDBUsersStep(contextParam -> service,
                username -> new MariaDbUserReferences.Inspection(List.of(), List.of()),
                username -> new MariaDbConnectionReferences.Inspection(List.of(), List.of()));
        context = new WizardContext();
        context.setName(PROFILE_NAME);
        context.setDatabasesDraft(java.util.List.of(
                new WizardContext.DatabaseDraft(PROFILE_NAME, "Node database")));
        step.onEnter(context);
    }

    @Test
    @DisplayName("onEnter seeds the default node account with ALL on the first database (D5)")
    void defaultUserSeeded() {
        assertNull(step.validate(context));
        assertEquals(MariaDBUsersStep.PRIMARY_LABEL, step.getPrimaryButtonLabel(context));
    }

    @Test
    void configurationEditorDoesNotRefreshSavedGrantsOnEntry() throws Exception {
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "node", "secret", "localhost");
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        MariaDBUsersStep configurationEditor = new MariaDBUsersStep(ignored -> service, false);

        configurationEditor.onEnter(context);
        configurationEditor.onEnter(context);

        verify(service, never()).refreshProfileDirectGrants(anyString(), anyString(), any(), any());
    }

    @Test
    void metadataFailurePreservesUsersAndBlocksExitUntilOriginalProfileIsReadable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(step.addUser("draft", "%", "secret"));
            step.onExit(context);
            assertEquals(2, context.getUsersDraft().size());
        });
        doThrow(new IOException("read failed")).when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            context.setName("other");
            step.onEnter(context);
            assertNotNull(step.validate(context));
            List<JPanel> rows = new ArrayList<>();
            collectNamedPanels(step.getPanel(), "users.row", rows);
            assertFalse(rows.get(0).getParent().isVisible());
            step.onExit(context);
            assertEquals(2, context.getUsersDraft().size());
            assertFalse(step.addUser("blocked", "%", ""));
        });
        doNothing().when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            context.setName(PROFILE_NAME);
            step.onEnter(context);
            assertNull(step.validate(context));
            step.onExit(context);
            assertEquals(List.of("signum", "draft"),
                    context.getUsersDraft().stream().map(WizardContext.UserDraft::name).toList());
        });
    }

    @Test
    void metadataRetryForDifferentProfileDoesNotCopyPreviousUserDrafts() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(step.addUser("draft", "%", "secret"));
            step.onExit(context);
        });
        doThrow(new IOException("read failed")).when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            context.setName("other");
            step.onEnter(context);
        });
        doNothing().when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            step.onEnter(context);
            step.onExit(context);
            assertEquals(List.of("signum"),
                    context.getUsersDraft().stream().map(WizardContext.UserDraft::name).toList());
        });
    }

    @Test
    void firstMetadataLoadFailureKeepsContextDraftsForRetry() throws Exception {
        doThrow(new IOException("read failed")).when(profile).requireReadableMetadata();
        MariaDBUsersStep freshStep = new MariaDBUsersStep(ignored -> service, false);
        context.setUsersDraft(List.of(new WizardContext.UserDraft("draft", "%", "secret", List.of())));
        SwingUtilities.invokeAndWait(() -> {
            freshStep.onEnter(context);
            assertNotNull(freshStep.validate(context));
            freshStep.onExit(context);
            assertEquals("draft", context.getUsersDraft().get(0).name());
        });
        doNothing().when(profile).requireReadableMetadata();
        SwingUtilities.invokeAndWait(() -> {
            freshStep.onEnter(context);
            freshStep.onExit(context);
            assertEquals("draft", context.getUsersDraft().get(0).name());
            assertEquals("secret", context.getUsersDraft().get(0).password());
        });
    }

    @Test
    @DisplayName("addUser appends a valid account and rejects duplicates (same user@host)")
    void addUserAndDuplicates() {
        assertTrue(step.addUser("node", "%", "pw1"));
        step.onExit(context);
        assertEquals(2, context.getUsersDraft().size(), "default account + the added one");
        assertFalse(step.addUser("NODE", "%", "other"), "duplicate user@host must be rejected");
        step.onExit(context);
        assertEquals(2, context.getUsersDraft().size(), "the duplicate must not be added");
    }

    @Test
    void searchHighlightsAllMatchesAndNavigatesWithoutChangingSelectedUser() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(step.addUser("node", "node", ""));
            SearchMatchPanel search = findComponent(step.getPanel(), SearchMatchPanel.class, null);
            search.setSearchText("node");
            assertEquals("1/2", search.getMatchIndicatorText());
            assertTrue(search.getNextMatchButton().isVisible());
            List<SearchMatchLabel> labels = new ArrayList<>();
            collectSearchLabels(step.getPanel(), labels);
            SearchMatchLabel label = labels.stream().filter(item -> item.getText().equals("node@node"))
                    .findFirst().orElseThrow();
            assertEquals(2, label.getHighlightBands().size());
            search.getNextMatchButton().doClick();
            assertEquals("2/2", search.getMatchIndicatorText());
            javax.swing.JPanel permissions = findComponent(step.getPanel(), javax.swing.JPanel.class,
                    "users.permissions");
            assertTrue(((javax.swing.border.TitledBorder) permissions.getBorder()).getTitle().contains("node@node"));
            search.getNextMatchButton().doClick();
            assertEquals("1/2", search.getMatchIndicatorText());
            search.setSearchText("missing");
            assertEquals("", search.getMatchIndicatorText());
            assertFalse(search.getNextMatchButton().isVisible());
            search.setSearchText("");
            assertFalse(search.getNextMatchButton().isVisible());
            assertTrue(label.getHighlightBands().isEmpty());
        });
    }

    @Test
    void permissionsTitleIdentifiesTheSelectedAccountAndPendingStateIsUnsaved() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(step.addUser("node", "%", ""));
            javax.swing.JPanel permissions = findComponent(step.getPanel(), javax.swing.JPanel.class,
                    "users.permissions");
            assertTrue(((javax.swing.border.TitledBorder) permissions.getBorder()).getTitle().contains("node@%"));
            List<javax.swing.JLabel> labels = new ArrayList<>();
            collectLabels(step.getPanel(), labels);
            assertFalse(labels.stream().anyMatch(label -> "* unsaved".equals(label.getText())));
            List<javax.swing.JPanel> rows = new ArrayList<>();
            collectNamedPanels(step.getPanel(), "users.row", rows);
            assertTrue(rows.stream().allMatch(row -> "*".equals(
                    findComponent(row, javax.swing.JLabel.class, "users.row.marker").getText())));
            assertEquals("*", findComponent(grantRow(step.getPanel(), "signum"),
                    javax.swing.JLabel.class, "users.grant.marker").getText());
            assertEquals("", findComponent(grantRow(step.getPanel(), "*"),
                    javax.swing.JLabel.class, "users.grant.marker").getText());
            assertFalse(labels.stream().anyMatch(label -> label.getText() != null
                    && label.getText().contains("not created yet")));
        });
    }

    @Test
    void grantIndicatorsTrackEachSavedEditedAndRevokedPermission() throws Exception {
        MariadbProfile.DatabaseInfo firstDb = new MariadbProfile.DatabaseInfo("first-id", "signum", "", "");
        MariadbProfile.DatabaseInfo secondDb = new MariadbProfile.DatabaseInfo("second-id", "archive", "", "");
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", "", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("first-id", "ALL"));
        saved.grants.add(new MariadbProfile.UserGrant("second-id", "SELECT"));
        when(profile.getCreatedDatabases()).thenReturn(List.of(firstDb, secondDb));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft("signum", ""),
                    new WizardContext.DatabaseDraft("archive", "")));
            MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service);
            loaded.onEnter(context);
            JPanel first = grantRow(loaded.getPanel(), "signum");
            JPanel second = grantRow(loaded.getPanel(), "archive");
            JLabel firstMarker = findComponent(first, JLabel.class, "users.grant.marker");
            JLabel secondMarker = findComponent(second, JLabel.class, "users.grant.marker");
            JLabel firstName = findComponent(first, JLabel.class, "users.grant.name");
            JLabel secondName = findComponent(second, JLabel.class, "users.grant.name");
            JComboBox<?> firstCombo = findComponent(first, JComboBox.class, null);
            assertEquals("", firstMarker.getText());
            assertEquals("", secondMarker.getText());
            assertEquals(GuiColors.getSaved(), firstName.getForeground());
            assertEquals(GuiColors.getSaved(), secondName.getForeground());
            assertEquals("", findComponent(loaded.getPanel(), JLabel.class, "users.row.marker").getText());

            firstCombo.setSelectedItem(MariaDBUsersStep.PRESET_NONE);
            assertEquals("*", firstMarker.getText());
            assertEquals(GuiColors.getUnsaved(), firstName.getForeground());
            assertEquals(GuiColors.getUnsaved(), firstCombo.getForeground());
            assertEquals("", secondMarker.getText());
            assertEquals(GuiColors.getSaved(), secondName.getForeground());
            assertEquals("*", findComponent(loaded.getPanel(), JLabel.class, "users.row.marker").getText());

            firstCombo.setSelectedItem(MariaDBUsersStep.PRESET_ALL);
            assertEquals("", firstMarker.getText());
            assertEquals(GuiColors.getSaved(), firstName.getForeground());
            assertEquals("", findComponent(loaded.getPanel(), JLabel.class, "users.row.marker").getText());
        });
    }

    @Test
    void externalStateFilterTracksIndividualPermissionChanges() throws Exception {
        MariadbProfile.DatabaseInfo firstDb = new MariadbProfile.DatabaseInfo("first-id", "signum", "", "");
        MariadbProfile.DatabaseInfo secondDb = new MariadbProfile.DatabaseInfo("second-id", "archive", "", "");
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", "", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("first-id", "ALL"));
        saved.grants.add(new MariadbProfile.UserGrant("second-id", "SELECT"));
        when(profile.getCreatedDatabases()).thenReturn(List.of(firstDb, secondDb));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft("signum", ""),
                    new WizardContext.DatabaseDraft("archive", "")));
            MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service, false);
            loaded.onEnter(context);
            JPanel first = grantRow(loaded.getPanel(), "signum");
            JPanel second = grantRow(loaded.getPanel(), "archive");
            JComboBox<?> firstCombo = findComponent(first, JComboBox.class, null);
            loaded.setExternalStateFilter(true, false);
            assertFalse(first.isVisible());
            assertFalse(second.isVisible());
            firstCombo.setSelectedItem(MariaDBUsersStep.PRESET_NONE);
            assertTrue(first.isVisible());
            assertFalse(second.isVisible());
            loaded.setExternalStateFilter(false, false);
            assertFalse(first.isVisible());
            loaded.setExternalStateFilter(true, true);
            assertTrue(first.isVisible());
            assertTrue(second.isVisible());
            assertEquals(MariaDBUsersStep.PRESET_NONE, firstCombo.getSelectedItem());
        });
    }

    @Test
    void savingNewAccountUpdatesUserAndPermissionIndicators() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel userMarker = findComponent(step.getPanel(), JLabel.class, "users.row.marker");
            JLabel grantMarker = findComponent(grantRow(step.getPanel(), "signum"),
                    JLabel.class, "users.grant.marker");
            assertEquals("*", userMarker.getText());
            assertEquals("*", grantMarker.getText());
            assertFalse(step.performPrimaryAction(null, context));
            assertEquals("", userMarker.getText());
            assertEquals("", grantMarker.getText());
            assertEquals(GuiColors.getSaved(), findComponent(grantRow(step.getPanel(), "signum"),
                    JLabel.class, "users.grant.name").getForeground());
        });
    }

    private static JPanel grantRow(Container root, String scope) {
        List<JComboBox<?>> combos = new ArrayList<>();
        collectCombos(root, combos);
        return (JPanel) combos.stream()
                .filter(combo -> scope.equals(combo.getClientProperty("mariadb.grantScope")))
                .findFirst().orElseThrow().getParent();
    }

    private static void collectNamedPanels(Container parent, String name, List<JPanel> panels) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JPanel panel && name.equals(panel.getName())) panels.add(panel);
            if (child instanceof Container container) collectNamedPanels(container, name, panels);
        }
    }

    private static void collectSearchLabels(Container parent, List<SearchMatchLabel> labels) {
        for (Component child : parent.getComponents()) {
            if (child instanceof SearchMatchLabel label) labels.add(label);
            if (child instanceof Container container) collectSearchLabels(container, labels);
        }
    }

    private static void collectLabels(Container parent, List<javax.swing.JLabel> labels) {
        for (Component child : parent.getComponents()) {
            if (child instanceof javax.swing.JLabel label) labels.add(label);
            if (child instanceof Container container) collectLabels(container, labels);
        }
    }

    @Test
    @DisplayName("generated password: 20 chars from the documented charset")
    void generatedPasswordCharset() {
        String password = MariaDBUsersStep.generatePassword();
        assertEquals(20, password.length());
        assertTrue(password.chars().allMatch(c ->
                "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789!@#$%^&*".indexOf(c) >= 0),
                "every character must come from the documented alphabet");
    }

    @Test
    @DisplayName("preset combo → permission token mapping (D4)")
    void presetTokenMapping() {
        assertEquals("ALL", MariaDBUsersStep.presetToToken("ALL PRIVILEGES"));
        assertEquals("SELECT", MariaDBUsersStep.presetToToken("READ ONLY"));
        assertEquals("SELECT, INSERT, UPDATE, DELETE", MariaDBUsersStep.presetToToken("READ/WRITE"));
        assertEquals("SELECT, INSERT", MariaDBUsersStep.presetToToken("SELECT, INSERT"));
        assertEquals(MariaDBUsersStep.PRESET_CUSTOM,
                MariaDBUsersStep.tokenToPreset("SELECT, INSERT"));
        assertEquals(MariaDBUsersStep.PRESET_ALL, MariaDBUsersStep.tokenToPreset("ALL"));
        assertEquals(MariaDBUsersStep.PRESET_NONE, MariaDBUsersStep.tokenToPreset(null));
    }

    @Test
    void missingDatabaseAndGlobalGrantsAreDisplayedAsAbsent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(
                    new WizardContext.DatabaseDraft("signum", ""),
                    new WizardContext.DatabaseDraft("archive", "")));
            step.onEnter(context);
            List<JComboBox<?>> combos = new ArrayList<>();
            collectCombos(step.getPanel(), combos);
            List<JComboBox<?>> grants = combos.stream()
                    .filter(combo -> MariaDBUsersStep.PRESET_NONE.equals(combo.getItemAt(0))).toList();
            assertEquals(3, grants.size());
            assertEquals(MariaDBUsersStep.PRESET_ALL, grants.get(0).getSelectedItem());
            assertEquals(MariaDBUsersStep.PRESET_NONE, grants.get(1).getSelectedItem());
            assertEquals(MariaDBUsersStep.PRESET_NONE, grants.get(2).getSelectedItem());
            step.onExit(context);
            assertEquals(1, context.getUsersDraft().get(0).grants().size());
            grants.get(1).setSelectedItem(MariaDBUsersStep.PRESET_READ_ONLY);
            step.onExit(context);
            assertEquals("SELECT", context.getUsersDraft().get(0).grants().get(1).permissions());
        });
    }

    @Test
    void removedDatabaseCannotBeGrantedOnSave() throws Exception {
        context.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft("other", "")));
        step.onEnter(context);
        assertNotNull(step.validate(context));
        assertTrue(step.performPrimaryAction(null, context));
        verify(service, org.mockito.Mockito.never()).provisionUser(anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.eq(false), org.mockito.ArgumentMatchers.anyMap(), any());
    }

    @Test
    void removedDatabaseGrantRemainsEditableSoItCanBeCleared() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft("other", "")));
            step.onEnter(context);
            List<JComboBox<?>> combos = new ArrayList<>();
            collectCombos(step.getPanel(), combos);
            JComboBox<?> removed = combos.stream()
                    .filter(combo -> "signum".equals(combo.getClientProperty("mariadb.grantScope")))
                    .findFirst().orElseThrow();
            JComboBox<?> replacement = combos.stream()
                    .filter(combo -> "other".equals(combo.getClientProperty("mariadb.grantScope")))
                    .findFirst().orElseThrow();
            removed.setSelectedItem(MariaDBUsersStep.PRESET_NONE);
            replacement.setSelectedItem(MariaDBUsersStep.PRESET_READ_ONLY);
            assertNull(step.validate(context));
            step.onExit(context);
            assertEquals(List.of(new WizardContext.GrantDraft("other", "SELECT")),
                    context.getUsersDraft().get(0).grants());
        });
    }

    @Test
    void customPermissionDialogAppliesConfirmedSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            context.setDatabasesDraft(List.of(
                    new WizardContext.DatabaseDraft("signum", ""),
                    new WizardContext.DatabaseDraft("archive", "")));
            step.onEnter(context);
            List<JButton> buttons = new ArrayList<>();
            collectButtons(step.getPanel(), buttons);
            List<JButton> customButtons = buttons.stream().filter(button -> "Custom…".equals(button.getText()))
                    .toList();
            assertEquals(3, customButtons.size());
            Timer timer = new Timer(50, event -> {
                for (Window window : Window.getWindows()) {
                    if (window instanceof JDialog dialog && dialog.isShowing()
                            && "Privileges on archive".equals(dialog.getTitle())) {
                        JCheckBox select = findNamedButton(dialog, JCheckBox.class, "SELECT");
                        JButton ok = findNamedButton(dialog, JButton.class, "OK");
                        if (select != null && ok != null) {
                            select.setSelected(true);
                            ok.doClick();
                        } else {
                            dialog.dispose();
                        }
                    }
                }
            });
            timer.start();
            try {
                customButtons.get(1).doClick();
            } finally {
                timer.stop();
            }
            step.onExit(context);
            assertTrue(context.getUsersDraft().get(0).grants().stream()
                    .anyMatch(grant -> "archive".equals(grant.database()) && "SELECT".equals(grant.permissions())));
        });
    }

    @Test
    void savedUsersLoadFromProfileWithDatabaseIdsAndPreservePasswords() throws Exception {
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "node", "saved-secret", "%");
        saved.grants.add(new MariadbProfile.UserGrant("db-id", "SELECT"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        when(profile.getCreatedDatabases()).thenReturn(List.of(
                new MariadbProfile.DatabaseInfo("db-id", "signum", "node", "SELECT")));
        SwingUtilities.invokeAndWait(() -> {
            WizardContext fresh = new WizardContext();
            fresh.setName(PROFILE_NAME);
            fresh.setDatabasesDraft(context.getDatabasesDraft());
            fresh.setUsersDraft(List.of(new WizardContext.UserDraft("node", "%", "stale-password",
                    List.of(new WizardContext.GrantDraft("signum", "SELECT")))));
            MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service);
            loaded.onEnter(fresh);
            assertNull(loaded.getPrimaryButtonLabel(fresh));
            loaded.onExit(fresh);
            assertEquals(1, fresh.getUsersDraft().size());
            assertEquals("saved-secret", fresh.getUsersDraft().get(0).password());
            assertEquals("signum", fresh.getUsersDraft().get(0).grants().get(0).database());
        });
    }

    @Test
    void savedRemovalRequiresConfirmationAndCannotBeRestoredByReset() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(step.performPrimaryAction(null, context));
            MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", "", "localhost");
            saved.grants.add(new MariadbProfile.UserGrant("signum", "ALL"));
            when(profile.getCreatedUsers()).thenReturn(List.of(saved));
            JButton remove = findComponent(step.getPanel(), JButton.class, "users.row.remove");
            respondToConfirm(JOptionPane.NO_OPTION);
            remove.doClick();
            step.onExit(context);
            assertEquals(1, context.getUsersDraft().size());
            verify(service, org.mockito.Mockito.never()).deleteUser(anyString(), anyString(),
                    org.mockito.ArgumentMatchers.anyBoolean(), any());

            context.setDbUser("signum");
            context.setDbPassword("password");
            context.setDbJdbcUrl("jdbc:mariadb://localhost/signum");
            respondToConfirm(JOptionPane.YES_OPTION);
            remove.doClick();
            verify(service).deleteUser("signum", "localhost", false, null);
            step.onExit(context);
            step.onEnter(context);
            step.onExit(context);
            assertTrue(context.getUsersDraft().isEmpty());
            assertNull(context.getPrimaryUser());
            assertNull(context.getPrimaryUserHost());
            assertEquals("", context.getDbUser());
            assertEquals("", context.getDbPassword());
            assertNull(context.getDbJdbcUrl());
            findComponent(step.getPanel(), JButton.class, "users.resetSaved").doClick();
            step.onExit(context);
            assertEquals(0, context.getUsersDraft().size());
            assertNull(step.getPrimaryButtonLabel(context));
            assertTrue(step.addUser("signum", "localhost", "new-password"));
            assertEquals(MariaDBUsersStep.PRIMARY_LABEL, step.getPrimaryButtonLabel(context));
        });
    }

    @Test
    void incompleteInspectionRequiresSeparateConfirmationAndShowsFindings() throws Exception {
        when(service.inspectDefiners(anyString(), anyString(), any())).thenReturn(
                new MariadbProvisioningService.DefinerInspection(
                        List.of("VIEWS: app.report"), List.of("Could not inspect TRIGGERS.")));
        SwingUtilities.invokeAndWait(() -> {
            step = new MariaDBUsersStep(ignored -> service, username ->
                    new MariaDbUserReferences.Inspection(List.of("mainnet"), List.of()),
                    username -> new MariaDbConnectionReferences.Inspection(List.of("local-db"), List.of()));
            step.onEnter(context);
            assertFalse(step.performPrimaryAction(null, context));
            java.util.concurrent.atomic.AtomicReference<String> shown = new java.util.concurrent.atomic.AtomicReference<>();
            AtomicInteger dialogCount = new AtomicInteger();
            Timer timer = new Timer(40, null);
            timer.addActionListener(event -> {
                for (Window window : Window.getWindows()) {
                    if (!(window instanceof JDialog dialog) || !dialog.isShowing()) continue;
                    JOptionPane option = findComponent(dialog, JOptionPane.class, null);
                    if (option == null) continue;
                    if ("Delete user".equals(dialog.getTitle())) {
                        javax.swing.JTextArea details = findComponent(dialog, javax.swing.JTextArea.class, null);
                        shown.set(details.getText());
                        dialogCount.incrementAndGet();
                        option.setValue(JOptionPane.YES_OPTION);
                    } else if ("Incomplete dependency checks".equals(dialog.getTitle())) {
                        dialogCount.incrementAndGet();
                        timer.stop();
                        option.setValue(JOptionPane.NO_OPTION);
                    }
                }
            });
            timer.start();
            findComponent(step.getPanel(), JButton.class, "users.row.remove").doClick();
            assertEquals(2, dialogCount.get());
            assertTrue(shown.get().contains("mainnet"));
            assertTrue(shown.get().contains("local-db"));
            assertTrue(shown.get().contains("VIEWS: app.report"));
            assertTrue(shown.get().contains("Could not inspect TRIGGERS."));
            verify(service, org.mockito.Mockito.never()).deleteUser(anyString(), anyString(),
                    org.mockito.ArgumentMatchers.anyBoolean(), any());
        });
    }

    @Test
    void incompleteInspectionCanBeExplicitlyConfirmed() throws Exception {
        when(service.inspectDefiners(anyString(), anyString(), any())).thenThrow(new IllegalStateException("failed"));
        SwingUtilities.invokeAndWait(() -> {
            step = new MariaDBUsersStep(ignored -> service, username ->
                    new MariaDbUserReferences.Inspection(List.of("mainnet"), List.of()),
                    username -> new MariaDbConnectionReferences.Inspection(List.of(), List.of()));
            step.onEnter(context);
            assertFalse(step.performPrimaryAction(null, context));
            AtomicInteger count = new AtomicInteger();
            java.util.concurrent.atomic.AtomicReference<String> shown = new java.util.concurrent.atomic.AtomicReference<>();
            Timer timer = new Timer(40, null);
            timer.addActionListener(event -> {
                for (Window window : Window.getWindows()) {
                    if (!(window instanceof JDialog dialog) || !dialog.isShowing()) continue;
                    JOptionPane option = findComponent(dialog, JOptionPane.class, null);
                    if (option == null) continue;
                    if ("Delete user".equals(dialog.getTitle())) {
                        shown.set(findComponent(dialog, javax.swing.JTextArea.class, null).getText());
                        count.incrementAndGet();
                        option.setValue(JOptionPane.YES_OPTION);
                    } else if ("Incomplete dependency checks".equals(dialog.getTitle())) {
                        count.incrementAndGet();
                        timer.stop();
                        option.setValue(JOptionPane.YES_OPTION);
                    }
                }
            });
            timer.start();
            findComponent(step.getPanel(), JButton.class, "users.row.remove").doClick();
            assertEquals(2, count.get());
            assertTrue(shown.get().contains("mainnet"));
            assertTrue(shown.get().contains("DEFINER check failed."));
            verify(service).deleteUser("signum", "localhost", false, null);
        });
    }

    @Test
    void unsavedRemovalAndStateFilterWorkWithoutServerChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton remove = findComponent(step.getPanel(), JButton.class, "users.row.remove");
            JCheckBox unsaved = findNamedButton(step.getPanel(), JCheckBox.class, "Unsaved");
            javax.swing.JPanel row = findComponent(step.getPanel(), javax.swing.JPanel.class, "users.row");
            unsaved.doClick();
            assertFalse(row.isVisible());
            unsaved.doClick();
            assertTrue(row.isVisible());
            remove.doClick();
            step.onExit(context);
            step.onEnter(context);
            assertTrue(context.getUsersDraft().isEmpty());
            assertNotNull(step.validate(context));
        });
        verify(service, org.mockito.Mockito.never()).provisionUser(anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.eq(false), org.mockito.ArgumentMatchers.anyMap(), any());
    }

    @Test
    void cancelledGlobalGrantDoesNotExecuteSql() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<JComboBox<?>> combos = new ArrayList<>();
            collectCombos(step.getPanel(), combos);
            JComboBox<?> global = combos.stream()
                    .filter(combo -> MariaDBUsersStep.PRESET_NONE.equals(combo.getItemAt(0)))
                    .reduce((first, second) -> second).orElseThrow();
            global.setSelectedItem(MariaDBUsersStep.PRESET_ALL);
            javax.swing.JFrame parent = new javax.swing.JFrame();
            try {
                respondToConfirm(JOptionPane.NO_OPTION);
                assertTrue(step.performPrimaryAction(parent, context));
            } finally {
                parent.dispose();
            }
        });
        verify(service, org.mockito.Mockito.never()).provisionUser(anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.eq(false), org.mockito.ArgumentMatchers.anyMap(), any());
    }

    @Test
    void serverDriftIsAutomaticallyLoadedAndFailedRefreshBlocksProgress() throws Exception {
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "node", "pw", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("signum", "SELECT"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        org.mockito.Mockito.doReturn(new MariadbProvisioningService.DirectGrantInspection(
                        List.of("signum: profile=SELECT; server=INSERT"), List.of(),
                        java.util.Map.of("signum", "INSERT"), List.of()))
                .doThrow(new java.sql.SQLException("unavailable"))
                .doReturn(new MariadbProvisioningService.DirectGrantInspection(
                        List.of(), List.of(), java.util.Map.of("signum", "INSERT"), List.of()))
                .when(service).refreshProfileDirectGrants(anyString(), anyString(),
                        org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.isNull());
        SwingUtilities.invokeAndWait(() -> {
            WizardContext fresh = new WizardContext();
            fresh.setName(PROFILE_NAME);
            fresh.setDatabasesDraft(context.getDatabasesDraft());
            MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service);
            loaded.onEnter(fresh);
            loaded.onExit(fresh);
            assertEquals("INSERT", fresh.getUsersDraft().get(0).grants().get(0).permissions());
            JButton check = findComponent(loaded.getPanel(), JButton.class, "users.checkServer");
            check.doClick();
            assertNotNull(loaded.validate(fresh));
            assertEquals("?", findComponent(grantRow(loaded.getPanel(), "signum"),
                    JLabel.class, "users.grant.marker").getText());
            assertEquals(GuiColors.getContrastRed(), findComponent(grantRow(loaded.getPanel(), "signum"),
                    JLabel.class, "users.grant.name").getForeground());
            check.doClick();
            assertNull(loaded.validate(fresh));
            assertNull(loaded.getPrimaryButtonLabel(fresh));
            assertEquals("", findComponent(grantRow(loaded.getPanel(), "signum"),
                    JLabel.class, "users.grant.marker").getText());
        });
    }

    @Test
    void serverRefreshPreservesUncommittedPermissionEdits() throws Exception {
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "node", "pw", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("signum", "SELECT"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        org.mockito.Mockito.doReturn(new MariadbProvisioningService.DirectGrantInspection(
                        List.of(), List.of(), java.util.Map.of("signum", "SELECT"), List.of()))
                .doReturn(new MariadbProvisioningService.DirectGrantInspection(
                        List.of("changed"), List.of(), java.util.Map.of("signum", "INSERT"), List.of()))
                .when(service).refreshProfileDirectGrants(anyString(), anyString(),
                        org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.isNull());
        SwingUtilities.invokeAndWait(() -> {
            WizardContext fresh = new WizardContext();
            fresh.setName(PROFILE_NAME);
            fresh.setDatabasesDraft(context.getDatabasesDraft());
            MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service);
            loaded.onEnter(fresh);
            List<JComboBox<?>> combos = new ArrayList<>();
            collectCombos(loaded.getPanel(), combos);
            combos.stream().filter(combo -> MariaDBUsersStep.PRESET_NONE.equals(combo.getItemAt(0)))
                    .findFirst().orElseThrow().setSelectedItem(MariaDBUsersStep.PRESET_READ_WRITE);
            findComponent(loaded.getPanel(), JButton.class, "users.checkServer").doClick();
            loaded.onExit(fresh);
            assertEquals(MariaDBUsersStep.TOKEN_READ_WRITE, fresh.getUsersDraft().get(0).grants().get(0).permissions());
            assertEquals(MariaDBUsersStep.PRIMARY_LABEL, loaded.getPrimaryButtonLabel(fresh));
        });
    }

    @Test
    void serverRefreshRunsOffEdtAfterWizardAttachesTheStep() throws Exception {
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "node", "pw", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("signum", "SELECT"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        java.util.concurrent.atomic.AtomicReference<Boolean> ranOnEdt = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch called = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(inv -> {
            ranOnEdt.set(SwingUtilities.isEventDispatchThread());
            called.countDown();
            return new MariadbProvisioningService.DirectGrantInspection(
                    List.of(), List.of(), java.util.Map.of("signum", "SELECT"), List.of());
        }).when(service).refreshProfileDirectGrants(anyString(), anyString(),
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.isNull());
        javax.swing.JFrame frame = new javax.swing.JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service);
                javax.swing.JPanel wrapper = new javax.swing.JPanel(new java.awt.BorderLayout());
                wrapper.add(loaded.getPanel());
                WizardContext fresh = new WizardContext();
                fresh.setName(PROFILE_NAME);
                fresh.setDatabasesDraft(context.getDatabasesDraft());
                loaded.onEnter(fresh);
                assertNotNull(loaded.validate(fresh));
                frame.setContentPane(wrapper);
                frame.setSize(500, 700);
                frame.setVisible(true);
            });
            assertTrue(called.await(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(Boolean.FALSE, ranOnEdt.get());
        } finally {
            SwingUtilities.invokeAndWait(frame::dispose);
        }
    }

    @Test
    void selectingAnotherSavedAccountRefreshesOnlyThatAccountsPermissions() throws Exception {
        MariadbProfile.UserInfo first = new MariadbProfile.UserInfo("a", "first", "pw", "localhost");
        first.grants.add(new MariadbProfile.UserGrant("signum", "SELECT"));
        MariadbProfile.UserInfo second = new MariadbProfile.UserInfo("b", "second", "pw", "localhost");
        second.grants.add(new MariadbProfile.UserGrant("signum", "INSERT"));
        when(profile.getCreatedUsers()).thenReturn(List.of(first, second));
        SwingUtilities.invokeAndWait(() -> {
            WizardContext fresh = new WizardContext();
            fresh.setName(PROFILE_NAME);
            fresh.setDatabasesDraft(context.getDatabasesDraft());
            MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service);
            loaded.onEnter(fresh);
            List<SearchMatchLabel> labels = new ArrayList<>();
            collectSearchLabels(loaded.getPanel(), labels);
            SearchMatchLabel firstLabel = labels.stream().filter(label -> "first@localhost".equals(label.getText()))
                    .findFirst().orElseThrow();
            firstLabel.dispatchEvent(new java.awt.event.MouseEvent(firstLabel, java.awt.event.MouseEvent.MOUSE_CLICKED,
                    System.currentTimeMillis(), 0, 1, 1, 1, false));
            javax.swing.JPanel permissions = findComponent(loaded.getPanel(), javax.swing.JPanel.class,
                    "users.permissions");
            assertTrue(((javax.swing.border.TitledBorder) permissions.getBorder()).getTitle().contains("first@localhost"));
            List<JComboBox<?>> combos = new ArrayList<>();
            collectCombos(loaded.getPanel(), combos);
            assertEquals(MariaDBUsersStep.PRESET_READ_ONLY, combos.stream()
                    .filter(combo -> "signum".equals(combo.getClientProperty("mariadb.grantScope")))
                    .findFirst().orElseThrow().getSelectedItem());
            loaded.onExit(fresh);
            assertEquals("INSERT", fresh.getUsersDraft().get(1).grants().get(0).permissions());
        });
        verify(service).refreshProfileDirectGrants(org.mockito.ArgumentMatchers.eq("first"),
                org.mockito.ArgumentMatchers.eq("localhost"), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.isNull());
        verify(service).refreshProfileDirectGrants(org.mockito.ArgumentMatchers.eq("second"),
                org.mockito.ArgumentMatchers.eq("localhost"), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.isNull());
    }

    @Test
    void toolbarAndStateHelpExplainActionsAndColors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton toolbar = findComponent(step.getPanel(), JButton.class, "users.toolbar.help");
            JButton values = findComponent(step.getPanel(), JButton.class, "users.values.help");
            assertNotNull(toolbar);
            assertNotNull(values);
            List<javax.swing.JComponent> contents = new ArrayList<>();
            try (org.mockito.MockedStatic<HelpDialog> dialogs = org.mockito.Mockito.mockStatic(
                    HelpDialog.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
                dialogs.when(() -> HelpDialog.show(any(), anyString(), any())).thenAnswer(inv -> {
                    contents.add(inv.getArgument(2));
                    return null;
                });
                toolbar.doClick();
                values.doClick();
            }
            assertEquals(2, contents.size());
            List<javax.swing.JLabel> actionLabels = new ArrayList<>();
            collectLabels(contents.get(0), actionLabels);
            assertTrue(actionLabels.stream().anyMatch(label -> label.getText() != null
                    && label.getText().contains("Reset to saved")));
            assertTrue(actionLabels.stream().anyMatch(label -> label.getText() != null
                    && label.getText().contains("Check server")));
            List<javax.swing.JLabel> valueLabels = new ArrayList<>();
            collectLabels(contents.get(1), valueLabels);
            assertTrue(valueLabels.stream().anyMatch(label -> label.getText() != null
                    && label.getText().contains("Unsaved")));
            assertTrue(valueLabels.stream().anyMatch(label -> label.getText() != null
                    && label.getText().contains("Failed")));
        });
    }

    @Test
    void cancellingExistingPrivilegeChangeDoesNotCallService() throws Exception {
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "node", "pw", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("signum", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        SwingUtilities.invokeAndWait(() -> {
            WizardContext fresh = new WizardContext();
            fresh.setName(PROFILE_NAME);
            fresh.setDatabasesDraft(context.getDatabasesDraft());
            MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service);
            loaded.onEnter(fresh);
            List<JComboBox<?>> combos = new ArrayList<>();
            collectCombos(loaded.getPanel(), combos);
            combos.stream().filter(combo -> MariaDBUsersStep.PRESET_NONE.equals(combo.getItemAt(0)))
                    .findFirst().orElseThrow().setSelectedItem(MariaDBUsersStep.PRESET_READ_ONLY);
            javax.swing.JFrame parent = new javax.swing.JFrame();
            try {
                respondToConfirm(JOptionPane.NO_OPTION);
                assertTrue(loaded.performPrimaryAction(parent, fresh));
            } finally {
                parent.dispose();
            }
        });
        verify(service, org.mockito.Mockito.never()).provisionUser(anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.eq(false), org.mockito.ArgumentMatchers.anyMap(), any());
    }

    @Test
    void rejectedExistingGrantChangeCanBeResetWithoutServerChanges() throws Exception {
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "node", "pw", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("signum", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        when(service.provisionUser(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any()))
                .thenReturn(new MariadbProvisioningService.ProvisioningResult("node@localhost",
                        MariadbProvisioningService.Status.FAILED, "Privileges differ from the profile.", false));
        SwingUtilities.invokeAndWait(() -> {
            WizardContext fresh = new WizardContext();
            fresh.setName(PROFILE_NAME);
            fresh.setDatabasesDraft(context.getDatabasesDraft());
            MariaDBUsersStep loaded = new MariaDBUsersStep(ignored -> service);
            loaded.onEnter(fresh);
            List<JComboBox<?>> combos = new ArrayList<>();
            collectCombos(loaded.getPanel(), combos);
            JComboBox<?> grant = combos.stream()
                    .filter(combo -> MariaDBUsersStep.PRESET_NONE.equals(combo.getItemAt(0))).findFirst().orElseThrow();
            grant.setSelectedItem(MariaDBUsersStep.PRESET_READ_ONLY);
            findComponent(loaded.getPanel(), JButton.class, "users.row.save").doClick();
            respondToConfirm(JOptionPane.YES_OPTION);
            findComponent(loaded.getPanel(), JButton.class, "users.resetSaved").doClick();
            loaded.onExit(fresh);
            assertEquals("ALL", fresh.getUsersDraft().get(0).grants().get(0).permissions());
            assertNull(loaded.getPrimaryButtonLabel(fresh));
        });
        verify(service).provisionUser(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any());
    }

    @Test
    void flushFailureLeavesSavedUserRetryable() throws Exception {
        when(service.flushPrivileges(any())).thenReturn(false);
        assertTrue(step.performPrimaryAction(null, context));
        assertEquals(MariaDBUsersStep.PRIMARY_LABEL, step.getPrimaryButtonLabel(context));
    }

    @Test
    void uncertainSaveCannotBeRemovedWhenDeletionCannotBeVerified() throws Exception {
        when(service.provisionUser(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any()))
                .thenReturn(new MariadbProvisioningService.ProvisioningResult("signum@localhost",
                        MariadbProvisioningService.Status.FAILED, "Partial server failure.", true));
        when(service.deleteUser(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new MariadbProvisioningService.ProvisioningResult("signum@localhost",
                        MariadbProvisioningService.Status.FAILED, "Account is not recorded.", false));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(step.performPrimaryAction(null, context));
            respondToConfirm(JOptionPane.YES_OPTION);
            findComponent(step.getPanel(), JButton.class, "users.row.remove").doClick();
            step.onExit(context);
            assertEquals(1, context.getUsersDraft().size());
            findComponent(step.getPanel(), JButton.class, "users.resetSaved").doClick();
            step.onExit(context);
            assertEquals(1, context.getUsersDraft().size());
            assertEquals(MariaDBUsersStep.PRIMARY_LABEL, step.getPrimaryButtonLabel(context));
        });
    }

    @Test
    void failedDeletionRetainsAccountAndRetriesOnlyInVerificationMode() throws Exception {
        org.mockito.Mockito.doReturn(new MariadbProvisioningService.ProvisioningResult("signum@localhost",
                        MariadbProvisioningService.Status.FAILED, "Uncertain deletion", true))
                .doReturn(new MariadbProvisioningService.ProvisioningResult("signum@localhost",
                        MariadbProvisioningService.Status.EXISTED, null, false))
                .when(service).deleteUser(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), any());
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(step.performPrimaryAction(null, context));
            JButton remove = findComponent(step.getPanel(), JButton.class, "users.row.remove");
            respondToConfirm(JOptionPane.YES_OPTION);
            remove.doClick();
            step.onExit(context);
            assertEquals(1, context.getUsersDraft().size());
            assertNotNull(step.validate(context));
            respondToConfirm(JOptionPane.YES_OPTION);
            remove.doClick();
            step.onExit(context);
            assertTrue(context.getUsersDraft().isEmpty());
        });
        verify(service).deleteUser("signum", "localhost", false, null);
        verify(service).deleteUser("signum", "localhost", true, null);
    }

    @Test
    void partialSaveCanBeRecheckedAgainstCurrentProfileAndRetried() throws Exception {
        when(service.provisionUser(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any()))
                .thenReturn(new MariadbProvisioningService.ProvisioningResult("signum@localhost",
                        MariadbProvisioningService.Status.FAILED, "Partial server failure.", true));
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", "stored", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("signum", "SELECT"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(step.performPrimaryAction(null, context));
            findComponent(step.getPanel(), JButton.class, "users.checkServer").doClick();
            assertEquals(MariaDBUsersStep.PRIMARY_LABEL, step.getPrimaryButtonLabel(context));
            assertNull(step.validate(context));
        });
        verify(service).refreshProfileDirectGrants(org.mockito.ArgumentMatchers.eq("signum"),
                org.mockito.ArgumentMatchers.eq("localhost"), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.isNull());
    }

    @Test
    void existingAccountUsesSavedPasswordAfterSave() throws Exception {
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", "stored", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("signum", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        when(service.provisionUser(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any()))
                .thenReturn(new MariadbProvisioningService.ProvisioningResult("signum@localhost",
                        MariadbProvisioningService.Status.EXISTED, null));
        assertFalse(step.performPrimaryAction(null, context));
        step.onExit(context);
        assertEquals("stored", context.getUsersDraft().get(0).password());
    }

    @Test
    void newPasswordUsesBuiltInRevealButton() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.LookAndFeel previous = javax.swing.UIManager.getLookAndFeel();
            Object previousReveal = javax.swing.UIManager.get("PasswordField.showRevealButton");
            try {
                assertTrue(com.formdev.flatlaf.FlatDarkLaf.setup());
                javax.swing.UIManager.put("PasswordField.showRevealButton", true);
                MariaDBUsersStep fresh = new MariaDBUsersStep(ignored -> service);
                javax.swing.JPasswordField password = findComponent(fresh.getPanel(),
                        javax.swing.JPasswordField.class, "users.newPassword");
                password.setText("retained-password");
                javax.swing.AbstractButton eye = findComponent(password, javax.swing.AbstractButton.class, null);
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
    void usersAndActionsFitAndScrollAtNarrowWidth() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int i = 0; i < 20; i++) assertTrue(step.addUser("user" + i, "localhost", ""));
            javax.swing.JFrame frame = new javax.swing.JFrame();
            try {
                frame.setContentPane(step.getPanel());
                frame.setSize(360, 700);
                frame.setVisible(true);
                frame.validate();
                javax.swing.JScrollPane scroll = findComponent(step.getPanel(), javax.swing.JScrollPane.class,
                        "users.scroll");
                assertTrue(scroll.getVerticalScrollBar().isVisible());
                javax.swing.JPanel row = findComponent(step.getPanel(), javax.swing.JPanel.class, "users.row");
                for (Component control : row.getComponents()) {
                    java.awt.Rectangle bounds = control.getBounds();
                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= row.getWidth(),
                            "Row control outside row: " + bounds + " in " + row.getSize());
                }
                javax.swing.JPanel grantRow = findComponent(step.getPanel(), javax.swing.JPanel.class,
                        "users.grant.row");
                for (Component control : grantRow.getComponents()) {
                    java.awt.Rectangle bounds = control.getBounds();
                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= grantRow.getWidth(),
                            "Grant control outside row: " + bounds + " in " + grantRow.getSize());
                }
                for (String name : List.of("users.newName", "users.newHost", "users.newPassword", "users.add")) {
                    Component control = findComponent(step.getPanel(), Component.class, name);
                    assertTrue(control.getWidth() >= 24, name + " must remain usable");
                    assertTrue(control.getX() >= 0
                            && control.getX() + control.getWidth() <= control.getParent().getWidth(),
                            name + " must fit its parent");
                }
                SearchMatchPanel search = findComponent(step.getPanel(), SearchMatchPanel.class, null);
                search.setSearchText("user");
                frame.validate();
                for (Component control : search.getComponents()) {
                    if (!control.isVisible()) continue;
                    assertTrue(control.getX() >= 0
                            && control.getX() + control.getWidth() <= search.getWidth(),
                            "Search control must fit when match navigation is visible");
                }
            } finally {
                frame.dispose();
            }
        });
    }

    @Test
    void searchStaysCompactAtNormalWizardWidth() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JFrame frame = new javax.swing.JFrame();
            try {
                frame.setContentPane(step.getPanel());
                frame.setSize(760, 700);
                frame.setVisible(true);
                SearchMatchPanel search = findComponent(step.getPanel(), SearchMatchPanel.class, null);
                assertEquals(search.getPreferredSize().width, search.getWidth());
                assertTrue(search.getWidth() < search.getParent().getWidth() / 2);
            } finally {
                frame.dispose();
            }
        });
    }

    private static void respondToConfirm(int answer) {
        Timer timer = new Timer(40, null);
        timer.addActionListener(event -> {
            for (Window window : Window.getWindows()) {
                if (window instanceof JDialog dialog && dialog.isShowing()
                        && dialog.getContentPane().getComponentCount() > 0) {
                    JOptionPane option = findComponent(dialog, JOptionPane.class, null);
                    if (option != null) {
                        timer.stop();
                        option.setValue(answer);
                        return;
                    }
                }
            }
        });
        timer.start();
    }

    private static <T extends Component> T findComponent(Container parent, Class<T> type, String name) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child) && (name == null || name.equals(child.getName()))) return type.cast(child);
            if (child instanceof Container container) {
                T found = findComponent(container, type, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void collectButtons(Container parent, List<JButton> buttons) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JButton button) buttons.add(button);
            if (child instanceof Container container) collectButtons(container, buttons);
        }
    }

    private static <T extends javax.swing.AbstractButton> T findNamedButton(
            Container parent, Class<T> type, String text) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child) && text.equals(type.cast(child).getText())) return type.cast(child);
            if (child instanceof Container container) {
                T found = findNamedButton(container, type, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void collectCombos(Container parent, List<JComboBox<?>> combos) {
        for (Component child : parent.getComponents()) {
            if (child instanceof JComboBox<?> combo) combos.add(combo);
            if (child instanceof Container container) collectCombos(container, combos);
        }
    }

    @Test
    @DisplayName("validate passes with the seeded grant, and fails without any user")
    void validateRequiresGrant() {
        assertNull(step.validate(context), "the default account has ALL on the first database");
        MariaDBUsersStep noUsers = new MariaDBUsersStep(contextParam -> service);
        assertNotNull(noUsers.validate(new WizardContext()), "no users → invalid");
    }

    @Test
    @DisplayName("primary action provisions the account (create + grant + flush) and advances (D5)")
    void createAndAdvance() throws Exception {
        boolean stay = step.performPrimaryAction(null, context);
        assertEquals(false, stay, "all provisioned → advance");
        assertEquals("signum", context.getPrimaryUser());
        assertEquals(PROFILE_NAME, context.getPrimaryDatabase());
        verify(service).provisionUser(org.mockito.ArgumentMatchers.eq("signum"),
                org.mockito.ArgumentMatchers.eq("localhost"), org.mockito.ArgumentMatchers.eq(""),
                org.mockito.ArgumentMatchers.eq(false), org.mockito.ArgumentMatchers.eq(java.util.Map.of("signum", "ALL")),
                any());
        verify(service).flushPrivileges(any());
        // D5.5: no more pending users → the default "Next" label
        assertNull(step.getPrimaryButtonLabel(context));
    }

    @Test
    void backNavigationRetainsSavedStateWithoutDuplicatingUsers() {
        assertFalse(step.performPrimaryAction(null, context));
        MariadbProfile.UserInfo saved = new MariadbProfile.UserInfo("id", "signum", "", "localhost");
        saved.grants.add(new MariadbProfile.UserGrant("signum", "ALL"));
        when(profile.getCreatedUsers()).thenReturn(List.of(saved));
        step.onExit(context);
        step.onEnter(context);
        step.onExit(context);
        assertEquals(1, context.getUsersDraft().size());
        assertNull(step.getPrimaryButtonLabel(context));

        context.setName("other");
        when(profile.getCreatedUsers()).thenReturn(List.of());
        step.onEnter(context);
        step.onExit(context);
        assertEquals(1, context.getUsersDraft().size());
        assertEquals(MariaDBUsersStep.PRIMARY_LABEL, step.getPrimaryButtonLabel(context));
    }

    @Test
    @DisplayName("partial failure: the failing account stays red, the step is kept (D5)")
    void partialFailureKeepsStep() throws Exception {
        AtomicInteger nodeCalls = new AtomicInteger();
        when(service.provisionUser(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any())).thenAnswer(inv -> {
                    String user = inv.getArgument(0);
                    return "node".equals(user) && nodeCalls.getAndIncrement() == 0
                            ? new MariadbProvisioningService.ProvisioningResult(user,
                                    MariadbProvisioningService.Status.FAILED, "denied", true)
                            : new MariadbProvisioningService.ProvisioningResult(user,
                                    MariadbProvisioningService.Status.CREATED, null);
                });
        step.addUser("node", "%", "pw1");
        boolean stay = step.performPrimaryAction(null, context);
        assertEquals(true, stay, "a failed account keeps the user on the step");
        assertEquals(MariaDBUsersStep.PRIMARY_LABEL, step.getPrimaryButtonLabel(context),
                "failed accounts must remain retryable");

        assertFalse(step.performPrimaryAction(null, context), "retry must create the failed account");
        assertEquals(2, nodeCalls.get());
        verify(service, org.mockito.Mockito.times(1)).provisionUser(org.mockito.ArgumentMatchers.eq("signum"),
                anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any());
        assertNull(step.getPrimaryButtonLabel(context));
    }

    @Test
    void externalStateFilterKeepsFailedAccountsVisible() throws Exception {
        when(service.provisionUser(anyString(), anyString(), anyString(), org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.anyMap(), any()))
                .thenReturn(new MariadbProvisioningService.ProvisioningResult(
                        "signum", MariadbProvisioningService.Status.FAILED, "denied", true));
        SwingUtilities.invokeAndWait(() -> step.setExternalStateFilter(false, false));
        assertTrue(step.performPrimaryAction(null, context));
        SwingUtilities.invokeAndWait(() -> {
            JPanel row = findComponent(step.getPanel(), JPanel.class, "users.row");
            assertNotNull(row);
            assertTrue(row.isVisible());
        });
    }

    @Test
    @DisplayName("the panel fits the narrow wizard (no horizontal overflow)")
    void narrowLayout() {
        javax.swing.JComponent panel = step.getPanel();
        int narrowWidth = 400;
        panel.setSize(narrowWidth, 10000);
        panel.doLayout();
        // The dialog itself is wider than 400 px; the panel must not force a
        // width far beyond the narrow target (no fixed wide sub-panels).
        assertTrue(panel.getPreferredSize().width <= narrowWidth + 80,
                "the preferred width must stay close to the narrow target (actual: "
                        + panel.getPreferredSize().width + " px)");
    }

    @Test
    @DisplayName("confirmExit allows leaving when the only row is the untouched default (§2.2)")
    void confirmExitAllowsLeavingWhenOnlyDefaultRowPresent() {
        // After onEnter with no saved users, the only row is the untouched
        // default suggestion (excluded by hasUnsavedChanges), so confirmExit
        // allows the exit without showing a dialog.
        assertFalse(step.hasUnsavedChanges(),
                "the untouched default user row is not a pending change");
        assertTrue(step.confirmExit(null, null),
                "confirmExit must allow leaving when there are no unsaved users");
    }
}