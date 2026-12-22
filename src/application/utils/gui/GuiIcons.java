package application.utils.gui;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

import javax.swing.*;
import java.awt.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Provides access to the application's icon set using FontAwesome icons.
 * <p>
 * This class acts as a centralized factory for Swing Icons, ensuring:
 * <ul>
 *   <li>Consistent use of FontAwesome across all UI components</li>
 *   <li>Thread-safe FontAwesome font registration (prevents white rectangle rendering)</li>
 *   <li>Single source of truth for icon sizes and default colors</li>
 *   <li>Dynamic scaling relative to the global UI font size</li>
 * </ul>
 * Follows the same centralized accessor pattern as {@link GuiColors}.
 *
 * @see GuiColors
 * @see IconFontSwing
 */
public final class GuiIcons {

    /** Default icon size fallback when UIManager font is unavailable */
    private static final int DEFAULT_BASE_SIZE = 14;
    /** Minimum allowed icon size to prevent illegible icons */
    private static final int MIN_ICON_SIZE = 8;

    private static final AtomicBoolean FONT_REGISTERED = new AtomicBoolean(false);

    private GuiIcons() {
        // Prevent instantiation
    }

    // ====================================================================
    // Dynamic Size Calculation - Scales with global UI font
    // ====================================================================

    /**
     * Gets the base icon size derived from the current UIManager font.
     * This allows icons to scale proportionally when the global font size changes.
     *
     * @return Current base icon size in pixels, or default if UIManager unavailable
     */
    public static int getBaseSize() {
        try {
            Font font = UIManager.getFont("Label.font");
            if (font != null) {
                return Math.max(MIN_ICON_SIZE, font.getSize());
            }
        } catch (Exception ignored) {
            // UIManager not initialized yet
        }
        return DEFAULT_BASE_SIZE;
    }

    /**
     * Icon size: tiny indicators (e.g., tab status dots).
     * Approximately 70% of base font size.
     */
    public static int sizeTiny() {
        return Math.max(MIN_ICON_SIZE, Math.round(getBaseSize() * 0.7f));
    }

    /**
     * Icon size: small labels and help icons.
     * Equal to base font size.
     */
    public static int sizeSmall() {
        return getBaseSize();
    }

    /**
     * Icon size: toolbar buttons and standard actions.
     * Approximately 130% of base font size.
     */
    public static int sizeMedium() {
        return Math.round(getBaseSize() * 1.3f);
    }

    /**
     * Icon size: large toolbar items and dialogs.
     * Approximately 170% of base font size.
     */
    public static int sizeLarge() {
        return Math.round(getBaseSize() * 1.7f);
    }

    // ====================================================================
    // Legacy constants - Fixed fallback sizes (deprecated, use dynamic methods)
    // ====================================================================

    /** @deprecated Use {@link #sizeTiny()} for dynamic sizing */
    @Deprecated
    public static final int SIZE_TINY = 10;
    /** @deprecated Use {@link #sizeSmall()} for dynamic sizing */
    @Deprecated
    public static final int SIZE_SMALL = 14;
    /** @deprecated Use {@link #sizeMedium()} for dynamic sizing */
    @Deprecated
    public static final int SIZE_MEDIUM = 18;
    /** @deprecated Use {@link #sizeLarge()} for dynamic sizing */
    @Deprecated
    public static final int SIZE_LARGE = 24;

    // ====================================================================
    // Node Lifecycle State Icons
    // ====================================================================

    /** Green play icon for a running node (matches the Start/Play control). */
    public static Icon running(int size) {
        return build(FontAwesome.PLAY, size, GuiColors.getApplied());
    }

    /** Amber spinner icon for initializing state. */
    public static Icon initializing(int size) {
        return build(FontAwesome.SPINNER, size, GuiColors.getTransition());
    }

    /** Amber spinner icon for stopping state. */
    public static Icon stopping(int size) {
        return build(FontAwesome.SPINNER, size, GuiColors.getTransition());
    }

    /** Red warning icon for error state. */
    public static Icon error(int size) {
        return build(FontAwesome.EXCLAMATION_TRIANGLE, size, GuiColors.getContrastRed());
    }

    /**
     * Red question-circle icon for an unverified / untrusted instance state:
     * the port responded but the server identity could not be confirmed, so the
     * instance may belong to a different profile. Distinct from {@link #error(int)}
     * (a verified failure) and from {@link #portInUse(int)} (a verified port
     * collision) so all three states remain visually distinguishable.
     */
    public static Icon unverified(int size) {
        return build(FontAwesome.QUESTION_CIRCLE, size, GuiColors.getContrastRed());
    }

