package application.utils.gui;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.Window;

/**
 * A compact, structured help dialog — the single renderer for in-app help popups.
 * <p>
 * Unlike a plain {@code JOptionPane.showMessageDialog} (which stretches a long HTML label to a
 * very wide, unstructured banner), a {@code HelpDialog} has a compact initial content width
 * ({@link #CONTENT_WIDTH}), sectioned content built from the small components below (headings,
 * paragraphs, color legend rows, toolbar-action rows with their real icons — sections are
 * separated by their headings, not by horizontal separator lines), and a palette-styled
 * {@code Close} button (ESC also closes). All colors come from the {@link GuiColors} palette SSOT
 * — nothing is hardcoded.
 * <p>
 * The dialogs are <b>width-resizable</b>: widening the dialog re-wraps the HTML rows to the new
 * width (see {@link #installWidthReflow(JScrollPane, JComponent)}); narrowing it below
 * {@link #CONTENT_WIDTH} keeps the content at that width and a horizontal scrollbar (AS_NEEDED)
 * takes over as the width fallback — the text is never clipped and never squeezed into a
 * pathologically narrow wrap. The vertical scrollbar remains the height fallback.
 * <p>
 * The content sits directly in the dialog — the scroll pane carries NO border (the L&F's
 * default scroll-pane frame would draw a visible rectangle around the content), and the
 * content margins are symmetric left/right.
 *
 * <h3>Usage</h3>
 * <pre>{@code
 * JComponent content = HelpDialog.content();
 * content.add(HelpDialog.title("Logging Profile Help"));
 * content.add(HelpDialog.heading("Row colors"));
 * content.add(HelpDialog.legendRow(GuiColors.getApplied(), "Applied", "Matches the running configuration."));
 * content.add(HelpDialog.actionRow(FontAwesome.CHECK_CIRCLE_O, GuiColors.getApplied(), "Apply", "Marks the profile as applied."));
 * HelpDialog.show(owner, "Help", content);
 * }</pre>
 */
public final class HelpDialog {

    /**
     * The dialog's initial content width (px). The dialog packs to this width instead of
     * stretching across the screen — the whole point of this class. The dialog can still be
     * narrowed/widened afterwards: the HTML rows re-wrap to the new width (see
     * {@link #installWidthReflow(JScrollPane, JComponent)}).
     */
    public static final int CONTENT_WIDTH = 560;

    /**
     * The full-width paragraph body width at {@link #CONTENT_WIDTH} (510) — the 50px right
     * margin keeps the text away from the dialog's edge.
     */
    private static final int PARAGRAPH_OFFSET = 50;

    /**
     * The row-description body width at {@link #CONTENT_WIDTH} (480) — the description shares
     * the row with the 24px icon column and the 8px column gap.
     */
    private static final int ROW_DESCRIPTION_OFFSET = 80;

    /** Client-property key: the raw (width-less) HTML body of a re-wrappable row label. */
    private static final String REWRAP_BODY = "help-dialog-rewrap-body";

    /** Client-property key: the px offset from the content width to that label's body width. */
    private static final String REWRAP_OFFSET = "help-dialog-rewrap-offset";

    /** Client-property key: the content width the content was last re-wrapped to. */
    private static final String REWRAP_LAST_WIDTH = "help-dialog-rewrap-last-width";

