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
import javax.swing.JTabbedPane;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.Window;
import java.util.List;
import java.util.Objects;

/**
 * A compact, structured help dialog — the single renderer for in-app help popups.
 * <p>
 * Unlike a plain {@code JOptionPane.showMessageDialog} (which stretches a long HTML label to a
 * very wide, unstructured banner), a {@code HelpDialog} has a compact target content width
 * ({@link #CONTENT_WIDTH}), sectioned content built from the small components below (headings,
 * paragraphs, color legend rows, toolbar-action rows with their real icons — sections are
 * separated by their headings, not by horizontal separator lines), and a palette-styled
 * {@code Close} button (ESC also closes). All colors come from the {@link GuiColors} palette SSOT
 * — nothing is hardcoded.
 * <p>
 * The text keeps a compact, fixed wrap width as the dialog is resized. Widening the dialog adds
 * empty space rather than stretching the text; narrowing below the content width shows a
 * horizontal scrollbar. Initial dimensions adapt to the usable screen area.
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
 * content.add(HelpDialog.actionRow(FontAwesome.CHECK_SQUARE_O, GuiColors.getApplied(), "Apply", "Applies the selected profile."));
 * HelpDialog.show(owner, "Help", content);
 * }</pre>
 */
public final class HelpDialog {

    /**
     * The reference width (px) used to wrap paragraphs and row descriptions. The dialog itself
     * packs to the content's measured natural width and keeps these text widths when resized.
     */
    public static final int CONTENT_WIDTH = 440;

    private static final int SECTION_GAP = 12;
    private static final int SUBSECTION_GAP = 12;
    private static final int ACTION_ROW_GAP = 4;

    /** The full-width paragraph body width leaves a 50px right margin. */
    private static final int PARAGRAPH_OFFSET = 50;

    /** The row body leaves room for the icon column and its gap. */
    private static final int ROW_DESCRIPTION_OFFSET = 80;

    /**
     * The UNIFORM glyph-column width (px) of the cue-legend rows (the Color /
     * Sign / Text-types groups): every cue row passes this as its
     * {@code minGlyphWidth}, so the "—" descriptions of ALL groups line up in
     * one vertical line — the narrow glyphs (the colored square, the row icons,
     * the trailing asterisk) share the SAME column as the wide text samples
     * ("Bold" / "Italic"), instead of each row picking its own width.
     */
    public static final int CUE_GLYPH_COLUMN_WIDTH = 40;

