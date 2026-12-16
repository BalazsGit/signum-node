package application.module.database.gui;

import application.utils.gui.GuiColors;
import application.utils.gui.IconFontCache;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.Icon;
import java.awt.Color;
import java.util.function.Supplier;

/**
 * Semantic icon definitions shared by database configuration and profile panels.
 * <p>
 * The lifecycle actions mirror the node toolbar's icon language exactly
 * ({@code NodeToolbar}): START is PLAY in the start green
 * ({@link GuiColors#getPeerActive()}), STOP is POWER_OFF in the conflict red
 * (the node's shutdown control), RESTART is REFRESH in the neutral button-icon
 * color. Single source of truth — the MariaDB toolbar, the legacy profile
 * panels and the configuration panels all resolve through here, so the icon
 * and color never diverge between surfaces.
 * </p>
 */
enum DatabaseActionIcon {
    VALIDATION_SUCCESS(FontAwesome.CHECK_CIRCLE, GuiColors::getApplied),
    VALIDATION_ERROR(FontAwesome.TIMES_CIRCLE, GuiColors::getContrastRed),
    START(FontAwesome.PLAY, GuiColors::getPeerActive),
    STOP(FontAwesome.POWER_OFF, GuiColors::getContrastRed),
    RESTART(FontAwesome.REFRESH, GuiColors::getButtonIcon);

    private final FontAwesome glyph;
    private final Supplier<Color> colorSupplier;

    DatabaseActionIcon(FontAwesome glyph, Supplier<Color> colorSupplier) {
        this.glyph = glyph;
        this.colorSupplier = colorSupplier;
    }

    /** The FontAwesome glyph of this action (needed for hover-scale icon pairs). */
    FontAwesome glyph() {
        return glyph;
    }

    /** The action's current palette color (re-read on every call — L&F safe). */
    Color color() {
        return colorSupplier.get();
    }

    Icon icon(float size) {
        return IconFontCache.buildIcon(glyph, size, colorSupplier.get());
    }
}
