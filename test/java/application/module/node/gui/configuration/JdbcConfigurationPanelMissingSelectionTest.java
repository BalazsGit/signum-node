package application.module.node.gui.configuration;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.DatabaseConfigurationUtils.DbInstance;
import application.module.database.utils.DatabaseConfigurationUtils.DbProfile;
import application.module.database.utils.DatabaseConfigurationUtils.DbUser;
import application.module.node.profile.ProfileConfig;
import application.module.node.props.Props;
import application.utils.gui.GuiColors;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

class JdbcConfigurationPanelMissingSelectionTest {
    private static final String URL = "jdbc:mariadb://localhost:3306/app";

    @BeforeAll
    static void registerIcons() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    void warningsFollowAvailableDatabaseAndUserAndBlockSave() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DbProfile profile = new DbProfile();
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of("empty"));
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "empty"))
                        .thenReturn(profile);
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadManual(URL, "", "");
                panel.requestLinkMode(true);
                JLabel databaseWarning = warning(panel, "jdbc.missingDatabase");
                JLabel userWarning = warning(panel, "jdbc.missingUser");
                assertTrue(panel.isLinkedMode());
                assertEquals("Select a database.", databaseWarning.getText());
                assertEquals("Select a user.", userWarning.getText());
                assertEquals(GuiColors.getContrastRed(), databaseWarning.getForeground());
                assertEquals(GuiColors.getContrastRed(), userWarning.getForeground());
                assertTrue(databaseWarning.isVisible());
                assertTrue(userWarning.isVisible());
                assertNotNull(panel.getValidationError(), "the incomplete linked profile blocks the save");
                int heightWithWarnings = panel.getPreferredSize().height;
                panel.setSize(300, heightWithWarnings);
                panel.doLayout();
                assertTrue(databaseWarning.getWidth() <= panel.getWidth());
                assertTrue(databaseWarning.getWidth() >= databaseWarning.getPreferredSize().width);
                assertTrue(userWarning.getWidth() >= userWarning.getPreferredSize().width);
                assertTrue(userWarning.getY() >= databaseWarning.getY() + databaseWarning.getHeight());

                DbInstance database = new DbInstance();
                database.name = "app";
                database.url = URL;
                profile.databases.add(database);
                panel.refreshProfiles();
                assertFalse(databaseWarning.isVisible());
                assertTrue(userWarning.isVisible());
                assertEquals("No user is available for the selected database.", userWarning.getToolTipText());
                assertNotNull(panel.getValidationError(), "the missing user still blocks the save");

                DbUser user = new DbUser();
                user.username = "node";
                database.users.add(user);
                panel.refreshProfiles();
                assertFalse(databaseWarning.isVisible());
                assertFalse(userWarning.isVisible());
                assertNull(panel.getValidationError(), "the complete linked profile is saveable");
                assertTrue(panel.getPreferredSize().height < heightWithWarnings);
                assertEquals("node", panel.getUsername());

                panel.loadManual(URL, "manual", "");
                assertFalse(databaseWarning.isVisible());
                assertFalse(userWarning.isVisible());
            }
        });
    }

    @Test
    void unreadableProfileIsNotReportedAsAnEmptyDatabaseList() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<DbProfile> loaded = new AtomicReference<>(new DbProfile());
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of("empty"));
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "empty"))
                        .thenAnswer(invocation -> loaded.get());
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadManual(URL, "", "");
                panel.requestLinkMode(true);
                loaded.set(null);
                panel.refreshProfiles();
                JLabel databaseWarning = warning(panel, "jdbc.missingDatabase");
                assertTrue(databaseWarning.isVisible());
                assertTrue(databaseWarning.getText().contains("Cannot load the linked profile."));
                assertEquals("MariaDB:empty", panel.getUnresolvedRecordedLink());
                assertFalse(warning(panel, "jdbc.missingUser").isVisible());
                loaded.set(new DbProfile());
                panel.requestLinkMode(true);
                assertEquals("Select a database.", databaseWarning.getText());
                assertTrue(warning(panel, "jdbc.missingUser").isVisible());
            }
        });
    }

    @Test
    void transientRefreshFailurePreservesSelectedConnectionAndSupportsRetry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<DbProfile> loaded = new AtomicReference<>(completeProfile());
            AtomicReference<String> notifiedLink = new AtomicReference<>();
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of("first"));
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "first"))
                        .thenAnswer(invocation -> loaded.get());
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null,
                        (source, state) -> notifiedLink.set(source.getUnresolvedRecordedLink()));
                panel.loadInitial("MariaDB:first", URL, "node", "secret");
                assertTrue(panel.isLinkedMode());
                loaded.set(null);
                panel.refreshProfiles();
                assertFalse(panel.isLinkedMode());
                assertEquals(URL, panel.getJdbcUrl());
                assertEquals("node", panel.getUsername());
                assertEquals("secret", panel.getPassword());
                assertEquals("MariaDB:first", panel.getUnresolvedRecordedLink());
                assertEquals("MariaDB:first", notifiedLink.get());
                assertTrue(warning(panel, "jdbc.missingDatabase").isVisible());
                loaded.set(completeProfile());
                panel.requestLinkMode(true);
                assertTrue(panel.isLinkedMode());
                assertEquals("MariaDB:first", panel.getLink());
                assertEquals("", panel.getUnresolvedRecordedLink());
                assertEquals("", notifiedLink.get());
                assertEquals("secret", panel.getPassword());
                assertFalse(warning(panel, "jdbc.missingDatabase").isVisible());
            }
        });
    }

    @Test
    void deletedProfileDoesNotSwitchToAnotherDuringRefresh() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<List<String>> profiles = new AtomicReference<>(List.of("first", "other"));
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenAnswer(invocation -> profiles.get());
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "first"))
                        .thenReturn(completeProfile());
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadInitial("MariaDB:first", URL, "node", "secret");
                profiles.set(List.of("other"));
                panel.refreshProfiles();
                assertFalse(panel.isLinkedMode());
                assertEquals("", panel.getProfileName());
                assertEquals("MariaDB:first", panel.getUnresolvedRecordedLink());
                assertEquals(URL, panel.getJdbcUrl());
                assertEquals("secret", panel.getPassword());
                assertTrue(warning(panel, "jdbc.missingDatabase").isVisible());
            }
        });
    }

    @Test
    void corruptPortableProfileShowsLoadFailureInsteadOfMissingSelections(@TempDir Path temp) throws Exception {
        Path profileDir = temp.resolve("MariaDB").resolve("corrupt");
        Files.createDirectories(profileDir);
        Files.writeString(profileDir.resolve("profile.json"),
                "{\"createdDatabases\":[{\"id\":\"db1\",\"name\":\"app\"}],\"createdUsers\":[5]}");
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(temp);
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadManual(URL, "", "");
                panel.requestLinkMode(true);
                assertTrue(panel.isLinkedMode());
                assertEquals("Cannot load the selected profile.", warning(panel, "jdbc.missingDatabase").getText());
                assertTrue(warning(panel, "jdbc.missingDatabase").isVisible());
                assertFalse(warning(panel, "jdbc.missingUser").isVisible());
                panel.loadInitial("MariaDB:corrupt", URL, "node", "secret");
                assertFalse(panel.isLinkedMode());
                assertEquals("MariaDB:corrupt", panel.getUnresolvedRecordedLink());
                assertEquals(URL, panel.getJdbcUrl());
                assertEquals("node", panel.getUsername());
                assertEquals("secret", panel.getPassword());
                assertTrue(warning(panel, "jdbc.missingDatabase").getText()
                        .contains("Cannot load the linked profile."));
            }
        });
    }

    @Test
    void missingRecordedLinkPreservesConnectionUntilExplicitManualChoice() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<String> notifiedLink = new AtomicReference<>();
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of());
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "missing"))
                        .thenReturn(null);
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null,
                        (source, state) -> notifiedLink.set(source.getUnresolvedRecordedLink()));
                panel.loadInitial("MariaDB:missing", URL, "node", "secret");
                assertFalse(panel.isLinkedMode());
                assertEquals(URL, panel.getJdbcUrl());
                assertEquals("node", panel.getUsername());
                assertEquals("secret", panel.getPassword());
                assertEquals("MariaDB:missing", panel.getUnresolvedRecordedLink());
                JLabel warning = warning(panel, "jdbc.missingDatabase");
                assertTrue(warning.isVisible());
                assertTrue(warning.getText().contains("Cannot load the linked profile."));
                assertTrue(warning.getText().contains("Connection shown in Custom mode."));
                assertTrue(warning.getText().contains("Select Custom to remove the link."));
                assertTrue(warning.getToolTipText().contains("MariaDB:missing"));
                assertFalse(warning(panel, "jdbc.missingUser").isVisible());
                assertNull(panel.getValidationError());
                panel.setSize(300, panel.getPreferredSize().height);
                panel.doLayout();
                assertTrue(warning.getWidth() >= warning.getPreferredSize().width);
                assertTrue(warning.getWidth() <= panel.getWidth());
                panel.requestLinkMode(true);
                assertEquals("MariaDB:missing", panel.getUnresolvedRecordedLink());
                assertTrue(warning.isVisible());
                panel.requestLinkMode(false);
                assertEquals("", panel.getUnresolvedRecordedLink());
                assertEquals("", notifiedLink.get());
                assertFalse(warning.isVisible());
                assertEquals("secret", panel.getPassword());
            }
        });
    }

    @Test
    void profileDisappearingDuringLoadRetainsSavedCredentials() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int successfulReads : List.of(1, 2)) {
                DbProfile profile = new DbProfile();
                try (MockedStatic<DatabaseConfigurationUtils> utils =
                        mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                    utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                            .thenReturn(List.of("changing"));
                    java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
                    utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "changing"))
                            .thenAnswer(invocation -> reads.getAndIncrement() < successfulReads ? profile : null);
                    JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                    panel.loadInitial("MariaDB:changing", URL, "node", "saved-secret");
                    assertFalse(panel.isLinkedMode());
                    assertEquals(URL, panel.getJdbcUrl());
                    assertEquals("node", panel.getUsername());
                    assertEquals("saved-secret", panel.getPassword());
                    assertEquals("MariaDB:changing", panel.getUnresolvedRecordedLink());
                    assertTrue(warning(panel, "jdbc.missingDatabase").isVisible());
                }
            }
        });
    }

    @Test
    void restoredOrReplacedProfileClearsRecordedLinkWarning() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<DbProfile> loaded = new AtomicReference<>();
            DbProfile replacement = completeProfile();
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of("first", "replacement"));
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "first"))
                        .thenAnswer(invocation -> loaded.get());
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "replacement"))
                        .thenReturn(replacement);
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadInitial("MariaDB:first", URL, "node", "secret");
                assertTrue(warning(panel, "jdbc.missingDatabase").isVisible());
                panel.requestLinkMode(true);
                assertFalse(panel.isLinkedMode());
                assertEquals(URL, panel.getJdbcUrl());
                assertEquals("node", panel.getUsername());
                assertEquals("secret", panel.getPassword());
                assertEquals("MariaDB:first", panel.getUnresolvedRecordedLink());
                loaded.set(new DbProfile());
                panel.requestLinkMode(true);
                assertTrue(panel.isLinkedMode());
                assertEquals("", panel.getUnresolvedRecordedLink());
                assertEquals("Select a database.", warning(panel, "jdbc.missingDatabase").getText());
                assertTrue(warning(panel, "jdbc.missingUser").isVisible());
                ((JComboBox<?>) panel.getProfileComboComponent()).setSelectedItem("replacement");
                assertFalse(warning(panel, "jdbc.missingDatabase").isVisible());
                assertFalse(warning(panel, "jdbc.missingUser").isVisible());
                assertEquals("MariaDB:replacement", panel.getLink());
                panel.loadManual(URL, "manual", "password");
                assertFalse(warning(panel, "jdbc.missingDatabase").isVisible());
            }
        });
    }

    @Test
    void missingProfileInDiscoveryDoesNotSelectAnotherProfile() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of("other"));
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "missing"))
                        .thenReturn(completeProfile());
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadInitial("MariaDB:missing", URL, "node", "secret");
                assertFalse(panel.isLinkedMode());
                assertEquals("MariaDB:missing", panel.getUnresolvedRecordedLink());
                assertEquals(URL, panel.getJdbcUrl());
                assertEquals("secret", panel.getPassword());
                assertTrue(warning(panel, "jdbc.missingDatabase").isVisible());
            }
        });
    }

    @Test
    void failedLinkRequestKeepsManualPasswordWithoutInventingAnAssignment() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "missing"))
                        .thenReturn(null);
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadManual(URL, "node", "secret");
                panel.applyLink("MariaDB:missing", URL, "node");
                assertFalse(panel.isLinkedMode());
                assertEquals(URL, panel.getJdbcUrl());
                assertEquals("node", panel.getUsername());
                assertEquals("secret", panel.getPassword());
                assertEquals("", panel.getUnresolvedRecordedLink());
                assertTrue(warning(panel, "jdbc.missingDatabase").isVisible());
                assertFalse(warning(panel, "jdbc.missingDatabase").getText().contains("remove the link"));
            }
        });
    }

    @Test
    void unrelatedSaveRetainsUnresolvedRecordedAssignment() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS);
                    var configs = mockConstruction(ProfileConfig.class)) {
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "missing"))
                        .thenReturn(null);
                JdbcConfigurationPanel jdbc = new JdbcConfigurationPanel("./conf", null, null);
                jdbc.loadInitial("MariaDB:missing", URL, "node", "secret");
                NodeConfigurationPanel host = mock(NodeConfigurationPanel.class, CALLS_REAL_METHODS);
                JPanel wrapper = new JPanel();
                wrapper.putClientProperty("profilePanel", jdbc);
                Map<String, javax.swing.JComponent> components = new HashMap<>();
                components.put(Props.DB_URL.getName(), wrapper);
                Field field = NodeConfigurationPanel.class.getDeclaredField("propertyComponents");
                field.setAccessible(true);
                field.set(host, components);
                Method save = NodeConfigurationPanel.class.getDeclaredMethod("saveDatabaseAssignment", String.class);
                save.setAccessible(true);
                save.invoke(host, "node-profile");
                verify(configs.constructed().get(0))
                        .setDatabaseProfileLink("node-profile", "MariaDB:missing");
                jdbc.requestLinkMode(false);
                save.invoke(host, "node-profile");
                verify(configs.constructed().get(1)).setDatabaseProfileLink("node-profile", null);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static DbProfile completeProfile() {
        DbProfile profile = new DbProfile();
        DbInstance instance = new DbInstance();
        instance.name = "app";
        instance.url = URL;
        DbUser user = new DbUser();
        user.username = "node";
        user.password = "secret";
        instance.users.add(user);
        profile.databases.add(instance);
        return profile;
    }

    @Test
    void changingDatabaseProfileAndEngineUpdatesWarnings() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DbProfile profile = new DbProfile();
            DbInstance complete = new DbInstance();
            complete.name = "app";
            complete.url = URL;
            DbUser user = new DbUser();
            user.username = "node";
            complete.users.add(user);
            DbInstance withoutUser = new DbInstance();
            withoutUser.name = "other";
            withoutUser.url = "jdbc:mariadb://localhost:3306/other";
            profile.databases.add(complete);
            profile.databases.add(withoutUser);
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of("first", "empty"));
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "first"))
                        .thenReturn(profile);
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "empty"))
                        .thenReturn(new DbProfile());
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "PostgreSQL"))
                        .thenReturn(List.of("postgres"));
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "PostgreSQL", "postgres"))
                        .thenReturn(new DbProfile());
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadManual(URL, "", "");
                panel.requestLinkMode(true);
                JLabel databaseWarning = warning(panel, "jdbc.missingDatabase");
                JLabel userWarning = warning(panel, "jdbc.missingUser");
                assertFalse(databaseWarning.isVisible());
                assertFalse(userWarning.isVisible());
                ((JComboBox<?>) panel.getDbFileComboComponent()).setSelectedIndex(1);
                assertFalse(databaseWarning.isVisible());
                assertTrue(userWarning.isVisible());
                ((JComboBox<?>) panel.getProfileComboComponent()).setSelectedItem("empty");
                assertTrue(databaseWarning.isVisible());
                assertTrue(userWarning.isVisible());
                panel.loadManual("jdbc:postgresql://localhost:5432/app", "", "");
                panel.requestLinkMode(true);
                assertTrue(panel.isLinkedMode());
                assertFalse(databaseWarning.isVisible());
                assertFalse(userWarning.isVisible());
                panel.loadManual("jdbc:sqlite:file:./database/SQLite/example.db", "", "");
                assertFalse(databaseWarning.isVisible());
                assertFalse(userWarning.isVisible());
            }
        });
    }

    private static JLabel warning(JdbcConfigurationPanel panel, String name) {
        for (Component component : panel.getComponents()) {
            if (component instanceof JLabel label && name.equals(label.getName())) {
                return label;
            }
        }
        throw new AssertionError("Missing warning: " + name);
    }
}
