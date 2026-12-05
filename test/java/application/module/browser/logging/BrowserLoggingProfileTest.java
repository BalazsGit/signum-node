package application.module.browser.logging;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link BrowserLoggingProfile}.
 * <p>
 * Browser and CEF loggers are JVM-global and belong to the System scope.
 */
@DisplayName("BrowserLoggingProfile Tests")
class BrowserLoggingProfileTest {

    @Test
    @DisplayName("the legacy browser profile has no runtime logger defaults")
    void defaultsAreEmptyBecauseBrowserLoggingIsSystemScoped() {
        assertTrue(new BrowserLoggingProfile().getDefaults().isEmpty(),
                "static browser and CEF loggers are configured through the System profile");
    }
}
