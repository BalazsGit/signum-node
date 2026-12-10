package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the new composed {@link MariaDBProfilePanel} (P2, plan §5/§3.3):
 * the tab composition and order (Console / Configuration / Logging), the
 * control-surface wiring (info bar over toolbar, both bound to the shared
 * {@link MariaDBServerTasks} bridge), the headerless legacy content inside
 * the Configuration tab, and the host-contract delegation (D3 name takeover).
 */
@DisplayName("MariaDBProfilePanel composition (P2)")
class MariaDBProfilePanelSectionsTest {

    private static final String PROFILE_NAME = "p2-sections";

    private static MariaDBProfilePanel panel;

    @BeforeAll
    static void setUp() throws Exception {
        AtomicReference<Throwable> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                IconFontSwing.register(FontAwesome.getIconFont());
                panel = new MariaDBProfilePanel(PROFILE_NAME);
            } catch (Throwable t) {
                error.set(t);
            }
        });
        if (error.get() != null) {
            throw new IllegalStateException("failed to construct the P2 panel", error.get());
        }
    }

    @AfterAll
    static void tearDown() {
        if (panel != null) {
            panel.dispose();
        }
    }

    @Test
    @DisplayName("the panel has the three plan tabs in order: Console, Configuration, Logging")
    void threeTabsInPlanOrder() {
        JTabbedPane tabs = panel.getTabs();
        assertEquals(3, tabs.getTabCount(), "exactly the three plan tabs");
        assertEquals("Console", tabs.getTitleAt(0));
        assertEquals("Configuration", tabs.getTitleAt(1));
        assertEquals("Logging", tabs.getTitleAt(2));
        assertEquals(0, tabs.getSelectedIndex(), "the console opens first");
    }

    @Test
    @DisplayName("info bar, tasks and facade all bind the SAME profile")
    void controlSurfaceWiring() {
        MariadbProfile profile = panel.getProfile();
        assertNotNull(profile, "the facade owns a profile");
        assertNotNull(panel.getInfoBar(), "the info bar is present");
        assertSame(profile, panel.getTasks().getProfile(),
                "the bridge drives the facade's profile");
        assertEquals(PROFILE_NAME, panel.getMariaDBProfileName());
    }

    @Test
    @DisplayName("the console tab is the MariaDBConsolePanel; the logging tab the adapter")
    void tabComponentsAreTheP2Panels() {
        JTabbedPane tabs = panel.getTabs();
        assertTrue(tabs.getComponentAt(0) instanceof MariaDBConsolePanel, "tab 0 = console");
        assertTrue(tabs.getComponentAt(2) instanceof DatabaseLoggingPanel, "tab 2 = logging");
        assertEquals(PROFILE_NAME, ((DatabaseLoggingPanel) tabs.getComponentAt(2)).getDatabaseProfileName(),
                "the logging tab is bound to the profile");
    }

    @Test
    @DisplayName("the Configuration tab hosts the legacy content in headerless mode")
    void configurationTabIsHeaderlessLegacyContent() {
        JComponent tab1 = (JComponent) panel.getTabs().getComponentAt(1);
        assertTrue(tab1 instanceof JScrollPane, "the tab is the scroll pane around the legacy content");
        JComponent view = (JComponent) ((JScrollPane) tab1).getViewport().getView();
        assertTrue(view instanceof MariaDBLegacyProfilePanel, "the scroll view is the legacy monolith");
        assertSame(panel.getProfile(), ((MariaDBLegacyProfilePanel) view).getProfile(),
                "legacy content and facade share the profile instance");
    }

    @Test
    @DisplayName("the host contract delegates to the legacy content")
    void facadeDelegatesHostContract() {
        assertNotNull(panel.getAllPropertyRows());
        assertNotNull(panel.getPropertyComponents());
        assertNotNull(panel.getValueSuppliers());
        assertNotNull(panel.getHelpTexts());
        assertNotNull(panel.getDefaultValues());
        assertNotNull(panel.getCurrentProfileSettings());
        panel.refreshUIColors(); // appearance refresh must not throw
        panel.updateUIFromData(); // data refresh must not throw
    }

    @Test
    @DisplayName("dispose releases the children without error")
    void disposeReleasesChildren() throws Exception {
        // A throwaway panel: the shared one stays alive for the other tests.
        AtomicReference<MariaDBProfilePanel> holder = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                holder.set(new MariaDBProfilePanel("p2-dispose"));
            } catch (Throwable t) {
                error.set(t);
            }
        });
        if (error.get() != null) {
            throw new IllegalStateException(error.get());
        }
        MariaDBProfilePanel disposable = holder.get();
        disposable.dispose();
        disposable.dispose(); // idempotent
        SwingUtilities.invokeAndWait(() -> {
        });
    }
}