    static {
        // Defensive icon-font registration (the app registers it at startup in
        // AppearanceModule#init; this covers standalone/test construction).
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    private HelpDialog() {
    }

    public record ActionItem(Icon icon, String name, String description) {
        public ActionItem {
            Objects.requireNonNull(icon, "icon");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
        }
    }

    public record LegendItem(Color color, String name, String description) {
        public LegendItem {
            Objects.requireNonNull(color, "color");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
        }
    }

    /**
     * Shows a modal help dialog with the given structured content and a palette-styled
     * {@code Close} button (ESC also closes). The dialog packs to the content's natural size,
     * capped by the usable screen area, and is centered over the owning window. The content is
     * held in a borderless scroll pane: the text keeps its wrap width when resized, and a
     * horizontal scrollbar appears if the dialog is narrowed below that width.
     *
     * @param owner   the owner component (may be any component; a {@link Window} owner is preferred)
     * @param title   the window title
     * @param content the structured content (build it with {@link #content()} and the row/section helpers)
     */
    public static void show(Component owner, String title, JComponent content) {
        createDialog(owner, title, content).setVisible(true);
    }

    /**
     * Builds the shared, resizable help-dialog shell without showing it. All help dialogs use
     * the same content width, margins, close action, and scroll behavior.
     */
    public static JDialog createDialog(Component owner, String title, JComponent content) {
        Window ownerWindow = owner instanceof Window window
                ? window
                : (owner == null ? null : SwingUtilities.getWindowAncestor(owner));
        pinContentRowHeights(content);
        JDialog dialog = new JDialog(ownerWindow, title, JDialog.ModalityType.APPLICATION_MODAL);
        dialog.setResizable(true);
        Dimension naturalContentSize = content.getPreferredSize();
        content.setPreferredSize(naturalContentSize);
        content.setMinimumSize(naturalContentSize);
        content.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBorder(BorderFactory.createEmptyBorder(18, 22, 14, 22));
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
        dialog.setMinimumSize(new Dimension(260, 200));
        capToScreen(dialog);
        dialog.setLocationRelativeTo(ownerWindow != null ? ownerWindow : owner);
        return dialog;
    }

    private static void pinContentRowHeights(JComponent content) {
        for (Component child : content.getComponents()) {
            if (child instanceof JTabbedPane tabs) {
                // Pin the tabbed pane to its natural height (the tallest tab plus the
                // tab strip), then pin each tab's content rows — they are not top-level,
                // so pin them explicitly, exactly like the flat layout's rows.
                Dimension panePreferred = child.getPreferredSize();
                int paneHeight = Math.max(panePreferred.height, child.getMinimumSize().height);
                child.setMaximumSize(new Dimension(Integer.MAX_VALUE, paneHeight));
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    pinContentRowHeights((JComponent) tabs.getComponentAt(i));
                }
            } else {
                Dimension preferred = child.getPreferredSize();
                Dimension maximum = child.getMaximumSize();
                int height = Math.max(preferred.height, child.getMinimumSize().height);
                child.setMaximumSize(new Dimension(maximum.width, height));
            }
        }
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
     * Starts a profile-help page with the shared title and introduction layout.
     */
    public static JPanel profileContent(String title, String introduction) {
        JPanel panel = content();
        panel.add(title(title));
        panel.add(Box.createVerticalStrut(SUBSECTION_GAP));
        panel.add(paragraph(introduction));
        return panel;
    }

    /**
     * Adds a top-level section using the standard fixed vertical spacing.
     */
    public static void addSection(JComponent content, String heading) {
        addGap(content, SECTION_GAP);
        content.add(heading(heading));
    }

    /**
     * Adds a subsection using the standard fixed vertical spacing.
     */
    public static void addSubsection(JComponent content, String heading) {
        addGap(content, SUBSECTION_GAP);
        content.add(heading(heading));
    }

    /**
     * Adds a compact row gap that stays fixed when the dialog is resized.
     */
    public static void addRowGap(JComponent content) {
        addGap(content, ACTION_ROW_GAP);
    }

    /**
     * Adds a fixed vertical gap to a structured help page.
     */
    public static void addGap(JComponent content, int height) {
        content.add(Box.createVerticalStrut(height));
    }

    /**
     * Adds a standard toolbar-action section. Callers provide actions in the same order as the
     * toolbar and use the exact icons shown there.
     */
    public static void addToolbarActions(JComponent content, ActionItem... actions) {
        addSection(content, "Toolbar actions");
        addGap(content, SUBSECTION_GAP);
        for (int i = 0; i < actions.length; i++) {
            ActionItem action = actions[i];
            content.add(actionRow(action.icon(), action.name(), action.description()));
            if (i + 1 < actions.length) {
                addRowGap(content);
            }
        }
    }

    /**
     * Returns a styled {@link JTabbedPane} for a help dialog's tabbed sections. Help
     * dialogs split their two big sections ("Toolbar actions" and "Reading the profile
     * list" / "Value markings") into side-by-side tabs so only one is shown at a time —
     * the dialog stays short instead of stacking every section vertically. Build the tab
     * contents with {@link #tabContent()} (or {@link #toolbarActionsTab(ActionItem...)});
     * {@link #pinContentRowHeights(JComponent)} pins the tab contents so their rows do
     * not stretch when the dialog is resized.
     *
     * @return the tabbed pane (non-opaque, matching the dialog background)
     */
    public static JTabbedPane tabs() {
        JTabbedPane pane = new JTabbedPane();
        pane.setOpaque(false);
        pane.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        return pane;
    }

    /**
     * @return a tab content panel (the standard top-to-bottom {@link #content()} layout,
     * with a small inset so the rows do not touch the tab edges).
     */
    public static JPanel tabContent() {
        JPanel panel = content();
        panel.setBorder(BorderFactory.createEmptyBorder(10, 12, 12, 12));
        return panel;
    }

    /**
     * Builds the "Toolbar actions" tab content: the action rows in toolbar order, WITHOUT
     * the "Toolbar actions" heading — the tab title supplies it (the caller adds this
     * panel under a tab titled "Toolbar actions").
     *
     * @param actions the toolbar actions, in the same order as the toolbar
     * @return the tab content panel
     */
    public static JPanel toolbarActionsTab(ActionItem... actions) {
        JPanel panel = tabContent();
        for (int i = 0; i < actions.length; i++) {
            ActionItem action = actions[i];
            panel.add(actionRow(action.icon(), action.name(), action.description()));
            if (i + 1 < actions.length) {
                addRowGap(panel);
            }
        }
        return panel;
    }

    /**
     * Creates an action item with the shared FontAwesome glyph size.
     */
    public static ActionItem actionItem(
            FontAwesome icon, Color color, String name, String description) {
        return new ActionItem(
                IconFontSwing.buildIcon(icon, GuiConstants.getButtonIconSize(), color),
                name,
                description);
    }

    /**
     * Shows the standardized explanation for a value-state filter such as "Show values".
     * The color legend is followed by the shared configuration-value "Text types"
     * cue rows (bold, italic, unsaved marker), so the popup documents both the row
     * colors and the font cues the configuration data carries.
     *
     * @param owner        the owner component
     * @param introduction the introductory sentence
     * @param items        the color-legend rows (one per visible state)
     */
    public static void showValues(Component owner, String introduction, List<LegendItem> items) {
        JPanel content = profileContent("Show values", introduction);
        addGap(content, SUBSECTION_GAP);
        for (int i = 0; i < items.size(); i++) {
            LegendItem item = items.get(i);
            content.add(legendRow(item.color(), item.name(), item.description()));
            if (i + 1 < items.size()) {
                addRowGap(content);
            }
        }
        addValueTextTypes(content);
        show(owner, "Show values", content);
    }

    /**
     * Appends the shared configuration-value "Text types" cue rows (the font cues of the
     * configuration data) to a help content panel: <b>Bold</b> is the initialized (saved)
     * value, <i>Italic</i> is the built-in default value, and the trailing {@code *} marks
     * unsaved changes.
     */
    private static void addValueTextTypes(JComponent content) {
        addSubsection(content, "Text types");
        content.add(cueRow(new JLabel("<html><b>Bold</b></html>"), CUE_GLYPH_COLUMN_WIDTH,
                "The initialized (saved) value."));
        addRowGap(content);
        content.add(cueRow(new JLabel("<html><i>Italic</i></html>"), CUE_GLYPH_COLUMN_WIDTH,
                "The built-in default value."));
        addRowGap(content);
        content.add(cueRow(new JLabel("*"), CUE_GLYPH_COLUMN_WIDTH,
                "A marker of unsaved changes."));
    }

    /**
     * @return the dialog title label (bold, larger font, left-aligned).
     */
    public static JComponent title(String text) {
        JLabel label = new JLabel("<html><b>" + text + "</b></html>");
        label.setFont(label.getFont().deriveFont(label.getFont().getSize() + 4f));
        label.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        label.setAlignmentY(JComponent.TOP_ALIGNMENT);
        label.setHorizontalAlignment(SwingConstants.LEFT);
        label.setMaximumSize(new Dimension(label.getPreferredSize().width, Integer.MAX_VALUE));
        return label;
    }

    /**
     * @return a section heading label (bold, the L&F's normal text color, left-aligned —
     *         headings stay plain text-color, not a gray accent).
     */
    public static JComponent heading(String text) {
        JLabel label = new JLabel("<html><b>" + text + "</b></html>");
        label.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        label.setHorizontalAlignment(SwingConstants.LEFT);
        label.setMaximumSize(new Dimension(label.getPreferredSize().width, Integer.MAX_VALUE));
        return label;
    }

    /**
     * @return a wrapped paragraph label (HTML body fragment, with a fixed body width, left-aligned).
     */
    public static JComponent paragraph(String htmlText) {
        JLabel label = wrappedLabel(htmlText, PARAGRAPH_OFFSET);
        label.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        label.setAlignmentY(JComponent.TOP_ALIGNMENT);
        label.setHorizontalAlignment(SwingConstants.LEFT);
        label.setMaximumSize(new Dimension(label.getPreferredSize().width, Integer.MAX_VALUE));
        return label;
    }

    /**
     * A wrapped HTML row label whose body width is fixed when the dialog is built. The body width
     * ({@link #CONTENT_WIDTH} minus {@code widthOffset}) keeps the text compact and prevents
     * resizing the dialog from stretching the help text.
     *
     * @param rawHtml     the HTML body fragment (no width attribute)
     * @param widthOffset px subtracted from the content width to get this label's body width
     * @return the wrapped label
     */
    private static JLabel wrappedLabel(String rawHtml, int widthOffset) {
        JLabel label = new JLabel(bodyHtml(rawHtml, CONTENT_WIDTH - widthOffset));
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
     * a wrapped description. The description is a plain sentence — it starts with a
     * capital letter and ends with a full stop (no leading dash). The format of the
     * profile-list cue groups (Color descriptions / Sign descriptions / Text types).
     *
     * @param glyph           the cue's actual visual (its real color / icon / text style)
     * @param minGlyphWidth   the minimum px width of the glyph column (wider glyphs keep
     *                        their natural width)
     * @param descriptionHtml the description text (HTML body fragment, a plain sentence)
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
        JLabel descriptionLabel = wrappedLabel(descriptionHtml, columnWidth + 48);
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
     * scrollbar appears at the initial dialog size, capped at the usable screen height (the
     * scrollbar becomes the fallback only when the dialog is shrunk or the screen is too
     * small to hold the whole dialog).
     * <p>
     * The initial dimensions reserve the opposite scrollbar's thickness (plus a couple of px
     * of rounding slack). A vertical scrollbar therefore does not force a horizontal one, and
     * a horizontal scrollbar does not force a vertical one.
     *
     * @param scroll  the scroll pane holding the content
     * @param content the {@link #content()} panel (its preferred size is the wrapped size)
     */
    public static void sizeScrollToContent(JScrollPane scroll, JComponent content) {
        Dimension contentSize = content.getPreferredSize();
        int width = Math.max(contentSize.width, 200)
                + scroll.getVerticalScrollBar().getPreferredSize().width + 2;
        int maxH = Math.max(200, usableScreenBounds(scroll).height - 130);
        int hbarHeight = scroll.getHorizontalScrollBar().getPreferredSize().height;
        scroll.setPreferredSize(new Dimension(width, Math.min(contentSize.height + hbarHeight + 2, maxH)));
    }

    /**
     * Caps a help dialog at the usable screen size. The dialog's PREFERRED size is the content's
     * natural (packed) size; this sets its MAXIMUM to the display work area, so the dialog can be
     * resized but can never grow past the screen.
     *
     * @param dialog the help dialog to cap
     */
    public static void capToScreen(JDialog dialog) {
        Dimension maximum = usableScreenBounds(dialog).getSize();
        dialog.setMaximumSize(maximum);
        Dimension packed = dialog.getSize();
        if (packed.width > maximum.width || packed.height > maximum.height) {
            dialog.setSize(Math.min(packed.width, maximum.width), Math.min(packed.height, maximum.height));
        }
    }

    private static Rectangle usableScreenBounds(Component relativeTo) {
        GraphicsConfiguration configuration = relativeTo == null ? null : relativeTo.getGraphicsConfiguration();
        if (configuration != null) {
            Rectangle bounds = configuration.getBounds();
            Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration);
            return new Rectangle(bounds.x + insets.left, bounds.y + insets.top,
                    bounds.width - insets.left - insets.right, bounds.height - insets.top - insets.bottom);
        }
        if (!GraphicsEnvironment.isHeadless()) {
            return GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        }
        Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();
        return new Rectangle(0, 0, screenSize.width, screenSize.height);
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
        JLabel descriptionLabel = wrappedLabel(description, ROW_DESCRIPTION_OFFSET);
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