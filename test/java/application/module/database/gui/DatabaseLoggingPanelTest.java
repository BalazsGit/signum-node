package application.module.database.gui;

import application.module.logging.gui.ModuleLoggingProfilePanel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Smoke tests for the {@link DatabaseLoggingPanel} adapter (P2, plan §3.3 —
 * the {@code NodeLoggingPanel} pattern for the database module): the core
 * ({@link ModuleLoggingProfilePanel}) must construct headless over the
 * {@code DatabaseLoggingProvider}, and the per-profile binding must be
 * recorded.
 */
@DisplayName("DatabaseLoggingPanel adapter (P2)")
class DatabaseLoggingPanelTest {

    @Test
    @DisplayName("constructs standalone (no per-profile assignment)")
    void standaloneConstruction() throws Exception {
        AtomicReference<DatabaseLoggingPanel> holder = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> holder.set(new DatabaseLoggingPanel()));
        DatabaseLoggingPanel panel = holder.get();

        assertNotNull(panel);
        assertTrue(panel instanceof ModuleLoggingProfilePanel,
                "the adapter IS the generic logging-profile core");
        assertNull(panel.getDatabaseProfileName(), "standalone → no bound profile");
        assertNotNull(panel.getComponent(0), "the core UI (top area) is present");
    }

    @Test
    @DisplayName("binds the database profile for the per-profile applied baseline")
    void boundConstruction() throws Exception {
        AtomicReference<DatabaseLoggingPanel> holder = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> holder.set(new DatabaseLoggingPanel("p2-logging")));
        DatabaseLoggingPanel panel = holder.get();

        assertEquals("p2-logging", panel.getDatabaseProfileName());
    }
}