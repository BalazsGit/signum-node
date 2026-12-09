package application.module.database.gui;

import application.module.database.profile.SQLiteProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.gui.ConfigurationUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import javax.swing.JComboBox;
import java.awt.Font;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("SQLiteConfigurationPanel feature flag tooltip tests")
class SQLiteConfigurationPanelFeatureFlagTest {

    private Path createdProfile;

    @BeforeEach
    void setUp() throws Exception {
        String name = "test_flag_tooltip_" + System.nanoTime();
        createdProfile = Path.of(DatabaseConfigurationUtils.DATABASE_BASE_DIR, "SQLite", name)
                .toAbsolutePath().normalize();
        Files.createDirectories(createdProfile);
        Files.createFile(createdProfile.resolve("signum.sqlite.db"));
    }

    @AfterEach
    void cleanUp() throws Exception {
        ConfigurationUtils.SHOW_INIT_CUE = true;
        ConfigurationUtils.SHOW_DEFAULT_CUE = true;
        if (createdProfile != null && Files.exists(createdProfile)) {
            deleteRecursively(createdProfile);
        }
    }

    private SQLiteConfigurationPanel createPanelWithProfile() throws Exception {
        String name = createdProfile.getFileName().toString();
        AtomicReference<SQLiteConfigurationPanel> panelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
                SQLiteConfigurationPanel panel = new SQLiteConfigurationPanel();
                panel.loadProfile(name, new GlobalSettings());
                panelRef.set(panel);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        return panelRef.get();
    }

    @SuppressWarnings("unchecked")
    private static Object enumConstant(Class<?> enumClass, String name) throws Exception {
        for (Object constant : enumClass.getEnumConstants()) {
            if (((Enum<?>) constant).name().equals(name)) {
                return constant;
            }
        }
        throw new IllegalArgumentException("No enum constant " + name);
    }

    private static String invokePrivate(Object obj, String methodName, Class<?>[] paramTypes, Object... args)
            throws Exception {
        Method method = obj.getClass().getDeclaredMethod(methodName, paramTypes);
        method.setAccessible(true);
        return (String) method.invoke(obj, args);
    }

    @Test
    @DisplayName("buildValueTooltip: SHOW_DEFAULT_CUE=false suppresses 'Default value' line")
    void valueTooltipDefaultCueSuppressed() throws Exception {
        SQLiteConfigurationPanel panel = createPanelWithProfile();
        String key = SQLiteProfile.CFG_JOURNAL_MODE;
        String defaultValue = SQLiteProfile.DEFAULTS.get(key);
        assertNotNull(defaultValue, "test setup: journal-mode default must exist");

        Class<?> valueStatusClass = Class.forName(
                "application.module.database.gui.SQLiteConfigurationPanel$ValueStatus");
        Object savedStatus = enumConstant(valueStatusClass, "SAVED");

        ConfigurationUtils.SHOW_INIT_CUE = true;
        ConfigurationUtils.SHOW_DEFAULT_CUE = true;
        String withBoth = invokePrivate(panel, "buildValueTooltip",
                new Class<?>[]{String.class, String.class, String.class, valueStatusClass},
                key, defaultValue, defaultValue, savedStatus);
        assertTrue(withBoth.contains("Default value:"),
                "with SHOW_DEFAULT_CUE=true, 'Default value' line must be present");

        ConfigurationUtils.SHOW_DEFAULT_CUE = false;
        String defaultOff = invokePrivate(panel, "buildValueTooltip",
                new Class<?>[]{String.class, String.class, String.class, valueStatusClass},
                key, defaultValue, defaultValue, savedStatus);
        assertFalse(defaultOff.contains("Default value:"),
                "with SHOW_DEFAULT_CUE=false, 'Default value' line must be absent");
    }

