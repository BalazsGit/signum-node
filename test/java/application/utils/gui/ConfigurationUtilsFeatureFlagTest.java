package application.utils.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Font;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Tests the {@link ConfigurationUtils#SHOW_INIT_CUE} and
 * {@link ConfigurationUtils#SHOW_DEFAULT_CUE} feature flags:
 * verifying that each flag independently controls its BOLD (init) or
 * ITALIC (default) cue through the central {@link ConfigurationUtils#valueStateStyle}
 * method, which all panels and renderers delegate to.
 */
@DisplayName("ConfigurationUtils feature flag tests")
class ConfigurationUtilsFeatureFlagTest {

    @AfterEach
    void restoreDefaults() {
        ConfigurationUtils.SHOW_INIT_CUE = true;
        ConfigurationUtils.SHOW_DEFAULT_CUE = true;
    }

    @Nested
    @DisplayName("valueStateStyle with both flags enabled (default)")
    class BothFlagsEnabled {

        @Test
        @DisplayName("neither cue: plain")
        void neither() {
            assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(false, false));
        }

        @Test
        @DisplayName("init only: BOLD")
        void initOnly() {
            assertEquals(Font.BOLD, ConfigurationUtils.valueStateStyle(true, false));
        }

        @Test
        @DisplayName("default only: ITALIC")
        void defaultOnly() {
            assertEquals(Font.ITALIC, ConfigurationUtils.valueStateStyle(false, true));
        }

        @Test
        @DisplayName("both: BOLD + ITALIC")
        void both() {
            int style = ConfigurationUtils.valueStateStyle(true, true);
            assertEquals(Font.BOLD | Font.ITALIC, style);
        }
    }

    @Nested
    @DisplayName("valueStateStyle with SHOW_INIT_CUE disabled")
    class InitCueDisabled {

        @Test
        @DisplayName("init matches: no BOLD (flag suppresses)")
        void initSuppressed() {
            ConfigurationUtils.SHOW_INIT_CUE = false;
            assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(true, false));
        }

        @Test
        @DisplayName("default matches: ITALIC still applies")
        void defaultStillWorks() {
            ConfigurationUtils.SHOW_INIT_CUE = false;
            assertEquals(Font.ITALIC, ConfigurationUtils.valueStateStyle(false, true));
        }

        @Test
        @DisplayName("both match: only ITALIC (BOLD suppressed)")
        void bothOnlyItalic() {
            ConfigurationUtils.SHOW_INIT_CUE = false;
            assertEquals(Font.ITALIC, ConfigurationUtils.valueStateStyle(true, true));
        }
    }

    @Nested
    @DisplayName("valueStateStyle with SHOW_DEFAULT_CUE disabled")
    class DefaultCueDisabled {

        @Test
        @DisplayName("default matches: no ITALIC (flag suppresses)")
        void defaultSuppressed() {
            ConfigurationUtils.SHOW_DEFAULT_CUE = false;
            assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(false, true));
        }

        @Test
        @DisplayName("init matches: BOLD still applies")
        void initStillWorks() {
            ConfigurationUtils.SHOW_DEFAULT_CUE = false;
            assertEquals(Font.BOLD, ConfigurationUtils.valueStateStyle(true, false));
        }

        @Test
        @DisplayName("both match: only BOLD (ITALIC suppressed)")
        void bothOnlyBold() {
            ConfigurationUtils.SHOW_DEFAULT_CUE = false;
            assertEquals(Font.BOLD, ConfigurationUtils.valueStateStyle(true, true));
        }
    }

    @Nested
    @DisplayName("valueStateStyle with both flags disabled")
    class BothFlagsDisabled {

        @Test
        @DisplayName("init matches: plain")
        void initSuppressed() {
            ConfigurationUtils.SHOW_INIT_CUE = false;
            ConfigurationUtils.SHOW_DEFAULT_CUE = false;
            assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(true, false));
        }

        @Test
        @DisplayName("default matches: plain")
        void defaultSuppressed() {
            ConfigurationUtils.SHOW_INIT_CUE = false;
            ConfigurationUtils.SHOW_DEFAULT_CUE = false;
            assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(false, true));
        }

        @Test
        @DisplayName("both match: plain")
        void bothSuppressed() {
            ConfigurationUtils.SHOW_INIT_CUE = false;
            ConfigurationUtils.SHOW_DEFAULT_CUE = false;
            assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(true, true));
        }
    }

    @Nested
    @DisplayName("flags are independent (cross-check)")
    class Independence {

        @Test
        @DisplayName("disabling INIT does not affect DEFAULT and vice versa")
        void independence() {
            // Default: both on
            assertEquals(Font.BOLD | Font.ITALIC, ConfigurationUtils.valueStateStyle(true, true));

            // Disable init only
            ConfigurationUtils.SHOW_INIT_CUE = false;
            assertEquals(Font.ITALIC, ConfigurationUtils.valueStateStyle(true, true));
            assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(true, false));

            // Re-enable init, disable default
            ConfigurationUtils.SHOW_INIT_CUE = true;
            ConfigurationUtils.SHOW_DEFAULT_CUE = false;
            assertEquals(Font.BOLD, ConfigurationUtils.valueStateStyle(true, true));
            assertEquals(Font.PLAIN, ConfigurationUtils.valueStateStyle(false, true));

            // Both back on
            ConfigurationUtils.SHOW_DEFAULT_CUE = true;
            assertEquals(Font.BOLD | Font.ITALIC, ConfigurationUtils.valueStateStyle(true, true));
        }
    }
}