package application.utils.gui;

import javax.swing.JOptionPane;
import java.awt.Component;

/**
 * Shared name-entry dialog for creating profiles.
 */
public final class NewProfileNameDialog {
    public static final String TITLE = "New Profile";
    private static final String PROMPT = "Enter new profile name:";

    private NewProfileNameDialog() {
    }

    /**
     * Prompts for a profile name using the standard profile-creation dialog.
     *
     * @param parent the owning component
     * @param initialName the suggested name, or an empty string
     * @return the entered profile name, or {@code null} if cancelled
     */
    public static String show(Component parent, String initialName) {
        Object value = JOptionPane.showInputDialog(parent, PROMPT, TITLE,
                JOptionPane.PLAIN_MESSAGE, null, null, initialName);
        return value == null ? null : value.toString();
    }
}
