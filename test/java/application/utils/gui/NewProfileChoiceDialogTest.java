package application.utils.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JRadioButton;
import javax.swing.SwingUtilities;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.Test;

class NewProfileChoiceDialogTest {

    @Test
    void choiceDialogAlwaysOffersWizardAndEmptyProfile() throws Exception {
        IconFontSwing.register(FontAwesome.getIconFont());
        List<JRadioButton> options = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            Component content = NewProfileChoiceDialog.buildContent(new NewProfileChoiceDialog.Choice[1]);
            collectOptions(content, options);
        });

        assertEquals(2, options.size());
        assertEquals("Launch Setup Wizard", options.get(0).getText());
        assertEquals("New Empty Profile", options.get(1).getText());
        assertTrue(options.get(0).isSelected());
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
