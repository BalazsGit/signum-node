package application.module.logging;

import application.utils.logging.RowState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link SystemLoggingStateResolver} (the system logging panel's
 * headless, pure four-state derivation — the same 2x2 matrix as the node profile
 * logging panel's resolver, WITHOUT the init snapshot layer).
 */
@DisplayName("SystemLoggingStateResolver Tests")
class SystemLoggingStateResolverTest {

    // ------------------------ The four-state matrix ------------------------

    @Nested
    @DisplayName("State derivation (the 2x2 matrix over saved/applied)")
    class DerivationTests {

        @Test
        @DisplayName("editor == saved == applied → SAVED_APPLIED")
        void savedAppliedWhenAllThreeMatch() {
            assertEquals(RowState.SAVED_APPLIED, SystemLoggingStateResolver.resolve("INFO", "INFO", "INFO"));
        }

        @Test
        @DisplayName("editor == saved ∧ editor != applied → SAVED (saved, not yet applied)")
        void savedWhenEditorMatchesSavedButNotApplied() {
            assertEquals(RowState.SAVED, SystemLoggingStateResolver.resolve("FINE", "FINE", "INFO"));
        }

        @Test
        @DisplayName("editor != saved ∧ editor == applied → UNSAVED_APPLIED (a dirty edit the running context has)")
        void unsavedAppliedWhenEditorDiffersFromSavedButMatchesApplied() {
            assertEquals(RowState.UNSAVED_APPLIED, SystemLoggingStateResolver.resolve("FINE", "INFO", "FINE"));
        }

        @Test
        @DisplayName("editor != saved ∧ editor != applied → UNSAVED")
        void unsavedWhenEditorDiffersFromBothBaselines() {
            assertEquals(RowState.UNSAVED, SystemLoggingStateResolver.resolve("FINE", "INFO", "CONFIG"));
        }
    }

    // ------------------------ No applied baseline ------------------------

    @Nested
    @DisplayName("No applied baseline (nothing applied yet)")
    class NoAppliedBaselineTests {

        @Test
        @DisplayName("applied == null: editor == saved → SAVED (no green state is reachable)")
        void savedWhenEditorMatchesSavedWithoutBaseline() {
            assertEquals(RowState.SAVED, SystemLoggingStateResolver.resolve("INFO", "INFO", null));
        }

        @Test
        @DisplayName("applied == null: editor != saved → UNSAVED (even a value that would match the built-in default)")
        void unsavedWhenEditorDiffersFromSavedWithoutBaseline() {
            assertEquals(RowState.UNSAVED, SystemLoggingStateResolver.resolve("FINE", "INFO", null));
        }

        @Test
        @DisplayName("applied == null is NOT an empty baseline: an empty editor against a saved value is UNSAVED, not UNSAVED_APPLIED")
        void nullAppliedIsNotAnEmptyBaseline() {
            assertEquals(RowState.UNSAVED, SystemLoggingStateResolver.resolve(null, "INFO", null));
            assertEquals(RowState.UNSAVED, SystemLoggingStateResolver.resolve("", "INFO", null));
        }
    }

    // ------------------------ Null / empty normalization ------------------------

    @Nested
    @DisplayName("Null and empty value normalization")
    class NormalizationTests {

        @Test
        @DisplayName("the comparison is normalized (trimmed): stray surrounding whitespace is not an edit")
        void comparisonIsTrimmed() {
            assertEquals(RowState.SAVED_APPLIED, SystemLoggingStateResolver.resolve("INFO ", "INFO", "INFO"));
            assertEquals(RowState.SAVED_APPLIED, SystemLoggingStateResolver.resolve("INFO", "INFO ", "INFO"));
            assertEquals(RowState.SAVED_APPLIED, SystemLoggingStateResolver.resolve("INFO", "INFO", "INFO "));
            assertEquals(RowState.UNSAVED, SystemLoggingStateResolver.resolve("FINE ", "INFO", "INFO"));
        }

        @Test
        @DisplayName("null and empty are the same state")
        void nullEqualsEmpty() {
            assertEquals(RowState.SAVED, SystemLoggingStateResolver.resolve(null, "", null));
            assertEquals(RowState.UNSAVED, SystemLoggingStateResolver.resolve("FINE", "", null));
        }
    }
}