package application.module.database.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import application.module.database.utils.DatabaseConfigurationUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * P3 (plan §5, MariaDBPanel): the onboarding empty state — with zero profiles
 * the container shows the "No MariaDB profiles yet" panel (the tabbed pane
 * hidden), and the first profile hides it (a profile tab appears instead).
 * <p>
 * The container is exercised against a temporary profile root (the
 * package-private test constructor), so the real {@code database/} tree is
 * untouched. The shared {@code settings.json} is backed up for the duration
 * of the suite (the D7 selected-profile writes) and restored afterwards.
 * </p>
 */
@DisplayName("MariaDBPanel onboarding (empty state)")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MariaDBPanelOnboardingTest {

    private static final Path SETTINGS = Path
            .of(DatabaseConfigurationUtils.DATABASE_BASE_DIR, "settings.json")
            .toAbsolutePath().normalize();
    private static final Path BACKUP = Path.of("build", "p3_settings_backup.json")
            .toAbsolutePath().normalize();
    private static boolean settingsExisted;

    @TempDir
    static Path root;

    private MariaDBPanel panel;

    @BeforeAll
    void backupSettings() throws IOException {
        if (Files.exists(SETTINGS)) {
            Files.createDirectories(BACKUP.getParent());
            Files.copy(SETTINGS, BACKUP, StandardCopyOption.REPLACE_EXISTING);
            settingsExisted = true;
        }
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
    }

    @AfterAll
    void restoreSettings() throws IOException {
        if (settingsExisted) {
            Files.copy(BACKUP, SETTINGS, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(BACKUP);
        } else {
            Files.deleteIfExists(SETTINGS);
        }
        DatabaseConfigurationUtils.clearGlobalSettingsCache();
        if (panel != null) {
            panel.dispose();
        }
    }

    private MariaDBPanel await(MariaDBPanel built, java.util.function.Predicate<MariaDBPanel> state,
            long timeoutMs) throws InterruptedException, java.lang.reflect.InvocationTargetException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (poll(built, state)) {
                return built;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for: " + state);
    }

    /** Runs the predicate on the EDT (Swing thread-safety). */
    private boolean poll(MariaDBPanel target, java.util.function.Predicate<MariaDBPanel> predicate)
            throws InterruptedException, java.lang.reflect.InvocationTargetException {
        final java.util.concurrent.atomic.AtomicBoolean result = new java.util.concurrent.atomic.AtomicBoolean(false);
        SwingUtilities.invokeAndWait(() -> result.set(predicate.test(target)));
        return result.get();
    }

    /**
     * Depth-first search over VISIBLE components (the root is exempt — the
     * test panels are never shown in a frame): does the tree contain a label
     * with the given text?
     */
    private static boolean containsText(Component component, String text) {
        return walkVisible(component, text, true);
    }

    private static boolean walkVisible(Component component, String text, boolean isRoot) {
        if (component == null) {
            return false;
        }
        if (!isRoot && !component.isVisible()) {
            return false;
        }
        if (component instanceof javax.swing.JLabel && text.equals(((javax.swing.JLabel) component).getText())) {
            return true;
        }
        if (component instanceof java.awt.Container) {
            for (Component child : ((java.awt.Container) component).getComponents()) {
                if (walkVisible(child, text, false)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    @Order(1)
    @DisplayName("zero profiles: the onboarding empty state is shown (tabbed pane hidden)")
    void zeroProfilesShowsOnboarding() throws Exception {
        // The temp root starts empty (no profile subdirectories).
        final MariaDBPanel[] holder = new MariaDBPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                jiconfont.swing.IconFontSwing.register(
                        jiconfont.icons.font_awesome.FontAwesome.getIconFont());
                holder[0] = new MariaDBPanel(root);
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        });
        panel = holder[0];

        MariaDBPanel settled = await(panel, p -> {
            javax.swing.JTabbedPane tabs = p.getProfileTabbedPane();
            return !tabs.isVisible(); // onboarding took the CENTER slot
        }, 10_000);

        assertTrue(containsText(settled, "No MariaDB profiles yet"),
                "the onboarding panel must carry its headline");
        assertFalse(settled.getProfileTabbedPane().isVisible(),
                "the (empty) tabbed pane must be hidden behind the onboarding");
    }

    @Test
    @Order(2)
    @DisplayName("the first profile hides the onboarding and shows a profile tab")
    void firstProfileHidesOnboarding() throws Exception {
        assertNotNull(panel, "the onboarding panel from the previous test is reused");
        Files.createDirectories(root.resolve("onboarded"));

        SwingUtilities.invokeAndWait(() -> panel.addProfileTab("onboarded"));

        MariaDBPanel settled = await(panel, p -> p.getProfileTabbedPane().getTabCount() >= 1, 5_000);
        assertEquals(1, settled.getProfileTabbedPane().getTabCount(),
                "the new profile must appear as a single tab");
        assertEquals("onboarded", settled.getProfileTabbedPane().getTitleAt(0));
        assertTrue(settled.getProfileTabbedPane().isVisible(),
                "the tabbed pane must be visible again");
        assertFalse(containsText(settled, "No MariaDB profiles yet"),
                "the onboarding must be gone once a profile exists");
    }
}