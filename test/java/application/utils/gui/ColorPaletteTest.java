package application.utils.gui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.Color;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link ColorPalette#decodeColor(String)} — the palette color parser
 * that, unlike {@link Color#decode(String)}, also accepts 8-digit
 * ({@code #AARRGGBB}) and 4-digit ({@code #ARGB}) hex values. Semi-transparent
 * palette entries (e.g. the flat-light/dark {@code gui.search.match} colors) are
 * 8-digit hex; before this fix {@code Color.decode} threw on them and the key was
 * silently dropped from the loaded palette.
 */
@DisplayName("ColorPalette decodeColor Tests")
class ColorPaletteTest {

    @Test
    @DisplayName("8-digit #AARRGGBB is parsed with alpha (the flat-dark search keys)")
    void eightDigitArgbIsParsed() {
        // #DC2B54A8 -> alpha=0xDC, red=0x2B, green=0x54, blue=0xA8
        Color c = ColorPalette.decodeColor("#DC2B54A8");
        assertEquals(0xDC, c.getAlpha(), "alpha");
        assertEquals(0x2B, c.getRed(), "red");
        assertEquals(0x54, c.getGreen(), "green");
        assertEquals(0xA8, c.getBlue(), "blue");
    }

    @Test
    @DisplayName("4-digit #ARGB is expanded to #AARRGGBB by doubling each nibble")
    void fourDigitArgbIsExpanded() {
        // #F0A8 -> #FF00AA88 -> alpha=0xFF, red=0x00, green=0xAA, blue=0x88
        Color c = ColorPalette.decodeColor("#F0A8");
        assertEquals(0xFF, c.getAlpha(), "alpha");
        assertEquals(0x00, c.getRed(), "red");
        assertEquals(0xAA, c.getGreen(), "green");
        assertEquals(0x88, c.getBlue(), "blue");
    }

    @Test
    @DisplayName("6-digit #RRGGBB still works (opaque, via Color.decode)")
    void sixDigitRgbWorks() {
        Color c = ColorPalette.decodeColor("#64B5F6");
        assertEquals(0xFF, c.getAlpha(), "opaque alpha");
        assertEquals(0x64, c.getRed(), "red");
        assertEquals(0xB5, c.getGreen(), "green");
        assertEquals(0xF6, c.getBlue(), "blue");
    }

    @Test
    @DisplayName("an invalid hex digit throws NumberFormatException")
    void invalidHexDigitThrows() {
        // The reduced JDK's Color.decode only understands hex (no named colors),
        // and does not validate hex length (e.g. "#12345" parses as a plain
        // number). A non-hex digit is the reliable way to exercise the failure.
        assertThrows(NumberFormatException.class, () -> ColorPalette.decodeColor("#GGGGGG"));
    }

    @Test
    @DisplayName("loading the flat-dark palette parses the 8-digit search keys (no silent drop)")
    void flatDarkPaletteParsesEightDigitSearchKeys() {
        ColorPalette palette = ColorPalette.loadFromResources("/flatlaf/palettes/flat-dark.palette.json");
        Color match = palette.getColor("gui.search.match", null);
        assertNotNull(match, "gui.search.match must be present (8-digit hex must parse, not be dropped)");
        assertTrue(match.getAlpha() < 255, "the search match overlay stays semi-transparent");
        Color activeMatch = palette.getColor("gui.search.active.match", null);
        assertNotNull(activeMatch, "gui.search.active.match must be present (8-digit hex must parse)");
    }

    @Test
    @DisplayName("both bundled themes define the selected-profile color")
    void bundledThemesDefineSelectedProfileColor() {
        ColorPalette light = ColorPalette.loadFromResources("/flatlaf/palettes/flat-light.palette.json");
        ColorPalette dark = ColorPalette.loadFromResources("/flatlaf/palettes/flat-dark.palette.json");

        assertNotNull(light.getColor("selected", null), "flat-light must define selected");
        assertNotNull(dark.getColor("selected", null), "flat-dark must define selected");
        assertTrue(ColorPaletteManager.getAllKeys().contains("selected"),
                "selected must be discoverable in the Appearance color settings");
    }
}