    @Test
    @DisplayName("buildLabelTooltip: SHOW_DEFAULT_CUE=false suppresses 'Default value' line")
    void labelTooltipDefaultCueSuppressed() throws Exception {
        SQLiteConfigurationPanel panel = createPanelWithProfile();
        String key = SQLiteProfile.CFG_JOURNAL_MODE;
        String defaultValue = SQLiteProfile.DEFAULTS.get(key);
        assertNotNull(defaultValue, "test setup: journal-mode default must exist");

        Class<?> valueStatusClass = Class.forName(
                "application.module.database.gui.SQLiteConfigurationPanel$ValueStatus");
        Object savedStatus = enumConstant(valueStatusClass, "SAVED");

        ConfigurationUtils.SHOW_INIT_CUE = true;
        ConfigurationUtils.SHOW_DEFAULT_CUE = true;
        String withBoth = invokePrivate(panel, "buildLabelTooltip",
                new Class<?>[]{String.class, String.class, valueStatusClass},
                key, defaultValue, savedStatus);
        assertTrue(withBoth.contains("Default value:"),
                "with SHOW_DEFAULT_CUE=true, 'Default value' line must be present");

        ConfigurationUtils.SHOW_DEFAULT_CUE = false;
        String defaultOff = invokePrivate(panel, "buildLabelTooltip",
                new Class<?>[]{String.class, String.class, valueStatusClass},
                key, defaultValue, savedStatus);
        assertFalse(defaultOff.contains("Default value:"),
                "with SHOW_DEFAULT_CUE=false, 'Default value' line must be absent");
    }
    @Test
    @DisplayName("buildLabelTooltip: SHOW_INIT_CUE=false suppresses 'Init value' line")
    void labelTooltipInitCueSuppressed() throws Exception {
        SQLiteConfigurationPanel panel = createPanelWithProfile();
        String key = SQLiteProfile.CFG_JOURNAL_MODE;
        String defaultValue = SQLiteProfile.DEFAULTS.get(key);

        Class<?> valueStatusClass = Class.forName(
                "application.module.database.gui.SQLiteConfigurationPanel$ValueStatus");
        Object savedStatus = enumConstant(valueStatusClass, "SAVED");

        ConfigurationUtils.SHOW_INIT_CUE = true;
        ConfigurationUtils.SHOW_DEFAULT_CUE = true;

        ConfigurationUtils.SHOW_INIT_CUE = false;
        String initOff = invokePrivate(panel, "buildLabelTooltip",
                new Class<?>[]{String.class, String.class, valueStatusClass},
                key, defaultValue, savedStatus);
        assertFalse(initOff.contains("Init value:"),
                "with SHOW_INIT_CUE=false, 'Init value' line must be absent");
        assertTrue(initOff.contains("Default value:"),
                "default line unaffected by SHOW_INIT_CUE=false");
    }

    @Test
    @DisplayName("valueStateStyle: flags independently gate BOLD and ITALIC")
    void fontStyleFlagsIndependent() {
        assertTrue(ConfigurationUtils.SHOW_INIT_CUE);
        assertTrue(ConfigurationUtils.SHOW_DEFAULT_CUE);
        assertEquals(Font.BOLD | Font.ITALIC, ConfigurationUtils.valueStateStyle(true, true));

        ConfigurationUtils.SHOW_INIT_CUE = false;
        assertEquals(Font.ITALIC, ConfigurationUtils.valueStateStyle(true, true));
        assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(true, false));

