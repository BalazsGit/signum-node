package application.module.database.gui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/** Flat new-profile button shared by the database profile tab strips. */
final class ProfileTabNewButton extends JButton {

    ProfileTabNewButton() {
        setContentAreaFilled(false);
        setFocusPainted(false);
        setBorderPainted(false);
        setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        setRolloverEnabled(true);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        if (getModel().isRollover()) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color color = UIManager.getColor("TabbedPane.hoverBackground");
            g.setColor(color != null ? color : new Color(0x80, 0x80, 0x80, 48));
            g.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 10, 10);
            g.dispose();
        }
        super.paintComponent(graphics);
    }
}