    /**
     * Red exclamation-circle icon for a verified port-in-use collision: another
     * listener already owns the configured port. Distinct from
     * {@link #error(int)} (a generic failure) and {@link #unverified(int)}
     * (an unconfirmed identity) so all three states remain visually
     * distinguishable.
     */
    public static Icon portInUse(int size) {
        return build(FontAwesome.EXCLAMATION_CIRCLE, size, GuiColors.getContrastRed());
    }

    /** Purple pause icon for a paused (sync) state. */
    public static Icon paused(int size) {
        return build(FontAwesome.PAUSE, size, GuiColors.getPaused());
    }

    /**
     * Green check icon for an initialized/ready node: the project's "ready"
     * language is a plain green check (the same glyph+color as
     * {@link #created(int)}), NOT a blue circled check — the node UI and the
     * MariaDB UI both resolve their ready state through this SSOT entry.
     */
    public static Icon ready(int size) {
        return build(FontAwesome.CHECK, size, GuiColors.getApplied());
    }

    /** Red shutdown icon for a stopped (shut down) node (matches the Stop/Shutdown control). */
    public static Icon stopped(int size) {
        return build(FontAwesome.POWER_OFF, size, GuiColors.getContrastRed());
    }

    /** Green check icon for a created (never started) node. */
    public static Icon created(int size) {
        return build(FontAwesome.CHECK, size, GuiColors.getApplied());
    }

    /** Cube icon for a node generating blocks. */
    public static Icon generating(int size) {
        return build(FontAwesome.CUBE, size, GuiColors.getPeerActive());
    }

    /** Green scissors icon for an archival maintenance phase (trim / prune). */
    public static Icon maintenance(int size) {
        return build(FontAwesome.SCISSORS, size, GuiColors.getApplied());
    }

    /** Null icon for idle/stopped states (no icon displayed). */
    public static Icon idle(int size) {
        return null;
    }

    // ====================================================================
    // Common UI Action Icons
    // ====================================================================

    /** Refresh/reload icon. */
    public static Icon refresh() {
        return build(FontAwesome.REFRESH, SIZE_MEDIUM, GuiColors.getApplied());
    }

    public static Icon refresh(int size) {
        return build(FontAwesome.REFRESH, size, GuiColors.getApplied());
    }

    /** Delete/remove icon. */
    public static Icon delete() {
        return build(FontAwesome.TRASH, SIZE_MEDIUM, GuiColors.getContrastRed());
    }

    public static Icon delete(int size) {
        return build(FontAwesome.TRASH, size, GuiColors.getContrastRed());
    }

