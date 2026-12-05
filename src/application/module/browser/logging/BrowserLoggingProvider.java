package application.module.browser.logging;

import application.utils.logging.ModuleLoggingProfile;
import application.utils.logging.ModuleLoggingProvider;

/**
 * Legacy browser logging provider. It is not registered at runtime because
 * browser and CEF loggers are JVM-global and are configured by the System profile.
 *
 * @see application.utils.logging.ModuleLoggingProvider
 */
public class BrowserLoggingProvider extends ModuleLoggingProvider {

    private final ModuleLoggingProfile profile = new BrowserLoggingProfile();

    @Override
    public ModuleLoggingProfile getProfile() {
        return profile;
    }
}