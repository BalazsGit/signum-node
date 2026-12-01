package application.utils.gui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.LineBorder;
import java.awt.Color;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link SearchMatchPanel} — the unified "Search" titled box.
 */
@DisplayName("SearchMatchPanel tests")
class SearchMatchPanelTest {

    @Test
    @DisplayName("search field border is re-derived on updateUI (a profile switch resets the look)")
    void searchFieldBorderResetsOnUpdateUI() throws Exception {
        final SearchMatchPanel[] holder = new SearchMatchPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new SearchMatchPanel("matches rows"));
        JTextField field = holder[0].getSearchField();

        // The styled search field carries the L&F border wrapped in a CompoundBorder
        // (see ConfigurationUtils.padToStandardHeight).
        Border initial = field.getBorder();
        assertTrue(initial instanceof CompoundBorder,
                "the styled search field border is a CompoundBorder");

        // Simulate the field being left with a stale / foreign border — what happens
        // when a profile switch changes the L&F border but the field keeps its
        // construction-time snapshot. updateUI() must re-apply the search style
        // instead of leaving the stale border in place.
        final Border stale = new LineBorder(Color.RED, 7);
        SwingUtilities.invokeAndWait(() -> {
            field.setBorder(stale);
            field.updateUI();
        });

        Border reset = field.getBorder();
        assertNotSame(stale, reset, "updateUI() must not leave the stale border in place");
        assertTrue(reset instanceof CompoundBorder,
                "updateUI() re-applies the styled search border (CompoundBorder)");
    }
}
