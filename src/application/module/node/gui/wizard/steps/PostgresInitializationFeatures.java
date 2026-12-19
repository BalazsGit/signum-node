package application.module.node.gui.wizard.steps;

/**
 * Code-level feature flags for the PostgreSQL wizard's initialization step.
 * <p>
 * Each flag gates one part of the MariaDB-style initialization editor, so the
 * feature set stays visible in code and easy to customize later. The flags are
 * <b>presentation-only</b>: they add no user configuration key or UI toggle and
 * change neither initialization, validation, port handling nor provisioning.
 * </p>
 * <ul>
 *   <li>{@code showValues} — the "Show values" row (Unsaved/Saved), the saved/unsaved
 *       value-state coloring and the reset-to-saved toolbar action</li>
 *   <li>{@code resetDefaults} — the reset-to-known-defaults toolbar action</li>
 *   <li>{@code search} — the search field that filters parameter names</li>
 *   <li>{@code rowHelp} — the per-row {@code ?} help buttons</li>
 *   <li>{@code addParameter} — the "Add Parameter" quick-add row and the additional
 *       parameter rows (with their remove action)</li>
 *   <li>{@code statusIcon} — the success/error icon next to the status text</li>
 *   <li>{@code openConfig} — the "Open postgresql.conf" toolbar action</li>
 * </ul>
 * {@link #defaults()} keeps every flag in its default (enabled) state;
 * {@link #none()} reproduces the classic three-field form exactly.
 *
 * @param showValues   whether the value-state filter, state coloring and reset-to-saved are active
 * @param resetDefaults whether the reset-to-known-defaults toolbar action is active
 * @param search       whether the parameter-name search field is active
 * @param rowHelp      whether the per-row help buttons are active
 * @param addParameter whether the "Add Parameter" quick-add row is active
 * @param statusIcon   whether the success/error status icon is shown
 * @param openConfig   whether the "Open postgresql.conf" action is active
 * @see PostgresInitializationStep
 */
public record PostgresInitializationFeatures(
        boolean showValues,
        boolean resetDefaults,
        boolean search,
        boolean rowHelp,
        boolean addParameter,
        boolean statusIcon,
        boolean openConfig) {

    /** Default state of the value-state filter, state coloring and reset-to-saved. */
    public static final boolean DEFAULT_SHOW_VALUES = true;
    /** Default state of the reset-to-known-defaults toolbar action. */
    public static final boolean DEFAULT_RESET_DEFAULTS = true;
    /** Default state of the parameter-name search field. */
    public static final boolean DEFAULT_SEARCH = true;
    /** Default state of the per-row help buttons. */
    public static final boolean DEFAULT_ROW_HELP = true;
    /** Default state of the "Add Parameter" quick-add row. */
    public static final boolean DEFAULT_ADD_PARAMETER = true;
    /** Default state of the success/error status icon. */
    public static final boolean DEFAULT_STATUS_ICON = true;
    /** Default state of the "Open postgresql.conf" action. */
    public static final boolean DEFAULT_OPEN_CONFIG = true;

    /**
     * @return the flags in their default state (all enabled)
     */
    public static PostgresInitializationFeatures defaults() {
        return new PostgresInitializationFeatures(
                DEFAULT_SHOW_VALUES, DEFAULT_RESET_DEFAULTS, DEFAULT_SEARCH,
                DEFAULT_ROW_HELP, DEFAULT_ADD_PARAMETER, DEFAULT_STATUS_ICON, DEFAULT_OPEN_CONFIG);
    }

    /**
     * @return every feature enabled
     */
    public static PostgresInitializationFeatures all() {
        return new PostgresInitializationFeatures(true, true, true, true, true, true, true);
    }

    /**
     * @return every feature disabled (the classic three-field form)
     */
    public static PostgresInitializationFeatures none() {
        return new PostgresInitializationFeatures(false, false, false, false, false, false, false);
    }

    /**
     * @return {@code true} if any toolbar action is active (reset to defaults,
     *         reset to saved, or open configuration) — the step builds the toolbar
     *         row only in that case
     */
    public boolean hasToolbarActions() {
        return resetDefaults || showValues || openConfig;
    }
}