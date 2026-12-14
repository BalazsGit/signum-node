package application.module.node.gui.wizard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JRadioButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The MariaDB profile choice dialog (D1): it offers the local-install wizard
 * (recommended, preselected) and the existing-server connection path.
 */
@DisplayName("MariaDB profile choice dialog")
class MariaDbProfileChoiceDialogTest {

    @Test
    void choiceDialogAlwaysOffersLocalInstallAndExistingServer() throws Exception {
        List<JRadioButton> options = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            Component content = MariaDbProfileChoiceDialog.buildContent(new MariaDbProfileChoiceDialog.Choice[1]);
            collectOptions(content, options);
        });

        assertEquals(2, options.size());
        assertEquals("Install & manage a local MariaDB (recommended)", options.get(0).getText());
        assertEquals("Connect to an existing MariaDB server", options.get(1).getText());
        assertTrue(options.get(0).isSelected(), "the local install is the recommended default");
    }

    private static void collectOptions(Component component, List<JRadioButton> options) {
        if (component instanceof JRadioButton) {
            options.add((JRadioButton) component);
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                collectOptions(child, options);
            }
        }
    }
}