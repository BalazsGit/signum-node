package application.module.node.logging;

import application.utils.logging.RowState;
import application.utils.logging.RowStateResolver;

/**
 * Pure, headless derivation of a node profile logging row's {@link RowState}
 * with the node configuration panel's four-state value model
 * (the same 2×2 matrix as {@code ProfileValueState}).
 * <p>
 * Unlike the generic module logging editor ({@link RowStateResolver}), the
 * node panel keeps NO initialization snapshot: when a node starts, the
 * logging profile values already equal the applied values, so the
 * {@link RowState#UNSAVED_INIT} and {@link RowState#SAVED_INIT} states are
 * unreachable here.
 * </p>
 * <p>
 * The references:
 * </p>
 * <ul>
 *   <li><b>saved</b> — the selected profile's on-disk content (a missing key
 *       falls back to the built-in default);</li>
 *   <li><b>applied</b> — the comparison baseline of the running node
 *       ({@code null} when the node is not running or nothing has been
 *       applied yet: the row can only be {@code SAVED} or {@code UNSAVED});</li>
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
 */
public final class NodeLoggingStateResolver {

    private NodeLoggingStateResolver() {
        // utility class
    }

    /**
     * Derives the node profile logging row state from the editor value, the
     * saved (on-disk) baseline, and the optional applied comparison baseline.
     *
     * @param editorValue  the value currently in the row's editor (may be null)
     * @param savedValue   the selected profile's saved (on-disk) value for the row (may be null)
     * @param appliedValue the running node's comparison value for the row, or
     *                     {@code null} when no applied baseline exists (the node
     *                     is not running or nothing has been applied yet)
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
