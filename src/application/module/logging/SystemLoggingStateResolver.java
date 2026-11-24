package application.module.logging;

import application.utils.logging.RowState;
import application.utils.logging.RowStateResolver;

/**
 * Pure, headless derivation of a system (JVM-global) logging row's
 * {@link RowState} with the same four-state value model the node profile
 * logging panel uses (the same 2x2 matrix as the node configuration panel's
 * {@code ProfileValueState}).
 * <p>
 * Like the node panel, the system logging editor keeps NO initialization
 * snapshot: the applied baseline is derived from the running global context
 * (the assigned profile's value, falling back to the built-in L0 default when
 * nothing is assigned), so the {@link RowState#UNSAVED_INIT} and
 * {@link RowState#SAVED_INIT} states are unreachable here.
 * </p>
 * <p>
 * The references:
 * </p>
 * <ul>
 *   <li><b>saved</b> — the selected profile's on-disk content (a missing key
 *       falls back to the built-in L0 default);</li>
 *   <li><b>applied</b> — the comparison baseline of the running global context
 *       (the assigned profile's value, or the built-in L0 default when nothing
 *       is assigned; {@code null} when no applied baseline exists yet);</li>
 *   <li><b>editor</b> — the value currently in the row's editor.</li>
 * </ul>
 * <pre>
 *   editor != saved ∧ (applied == null ∨ editor != applied) → UNSAVED
 *   editor != saved ∧ editor = applied                       → UNSAVED_APPLIED
 *   editor = saved ∧ (applied == null ∨ editor != applied)   → SAVED
 *   editor = saved ∧ editor = applied                        → SAVED_APPLIED
 * </pre>
 * <p>
 * The normalization is the one the whole state model compares with
 * (delegated to {@link RowStateResolver#normalize(String)}): a null value
 * reads as the empty string and values are compared after trimming.
 * </p>
 *
 * @see RowState
 * @see RowStateResolver
 * @see SystemLoggingProfile
 */
public final class SystemLoggingStateResolver {

    private SystemLoggingStateResolver() {
        // utility class
    }

    /**
     * Derives the system logging row state from the editor value, the saved
     * (on-disk) baseline, and the optional applied comparison baseline.
     *
     * @param editorValue  the value currently in the row's editor (may be null)
     * @param savedValue   the selected profile's saved (on-disk) value for the row (may be null)
     * @param appliedValue the running global context's comparison value for the row, or
     *                     {@code null} when no applied baseline exists yet
     * @return the row's derived {@link RowState} (only the four shared states:
     *         {@link RowState#UNSAVED}, {@link RowState#UNSAVED_APPLIED},
     *         {@link RowState#SAVED} or {@link RowState#SAVED_APPLIED})
     */
    public static RowState resolve(String editorValue, String savedValue, String appliedValue) {
        String editor = RowStateResolver.normalize(editorValue);
        String saved = RowStateResolver.normalize(savedValue);
        boolean hasAppliedBaseline = appliedValue != null;
        String applied = hasAppliedBaseline ? RowStateResolver.normalize(appliedValue) : "";
        boolean eqSaved = editor.equals(saved);
        boolean eqApplied = hasAppliedBaseline && editor.equals(applied);
        if (eqSaved && eqApplied) {
            return RowState.SAVED_APPLIED;
        }
        if (eqSaved) {
            return RowState.SAVED;
        }
        if (eqApplied) {
            return RowState.UNSAVED_APPLIED;
        }
        return RowState.UNSAVED;
    }
}