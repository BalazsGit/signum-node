package application.module.appearance;

import com.formdev.flatlaf.FlatDarkLaf;
import application.utils.config.ReservedNames;

/**
 * Hardcoded L0 (baseline) default appearance values for the Signum Node GUI.
 *
 * <p>In the two-layer profile architecture, this class is the single source of
 * truth for the (default) appearance. The virtual (default) profile entry in the
 * GUI is backed by these values — it is NOT a file on disk.</p>
 *
 * <p>The effective appearance for any profile is resolved as:
 * <pre>
 *   L0: AppearanceDefaults (hardcoded, this class)
 *      ← L2: conf/appearance/profiles/{name}.properties
 * </pre>
 * Keys not present in the L2 file fall through to the L0 values.</p>
 */
public final class AppearanceDefaults {

    /**
     * The name of the built-in, virtual <b>(default)</b> appearance profile — the
     * L0 hardcoded baseline. It is a code-only sentinel, <b>NOT</b> a file on disk,
     * and the shared source of truth for that name is
     * {@link ReservedNames#VIRTUAL_DEFAULT_PROFILE_NAME}. The GUI's
     * {@code AppearancePanel.DEFAULT_PROFILE_NAME} equals this, and the startup
     * assignment ({@code gui-settings.json} {@code appearance.startupProfile})
     * stores this value when the app is configured to start with the baseline.
     */
    public static final String DEFAULT_PROFILE_NAME = ReservedNames.VIRTUAL_DEFAULT_PROFILE_NAME;

    /**
     * The HTML presentation form of {@link #DEFAULT_PROFILE_NAME} for the GUI
     * text that renders HTML (tooltips, help popups): the GUI paints the
     * built-in entry italic, so every user-facing name reference embeds this
     * fragment instead of spelling the name out — one place owns the name
     * AND its styling, so a rename/reshape propagates to all popup text at once.
     */
    public static final String DEFAULT_PROFILE_NAME_HTML = "<i>" + DEFAULT_PROFILE_NAME + "</i>";

    /** Default Look &amp; Feel class. */
    public static final String DEFAULT_THEME_CLASS = FlatDarkLaf.class.getName();

    /** Default global font family (null = system default). */
    public static final String DEFAULT_GLOBAL_FONT_FAMILY = null;

    /** Default global font style (0 = plain; null = system default). */
    public static final Integer DEFAULT_GLOBAL_FONT_STYLE = null;

    /** Default global font size (null = system default). */
    public static final Integer DEFAULT_GLOBAL_FONT_SIZE = null;

    /** Default console font family (null = system default). */
    public static final String DEFAULT_CONSOLE_FONT_FAMILY = null;

    /** Default console font style (null = system default). */
    public static final Integer DEFAULT_CONSOLE_FONT_STYLE = null;

    /** Default console font size (null = system default). */
    public static final Integer DEFAULT_CONSOLE_FONT_SIZE = null;

    private AppearanceDefaults() {
        // utility class
    }

    /**
     * Creates a new {@link AppearanceProfile} seeded with the L0 default values.
     *
     * @return a profile named (default) with the hardcoded baseline appearance
     */
    public static AppearanceProfile createDefaultProfile() {
        AppearanceProfile profile = new AppearanceProfile(DEFAULT_PROFILE_NAME);
        profile.setThemeClassName(DEFAULT_THEME_CLASS);
        // Fonts and colors are null/empty = "system default" (no override).
        return profile;
    }
}