    static {
        // Defensive icon-font registration (the app registers it at startup in
        // AppearanceModule#init; this covers standalone/test construction).
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    private HelpDialog() {
    }

    /**
     * Shows a modal help dialog with the given structured content and a palette-styled
     * {@code Close} button (ESC also closes). The dialog packs to {@link #CONTENT_WIDTH}
     * and is centered over the owner. The content is held in a borderless scroll pane: no
     * scrollbar at the packed size; widening re-wraps the rows, narrowing below
     * {@link #CONTENT_WIDTH} brings out the horizontal scrollbar, and the vertical one is
     * the height fallback (shrunk dialog or too-small screen).
     *
     * @param owner   the owner component (may be any component; a {@link Window} owner is preferred)
     * @param title   the window title
     * @param content the structured content (build it with {@link #content()} and the row/section helpers)
     */
    public static void show(Component owner, String title, JComponent content) {
        Window window = null;
        if (owner instanceof Window) {
            window = (Window) owner;
        }
        JDialog dialog = new JDialog(window, title, JDialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBorder(BorderFactory.createEmptyBorder(18, 22, 14, 22));
        // Pin the INITIAL size (measure the natural wrapped height), so pack() yields a
        // compact dialog — but keep the content resizable: installWidthReflow re-wraps the
        // HTML rows when the dialog is WIDENED, the content's minimum WIDTH is
        // CONTENT_WIDTH so narrowing below it brings out the horizontal scrollbar (never
        // a squeezed re-wrap), and the vertical scrollbar stays the height fallback (the
        // content's min height is re-pinned as the rows re-wrap).
        content.setPreferredSize(new Dimension(CONTENT_WIDTH, Math.max(content.getPreferredSize().height, 1)));
        content.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        content.setMinimumSize(new Dimension(CONTENT_WIDTH, content.getPreferredSize().height));
        JScrollPane scroll = new JScrollPane(content,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        // The L&F's default scroll-pane border would draw a visible frame around the
        // content — the dialog IS the frame.
        scroll.setBorder(BorderFactory.createEmptyBorder());
        sizeScrollToContent(scroll, content);
        root.add(scroll, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(closeButton(dialog));
        root.add(buttons, BorderLayout.SOUTH);
        dialog.setContentPane(root);
        // ESC closes the dialog as well.
        dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "help-dialog-close");
        dialog.getRootPane().getActionMap().put("help-dialog-close", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                dialog.dispose();
            }
        });
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.pack();
        capToScreen(dialog);
        installWidthReflow(scroll, content);
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }

    /**
     * @return a new top-to-bottom content panel for the dialog (non-opaque, left-aligned).
     */
    public static JPanel content() {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        return panel;
    }

    /**
     * @return the dialog title label (bold, larger font).
     */
    public static JComponent title(String text) {
        JLabel label = new JLabel("<html><b>" + text + "</b></html>");
        label.setFont(label.getFont().deriveFont(label.getFont().getSize() + 4f));
        label.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        label.setAlignmentY(JComponent.TOP_ALIGNMENT);
        return label;
    }

    /**
     * @return a section heading label (bold, the L&F's normal text color — headings
     *         stay plain text-color, not a gray accent).
     */
    public static JComponent heading(String text) {
        JLabel label = new JLabel("<html><b>" + text + "</b></html>");
        label.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        return label;
    }

    /**
     * @return a wrapped paragraph label (HTML body fragment, width-bounded to the dialog). The
     * label re-wraps to the dialog's current width when the dialog is resized (see
     * {@link #installWidthReflow(JScrollPane, JComponent)}).
     */
    public static JComponent paragraph(String htmlText) {
        JLabel label = rewrappableLabel(htmlText, PARAGRAPH_OFFSET);
        label.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        label.setAlignmentY(JComponent.TOP_ALIGNMENT);
        return label;
    }

    /**
     * A wrapped HTML row label whose body width follows the dialog's width. The initial body
     * width ({@link #CONTENT_WIDTH} minus {@code widthOffset}) makes the preferred size reflect
     * the wrapped layout at the initial dialog width; the small minimum and unbounded maximum
     * let the layout shrink or grow the label, and {@link #reflowToWidth} re-derives the body
     * width so the text re-wraps — a fixed-width HTML body would be CLIPPED, not re-wrapped,
     * when the label is laid out narrower than the body (verified: the renderer keeps the body
     * width and cuts the excess).
     *
     * @param rawHtml     the HTML body fragment (no width attribute)
     * @param widthOffset px subtracted from the content width to get this label's body width
     * @return the re-wrappable label (raw body + offset kept as client properties)
     */
    private static JLabel rewrappableLabel(String rawHtml, int widthOffset) {
        JLabel label = new JLabel(bodyHtml(rawHtml, CONTENT_WIDTH - widthOffset));
        label.putClientProperty(REWRAP_BODY, rawHtml);
        label.putClientProperty(REWRAP_OFFSET, widthOffset);
        label.setMinimumSize(new Dimension(10, 10));
        label.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        return label;
    }

    private static String bodyHtml(String rawHtml, int bodyWidth) {
        return "<html><body style='width: " + bodyWidth + "px'>" + rawHtml + "</body></html>";
    }

    /**
     * A ONE-LINE cue-legend row: the cue's actual visual glyph (a palette-colored square,
     * a real row/toolbar icon, a styled text sample) in a fixed-width column, followed by
     * a re-wrappable description (prefix it with {@code &mdash;}). The format of the
     * profile-list cue groups (Color descriptions / Sign descriptions / Text types).
     *
     * @param glyph           the cue's actual visual (its real color / icon / text style)
     * @param minGlyphWidth   the minimum px width of the glyph column (wider glyphs keep
     *                        their natural width)
     * @param descriptionHtml the description text (HTML body fragment, no leading dash)
     * @return the one-line cue row
     */
    public static JComponent cueRow(JComponent glyph, int minGlyphWidth, String descriptionHtml) {
        JPanel glyphBox = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        glyphBox.setOpaque(false);
        glyphBox.add(glyph);
        Dimension glyphPref = glyph.getPreferredSize();
        int columnWidth = Math.max(minGlyphWidth, glyphPref.width + 2);
        glyphBox.setPreferredSize(new Dimension(columnWidth, glyphPref.height));
        glyphBox.setMaximumSize(new Dimension(columnWidth, Integer.MAX_VALUE));

        // body width = content width - glyph column - 8px gap - 40px right margin
        JLabel descriptionLabel = rewrappableLabel(descriptionHtml, columnWidth + 48);
        descriptionLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(glyphBox, BorderLayout.WEST);
        row.add(descriptionLabel, BorderLayout.CENTER);
        row.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        return row;
    }

    /**
     * @return a color-legend row: a palette-colored square glyph, the (bold, colored) state
     * name, and the wrapped description underneath.
     */
    public static JComponent legendRow(Color color, String name, String description) {
        JLabel glyph = new JLabel("\u25A0");
        glyph.setForeground(color);
        JLabel nameLabel = new JLabel(name);
        nameLabel.setForeground(color);
        nameLabel.setFont(nameLabel.getFont().deriveFont(Font.BOLD));
        return row(glyph, nameLabel, description);
    }

    /**
     * @return a toolbar-action row: the action's real FontAwesome glyph (palette-colored), the
     * bold action name, and the wrapped description underneath.
     */
    public static JComponent actionRow(FontAwesome icon, Color color, String name, String description) {
        return actionRow(IconFontSwing.buildIcon(icon, GuiConstants.getButtonIconSize(), color),
                name, description);
    }

    /**
     * The custom-glyph variant of {@link #actionRow(FontAwesome, Color, String, String)}:
     * for actions whose icon is NOT a FontAwesome code (e.g. the hand-drawn
     * {@link SyncGlyphIcon} double circular arrow — the bundled FontAwesome 4.7
     * predates the "sync" icon).
     *
     * @return a toolbar-action row: the given glyph, the bold action name, and the wrapped
     * description underneath.
     */
    public static JComponent actionRow(Icon icon, String name, String description) {
        JLabel glyph = new JLabel(icon);
        JLabel nameLabel = new JLabel(name);
        nameLabel.setFont(nameLabel.getFont().deriveFont(Font.BOLD));
        return row(glyph, nameLabel, description);
    }

    /**
     * Sizes a help dialog's scroll pane to the content's wrapped size so no vertical
     * scrollbar appears at the initial dialog size, capped at the screen height (the
     * scrollbar becomes the fallback only when the dialog is shrunk or the screen is too
     * small to hold the whole dialog).
     * <p>
     * The initial height also <b>reserves the horizontal scrollbar's thickness</b> (plus a
     * couple of px of rounding slack). The content's minimum width is {@link #CONTENT_WIDTH},
     * so narrowing the dialog brings the horizontal bar out; it must consume exactly this
     * reserved space. A smaller slack (the old {@code +6}) was eaten by the bar (thickness
     * &gt; 6), so the content stopped fitting and a SECOND (vertical) scrollbar appeared the
     * moment the horizontal one did.
     *
     * @param scroll  the scroll pane holding the content
     * @param content the {@link #content()} panel (its preferred size is the wrapped size)
     */
    public static void sizeScrollToContent(JScrollPane scroll, JComponent content) {
        Dimension contentSize = content.getPreferredSize();
        int width = Math.max(contentSize.width, 200);
        int maxH = Math.max(200, (int) Toolkit.getDefaultToolkit().getScreenSize().height - 150);
        // Reserve the horizontal bar's thickness (+2 rounding slack): narrowing the dialog
        // brings the bar out and it consumes exactly this space, so the content still fits
        // and no extra vertical scrollbar is forced on top of it.
        int hbarHeight = scroll.getHorizontalScrollBar().getPreferredSize().height;
        scroll.setPreferredSize(new Dimension(width, Math.min(contentSize.height + hbarHeight + 2, maxH)));
    }

    /**
     * Caps a help dialog at the screen size. The dialog's PREFERRED size is the content's
     * natural (packed) size; this sets its MAXIMUM to the display, so the dialog can be
     * widened (the rows re-wrap) but can never grow past the screen.
     *
     * @param dialog the help dialog to cap
     */
    public static void capToScreen(JDialog dialog) {
        dialog.setMaximumSize(Toolkit.getDefaultToolkit().getScreenSize());
    }

    /**
     * Makes a help dialog width-resizable: as the viewport is resized, every re-wrappable
     * row (see {@link #paragraph(String)} and the legend/action rows) gets its HTML body
     * width re-derived from the VIEW's current width, so widening the dialog re-wraps the
     * text to the new width — and the content's preferred/min height is re-pinned to the
     * re-wrapped height, keeping the vertical scrollbar the height fallback at any width.
     * <p>
     * The reflow target is the VIEW's laid-out width, not the viewport's: the content's
     * minimum width is {@link #CONTENT_WIDTH}, so when the dialog is narrowed below it the
     * view stays at that width and the horizontal scrollbar takes over — re-wrapping to
     * the narrower viewport would leave the rows narrower than the clamped content panel.
     * <p>
     * The reflow is deferred one EDT pulse behind the viewport change: a container fires
     * its {@code COMPONENT_RESIZED} event BEFORE laying out its children, so the laid-out
     * sizes are only readable on the next event-queue pass.
     *
     * @param scroll  the scroll pane holding the content (its viewport drives the reflow)
     * @param content the {@link #content()} panel
     */
    public static void installWidthReflow(JScrollPane scroll, JComponent content) {
        scroll.getViewport().addChangeListener(e ->
                SwingUtilities.invokeLater(() -> reflowToWidth(scroll, content)));
    }

    /** Re-wraps every re-wrappable row to the view's width and re-pins the content heights. */
    static void reflowToWidth(JScrollPane scroll, JComponent content) {
        // The VIEW's laid-out width (falling back to the viewport's for a never-laid-out
        // view): clamped to the content's minimum width when the dialog is narrower.
        int width = content.getWidth();
        if (width <= 0) {
            width = scroll.getViewport().getWidth();
        }
        if (width <= 0) {
            return;
        }
        if (content.getClientProperty(REWRAP_LAST_WIDTH) instanceof Integer lastWidth && lastWidth == width) {
            return;
        }
        content.putClientProperty(REWRAP_LAST_WIDTH, width);
        rewrap(content, width);
        Dimension preferred = content.getPreferredSize();
        content.setPreferredSize(new Dimension(width, preferred.height));
        // Keep the CONTENT_WIDTH floor: below it the horizontal scrollbar scrolls instead
        // of the rows re-wrapping into a squeezed width.
        content.setMinimumSize(new Dimension(CONTENT_WIDTH, preferred.height));
        // A showing dialog picks this up on its next layout pass; a never-shown dialog
        // (tests) needs an explicit layout — callers that resize without showing should
        // doLayout the scroll pane afterwards.
        content.revalidate();
        content.repaint();
    }

    private static void rewrap(JComponent component, int contentWidth) {
        if (component instanceof JLabel label
                && label.getClientProperty(REWRAP_BODY) instanceof String rawBody
                && label.getClientProperty(REWRAP_OFFSET) instanceof Integer offset) {
            // Clamped: a pathologically narrow dialog must not yield a negative body width.
            String html = bodyHtml(rawBody, Math.max(contentWidth - offset, 40));
            if (!html.equals(label.getText())) {
                label.setText(html);
            }
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                if (child instanceof JComponent childComponent) {
                    rewrap(childComponent, contentWidth);
                }
            }
        }
    }

    private static JComponent row(JComponent glyph, JLabel nameLabel, String description) {
        JPanel glyphBox = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        glyphBox.setOpaque(false);
        glyphBox.add(glyph);
        glyphBox.setPreferredSize(new Dimension(24, 24));
        glyphBox.setMaximumSize(new Dimension(24, 24));

        Box right = Box.createVerticalBox();
        nameLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        right.add(nameLabel);
        right.add(Box.createVerticalStrut(2));
        JLabel descriptionLabel = rewrappableLabel(description, ROW_DESCRIPTION_OFFSET);
        descriptionLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        right.add(descriptionLabel);

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(glyphBox, BorderLayout.WEST);
        row.add(right, BorderLayout.CENTER);
        row.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        return row;
    }

    private static JButton closeButton(JDialog dialog) {
        JButton close = new JButton("Close");
        close.setFont(close.getFont().deriveFont(Font.BOLD));
        close.setForeground(GuiColors.getHelpIcon());
        close.setFocusable(false);
        close.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(GuiColors.getSeparator(), 1),
                new javax.swing.border.EmptyBorder(5, 22, 5, 22)));
        close.addActionListener(e -> dialog.dispose());
        return close;
    }
}