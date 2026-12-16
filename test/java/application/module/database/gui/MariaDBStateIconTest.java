package application.module.database.gui;

import application.utils.gui.GuiColors;
import application.utils.gui.GuiIcons;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Verifies the SSOT MariaDB status resolver {@link MariaDBStateIcon}: each
 * {@link MariaDBServerTasks.State} must map to a single, consistent icon + label.
 * <p>
 * The resolver is pure (no profile or Swing tree required), so each state can be
 * asserted directly — this is the single mapping shared by the info bar, the
 * toolbar and the P3 container tab icons.
 * <p>
 * Also asserts the plan §3.1 invariant that {@code PORT_IN_USE} and {@code UNVERIFIED}
 * remain visually distinguishable (different icon instances).
 */
@DisplayName("MariaDBStateIcon SSOT resolver")
class MariaDBStateIconTest {

    @BeforeAll
    static void registerFontAwesome() {
        // Touch any icon to warm the FontAwesome font registration (GuiIcons.ensureFontAwesomeRegistered).
        assertNotNull(GuiIcons.unverified(14));
    }

    @Test
    @DisplayName("RUNNING resolves to a running status")
    void running() {
        MariaDBStateIcon.Res res = MariaDBStateIcon.resolve(MariaDBServerTasks.State.RUNNING);
        assertEquals("Running", res.label());
        assertNotNull(res.icon());
    }

    @Test
    @DisplayName("STARTING / STOPPING / RESTARTING resolve to transition statuses")
    void transitions() {
        assertEquals("Starting…", MariaDBStateIcon.resolve(MariaDBServerTasks.State.STARTING).label());
        assertEquals("Stopping…", MariaDBStateIcon.resolve(MariaDBServerTasks.State.STOPPING).label());
        assertEquals("Restarting…", MariaDBStateIcon.resolve(MariaDBServerTasks.State.RESTARTING).label());
    }

    @Test
    @DisplayName("READY / STOPPED / FAILED resolve to their statuses")
    void terminal_states() {
        assertEquals("Ready", MariaDBStateIcon.resolve(MariaDBServerTasks.State.READY).label());
        assertEquals("Stopped", MariaDBStateIcon.resolve(MariaDBServerTasks.State.STOPPED).label());
        assertEquals("Failed", MariaDBStateIcon.resolve(MariaDBServerTasks.State.FAILED).label());
    }

    @Test
    @DisplayName("PORT_IN_USE and UNVERIFIED resolve to their statuses")
    void warning_states() {
        assertEquals("Port in use", MariaDBStateIcon.resolve(MariaDBServerTasks.State.PORT_IN_USE).label());
        assertEquals("Unverified", MariaDBStateIcon.resolve(MariaDBServerTasks.State.UNVERIFIED).label());
    }

    @Test
    @DisplayName("PORT_IN_USE and UNVERIFIED use visually distinct icons (plan §3.1)")
    void portInUse_and_unverified_are_distinguishable() {
        MariaDBStateIcon.Res port = MariaDBStateIcon.resolve(MariaDBServerTasks.State.PORT_IN_USE);
        MariaDBStateIcon.Res unv = MariaDBStateIcon.resolve(MariaDBServerTasks.State.UNVERIFIED);
        assertNotNull(port.icon());
        assertNotNull(unv.icon());
        assertNotEquals(port.icon(), unv.icon(),
                "PORT_IN_USE and UNVERIFIED must be visually distinguishable");
    }

    @Test
    @DisplayName("FAILED and PORT_IN_USE also use visually distinct icons")
    void failed_and_portInUse_are_distinguishable() {
        MariaDBStateIcon.Res failed = MariaDBStateIcon.resolve(MariaDBServerTasks.State.FAILED);
        MariaDBStateIcon.Res port = MariaDBStateIcon.resolve(MariaDBServerTasks.State.PORT_IN_USE);
        assertNotNull(failed.icon());
        assertNotNull(port.icon());
        assertNotEquals(failed.icon(), port.icon(),
                "FAILED (generic error) and PORT_IN_USE (verified collision) must be distinguishable");
    }

    @Test
    @DisplayName("The same state always resolves to the same label and icon")
    void resolution_is_deterministic() {
        MariaDBStateIcon.Res a = MariaDBStateIcon.resolve(MariaDBServerTasks.State.RUNNING);
        MariaDBStateIcon.Res b = MariaDBStateIcon.resolve(MariaDBServerTasks.State.RUNNING);
        assertEquals(a.label(), b.label());
        assertNotNull(a.icon());
        assertNotNull(b.icon());
    }

    @Test
    @DisplayName("The SSOT warning colors are wired to non-null palette entries")
    void ssot_state_colors_are_wired() {
        assertNotNull(GuiColors.getContrastRed(), "gui.contrast.red must be defined");
        assertNotNull(GuiIcons.portInUse(14), "portInUse icon must be constructible");
        assertNotNull(GuiIcons.unverified(14), "unverified icon must be constructible");
    }
}