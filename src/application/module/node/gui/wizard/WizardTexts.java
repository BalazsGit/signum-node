package application.module.node.gui.wizard;

import application.utils.gui.GuiFontManager;

import javax.swing.JEditorPane;
import javax.swing.text.DefaultCaret;
import javax.swing.text.Document;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;

/**
 * Selectable display text of the node setup wizard.
 * <p>
 * Every display text of the wizard (step titles, keyword headings, engine-detail
 * bodies, descriptions and confirmation summary rows) renders as a non-editable,
 * transparent {@link JEditorPane}: the user can <b>select and copy</b> the text,
 * while the format stays the same as the former labels — the default UI font for
 * the body texts, the bold 1.2× keyword heading font for the titles/keywords,
 * left-aligned, no border.
 * </p>
 * <p>
 * By default the pane reports its preferred size <b>reflowed at a fixed wrap width</b> (the
 * natural width of an HTML document is the full unwrapped line width, which would
 * overflow the fixed-size wizard dialog); the maximum width is clamped to the same
 * wrap width so the text wraps inside BoxLayout containers as well. Responsive
 * panes instead recalculate their height from their assigned width.
 * </p>
 */
public final class WizardTexts {

    /** The wrap width of the wizard step content (the 780 px dialog minus the step insets). */
    public static final int STEP_WRAP_WIDTH = 720;

    /** The wrap width of the wizard's dialog messages (e.g. the exit confirmation). */
    public static final int DIALOG_WRAP_WIDTH = 520;

    private WizardTexts() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** Selectable body text (the default UI font) wrapped at the step content width. */
    public static JEditorPane info(String htmlContent) {
        return info(htmlContent, STEP_WRAP_WIDTH);
    }

    /** Selectable body text (the default UI font) wrapped at the given width. */
    public static JEditorPane info(String htmlContent, int wrapWidth) {
        JEditorPane pane = new WrappedTextPane(wrap(htmlContent), wrapWidth);
        GuiFontManager.applyDefaultFont(pane);
        return pane;
    }

    /** Selectable body text that reflows to its assigned width. */
    public static JEditorPane responsiveInfo(String htmlContent) {
        JEditorPane pane = new ResponsiveTextPane(wrap(htmlContent));
        GuiFontManager.applyDefaultFont(pane);
        return pane;
    }

    /**
     * Selectable body text sized to its natural (single-line) width, capped —
     * and word-wrapped — at the given width: a short text claims only its own
     * width (so an inline icon can sit right after it), while a long text wraps
     * at the cap instead of overflowing the container.
     */
    public static JEditorPane cappedInfo(String htmlContent, int capWidth) {
        JEditorPane pane = new CappedTextPane(wrap(htmlContent), capWidth);
        GuiFontManager.applyDefaultFont(pane);
        return pane;
    }

    /** Selectable heading (the bold 1.2× keyword font — the step-title/keyword style). */
    public static JEditorPane heading(String plainText) {
        return heading(plainText, STEP_WRAP_WIDTH);
    }

    /** Selectable heading (the bold 1.2× keyword font) wrapped at the given width. */
    public static JEditorPane heading(String plainText, int wrapWidth) {
        JEditorPane pane = new WrappedTextPane(wrap(escape(plainText)), wrapWidth);
        pane.setFont(GuiFontManager.getBoldScaledDefaultFont(WizardStep.KEYWORD_FONT_SCALE));
        return pane;
    }

    /** Selectable heading that reflows to its assigned width. */
    public static JEditorPane responsiveHeading(String plainText) {
        JEditorPane pane = new ResponsiveTextPane(wrap(escape(plainText)));
        pane.setFont(GuiFontManager.getBoldScaledDefaultFont(WizardStep.KEYWORD_FONT_SCALE));
        return pane;
    }

    /**
     * Wraps an HTML fragment into the margin-free document the panes use, so the
     * text sits exactly where the former label sat (no HTML body indentation).
     */
    public static String wrap(String htmlContent) {
        return "<html><body style='margin:0'>" + (htmlContent == null ? "" : htmlContent) + "</body></html>";
    }

