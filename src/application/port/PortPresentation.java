package application.port;

import java.awt.Component;
import java.awt.Font;
import java.util.List;
import java.util.function.Function;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.ListCellRenderer;

/**
 * The Swing decoration for configured-port presentation (follow-up plan §6/§C):
 * a port configured by ANOTHER profile is shown struck through (the editor
 * text and the popup candidates) and a tooltip names every known owning
 * profile and states that a configured port is not necessarily occupied.
 *
 * <p>This is presentation only: it never changes validation, the value, the
 * caret, keyboard input or the field's state colors. The decoration is applied
 * and removed through a client property, so restoring the feature flag or
 * clearing a match always restores the original font and tooltip.
 *
 * <p>Read errors are never presented as "no other profile": when the snapshot
 * is incomplete the tooltip says the ownership could not be fully verified.
 *
 * @see ConfiguredPorts
 * @see PortConflictFeature
 */
public final class PortPresentation {

    /** The client property marking a component as struck through by this helper. */
    public static final String STRUCK_THROUGH = "application.port.struckThrough";

    /** The client property holding the pre-decoration font (for exact restore). */
    private static final String BASE_FONT = "application.port.baseFont";

    /** The client property holding the captured base popup renderer of a decorated combo. */
    private static final String BASE_RENDERER = "application.port.baseRenderer";

    /** The client property holding the pre-decoration tooltip (for exact restore). */
    private static final String BASE_TOOLTIP = "application.port.baseTooltip";

    /**
     * The AWT font style bit for the strikethrough attribute.
     * <p>
     * The toolkit's style constant is not on this toolchain's compile
     * classpath, so the fixed AWT style bit (bold = 1, italic = 2,
     * strikethrough = 8, underline = 16) is declared here explicitly.
     * </p>
     */
    private static final int FONT_STYLE_STRIKE_THROUGH = 8;


    /** The tooltip fragment stating the configured-vs-occupied distinction. */
    public static final String NOT_NECESSARILY_OCCUPIED =
            "A configured port is not necessarily currently occupied.";

    /** The tooltip fragment for a partially readable source. */
    public static final String COULD_NOT_VERIFY =
            "The full list of owning profiles could not be verified (some profiles could not be read).";

    private PortPresentation() {
        // static utility
    }

    /**
     * The tooltip text for the given owners: every known owning profile is
     * named, the configured-vs-occupied distinction is stated, and a
     * partially readable source is reported as unverified — never as absent.
     *
     * @param owners     the other-profile owners of the port (may be empty)
     * @param incomplete whether the source could not be fully read
     * @return the tooltip text, or {@code null} when the port has no other
     *         owner and the source was fully readable (nothing to say)
     */
    public static String tooltip(List<ConfiguredPorts.Owner> owners, boolean incomplete) {
        if (owners.isEmpty() && !incomplete) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        if (!owners.isEmpty()) {
            for (ConfiguredPorts.Owner owner : owners) {
                if (text.length() > 0) {
                    text.append("<br>");
                }
                text.append(owner.label());
            }
            text.append("<br>").append(NOT_NECESSARILY_OCCUPIED);
        }
        if (incomplete) {
            if (text.length() > 0) {
                text.append("<br>");
            }
            text.append(COULD_NOT_VERIFY);
        }
        return text.toString();
    }

    /**
     * Applies (or clears) the configured-port decoration on a text-bearing
     * component: the strikethrough font and the owner tooltip. The original
     * font and tooltip are restored exactly when the decoration is cleared,
     * so flag off / cleared match behaves exactly as before.
     *
     * @param component the component to decorate (the combo editor text field,
     *                  a popup cell, or a plain text field)
     * @param struck    whether to strike the text through
     * @param tooltip   the tooltip text (may be {@code null} to clear)
     */
    public static void decorate(JComponent component, boolean struck, String tooltip) {
        if (component == null) {
            return;
        }
        if (struck) {
            // The pre-decoration font is captured once (a null marker means
            // "not yet captured"), so repeated applications never compound
            // the strikethrough derivation.
            Object base = component.getClientProperty(BASE_FONT);
            if (base == null) {
                component.putClientProperty(BASE_FONT, component.getFont());
                base = component.getFont();
            }
            Font baseFont = (Font) base;
            if (baseFont != null) {
                component.setFont(baseFont.deriveFont(FONT_STYLE_STRIKE_THROUGH));
            }
            // Preserve the component's existing tooltip (for example the state
            // renderer's "Status: Unsaved" text) and append the owner
            // information below it; clearing restores the original text.
            if (component.getClientProperty(BASE_TOOLTIP) == null) {
                component.putClientProperty(BASE_TOOLTIP, component.getToolTipText());
            }
            String baseTooltip = (String) component.getClientProperty(BASE_TOOLTIP);
            component.setToolTipText(baseTooltip == null
                    ? tooltip
                    : baseTooltip + "<br>" + (tooltip == null ? "" : tooltip));
        } else if (Boolean.TRUE.equals(component.getClientProperty(STRUCK_THROUGH))) {
            // A previous decoration must be undone: restore the captured font
            // and tooltip (a captured null tooltip means "none before").
            Object baseFont = component.getClientProperty(BASE_FONT);
            if (baseFont != null) {
                component.setFont((Font) baseFont);
                component.putClientProperty(BASE_FONT, null);
            }
            component.setToolTipText((String) component.getClientProperty(BASE_TOOLTIP));
            component.putClientProperty(BASE_TOOLTIP, null);
        }
        component.putClientProperty(STRUCK_THROUGH, Boolean.valueOf(struck));
    }

