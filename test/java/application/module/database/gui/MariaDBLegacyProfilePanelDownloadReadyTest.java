package application.module.database.gui;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.io.PathUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * Download readiness ({@link MariaDBLegacyProfilePanel#isDownloadReady()}) — the
 * gating condition the wizard uses to hold its primary "Download &amp; Install"
 * button disabled until the version list is fetched and a download for the
 * current OS is available.
 */
@DisplayName("MariaDBLegacyProfilePanel download readiness (wizard gating)")
class MariaDBLegacyProfilePanelDownloadReadyTest {

    @BeforeAll
    static void registerIconFont() {
        // The application registers the icon font at startup (AppearanceModule#init);
        // do the same here so the panel's status icons resolve.
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
    }

    @Test
    @DisplayName("readiness follows the download button and a flip notifies the registered state callback")
    void readinessFollowsTheDownloadButtonAndNotifiesTheWizard(@TempDir Path databaseDir) throws Exception {
        AtomicBoolean notified = new AtomicBoolean();
        try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
            paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                    .thenReturn(databaseDir);
            SwingUtilities.invokeAndWait(() -> {
                MariaDBLegacyProfilePanel panel = MariaDBLegacyProfilePanel.downloadContent("readiness-panel");
                assertFalse(panel.isDownloadReady(),
                        "a fresh panel (the version list is still being fetched) must not report ready");

                JButton download = new JButton("Download & Install");
                panel.setDownloadDatabaseBtn(download);
                panel.setStateChangeCallback(() -> notified.set(true));

                download.setEnabled(true);
                assertTrue(panel.isDownloadReady(),
                        "an available download must report ready");
                download.setEnabled(false);
                assertFalse(panel.isDownloadReady(),
                        "a lost download must drop readiness");
            });
            // Flush the EDT so the queued state callback (the wizard's refresh
            // path) is guaranteed to have run before the assertion.
            SwingUtilities.invokeAndWait(() -> { });
            assertTrue(notified.get(),
                    "a readiness flip must notify the registered state callback");
        }
    }
}