    /** Escapes the HTML special characters of a plain text (for {@link #wrap}). */
    public static String escape(String plainText) {
        if (plainText == null) {
            return "";
        }
        return plainText.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * A non-editable, non-focus-trapping text pane whose preferred size is reflowed
     * at a fixed wrap width (see the class javadoc).
     */
    private static class WrappedTextPane extends JEditorPane {

        private final int wrapWidth;

        WrappedTextPane(String html, int wrapWidth) {
            super("text/html", html);
            this.wrapWidth = wrapWidth;
            // Non-editable JEditorPane: the display text is NOT typeable but
            // stays SELECTABLE (copyable) like every other text of the
            // application — that is the intended display-text behavior of the
            // wizard (a non-editable editor pane is selectable by default).
            setEditable(false);
            setFocusable(false);
            setOpaque(false);
            setBorder(null);
            // Note: HONOR_DISPLAY_PROPERTIES is deliberately NOT set — the pane's
            // component font (the default UI font / the 1.2× bold heading font) must
            // drive the rendering, not the HTML document's display properties.
            setCaretPosition(0);
        }

        @Override
        public Dimension getPreferredSize() {
            try {
                Document doc = getDocument();
                String text = doc.getText(doc.getStartPosition().getOffset(), doc.getLength());
                java.awt.FontMetrics fm = getFontMetrics(getFont());
                int lines = 0;
                for (String line : reflowedLines(text)) {
                    lines += wrappedLineCount(line, fm, wrapWidth);
                }
                if (lines == 0) {
                    lines = 1;
                }
                return new Dimension(wrapWidth, lines * fm.getHeight());
            } catch (Exception e) {
                return super.getPreferredSize();
            }
        }

        /**
         * The text's logical lines: {@code <br>} breaks a line, every other tag
         * (the document wrapper) is dropped, the HTML entities are decoded.
         * (The serialized document's own line breaks/indentation are NOT line
         * breaks of the rendered text — they are collapsed like every other
         * whitespace.)
         */
        static List<String> reflowedLines(String documentText) {
            String text = documentText == null ? "" : documentText;
            text = text.replaceAll("(?i)<br\\s*/?>", "\u0000"); // sentinel: a real break
            text = text.replaceAll("<[^>]*>", " ");
            text = decodeEntities(text);
            text = text.replaceAll("\\s+", " "); // collapse the serialization's line breaks too
            String[] raw = text.split("\u0000", -1);
            List<String> out = new ArrayList<>();
            for (String r : raw) {
                out.add(r.trim());
            }
            return out;
        }

        /**
         * The number of rendered lines of a (tag-free) line of text word-wrapped
         * at the given effective width (CSS-style word wrap on the spaces).
         */
        static int wrappedLineCount(String line, java.awt.FontMetrics fm, int effectiveWidth) {
            if (line.isEmpty()) {
                return 1;
            }
            int width = 0;
            int lines = 1;
            for (String word : line.split(" ", -1)) {
                int wordWidth = fm.stringWidth(word);
                if (width == 0) {
                    width = wordWidth;
                    while (width > effectiveWidth) { // a single word wider than the pane
                        width -= effectiveWidth;
                        lines++;
                    }
                } else if (width + fm.stringWidth(" ") + wordWidth > effectiveWidth) {
                    width = wordWidth;
                    lines++;
                    while (width > effectiveWidth) {
                        width -= effectiveWidth;
                        lines++;
                    }
                } else {
                    width += fm.stringWidth(" ") + wordWidth;
                }
            }
            return lines;
        }

        /** Decodes the HTML entities the document serializer emits. */
        private static String decodeEntities(String text) {
            java.util.regex.Matcher m =
                    java.util.regex.Pattern.compile("&#(x[0-9a-fA-F]+|\\d+);").matcher(text);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String code = m.group(1);
                int cp = (code.startsWith("x") || code.startsWith("X"))
                        ? Integer.parseInt(code.substring(1), 16)
                        : Integer.parseInt(code);
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(String.valueOf((char) cp)));
            }
            m.appendTail(sb);
            return sb.toString()
                    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&quot;", "\"").replace("&nbsp;", " ");
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(wrapWidth, Integer.MAX_VALUE);
        }

        @Override
        public void setBounds(int x, int y, int width, int height) {
            boolean widthChanged = width != getWidth();
            super.setBounds(x, y, width, height);
            if (widthChanged) {
                // The next layout must use the height at the newly assigned width
                // (the responsive / capped panes reflow to their assigned width).
                revalidate();
            }
        }
    }

    private static final class ResponsiveTextPane extends WrappedTextPane {

        ResponsiveTextPane(String html) {
            super(html, STEP_WRAP_WIDTH);
        }

        @Override
        public void updateUI() {
            super.updateUI();
            if (getCaret() instanceof DefaultCaret caret) {
                // Text updates must not scroll the enclosing wizard to this pane.
                caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
            }
        }

        @Override
        public Dimension getPreferredSize() {
            if (getWidth() <= 0 || getUI() == null) {
                return super.getPreferredSize();
            }
            java.awt.Insets insets = getInsets();
            int width = Math.max(1, getWidth() - insets.left - insets.right);
            javax.swing.text.View view = getUI().getRootView(this);
            view.setSize(width, Integer.MAX_VALUE);
            int height = (int) Math.ceil(view.getPreferredSpan(javax.swing.text.View.Y_AXIS));
            return new Dimension(STEP_WRAP_WIDTH, height + insets.top + insets.bottom);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE);
        }
    }

    /**
     * A display text pane whose preferred width is its natural (longest-line)
     * width capped at the constructor's cap width, and whose height is the
     * line count at that width (a long text wraps at the cap, a short one
     * claims only its own width).
     */
    private static final class CappedTextPane extends WrappedTextPane {

        private final int capWidth;

        CappedTextPane(String html, int capWidth) {
            super(html, capWidth);
            this.capWidth = capWidth;
        }

        @Override
        public void updateUI() {
            super.updateUI();
            if (getCaret() instanceof DefaultCaret caret) {
                // Text updates must not scroll the enclosing wizard to this pane.
                caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
            }
        }

        @Override
        public Dimension getPreferredSize() {
            if (getUI() == null) {
                return super.getPreferredSize();
            }
            java.awt.Insets insets = getInsets();
            int horizontalInsets = insets.left + insets.right;
            int verticalInsets = insets.top + insets.bottom;
            javax.swing.text.View view = getUI().getRootView(this);
            if (view == null) {
                return super.getPreferredSize();
            }
            // Measure with the actual HTML view (not getFontMetrics(getFont()))
            // so the assigned width matches what HTMLEditorKit renders and the
            // last word never wraps onto a clipped second line.
            view.setSize(Float.MAX_VALUE, Float.MAX_VALUE);
            int natural = (int) Math.ceil(view.getPreferredSpan(javax.swing.text.View.X_AXIS)) + 1;
            int width = Math.max(1, Math.min(capWidth, natural + horizontalInsets));
            view.setSize(Math.max(1, width - horizontalInsets), Integer.MAX_VALUE);
            int height = (int) Math.ceil(view.getPreferredSpan(javax.swing.text.View.Y_AXIS));
            return new Dimension(width, Math.max(1, height + verticalInsets));
        }
    }
}
