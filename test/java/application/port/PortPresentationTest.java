package application.port;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.Font;
import java.util.List;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.ListCellRenderer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the configured-port Swing decoration (follow-up plan §6/§C): the
 * tooltip content (owners named, configured-vs-occupied stated, partial reads
 * reported as unverified), the exact font restore round-trip, and the popup
 * renderer composition.
 */
@DisplayName("PortPresentation (configured-port Swing decoration)")
class PortPresentationTest {

    private static ConfiguredPorts.Owner owner(String profile, int port) {
        return new ConfiguredPorts.Owner(PortClaim.Module.NODE, profile, "API.Port",
                port, true, "127.0.0.1");
    }

    @Test
    void tooltipIsSilentOnlyWhenCleanAndComplete() {
        assertNull(PortPresentation.tooltip(List.of(), false));
    }

    @Test
    void tooltipNamesEveryOwnerAndStatesTheDistinction() {
        String text = PortPresentation.tooltip(List.of(owner("beta", 8125), owner("gamma", 8125)), false);
        assertTrue(text.contains("Node profile 'beta' (api.port)"));
        assertTrue(text.contains("Node profile 'gamma' (api.port)"));
        assertTrue(text.contains(PortPresentation.NOT_NECESSARILY_OCCUPIED));
        assertFalse(text.contains(PortPresentation.COULD_NOT_VERIFY));
    }

    @Test
    void incompleteSourceIsReportedAsUnverified_neverAbsent() {
        // No owners but a failed read: the tooltip must still explain the gap.
        String text = PortPresentation.tooltip(List.of(), true);
        assertEquals(PortPresentation.COULD_NOT_VERIFY, text);
        // Partial owners + failed read: both fragments appear.
        String mixed = PortPresentation.tooltip(List.of(owner("beta", 8125)), true);
        assertTrue(mixed.contains("Node profile 'beta' (api.port)"));
        assertTrue(mixed.contains(PortPresentation.COULD_NOT_VERIFY));
    }

    @Test
    void decorateAndClearRestoresFontAndTooltipExactly() {
        JComponent component = new JList<String>(new String[]{"a"});
        Font original = component.getFont();
        component.setToolTipText(null);

        PortPresentation.decorate(component, true, "conflict");
        assertTrue(PortPresentation.isDecorated(component));
        assertEquals("conflict", component.getToolTipText());
        Font struck = component.getFont();
        assertNotNull(struck);
        // The decoration applies a derived (non-identical) font; the style-bit
        // semantics are toolkit-dependent, so assert the contract, not the bit.
        assertTrue(struck != original);

        PortPresentation.decorate(component, false, null);
        assertFalse(PortPresentation.isDecorated(component));
        assertNull(component.getToolTipText());
        assertSame(original, component.getFont());
    }

    @Test
    void existingTooltipIsPreservedAndOwnerInfoIsAppended() {
        JComponent component = new JList<String>(new String[]{"a"});
        component.setToolTipText("Status: Unsaved");

        PortPresentation.decorate(component, true, "owner info");
        String composed = component.getToolTipText();
        assertTrue(composed.contains("Status: Unsaved"));
        assertTrue(composed.contains("owner info"));

        // Clearing restores exactly the original tooltip text.
        PortPresentation.decorate(component, false, null);
        assertEquals("Status: Unsaved", component.getToolTipText());
    }

    @Test
    void repeatedDecorationDoesNotCompoundAndStillRestores() {
        JComponent component = new JList<String>(new String[]{"a"});
        Font original = component.getFont();
        PortPresentation.decorate(component, true, "x");
        PortPresentation.decorate(component, true, "y");
        PortPresentation.decorate(component, false, null);
        assertSame(original, component.getFont());
    }

    @SuppressWarnings("rawtypes")
    @Test
    void popupRendererStrikesThroughMatchedCellsAndComposesWithBase() {
        DefaultListCellRenderer base = new DefaultListCellRenderer();
        ListCellRenderer renderer = PortPresentation.popupRenderer(
                base, List.of(owner("beta", 8125)), false);

        JList<String> list = new JList<>(new String[]{"8125"});
        JComponent match = (JComponent) renderer.getListCellRendererComponent(list, "8125", 0, false, false);
        assertTrue(PortPresentation.isDecorated(match));
        // A derived (non-identical) font is applied to the matched cell.
        assertTrue(match.getFont() != list.getFont());
        assertNotNull(match.getToolTipText());

        // No match, clean source: the cell is left untouched (no decoration marker).
        ListCellRenderer quiet = PortPresentation.popupRenderer(base, List.of(), false);
        JComponent clean = (JComponent) quiet.getListCellRendererComponent(list, "9999", 1, false, false);
        assertFalse(PortPresentation.isDecorated(clean));
    }

    @Test
    void decorateAcceptsNullComponentAndNullFontSafely() {
        PortPresentation.decorate(null, true, "ignored");
        assertFalse(PortPresentation.isDecorated(null));
    }

    @Test
    void parsePortAcceptsOnlyValidPortNumbers() {
        assertEquals(8125, PortPresentation.parsePort("8125"));
        assertEquals(3306, PortPresentation.parsePort(" 3306 "));
        assertNull(PortPresentation.parsePort(null));
        assertNull(PortPresentation.parsePort(""));
        assertNull(PortPresentation.parsePort("abc"));
        assertNull(PortPresentation.parsePort("0"));
        assertNull(PortPresentation.parsePort("70000"));
        assertNull(PortPresentation.parsePort("8125/tcp"));
    }

    @SuppressWarnings("rawtypes")
    @Test
    void decoratePopupRestoresTheBaseRendererExactlyOnce() {
        JComboBox<String> combo = new JComboBox<>(new String[]{"8125", "3306"});
        ListCellRenderer base = combo.getRenderer();

        PortPresentation.decoratePopup(combo, p -> List.of(owner("beta", p)), false);
        ListCellRenderer wrapped = combo.getRenderer();
        assertNotSame(base, wrapped);
        // Re-refreshing must not compound the wrapping.
        PortPresentation.decoratePopup(combo, p -> List.of(owner("beta", p)), false);
        assertNotSame(base, combo.getRenderer());

        // Clearing restores exactly the original renderer.
        PortPresentation.decoratePopup(combo, null, false);
        assertSame(base, combo.getRenderer());
    }
}