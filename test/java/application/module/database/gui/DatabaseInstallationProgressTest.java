package application.module.database.gui;

import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseInstallationProgressTest {
    @Test
    void progressTextUsesTheNormalFontAndFitsInsideTheBar() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var bar = DatabaseInstallationProgress.createBar();
            assertTrue(bar.isStringPainted());
            assertEquals(UIManager.getFont("Label.font"), bar.getFont());
            assertTrue(bar.getPreferredSize().height >= bar.getFontMetrics(bar.getFont()).getHeight() + 6);
        });
    }
}
