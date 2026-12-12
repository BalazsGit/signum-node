package application.module.database.gui;

import application.utils.gui.GuiConstants;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PostgreSQLConfigurationPanelTest {
    @Test
    void propertiesAndCredentialsKeepTheSharedGapWhenResized() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            IconFontSwing.register(FontAwesome.getIconFont());
            PostgreSQLConfigurationPanel panel = new PostgreSQLConfigurationPanel();
            panel.loadProfile("layout-test-" + System.nanoTime(), new GlobalSettings());
            JComponent input = panel.getPropertyComponents().get("port");
            assertNotNull(input);
            JPanel rows = (JPanel) input.getParent();
            JLabel label = null;
            for (var component : rows.getComponents()) {
                if (component instanceof JLabel candidate && "port".equals(candidate.getText())) {
                    label = candidate;
                    break;
                }
            }
            assertNotNull(label);
            int previousX = -1;
            for (int width : new int[] {700, 500, 700}) {
                rows.setSize(width, rows.getPreferredSize().height);
                rows.doLayout();
                assertEquals(GuiConstants.KEY_VALUE_GAP, input.getX() - label.getX() - label.getWidth());
                if (previousX >= 0) {
                    assertEquals(previousX, input.getX(), "the label column must not resize");
                }
                previousX = input.getX();
            }

            JComponent admin = panel.getPropertyComponents().get("adminUsername");
            assertNotNull(admin);
            JPanel credentials = (JPanel) admin.getParent();
            int adminPreviousX = -1;
            for (int width : new int[] {700, 500, 700}) {
                credentials.setSize(width, credentials.getPreferredSize().height);
                credentials.doLayout();
                int labelRight = java.util.Arrays.stream(credentials.getComponents())
                        .filter(component -> component instanceof JLabel candidate
                                && ("Admin Username".equals(candidate.getText())
                                        || "Admin Password".equals(candidate.getText())))
                        .mapToInt(component -> component.getX() + component.getWidth())
                        .max().orElseThrow();
                assertEquals(GuiConstants.KEY_VALUE_GAP, admin.getX() - labelRight);
                if (adminPreviousX >= 0) {
                    assertEquals(adminPreviousX, admin.getX(), "the credential column must not resize");
                }
                adminPreviousX = admin.getX();
            }
        });
    }
}
