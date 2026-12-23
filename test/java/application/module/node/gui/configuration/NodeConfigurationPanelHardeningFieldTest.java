package application.module.node.gui.configuration;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.awt.GraphicsEnvironment;
import java.lang.reflect.Field;
import java.util.Map;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;

import application.module.node.props.Props;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Guards the panel wiring of the three properties ported from official
 * v3.10.0: the two per-node API limits must stay editable, while the
 * consensus hardening start height is display-only (gray) so a single node
 * cannot desynchronize its consensus view from the rest of the network.
 */
@DisplayName("NodeConfigurationPanel ported-property field tests")
class NodeConfigurationPanelHardeningFieldTest {

    @Test
    @SuppressWarnings("unchecked")
    void hardeningStartIsGrayButTheApiLimitsAreEditable() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "GUI test requires a display");
        NodeConfigurationPanel[] panel = new NodeConfigurationPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
            panel[0] = new NodeConfigurationPanel(null, "./conf", null, null, "hardening-field-test");
        });
        SwingUtilities.invokeAndWait(() -> {
            try {
                Field field = NodeConfigurationPanel.class.getDeclaredField("propertyComponents");
                field.setAccessible(true);
                Map<String, JComponent> components = (Map<String, JComponent>) field.get(panel[0]);

                JComponent hardening = components.get(Props.HARDENING_HEIGHT.getName());
                JComponent wsMax = components.get(Props.API_WEBSOCKET_MAX_CONNECTIONS.getName());
                JComponent blocksMax = components.get(Props.API_BLOCKS_MAX_TRANSACTIONS.getName());
                assertNotNull(hardening, "HARDENING_HEIGHT must be listed in the panel");
                assertNotNull(wsMax, "API_WEBSOCKET_MAX_CONNECTIONS must be listed in the panel");
                assertNotNull(blocksMax, "API_BLOCKS_MAX_TRANSACTIONS must be listed in the panel");

                // The consensus start height is display-only (gray); the two
                // per-node API limits remain editable.
                assertTrue(!hardening.isEnabled(), "HARDENING_HEIGHT must be a non-editable (gray) field");
                assertTrue(wsMax.isEnabled(), "API_WEBSOCKET_MAX_CONNECTIONS must stay editable");
                assertTrue(blocksMax.isEnabled(), "API_BLOCKS_MAX_TRANSACTIONS must stay editable");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }
}
