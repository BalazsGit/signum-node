package application.module.node.gui.configuration;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.DatabaseConfigurationUtils.DbInstance;
import application.module.database.utils.DatabaseConfigurationUtils.DbProfile;
import application.module.database.utils.DatabaseConfigurationUtils.DbUser;
import application.module.node.gui.configuration.JdbcConfigurationPanel.JdbcState;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

class JdbcConfigurationPanelSelectedColorTest {
    private static final String MARIA_URL = "jdbc:mariadb://localhost:3306/app";
    private static final String POSTGRES_URL = "jdbc:postgresql://localhost:5432/app";
    private static final String SQLITE_URL = "jdbc:sqlite:file:./database/SQLite/app.db";

    @BeforeAll
    static void registerIcons() {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    void selectedColorRespectsFlagStatePriorityHoverAndDisabledControl() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            boolean oldFlag = ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR;
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "SQLite"))
                        .thenReturn(List.of());
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of());
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadManual(MARIA_URL, "", "");
                panel.setBaselines(state(SQLITE_URL), state(POSTGRES_URL));
                JComboBox<?> engine = (JComboBox<?>) panel.getEngineComboComponent();
                int maria = indexOf(engine, DatabaseEngine.MARIADB);
                int postgres = indexOf(engine, DatabaseEngine.POSTGRESQL);
                int sqlite = indexOf(engine, DatabaseEngine.SQLITE);

                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = false;
                panel.refreshColors();
                Color plainClosed = engine.getForeground();
                Color plainSelected = popupColor(engine, maria, false);
                Color plainHover = popupColor(engine, sqlite, true);

                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                panel.refreshColors();
                assertEquals(GuiColors.getSelected(), engine.getForeground());
                assertEquals(GuiColors.getSelected(), popupColor(engine, maria, false));
                assertEquals(plainHover, popupColor(engine, sqlite, true));
                assertEquals(GuiColors.getSaved(), popupColor(engine, sqlite, false));
                assertEquals(GuiColors.getApplied(), popupColor(engine, postgres, false));

                panel.setBaselines(state(MARIA_URL), state(POSTGRES_URL));
                panel.refreshColors();
                assertEquals(GuiColors.getSaved(), engine.getForeground());
                assertEquals(GuiColors.getSaved(), popupColor(engine, maria, false));
                panel.setBaselines(state(SQLITE_URL), state(MARIA_URL));
                panel.refreshColors();
                assertNotEquals(GuiColors.getSelected(), engine.getForeground());
                assertEquals(GuiColors.getApplied(), popupColor(engine, maria, false));

                panel.setBaselines(state(SQLITE_URL), state(POSTGRES_URL));
                engine.setEnabled(false);
                panel.refreshColors();
                assertEquals(plainClosed, engine.getForeground());
                assertNotEquals(GuiColors.getSelected(), popupColor(engine, maria, false));
                engine.setEnabled(true);
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = false;
                panel.refreshColors();
                assertEquals(plainClosed, engine.getForeground());
                assertEquals(plainSelected, popupColor(engine, maria, false));
            } finally {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = oldFlag;
            }
        });
    }

    @Test
    void editableSqliteSelectionDoesNotReceiveSelectedColor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            boolean oldFlag = ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR;
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "SQLite"))
                        .thenReturn(List.of());
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadManual(SQLITE_URL, "", "");
                panel.setBaselines(state(POSTGRES_URL), state(POSTGRES_URL));
                JComboBox<?> database = (JComboBox<?>) panel.getDbFileComboComponent();
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = false;
                panel.refreshColors();
                Color original = database.getForeground();
                Color originalItem = popupColor(database, database.getSelectedIndex(), false);
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                panel.refreshColors();
                assertEquals(original, database.getForeground());
                assertEquals(originalItem, popupColor(database, database.getSelectedIndex(), false));
            } finally {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = oldFlag;
            }
        });
    }

    @Test
    void linkedProfileDatabaseAndUserRespectSavedAndAppliedStates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            boolean oldFlag = ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR;
            DbProfile profile = new DbProfile();
            DbInstance database = new DbInstance();
            database.name = "app";
            database.url = MARIA_URL;
            DbUser user = new DbUser();
            user.username = "node";
            database.users.add(user);
            profile.databases.add(database);
            try (MockedStatic<DatabaseConfigurationUtils> utils =
                    mockStatic(DatabaseConfigurationUtils.class, CALLS_REAL_METHODS)) {
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "SQLite"))
                        .thenReturn(List.of());
                utils.when(() -> DatabaseConfigurationUtils.getProfileNames("./conf", "MariaDB"))
                        .thenReturn(List.of("first"));
                utils.when(() -> DatabaseConfigurationUtils.loadProfile("./conf", "MariaDB", "first"))
                        .thenReturn(profile);
                JdbcConfigurationPanel panel = new JdbcConfigurationPanel("./conf", null, null);
                panel.loadManual(MARIA_URL, "", "");
                panel.requestLinkMode(true);
                JComboBox<?> profiles = (JComboBox<?>) panel.getProfileComboComponent();
                JComboBox<?> databases = (JComboBox<?>) panel.getDbFileComboComponent();
                JComboBox<?> users = findSelectedUser(panel);
                if (users == null) {
                    throw new AssertionError("Missing selected user combo");
                }
                JdbcState other = new JdbcState("MariaDB:other",
                        "jdbc:mariadb://localhost:3306/other", "other", "");
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = true;
                panel.setBaselines(other, other);
                panel.refreshColors();
                for (JComboBox<?> combo : List.of(profiles, databases, users)) {
                    assertEquals(GuiColors.getSelected(), combo.getForeground());
                    assertEquals(GuiColors.getSelected(), popupColor(combo, combo.getSelectedIndex(), false));
                }

                JdbcState selected = new JdbcState("MariaDB:first", MARIA_URL, "node", "");
                panel.setBaselines(selected, other);
                panel.refreshColors();
                for (JComboBox<?> combo : List.of(profiles, databases, users)) {
                    assertEquals(GuiColors.getSaved(), combo.getForeground());
                    assertEquals(GuiColors.getSaved(), popupColor(combo, combo.getSelectedIndex(), false));
                }
                panel.setBaselines(other, selected);
                panel.refreshColors();
                for (JComboBox<?> combo : List.of(profiles, databases, users)) {
                    assertNotEquals(GuiColors.getSelected(), combo.getForeground());
                    assertEquals(GuiColors.getApplied(), popupColor(combo, combo.getSelectedIndex(), false));
                }
            } finally {
                ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR = oldFlag;
            }
        });
    }

    private static JComboBox<?> findSelectedUser(Container parent) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JComboBox<?> combo && combo.getSelectedItem() instanceof DbUser) {
                return combo;
            }
            if (component instanceof Container child) {
                JComboBox<?> combo = findSelectedUser(child);
                if (combo != null) {
                    return combo;
                }
            }
        }
        return null;
    }

    private static JdbcState state(String url) {
        return new JdbcState("", url, "", "");
    }

    private static int indexOf(JComboBox<?> combo, Object item) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (item.equals(combo.getItemAt(i))) {
                return i;
            }
        }
        throw new AssertionError("Missing combo item: " + item);
    }

    private static <T> Color popupColor(JComboBox<T> combo, int index, boolean highlighted) {
        return combo.getRenderer().getListCellRendererComponent(
                new JList<>(), combo.getItemAt(index), index, highlighted, false).getForeground();
    }
}