    /**
     * Decorates a re-rendered popup cell: the base renderer re-applies its
     * own font and tooltip on every render, so the decoration composes with
     * the CURRENT cell state (append, never restore) instead of capturing a
     * one-shot base.
     *
     * @param cell        the rendered cell (never null)
     * @param struck      whether to strike the text through
     * @param ownerTooltip the owner tooltip text (may be {@code null})
     */
    static void decorateCell(JComponent cell, boolean struck, String ownerTooltip) {
        if (struck) {
            Object base = cell.getClientProperty(BASE_FONT);
            if (base == null) {
                cell.putClientProperty(BASE_FONT, cell.getFont());
                base = cell.getFont();
            }
            Font baseFont = (Font) base;
            if (baseFont != null) {
                cell.setFont(baseFont.deriveFont(FONT_STYLE_STRIKE_THROUGH));
            }
            String current = cell.getToolTipText();
            cell.setToolTipText(current == null || current.isEmpty()
                    ? ownerTooltip
                    : current + "<br>" + ownerTooltip);
        }
        cell.putClientProperty(STRUCK_THROUGH, Boolean.valueOf(struck));
    }

    /** @return whether the component currently carries the struck-through decoration */
    public static boolean isDecorated(JComponent component) {
        if (component == null) {
            return false;
        }
        return Boolean.TRUE.equals(component.getClientProperty(STRUCK_THROUGH));
    }

    /**
     * A popup renderer that strikes through the candidates configured by
     * another profile while composing with the base renderer (the list
     * selection background, hover and the item text are all preserved).
     *
     * @param base       the base renderer (never null)
     * @param owners     the owners to present (never null)
     * @param incomplete whether the source could not be fully read
     * @param <T>        the item type
     * @return the composed renderer
     */
    @SuppressWarnings("unchecked")
    public static <T> ListCellRenderer<T> popupRenderer(ListCellRenderer<T> base,
            List<ConfiguredPorts.Owner> owners, boolean incomplete) {
        String tooltip = tooltip(owners, incomplete);
        return (list, value, index, isSelected, cellHasFocus) -> {
            Component cell = base.getListCellRendererComponent(
                    (JList<? extends T>) list, value, index, isSelected, cellHasFocus);
            if (cell instanceof JComponent jc) {
                decorate(jc, tooltip != null, tooltip);
            }
            return cell;
        };
    }

    /**
     * Parses a popup cell value or editor text into a TCP port.
     *
     * @param value the cell value or text (may be {@code null} or non-numeric)
     * @return the port (1..65535), or {@code null} when the value is not a
     *         valid port number
     */
    public static Integer parsePort(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            int port = Integer.parseInt(text);
            return (port >= 1 && port <= 65535) ? port : null;
        } catch (NumberFormatException malformed) {
            return null;
        }
    }

    /**
     * A popup renderer that decorates each candidate independently: a
     * candidate whose port number is configured by another profile is struck
     * through and carries the owner tooltip; every other candidate is rendered
     * by the base renderer untouched.
     *
     * @param base         the base renderer (never null; its text, colors and
     *                     selection handling are preserved)
     * @param ownersByPort the per-port owner lookup (never null)
     * @param incomplete   whether the source could not be fully read (the
     *                     tooltip of a decorated candidate says so)
     * @param <T>          the item type
     * @return the composed renderer
     */
    @SuppressWarnings("unchecked")
    public static <T> ListCellRenderer<T> popupRenderer(ListCellRenderer<T> base,
            Function<Integer, List<ConfiguredPorts.Owner>> ownersByPort, boolean incomplete) {
        return (list, value, index, isSelected, cellHasFocus) -> {
            Component cell = base.getListCellRendererComponent(
                    (JList<? extends T>) list, value, index, isSelected, cellHasFocus);
            if (!(cell instanceof JComponent jc)) {
                return cell;
            }
            Integer port = parsePort(value);
            if (port == null) {
                return cell;
            }
            List<ConfiguredPorts.Owner> owners = ownersByPort.apply(port);
            decorateCell(jc, !owners.isEmpty(), tooltip(owners, incomplete));
            return cell;
        };
    }

    /**
     * Applies (or clears) the per-candidate popup decoration on a combo,
     * composing with the combo's current renderer. The base renderer is
     * captured once on the combo (client property), so repeated refreshes
     * never compound the wrapping, and clearing restores exactly the renderer
     * that was there before.
     *
     * @param combo        the combo whose popup should be decorated (null or a
     *                     non-combo component is ignored)
     * @param ownersByPort the per-port owner lookup ({@code null} = clear the
     *                     decoration and restore the base renderer)
     * @param incomplete   whether the source could not be fully read
     */
    @SuppressWarnings("unchecked")
    public static void decoratePopup(JComponent combo,
            Function<Integer, List<ConfiguredPorts.Owner>> ownersByPort, boolean incomplete) {
        if (!(combo instanceof JComboBox<?> box)) {
            return;
        }
        Object base = combo.getClientProperty(BASE_RENDERER);
        if (ownersByPort == null) {
            if (base != null) {
                box.setRenderer((ListCellRenderer<Object>) base);
                combo.putClientProperty(BASE_RENDERER, null);
            }
            return;
        }
        if (base == null) {
            base = box.getRenderer();
            combo.putClientProperty(BASE_RENDERER, base);
        }
        box.setRenderer(popupRenderer((ListCellRenderer<Object>) base, ownersByPort, incomplete));
    }
}