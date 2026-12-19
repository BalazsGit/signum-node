package application.module.database.gui;

import application.utils.gui.GuiFontManager;

import javax.swing.JProgressBar;
import java.awt.Dimension;

/** Shared progress bar styling for server database installation dialogs. */
final class DatabaseInstallationProgress {
    private DatabaseInstallationProgress() {
    }

    static JProgressBar createBar() {
        JProgressBar bar = new JProgressBar(0, 100);
        GuiFontManager.setupProgressBar(bar, null);
        Dimension preferred = bar.getPreferredSize();
        int textHeight = bar.getFontMetrics(bar.getFont()).getHeight();
        bar.setPreferredSize(new Dimension(preferred.width, Math.max(preferred.height, textHeight + 6)));
        return bar;
    }
}