    /** Settings/configuration icon. */
    public static Icon settings() {
        return build(FontAwesome.COG, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon settings(int size) {
        return build(FontAwesome.COG, size, GuiColors.getButtonIcon());
    }

    /** Globe/web icon. */
    public static Icon globe() {
        return build(FontAwesome.GLOBE, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon globe(int size) {
        return build(FontAwesome.GLOBE, size, GuiColors.getButtonIcon());
    }

    /** Arrow left icon. */
    public static Icon arrowLeft() {
        return build(FontAwesome.ARROW_LEFT, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon arrowLeft(int size) {
        return build(FontAwesome.ARROW_LEFT, size, GuiColors.getButtonIcon());
    }

    /** Arrow right icon. */
    public static Icon arrowRight() {
        return build(FontAwesome.ARROW_RIGHT, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon arrowRight(int size) {
        return build(FontAwesome.ARROW_RIGHT, size, GuiColors.getButtonIcon());
    }

    /** Arrow up icon. */
    public static Icon arrowUp() {
        return build(FontAwesome.ARROW_UP, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon arrowUp(int size) {
        return build(FontAwesome.ARROW_UP, size, GuiColors.getButtonIcon());
    }

    /** Arrow down icon. */
    public static Icon arrowDown() {
        return build(FontAwesome.ARROW_DOWN, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon arrowDown(int size) {
        return build(FontAwesome.ARROW_DOWN, size, GuiColors.getButtonIcon());
    }

    /** Database icon. */
    public static Icon database() {
        return build(FontAwesome.DATABASE, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon database(int size) {
        return build(FontAwesome.DATABASE, size, GuiColors.getButtonIcon());
    }

    /** Power/shutdown icon. */
    public static Icon powerOff() {
        return build(FontAwesome.POWER_OFF, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon powerOff(int size) {
        return build(FontAwesome.POWER_OFF, size, GuiColors.getButtonIcon());
    }

    /** Play/start icon. */
    public static Icon play() {
        return build(FontAwesome.PLAY, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon play(int size) {
        return build(FontAwesome.PLAY, size, GuiColors.getButtonIcon());
    }

    /** Pencil/edit icon. */
    public static Icon edit() {
        return build(FontAwesome.PENCIL, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon edit(int size) {
        return build(FontAwesome.PENCIL, size, GuiColors.getButtonIcon());
    }

    /** Book/documentation icon. */
    public static Icon book() {
        return build(FontAwesome.BOOK, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon book(int size) {
        return build(FontAwesome.BOOK, size, GuiColors.getButtonIcon());
    }

    /** Wrench/tool icon. */
    public static Icon tool() {
        return build(FontAwesome.WRENCH, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon tool(int size) {
        return build(FontAwesome.WRENCH, size, GuiColors.getButtonIcon());
    }

    /** Scissors icon. */
    public static Icon scissors() {
        return build(FontAwesome.SCISSORS, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon scissors(int size) {
        return build(FontAwesome.SCISSORS, size, GuiColors.getButtonIcon());
    }

    /** Clock/time icon. */
    public static Icon clock() {
        return build(FontAwesome.CLOCK_O, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon clock(int size) {
        return build(FontAwesome.CLOCK_O, size, GuiColors.getButtonIcon());
    }

    /** Flask/experimental icon. */
    public static Icon flask() {
        return build(FontAwesome.FLASK, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon flask(int size) {
        return build(FontAwesome.FLASK, size, GuiColors.getButtonIcon());
    }

    /** Hamburger menu icon. */
    public static Icon menu() {
        return build(FontAwesome.BARS, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon menu(int size) {
        return build(FontAwesome.BARS, size, GuiColors.getButtonIcon());
    }

    /** Fire icon (Phoenix). */
    public static Icon fire() {
        return build(FontAwesome.FIRE, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon fire(int size) {
        return build(FontAwesome.FIRE, size, GuiColors.getButtonIcon());
    }

    /** Check-circle success icon. */
    public static Icon checkCircle() {
        return build(FontAwesome.CHECK_CIRCLE, SIZE_MEDIUM, new Color(0, 128, 0));
    }

    public static Icon checkCircle(int size) {
        return build(FontAwesome.CHECK_CIRCLE, size, new Color(0, 128, 0));
    }

    /**
     * Pickaxe icon rendered from the Unicode PICK character (U+26CF, ⛏).
     * <p>
     * The bundled FontAwesome 4.7 icon set contains no pickaxe glyph (it only
     * appears in FontAwesome 6), so this icon paints the Unicode character
     * instead. It uses a <b>dedicated symbol font</b> that is selected once
     * and does NOT follow the global GUI font selection: GUI settings may
     * only change the icon's <i>size</i> (via the toolbar icon size), never
     * its type, so the icon always looks the same. The glyph is monochrome,
     * so the requested color (e.g. green/red verification state) is applied.
     *
     * @param size  the icon size in pixels (square)
     * @param color the icon color
     * @return a square {@link Icon} of the requested size and color
     */
    public static Icon pickaxe(int size, Color color) {
        return new PickaxeIcon(size, color);
    }

    /** Backward/rewind icon. */
    public static Icon backward() {
        return build(FontAwesome.BACKWARD, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon backward(int size) {
        return build(FontAwesome.BACKWARD, size, GuiColors.getButtonIcon());
    }

    /** Step-backward icon. */
    public static Icon stepBackward() {
        return build(FontAwesome.STEP_BACKWARD, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon stepBackward(int size) {
        return build(FontAwesome.STEP_BACKWARD, size, GuiColors.getButtonIcon());
    }

    /** Window restore icon. */
    public static Icon windowRestore() {
        return build(FontAwesome.WINDOW_RESTORE, SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon windowRestore(int size) {
        return build(FontAwesome.WINDOW_RESTORE, size, GuiColors.getButtonIcon());
    }

    /** Magic wand/convert icon. */
    public static Icon magic() {
        return build(FontAwesome.MAGIC, SIZE_MEDIUM, GuiColors.getHelpIcon());
    }

    public static Icon magic(int size) {
        return build(FontAwesome.MAGIC, size, GuiColors.getHelpIcon());
    }

    /**
     * Thin-line "add" (plus) icon.
     * <p>
     * The bundled FontAwesome 4.7 set has no thin-line plus glyph
     * ({@code PLUS} is a heavy solid cross), so this icon is drawn
     * programmatically with two antialiased, round-capped strokes — the same
     * approach as {@code PickaxeIcon}. It does not depend on the global GUI
     * font, so GUI font changes cannot alter its appearance; only its size.
     *
     * @return a thin-line plus {@link Icon} in the default button-icon color
     */
    public static Icon plus() {
        return plus(SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon plus(int size) {
        return plus(size, GuiColors.getButtonIcon());
    }

    /**
     * Thin-line "add" (plus) icon in a custom color.
     *
     * @param size  the icon size in pixels (square)
     * @param color the stroke color
     * @return a thin-line plus {@link Icon} of the requested size and color
     */
    public static Icon plus(int size, Color color) {
        return new PlusIcon(size, color);
    }

    /**
     * Thin-line "chevron up" icon, drawn programmatically (custom icon).
     * <p>
     * Like {@code PlusIcon} it does not depend on the global GUI font, so GUI
     * font changes cannot alter its appearance; only its size.
     *
     * @return a chevron-up {@link Icon} in the default button-icon color
     */
    public static Icon chevronUp() {
        return chevronUp(SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon chevronUp(int size) {
        return chevronUp(size, GuiColors.getButtonIcon());
    }

    /**
     * Thin-line "chevron up" icon in a custom color.
     *
     * @param size  the icon size in pixels (square)
     * @param color the stroke color
     * @return a chevron-up {@link Icon} of the requested size and color
     */
    public static Icon chevronUp(int size, Color color) {
        return new ChevronIcon(size, color, true);
    }

    /**
     * Thin-line "chevron down" icon, drawn programmatically (custom icon).
     *
     * @return a chevron-down {@link Icon} in the default button-icon color
     */
    public static Icon chevronDown() {
        return chevronDown(SIZE_MEDIUM, GuiColors.getButtonIcon());
    }

    public static Icon chevronDown(int size) {
        return chevronDown(size, GuiColors.getButtonIcon());
    }

    /**
     * Thin-line "chevron down" icon in a custom color.
     *
     * @param size  the icon size in pixels (square)
     * @param color the stroke color
     * @return a chevron-down {@link Icon} of the requested size and color
     */
    public static Icon chevronDown(int size, Color color) {
        return new ChevronIcon(size, color, false);
    }

    /**
     * Thin-line "clear" (close) icon: two diagonal round-capped strokes.
     * <p>
     * Like {@code PlusIcon} it is drawn programmatically and does not depend on
     * the global GUI font, so a GUI font change cannot alter its appearance —
     * only its size. It is tinted with the owning component's <i>foreground</i>
     * at paint time (see {@link CrossIcon#paintIcon}), so used as a search
     * field's trailing clear affordance it fades in with the typed text and out
     * again with the placeholder / disabled state — the same tinting the
     * leading magnifier gets from FlatLaf.
     *
     * @param size the icon size in pixels (square)
     * @return a square thin-line cross {@link Icon}
     */
    public static Icon cross(int size) {
        return new CrossIcon(size);
    }

    // ====================================================================
    // Generic Builder - Custom icon with custom color
    // ====================================================================

    /**
     * Builds a FontAwesome icon with the specified character, size and color.
     * Ensures FontAwesome font is registered before building.
     *
     * @param character The FontAwesome icon enum value (e.g., FontAwesome.CIRCLE)
     * @param size      The icon size in pixels
     * @param color     The icon color
     * @return A Swing Icon instance
     */
    public static Icon build(FontAwesome character, int size, Color color) {
        ensureFontAwesomeRegistered();
        return IconFontSwing.buildIcon(character, size, color);
    }

    // ====================================================================
    // Internal
    // ====================================================================

    /**
     * Ensures the FontAwesome font is registered with IconFontSwing.
     * Thread-safe: only registers once using AtomicBoolean.
     */
    private static void ensureFontAwesomeRegistered() {
        if (FONT_REGISTERED.compareAndSet(false, true)) {
            IconFontSwing.register(FontAwesome.getIconFont());
        }
    }

    /**
     * Renders the Unicode PICK character (U+26CF, ⛏) centered in a square
     * icon.
     * <p>
     * The font family is intentionally hardcoded to a symbol font that
     * contains the glyph (verified via {@link Font#canDisplay}) and renders
     * it monochrome so the requested color can be applied. It deliberately
     * does NOT derive from the global GUI font, so GUI font changes cannot
     * alter the icon's appearance — only its size may change.
     */
    private static final class PickaxeIcon implements Icon {

        /** The PICK character (U+26CF, Miscellaneous Symbols block). */
        private static final char PICK = '\u26CF';

        /**
         * Preferred symbol fonts that contain U+26CF, in order.
         * "Segoe UI Symbol" is listed before "Segoe UI Emoji" on purpose:
         * the Emoji variant may render a color (uncolorable) emoji glyph,
         * while the Symbol variant renders a monochrome, colorable glyph.
         */
        private static final String[] PICKAXE_FONT_CANDIDATES = {
                "Segoe UI Symbol", "Segoe UI Emoji",
                "Noto Sans Symbols 2", "Noto Sans Symbols",
                "DejaVu Sans", "Arial Unicode MS"};

        private final int size;
        private final Color color;
        private final Font font;

        private PickaxeIcon(int size, Color color) {
            this.size = Math.max(MIN_ICON_SIZE, size);
            this.color = color;
            this.font = resolvePickaxeFont(this.size);
        }

        /**
         * Picks the first available font family that can display the PICK
         * character. Falls back to the default dialog font if none does.
         */
        private static Font resolvePickaxeFont(int size) {
            for (String family : PICKAXE_FONT_CANDIDATES) {
                Font font = new Font(family, Font.PLAIN, size);
                if (font.canDisplay(PICK)) {
                    return font;
                }
            }
            return new Font(Font.DIALOG, Font.PLAIN, size);
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setColor(color);
            g2.setFont(font);
            FontMetrics fm = g2.getFontMetrics();
            String text = String.valueOf(PICK);
            int tx = x + (size - fm.stringWidth(text)) / 2;
            int ty = y + (size + fm.getAscent() - fm.getDescent()) / 2;
            g2.drawString(text, tx, ty);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }

    /**
     * A thin plus sign drawn with two antialiased, round-capped strokes
     * (used by {@link #plus(int, Color)}).
     */
    private static final class PlusIcon implements Icon {

        private final int size;
        private final Color color;

        private PlusIcon(int size, Color color) {
            this.size = Math.max(MIN_ICON_SIZE, size);
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(color);
                float stroke = Math.max(1.5f, size * 0.13f);
                g2.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                float pad = Math.max(2f, size * 0.14f);
                float cx = x + size / 2f;
                float cy = y + size / 2f;
                float r = size / 2f - pad;
                g2.draw(new java.awt.geom.Line2D.Float(cx - r, cy, cx + r, cy));
                g2.draw(new java.awt.geom.Line2D.Float(cx, cy - r, cx, cy + r));
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }

    /**
     * A thin chevron (up or down) drawn with antialiased, round-capped strokes
     * (used by {@link #chevronUp(int, Color)} / {@link #chevronDown(int, Color)}).
     */
    private static final class ChevronIcon implements Icon {

        private final int size;
        private final Color color;
        private final boolean up;

        private ChevronIcon(int size, Color color, boolean up) {
            this.size = Math.max(MIN_ICON_SIZE, size);
            this.color = color;
            this.up = up;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(color);
                float stroke = Math.max(1.5f, size * 0.12f);
                g2.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                float cx = x + size / 2f;
                float cy = y + size / 2f;
                float span = Math.max(3f, size * 0.25f);
                float dy = span / 2f;
                java.awt.geom.Path2D.Double path = new java.awt.geom.Path2D.Double();
                if (up) {
                    path.moveTo(cx - span, cy + dy);
                    path.lineTo(cx, cy - dy);
                    path.lineTo(cx + span, cy + dy);
                } else {
                    path.moveTo(cx - span, cy - dy);
                    path.lineTo(cx, cy + dy);
                    path.lineTo(cx + span, cy - dy);
                }
                g2.draw(path);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }

    /**
     * A thin "clear" (close) icon drawn as two diagonal antialiased, round-capped
     * strokes (used by {@link #cross(int)}).
     * <p>
     * Unlike {@code PlusIcon} (a fixed color) this icon uses the owning
     * component's <b>foreground</b> color at paint time, so as a search field's
     * trailing clear affordance it tracks the field's text / placeholder tint and
     * the disabled state automatically.
     */
    private static final class CrossIcon implements Icon {

        private final int size;

        private CrossIcon(int size) {
            this.size = Math.max(MIN_ICON_SIZE, size);
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(c != null ? c.getForeground() : Color.GRAY);
                float stroke = Math.max(1.5f, size * 0.13f);
                g2.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                float pad = Math.max(2f, size * 0.14f);
                float x1 = x + pad;
                float y1 = y + pad;
                float x2 = x + size - pad;
                float y2 = y + size - pad;
                g2.draw(new java.awt.geom.Line2D.Float(x1, y1, x2, y2));
                g2.draw(new java.awt.geom.Line2D.Float(x2, y1, x1, y2));
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }
}