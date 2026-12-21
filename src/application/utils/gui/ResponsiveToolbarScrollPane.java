package application.utils.gui;

import javax.swing.*;
import javax.swing.BorderFactory;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseWheelEvent;

/**
 * A specialized JScrollPane for toolbars or single-row containers that
 * automatically adjusts its preferred height to include the horizontal
 * scrollbar when it becomes visible, preventing it from overlapping the content.
 * <p>
 * This is the consolidated toolbar scrolling solution used across all configuration
 * panels and the NodeConsolePanel. It provides:
 * <ul>
 *   <li>Horizontal-only overflow scrolling when window is narrow</li>
 *   <li>Dynamic height adjustment (no content overlap with scrollbar)</li>
 *   <li>Consistent 2px gap between button row and scrollbar</li>
 *   <li>Right-alignment of buttons during resize</li>
 *   <li>Maximum height constraint to prevent vertical expansion</li>
 * </ul>
 */
public class ResponsiveToolbarScrollPane extends JScrollPane {
    private final JPanel contentWrapper;
    private final int bottomMargin;
    /** Whether to scroll right (true) or left (false) when scrollbar appears */
    private final boolean scrollRight;

    /**
     * Creates a ResponsiveToolbarScrollPane that scrolls right when scrollbar appears.
     * 
     * @param view The component to wrap
     * @param contentInsets Insets for the content wrapper
     */
    public ResponsiveToolbarScrollPane(Component view, Insets contentInsets) {
        this(view, contentInsets, false);
    }

    /**
     * Creates a ResponsiveToolbarScrollPane with configurable scroll direction.
     * 
     * @param view The component to wrap
     * @param contentInsets Insets for the content wrapper
     * @param scrollRight If true, scrolls right (end of toolbar). If false, scrolls left (start of toolbar).
     */
    public ResponsiveToolbarScrollPane(Component view, Insets contentInsets, boolean scrollRight) {
        super();
        this.bottomMargin = contentInsets.bottom;
        this.scrollRight = scrollRight;

        // Clean borders - no extra spacing from the scroll pane itself
        setBorder(BorderFactory.createEmptyBorder());
        setViewportBorder(null);

        // Transparent wrapper for proper layout delegation
        this.contentWrapper = new JPanel(new BorderLayout());
        this.contentWrapper.setOpaque(false);
        // Only apply top/left/right insets; bottom is handled dynamically by getPreferredSize()
        this.contentWrapper.setBorder(BorderFactory.createEmptyBorder(contentInsets.top, contentInsets.left, 0,
                contentInsets.right));
        this.contentWrapper.add(view, BorderLayout.CENTER);
        setViewportView(contentWrapper);

        // Use SIMPLE_SCROLL_MODE for better rendering performance
        getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);

        // Horizontal-only scrolling
        setHorizontalScrollBarPolicy(HORIZONTAL_SCROLLBAR_AS_NEEDED);
        setVerticalScrollBarPolicy(VERTICAL_SCROLLBAR_NEVER);
        getHorizontalScrollBar().setUnitIncrement(16);

        // Prevent vertical expansion beyond preferred height.
        // The cap is at least the wrapped content's preferred height (so taller
        // content — e.g. a titled filter row — is never clipped), but no less
        // than the historical 64px toolbar height.
        int initialMaxHeight = Math.max(64,
                view.getPreferredSize().height + contentInsets.top + contentInsets.bottom);
        setMaximumSize(new Dimension(Integer.MAX_VALUE, initialMaxHeight));

        JScrollBar hBar = getHorizontalScrollBar();

        // Keep buttons right-aligned when scrollbar appears/disappears
        hBar.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentShown(ComponentEvent e) {
                scrollRight();
                revalidateParent();
            }

            @Override
            public void componentHidden(ComponentEvent e) {
                revalidateParent();
            }

            private void scrollToEdge() {
                SwingUtilities.invokeLater(() -> {
                    if (scrollRight) {
                        hBar.setValue(hBar.getMaximum());
                    } else {
                        hBar.setValue(0);
                    }
                });
            }

            @Deprecated
            private void scrollRight() {
                scrollToEdge();
            }

            private void revalidateParent() {
                SwingUtilities.invokeLater(() -> {
                    revalidate();
                    Container parent = getParent();
                    if (parent != null) {
                        parent.revalidate();
                        parent.repaint();
                    }
                });
            }
        });

        // Keep buttons aligned during resize when scrollbar is visible
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (hBar.isShowing()) {
                    SwingUtilities.invokeLater(() -> {
                        if (scrollRight) {
                            hBar.setValue(hBar.getMaximum());
                        } else {
                            hBar.setValue(0);
                        }
                    });
                }
            }
        });

        // Initial scroll after first layout pass
        SwingUtilities.invokeLater(() -> {
            if (hBar.isVisible() || hBar.isShowing()) {
                if (scrollRight) {
                    hBar.setValue(hBar.getMaximum());
                } else {
                    hBar.setValue(0);
                }
            }
        });
    }

    /**
     * Forwards a vertical wheel event to an enclosing scroll pane. This pane is
     * horizontal-only ({@code VERTICAL_SCROLLBAR_NEVER}), so a vertical wheel can never
     * scroll it; handing it to the nearest enclosing scroll keeps the outer surface
     * scrollable while the cursor is over the toolbar. A horizontal (shift) wheel is
     * left to the default handling so the toolbar's own overflow still works.
     */
    @Override
    protected void processMouseWheelEvent(MouseWheelEvent event) {
        if (!NestedScrollWheelSupport.forwardIfAtBoundary(this, event)) {
            super.processMouseWheelEvent(event);
        }
    }

    /**
     * Returns the preferred size, dynamically adjusting height based on whether
     * the horizontal scrollbar is visible.
     */
    @Override
    public Dimension getPreferredSize() {
        Dimension pref = super.getPreferredSize();
        JScrollBar hBar = getHorizontalScrollBar();
        if (hBar != null && (hBar.isVisible() || hBar.isShowing())) {
            pref.height += hBar.getPreferredSize().height;
        } else {
            pref.height += bottomMargin;
        }
        return pref;
    }
}
