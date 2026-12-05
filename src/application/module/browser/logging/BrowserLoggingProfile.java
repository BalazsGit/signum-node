package application.module.browser.logging;

import application.utils.config.ModuleIds;
import application.utils.logging.ModuleLoggingProfile;

import java.util.Collections;
import java.util.Map;

/**
 * Legacy browser logging profile. Browser classes and the CEF engine use
 * static JVM-global loggers, so their levels are owned by the System profile
 * rather than assigned independently to node profiles. This legacy profile
 * has no runtime logging keys and is not registered by {@code BrowserModule}.
 *
 * @see application.utils.logging.ModuleLoggingProvider
 * @see BrowserLoggingProvider
 */
public class BrowserLoggingProfile extends ModuleLoggingProfile {

    public static final String MODULE_ID = ModuleIds.BROWSER;
    public static final String DISPLAY_NAME = "Browser";
    public static final String DESCRIPTION =
            "Browser logging is JVM-global and is configured under System.";

    @Override
    public String getModuleId() {
        return MODULE_ID;
    }

    @Override
    public String getDisplayName() {
        return DISPLAY_NAME;
    }

    @Override
    public String getDescription() {
        return DESCRIPTION;
    }

    /** No per-profile browser logger exists; global browser defaults live in SystemLoggingProfile. */
    @Override
    public Map<String, String> getDefaults() {
        return Collections.emptyMap();
    }

    @Override
    public String toString() {
        return "BrowserLoggingProfile{moduleId=" + getModuleId() + '}';
    }
}