        ConfigurationUtils.SHOW_INIT_CUE = true;
        ConfigurationUtils.SHOW_DEFAULT_CUE = false;
        assertEquals(Font.BOLD, ConfigurationUtils.valueStateStyle(true, true));
        assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(false, true));
    }

    @Test
    @DisplayName("rebuildStateAwareComboModel: SHOW_DEFAULT_CUE=false does not add extra default entry")
    void dropdownDefaultCueSuppressed() throws Exception {
        SQLiteConfigurationPanel panel = createPanelWithProfile();
        String key = SQLiteProfile.CFG_JOURNAL_MODE;
        String defaultValue = SQLiteProfile.DEFAULTS.get(key);
        assertNotNull(defaultValue, "test setup: journal-mode default must exist");

        @SuppressWarnings("unchecked")
        Map<String, javax.swing.JComponent> components = (Map<String, javax.swing.JComponent>) getField(
                panel, "propertyComponents");
        assertTrue(components.get(key) instanceof JComboBox<?>);
        JComboBox<String> combo = (JComboBox<String>) components.get(key);

        // Set the combo to a non-default value so the saved value differs from default
        SwingUtilities.invokeAndWait(() -> {
            combo.getEditor().setItem("DELETE");
        });

        // Count items with flags on
        ConfigurationUtils.SHOW_INIT_CUE = true;
        ConfigurationUtils.SHOW_DEFAULT_CUE = true;
        SwingUtilities.invokeAndWait(() -> {
            try {
                java.lang.reflect.Method rebuild = findRebuildMethod(panel);
                rebuild.setAccessible(true);
                rebuild.invoke(panel, combo);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        int countWithFlagOn = combo.getModel().getSize();

        // Disable default cue: the count should be <= (the default entry is not added)
        ConfigurationUtils.SHOW_DEFAULT_CUE = false;
        SwingUtilities.invokeAndWait(() -> {
            try {
                java.lang.reflect.Method rebuild = findRebuildMethod(panel);
                rebuild.setAccessible(true);
                rebuild.invoke(panel, combo);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        int countWithFlagOff = combo.getModel().getSize();

        // With flag off, the model should have the same or fewer items
        // (the default value is not added as an extra entry)
        assertTrue(countWithFlagOff <= countWithFlagOn,
                "with SHOW_DEFAULT_CUE=false, model size must not grow");
    }

    @Test
    @DisplayName("stateAwareDropdownRenderer: SHOW_INIT_CUE=false produces PLAIN font for init value")
    void rendererFontStyleFlagOff() throws Exception {
        ConfigurationUtils.SHOW_INIT_CUE = true;
        ConfigurationUtils.SHOW_DEFAULT_CUE = true;

        javax.swing.ListCellRenderer<Object> renderer = ConfigurationUtils.stateAwareDropdownRenderer(
                () -> "initValue", () -> "savedValue", () -> "defaultValue",
                () -> "initValue");

        final Object[] result = new Object[2];
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JList<Object> list = new javax.swing.JList<>(
                    new Object[]{"initValue", "other", "defaultValue"});
            result[0] = renderer.getListCellRendererComponent(list, "initValue", 0, false, false)
                    .getFont().getStyle();
            result[1] = renderer.getListCellRendererComponent(list, "other", 1, false, false)
                    .getFont().getStyle();
        });
        // With flags on: init value gets BOLD
        assertTrue(((Integer) result[0] & Font.BOLD) != 0, "with flag on, init value must be BOLD");

        // Disable init cue: init value should be PLAIN
        ConfigurationUtils.SHOW_INIT_CUE = false;
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JList<Object> list = new javax.swing.JList<>(
                    new Object[]{"initValue", "other"});
            result[0] = renderer.getListCellRendererComponent(list, "initValue", 0, false, false)
                    .getFont().getStyle();
        });
        assertFalse(((Integer) result[0] & Font.BOLD) != 0,
                "with SHOW_INIT_CUE=false, init value must NOT be BOLD");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, javax.swing.JComponent> getField(
            Object obj, String name) throws Exception {
        Field field = obj.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (Map<String, javax.swing.JComponent>) field.get(obj);
    }

    private static java.lang.reflect.Method findRebuildMethod(SQLiteConfigurationPanel panel) {
        try {
            return SQLiteConfigurationPanel.class.getDeclaredMethod(
                    "rebuildStateAwareComboModel", JComboBox.class);
        } catch (NoSuchMethodException e) {
            throw new RuntimeException(e);
        }
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (Files.isDirectory(path)) {
            try (var stream = Files.walk(path)) {
                stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
            }
        } else {
            Files.deleteIfExists(path);
        }
    }
}