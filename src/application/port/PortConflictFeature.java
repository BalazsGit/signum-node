package application.port;

/**
 * Code-level feature flag for the optional port-conflict presentation (redesign plan §6.1).
 *
 * <p>Default enabled. This is a <b>presentation-only</b> switch: it gates whether the
 * wizard port fields show the conflict verdict (strikethrough + tooltip). It does NOT add
 * a user configuration key or UI toggle, and it does NOT change port reservation,
 * validation or start-time enforcement. When disabled, the wizard fields, tooltip, fonts,
 * validation and interactions behave exactly as before.
 *
 * <p>An injectable override exists for tests: construct with an explicit value or use the
 * {@link #enabled()} / {@link #disabled()} factories.
 *
 * @see PortConflictEvaluator
 */
public final class PortConflictFeature {

    /** The default state (plan §6.1: default enabled). */
    public static final boolean DEFAULT_ENABLED = true;

    private final boolean enabled;

    /** @return a flag in its default (enabled) state */
    public PortConflictFeature() {
        this.enabled = DEFAULT_ENABLED;
    }

    /**
     * @param enabled whether the port-conflict presentation is active (true) or suppressed (false)
     */
    public PortConflictFeature(boolean enabled) {
        this.enabled = enabled;
    }

    /** @return a flag with the presentation enabled */
    public static PortConflictFeature enabled() {
        return new PortConflictFeature(true);
    }

    /** @return a flag with the presentation disabled (wizard behaves as before) */
    public static PortConflictFeature disabled() {
        return new PortConflictFeature(false);
    }

    /** @return true if the port-conflict presentation is active */
    public boolean isEnabled() {
        return enabled;
    }
}