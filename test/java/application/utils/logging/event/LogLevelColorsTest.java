package application.utils.logging.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Color;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link LogLevelColors}.
 */
@DisplayName("LogLevelColors Tests")
class LogLevelColorsTest {

    @Test
    @DisplayName("INFO color is null (the default foreground)")
    void infoColor_IsNull() {
        assertNull(LogLevelColors.INFO);
        assertNull(LogLevelColors.colorFor(LogLevel.INFO));
    }

    @Test
    @DisplayName("ERROR/WARN/DEBUG/TRACE colors are defined")
    void otherColors_AreDefined() {
        assertEquals(new Color(244, 86, 93), LogLevelColors.ERROR);
        assertEquals(new Color(255, 187, 0), LogLevelColors.WARN);
        assertEquals(new Color(160, 160, 160), LogLevelColors.DEBUG);
        assertEquals(new Color(160, 160, 160), LogLevelColors.TRACE);
    }

    @Test
    @DisplayName("colorFor maps each level to its color")
    void colorFor_MapsLevels() {
        assertEquals(LogLevelColors.ERROR, LogLevelColors.colorFor(LogLevel.ERROR));
        assertEquals(LogLevelColors.WARN, LogLevelColors.colorFor(LogLevel.WARN));
        assertEquals(LogLevelColors.DEBUG, LogLevelColors.colorFor(LogLevel.DEBUG));
        assertEquals(LogLevelColors.DEBUG, LogLevelColors.colorFor(LogLevel.TRACE));
        assertNull(LogLevelColors.colorFor(LogLevel.INFO));
        assertNull(LogLevelColors.colorFor(LogLevel.OFF));
    }

    @Test
    @DisplayName("colorFor(null) falls back to the INFO (default) color")
    void colorFor_NullInput_UsesDefault() {
        assertNull(LogLevelColors.colorFor(null));
    }
}
