package application.utils.gui;

import java.util.HashMap;
import java.util.Map;

/**
 * Session-stable, per-profile "initialized value" snapshot for the value-state
 * font cue (BOLD).
 *
 * <p>
 * The cue rule applied on every configuration surface: when a profile is opened
 * (first selected during the session), each of its saved values is captured as
 * its initialized value ({@code initialized = saved} at open time). The BOLD cue
 * then marks exactly that value for the whole session — even if the saved value
 * changes later, the cue stays on the value that was initialized at open time.
 * Each profile keeps its own snapshot (profile-dependent), captured once per
 * profile per key ({@link #capture} is idempotent), so the cue never drifts
 * while the user edits and saves.
 */
public final class SessionValueInitialization {

    /** profile name -> (row key -> initialized value at that profile's open). */
    private final Map<String, Map<String, String>> perProfile = new HashMap<>();

    /**
     * Captures the initialized value of one row of one profile. Idempotent: the
     * first capture per profile+key wins, so later saved-changes in the session
     * never move the BOLD cue (session-stable by design).
     *
     * @param profileName the profile the value belongs to (null/blank -> ignored)
     * @param key         the row key (setting key or logger name)
     * @param value       the saved value at open time
     */
    public void capture(String profileName, String key, String value) {
        if (profileName == null || profileName.isBlank() || key == null) {
            return;
        }
        perProfile.computeIfAbsent(profileName, k -> new HashMap<>()).putIfAbsent(key, value);
    }

    /**
     * Whether the given value is the initialized (saved-at-open) value of the
     * given row of the given profile — the BOLD cue condition.
     *
     * @param profileName the profile the value belongs to
     * @param key         the row key
     * @param value       the value to test
     * @return true when the value equals the initialized value of profile+key
     */
    public boolean isInitialized(String profileName, String key, String value) {
        String initialized = initializedValue(profileName, key);
        return initialized != null && initialized.equals(value);
    }

    /**
     * The initialized (saved-at-open) value of one row of one profile.
     *
     * @param profileName the profile the value belongs to
     * @param key         the row key
     * @return the captured initialized value, or null when nothing was captured
     */
    public String initializedValue(String profileName, String key) {
        if (profileName == null || key == null) {
            return null;
        }
        Map<String, String> values = perProfile.get(profileName);
        return values == null ? null : values.get(key);
    }
}