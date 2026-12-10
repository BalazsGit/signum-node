package application.module.database.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import javax.swing.JButton;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Verifies that the MariaDB profile tab strip follows the new-browsertab
 * pattern (the 1:1 mirror of {@code NodePanelNewTabPatternTest}): the
 * new-profile "+" is the tab row's trailing component (not a dedicated "+"
 * tab) and the profile tabs are closable via the native "X". The tab SIZING
 * follows the app-wide convention (preferred width, no fixed tab width), so
 * the profile tabs match the other JTabbedPanes (logging/console/configuration).
 * <p>
 * These client properties are set synchronously in the {@link MariaDBPanel}
 * constructor, so the assertions are deterministic regardless of the (async)
 * profile loading.
 */
@DisplayName("MariaDBPanel new-browsertab tab strip")
class MariaDBPanelTabPatternTest {

    @Test
    @DisplayName("profile tab strip uses a trailing new-profile button and closable tabs, with app-wide sizing")
    void profileTabStrip_usesTrailingPlus_closableTabs_appWideSizing() throws Exception {
        final AtomicReference<JTabbedPane> paneRef = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();

        SwingUtilities.invokeAndWait(() -> {
            try {
                jiconfont.swing.IconFontSwing.register(
                        jiconfont.icons.font_awesome.FontAwesome.getIconFont());
                MariaDBPanel panel = new MariaDBPanel(java.nio.file.Files.createTempDirectory("mariadb-tab-pattern"));
                paneRef.set(panel.getProfileTabbedPane());
            } catch (Throwable t) {
                error.set(t);
            }
        });

        assertNull(error.get(), "MariaDBPanel must construct: "
                + (error.get() != null ? error.get() : ""));
        JTabbedPane pane = paneRef.get();
        assertNotNull(pane, "the profile tabbed pane must exist");

        // The new-profile "+" is the tab row's trailing component (the new-browsertab
        // pattern), not a dedicated "+" tab.
        assertNotNull(pane.getClientProperty("JTabbedPane.trailingComponent"),
                "the new-profile '+' must be the tab row's trailing component");
        javax.swing.JPanel trailing = (javax.swing.JPanel) pane.getClientProperty("JTabbedPane.trailingComponent");
        JButton plusButton = (JButton) trailing.getComponent(0);
        assertNotNull(plusButton.getIcon(), "the plus button must carry its plus glyph");
        assertNull(plusButton.getRolloverIcon(),
                "the trailing '+' must be a static glyph (no grow-on-hover): the surrounding "
                        + "profile tabs don't grow, so neither does the '+' — grow-on-hover is "
                        + "reserved for the configuration-panel function buttons");
        // Profile tabs are closable via the native close "X" (routes to the delete flow).
        assertEquals(Boolean.TRUE, pane.getClientProperty("JTabbedPane.tabClosable"),
                "profile tabs must be closable (native 'X')");
        assertNotNull(pane.getClientProperty("JTabbedPane.tabCloseCallback"),
                "a close callback must be wired to the tab close 'X'");
        // No fixed tab width: the profile tabs follow the app-wide preferred-width sizing,
        // like the other JTabbedPanes (logging/console/configuration).
        assertNull(pane.getClientProperty("JTabbedPane.minimumTabWidth"),
                "the profile tabs must not pin a fixed width (app-wide preferred-width sizing)");
        assertNull(pane.getClientProperty("JTabbedPane.maximumTabWidth"),
                "the profile tabs must not pin a fixed width (app-wide preferred-width sizing)");
    }
}