package application.utils.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import application.module.appearance.AppearanceModule;
import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.icons.FlatSearchIcon;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.Border;
import java.awt.Font;
import java.awt.event.MouseEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of {@link ConfigurationUtils}' input styling.
 */
@DisplayName("ConfigurationUtils input styling tests")
class ConfigurationUtilsTest {

    @BeforeAll
    static void registerIconFont() {
        // The profile-action catalog's other entries are FontAwesome-backed; register the
        // icon font (as the app does at startup) so the catalog resolves when this test
        // runs in isolation. (The New Profile "+" itself is the thin PlusGlyphIcon, which
        // needs no icon font.)
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    @Test
    @DisplayName("New Profile uses the shared plus glyph and fixed-size hover treatment")
    void newProfileButtonUsesSharedPlusGlyph() {
        JButton button = new JButton();
        button.setToolTipText("Create a profile");
        ConfigurationUtils.styleNewProfileButton(button);

        assertNotNull(button.getIcon());
        assertNotNull(button.getRolloverIcon());
        assertEquals(button.getIcon().getIconWidth(), button.getRolloverIcon().getIconWidth());
        assertEquals(button.getIcon().getIconHeight(), button.getRolloverIcon().getIconHeight());
        assertEquals(ConfigurationUtils.PROFILE_TOOLBAR_CURSOR, button.getCursor());
        assertEquals("Create a profile", button.getToolTipText());
    }

    @Test
    @DisplayName("profile combo renderer: the running/active status color persists while the item is selected (hovered)")
    void profileRendererStatusColorPersistsWhileSelected() throws Exception {
        ListCellRenderer<Object> renderer = ConfigurationUtils.createProfileComboBoxRenderer(
                () -> "running", () -> "active", null);

        final Object[] colors = new Object[6];
        SwingUtilities.invokeAndWait(() -> {
            JList<Object> list = new JList<>(new Object[] {"active", "running", "other"});
            colors[0] = renderer.getListCellRendererComponent(list, "active", 0, false, false).getForeground();
            colors[1] = renderer.getListCellRendererComponent(list, "active", 0, true, false).getForeground();
            colors[2] = renderer.getListCellRendererComponent(list, "active", 0, true, false).getBackground();
            colors[3] = renderer.getListCellRendererComponent(list, "running", 1, true, false).getForeground();
            colors[4] = renderer.getListCellRendererComponent(list, "other", 2, false, false).getForeground();
            colors[5] = list.getSelectionBackground();
        });

        assertEquals(GuiColors.getSelected(), colors[0],
                "the active (loaded) profile uses the selected color when not running");
        assertEquals(GuiColors.getSelected(), colors[1],
                "the active (loaded) profile keeps the selected color while highlighted by the mouse");
        assertEquals(colors[5], colors[2],
                "the highlighted item keeps the selection background (the hover stays visible)");
        assertEquals(GuiColors.getApplied(), colors[3],
                "the running profile stays applied (green) while highlighted by the mouse");
        assertEquals(GuiColors.getUnsaved(), colors[4],
                "a non-status profile keeps the plain foreground when not selected");
    }

    @Test
    @DisplayName("property values with control characters round-trip through visible escapes")
    void propertyControlCharactersUseVisibleEscapes() {
        String original = "tab\tline\nreturn\rformfeed\fvertical" + (char) 0x000B + "backslash\\text";
        String visible = ConfigurationUtils.propertyValueForEditing(original);

        assertEquals("tab\\tline\\nreturn\\rformfeed\\fvertical\\u000Bbackslash\\\\text", visible);
        assertEquals(original, ConfigurationUtils.propertyValueFromEditing(visible));
        assertEquals("\\t", ConfigurationUtils.escapePropertyValue("\t"),
                "properties files store a tab as the two-character escape \\t");
        assertEquals("\\u000B", ConfigurationUtils.escapePropertyValue(String.valueOf((char) 0x000B)),
                "other control characters use a Unicode properties escape");
    }

    @Test
    @DisplayName("literal escape-looking text is visible and round-trips without becoming a control character")
    void literalBackslashSequencesAreEscapedForEditing() {
        String original = "\\t and \\n and \\\\";
        String visible = ConfigurationUtils.propertyValueForEditing(original);

        assertEquals("\\\\t and \\\\n and \\\\\\\\", visible);
        assertEquals(original, ConfigurationUtils.propertyValueFromEditing(visible));
        assertEquals("\t\t", ConfigurationUtils.propertyValueFromEditing("\\t\t"),
                "a visible tab escape followed by a literal tab represents two tabs");
    }

    @Test
    @DisplayName("debug trace separator whitespace is visible as reversible escapes")
    void debugTraceSeparatorWhitespaceIsVisible() {
        assertEquals("\\u0020\\t\\n",
                ConfigurationUtils.debugTraceSeparatorForEditing(" \t\n"));
        assertEquals("\\u0020\\t",
                ConfigurationUtils.encodeWhitespaceForEditing(" \t"),
                "raw whitespace typed or pasted into the separator editor is made visible");
        assertEquals(" \t", ConfigurationUtils.propertyValueFromEditing("\\u0020\\t"));
    }

    @Test
    @DisplayName("property saving preserves leading and trailing spaces")
    void propertySavingPreservesSeparatorSpaces(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("profile.properties");
        Properties properties = new Properties();
        properties.setProperty("separator", "  ");

        ConfigurationUtils.savePropertiesPreservingFormat(file, properties, Set.of("separator"));

        Properties loaded = new Properties();
        try (var input = Files.newInputStream(file)) {
            loaded.load(input);
        }
        assertEquals("  ", loaded.getProperty("separator"));
    }

    @Test
    @DisplayName("styleComboEditor aligns the editable combo's text x with a plain combo's value text x")
    void styleComboEditorMatchesPlainComboTextMargin() throws Exception {
        final int[] margin = new int[2]; // plain text x, editable text x
        final int[] height = new int[2]; // plain pref H, styled editable pref H
        final boolean[] noLnfBorder = new boolean[1];
        SwingUtilities.invokeAndWait(() -> {
            // The plain combo's value text x: the L&F places the displayed
            // value label at the combo border's left inset, and the text
            // starts at the label's own left margin. One item, so its
            // preferred height is the real one-line value height (an empty
            // model measures as border-only).
            JComboBox<Object> plain = new JComboBox<>(new Object[]{"X"});
            Border plainBorder = plain.getBorder();
            int plainBorderLeft = plainBorder == null ? 0 : plainBorder.getBorderInsets(plain).left;
            @SuppressWarnings("unchecked")
            ListCellRenderer<Object> probeRenderer = plain.getRenderer() != null
                    ? (ListCellRenderer<Object>) plain.getRenderer()
                    : new DefaultListCellRenderer();
            java.awt.Component probeCell = probeRenderer.getListCellRendererComponent(
                    new JList<>(new String[0]), "X", 0, false, false);
            int plainTextX = plainBorderLeft + (probeCell instanceof JComponent jc ? jc.getInsets().left : 0);

            // The editable combo after styling: the text starts at the editor
            // text field's x (walked up to the combo) plus the field's own
            // border insets — measured on the laid-out components.
            JComboBox<Object> editable = new JComboBox<>(new String[0]);
            editable.setEditable(true);
            ConfigurationUtils.styleComboEditor(editable);
            JTextField textField = findEditorTextField((JComponent) editable.getEditor().getEditorComponent());
            editable.setSize(200, 30);
            editable.doLayout();
            int editableTextX = xRelativeTo(editable, textField) + textField.getInsets().left;
            // the field must carry NO L&F border of its own (the combo's own
            // border frames it — an inner bevel would read as a stray frame
            // and a vertical line next to the dropdown arrow): only the
            // padding EmptyBorder may remain.
            noLnfBorder[0] = textField.getBorder() instanceof javax.swing.border.EmptyBorder;
            // the styled editable combo's preferred height must EQUAL the
            // plain combo's (the editor field alone does not necessarily
            // match the value renderer's height)
            editable.setPreferredSize(null);
            // the SINGLE standard height — the one place it is defined
            height[0] = ConfigurationUtils.standardControlHeight();
            height[1] = editable.getPreferredSize().height;

            margin[0] = plainTextX;
            margin[1] = editableTextX;
        });
        assertTrue(margin[0] > 0, "the plain combo's text x must be measurable");
        assertEquals(margin[0], margin[1],
                "the editable combo's text must start at the same x as the plain combo's value text "
                        + "(plain x=" + margin[0] + ", editable x=" + margin[1] + ")");
        assertTrue(noLnfBorder[0],
                "the editor field's border must be a plain EmptyBorder (no L&F field border)");
        assertEquals(height[0], height[1],
                "the styled editable combo's preferred height must equal the plain combo's "
                        + "(plain H=" + height[0] + ", editable H=" + height[1] + ")");
    }

    @Test
    @DisplayName("fixComponentSize and styleComboEditor pin plain and editable combos at the same height")
    void plainAndEditableCombosShareTheStandardHeight() throws Exception {
        final int[] heights = new int[3]; // 0 standard, 1 plain fixed pref H, 2 styled editable pref H
        SwingUtilities.invokeAndWait(() -> {
            // the SINGLE standard height — the one place it is defined
            heights[0] = ConfigurationUtils.standardControlHeight();
            // a plain (non-editable) select, fixed the way the configuration rows do
            JComboBox<Object> plain = new JComboBox<>(new String[] {"Option One", "Option Two"});
            ConfigurationUtils.fixComponentSize(plain);
            heights[1] = plain.getPreferredSize().height;
            // an editable select, padded the way the configuration rows do
            JComboBox<Object> editable = new JComboBox<>(new String[0]);
            editable.setEditable(true);
            ConfigurationUtils.styleComboEditor(editable);
            editable.setPreferredSize(null);
            heights[2] = editable.getPreferredSize().height;
        });
        assertEquals(heights[0], heights[1],
                "fixComponentSize must pin a plain combo at the standard control height "
                        + "(standard H=" + heights[0] + ", plain H=" + heights[1]
                        + ") — the font-metric formula measured a shorter height than a FlatLaf combo, "
                        + "so plain selects used to render lower than their editable siblings");
        assertEquals(heights[0], heights[2],
                "a plain select and an editable select must render at the same (standard) height "
                        + "(standard H=" + heights[0] + ", editable H=" + heights[2] + ")");
    }

    @Test
    @DisplayName("fixComponentSize pins buttons but never squashes one-line controls or containers")
    void fixComponentSizePinsButtonsOnly() throws Exception {
        final java.awt.Dimension[] buttonMax = new java.awt.Dimension[1];
        final java.awt.Dimension[] comboMax = new java.awt.Dimension[1];
        final int[] comboNatural = new int[1];
        final java.awt.Dimension[] fieldMax = new java.awt.Dimension[1];
        final int[] fieldNatural = new int[1];
        final java.awt.Dimension[] containerMax = new java.awt.Dimension[1];
        final int[] containerNatural = new int[1];
        SwingUtilities.invokeAndWait(() -> {
            JButton button = new JButton("Save");
            ConfigurationUtils.fixComponentSize(button);
            buttonMax[0] = button.getMaximumSize();

            JComboBox<Object> combo = new JComboBox<>(new String[]{"One", "Two"});
            comboNatural[0] = combo.getPreferredSize().height;
            ConfigurationUtils.fixComponentSize(combo);
            comboMax[0] = combo.getMaximumSize();

            JTextField field = new JTextField("text");
            ConfigurationUtils.styleInputComponent(field);
            fieldNatural[0] = field.getPreferredSize().height;
            ConfigurationUtils.fixComponentSize(field);
            fieldMax[0] = field.getMaximumSize();

            // the db.URL section's wrapper: a container input — pinning it to a
            // one-line height squashes the whole section (the fields disappear)
            JPanel container = new JPanel();
            container.add(new JTextField("first row"));
            container.add(new JTextField("second row"));
            containerNatural[0] = container.getPreferredSize().height;
            ConfigurationUtils.fixComponentSize(container);
            containerMax[0] = container.getMaximumSize();
        });
        assertTrue(buttonMax[0] != null && buttonMax[0].height > 0 && buttonMax[0].height < 100,
                "a button must keep its font-metric height pin (max = " + buttonMax[0] + ")");
        assertTrue(comboMax[0] == null || comboMax[0].height >= comboNatural[0],
                "a select's max must never clip its natural (font-derived) one-line height "
                        + "(max = " + comboMax[0] + ", natural H=" + comboNatural[0]
                        + ") — a one-line pin would freeze it at the built-with font size and clip "
                        + "larger fonts");
        assertTrue(fieldMax[0] == null || fieldMax[0].height >= fieldNatural[0],
                "a text input's max must never clip its unified (standard) height "
                        + "(max = " + fieldMax[0] + ", natural H=" + fieldNatural[0] + ")");
        assertTrue(containerMax[0] == null || containerMax[0].height >= containerNatural[0],
                "a container input's max must never squash its multi-line content "
                        + "(max = " + containerMax[0] + ", natural H=" + containerNatural[0] + ")");
    }

    @Test
    @DisplayName("unifyTitledBoxHeights equalizes the titled boxes at the standard combo height")
    void unifyTitledBoxHeightsEqualizesBoxes() throws Exception {
        final int[] size = new int[6];
        // 0 status pref H, 1 search pref H, 2 plain combo H,
        // 3 search pref W (before), 4 search pref W (after), 5 search pref H (match UI shown)
        SwingUtilities.invokeAndWait(() -> {
            // The same boxes the configuration's search row uses: the
            // "Show values" checkbox group and the "Search" box.
            CheckboxGroupPanel status = new CheckboxGroupPanel("Show values");
            status.addCheckbox("Unsaved");
            status.addCheckbox("Unsaved Applied");
            status.addCheckbox("Saved");
            status.addCheckbox("Saved Applied");
            SearchMatchPanel search = new SearchMatchPanel(null);
            size[3] = search.getPreferredSize().width;
            ConfigurationUtils.unifyTitledBoxHeights(status, search);
            size[0] = status.getPreferredSize().height;
            size[1] = search.getPreferredSize().height;
            // the SINGLE standard height — the one place it is defined
            size[2] = ConfigurationUtils.standardControlHeight();
            size[4] = search.getPreferredSize().width;
            // the match UI that starts hidden must FIT the unified height
            // once shown (no clipping, no growth).
            search.setMatchIndicatorText("1/23");
            search.setChevronsVisible(true);
            size[5] = search.getPreferredSize().height;
        });
        assertEquals(size[0], size[1],
                "the \"Show values\" and \"Search\" boxes must have the same (unified) preferred height "
                        + "(show-values H=" + size[0] + ", search H=" + size[1] + ")");
        assertTrue(size[1] >= size[2],
                "the unified box height must not be lower than the standard combo height "
                        + "(box H=" + size[1] + ", combo H=" + size[2] + ")");
        assertEquals(size[3], size[4],
                "unifying the HEIGHT must not pin the search box's width (it stays content-driven)");
        assertEquals(size[1], size[5],
                "the search box's hidden match counter / chevrons must fit the unified height "
                        + "(unified H=" + size[1] + ", shown H=" + size[5] + ")");
    }

    @Test
    @DisplayName("unifyTitledBoxHeights is idempotent — re-unifying with unchanged metrics does not compound the padding")
    void unifyTitledBoxHeightsIsIdempotent() throws Exception {
        final int[] h = new int[4];
        SwingUtilities.invokeAndWait(() -> {
            CheckboxGroupPanel status = new CheckboxGroupPanel("Show values");
            status.addCheckbox("Not applied");
            status.addCheckbox("Applied");
            SearchMatchPanel search = new SearchMatchPanel(null);
            ConfigurationUtils.unifyTitledBoxHeights(status, search);
            h[0] = status.getPreferredSize().height;
            h[1] = search.getPreferredSize().height;
            // a second unify with the SAME metrics must leave the heights untouched
            ConfigurationUtils.unifyTitledBoxHeights(status, search);
            h[2] = status.getPreferredSize().height;
            h[3] = search.getPreferredSize().height;
        });
        assertEquals(h[0], h[1], "after the first unify the two boxes must be equal");
        assertEquals(h[0], h[2],
                "re-unifying with unchanged metrics must not grow the \"Show values\" box "
                        + "(was " + h[0] + ", now " + h[2] + ") — the bottom padding must not compound");
        assertEquals(h[1], h[3],
                "re-unifying with unchanged metrics must not grow the \"Search\" box "
                        + "(was " + h[1] + ", now " + h[3] + ") — the bottom padding must not compound");
    }

    @Test
    @DisplayName("unifyTitledBoxHeights re-unifies an in-place font change (no rebuild) so the row stays even")
    void unifyTitledBoxHeightsReappliesAfterFontChange() throws Exception {
        final int[] h = new int[4]; // 0 status build, 1 search build, 2 status after font change, 3 search after font change
        final Font[] original = new Font[1];
        SwingUtilities.invokeAndWait(() -> {
            CheckboxGroupPanel status = new CheckboxGroupPanel("Show values");
            status.addCheckbox("Not applied");
            status.addCheckbox("Applied");
            SearchMatchPanel search = new SearchMatchPanel(null);
            // build-time unify (the panel construction path)
            ConfigurationUtils.unifyTitledBoxHeights(status, search);
            h[0] = status.getPreferredSize().height;
            h[1] = search.getPreferredSize().height;
            // simulate an in-place appearance/font change exactly the way the app does
            // it (AppearanceModule.updateAllUIs re-installs the UI in place — it does NOT
            // rebuild the panel): a bigger global font + a full UI-tree update on the boxes.
            original[0] = UIManager.getFont("Label.font");
            Font larger = new Font(original[0].getFamily(), original[0].getStyle(), original[0].getSize() + 8);
            AppearanceModule.updateCommonFontKeys(larger);
            SwingUtilities.updateComponentTreeUI(status);
            SwingUtilities.updateComponentTreeUI(search);
            // the fix: the appearance listener re-unifies the row with the new metrics
            ConfigurationUtils.reapplyUnifiedRows();
            h[2] = status.getPreferredSize().height;
            h[3] = search.getPreferredSize().height;
        });
        try {
            assertEquals(h[0], h[1], "after the build-time unify the two boxes must be equal");
            assertEquals(h[2], h[3],
                    "after an in-place font change + re-unify the boxes must be equal again "
                            + "(show-values H=" + h[2] + ", search H=" + h[3]
                            + ") — this is the reported desync");
            assertTrue(h[2] > h[0],
                    "the re-unified height must track the larger font (was " + h[0] + ", now " + h[2]
                            + ") — the stale build-time padding must have been dropped");
        } finally {
            // restore the original font so other tests see the default metrics
            SwingUtilities.invokeAndWait(() -> AppearanceModule.updateCommonFontKeys(original[0]));
        }
    }

    @Test
    @DisplayName("unifyTitledBoxHeights: a row re-unified after an in-place font change matches a row built fresh under that font")
    void unifyTitledBoxHeightsSwitchedMatchesFresh() throws Exception {
        final int[] h = new int[4]; // 0 fresh status, 1 fresh search, 2 switched status, 3 switched search
        final Font[] original = new Font[1];
        SwingUtilities.invokeAndWait(() -> {
            original[0] = UIManager.getFont("Label.font");
            Font larger = new Font(original[0].getFamily(), original[0].getStyle(), original[0].getSize() + 8);

            // the "expected" result: a row built directly under the larger font
            AppearanceModule.updateCommonFontKeys(larger);
            CheckboxGroupPanel freshStatus = new CheckboxGroupPanel("Show values");
            freshStatus.addCheckbox("Not applied");
            freshStatus.addCheckbox("Applied");
            SearchMatchPanel freshSearch = new SearchMatchPanel(null);
            ConfigurationUtils.unifyTitledBoxHeights(freshStatus, freshSearch);

            // the reported scenario: a row built under the default font, then switched
            // IN PLACE to the larger font exactly the way the app does it (AppearanceModule
            // re-installs the UI; it does NOT rebuild the panel)
            AppearanceModule.updateCommonFontKeys(original[0]);
            CheckboxGroupPanel switchedStatus = new CheckboxGroupPanel("Show values");
            switchedStatus.addCheckbox("Not applied");
            switchedStatus.addCheckbox("Applied");
            SearchMatchPanel switchedSearch = new SearchMatchPanel(null);
            ConfigurationUtils.unifyTitledBoxHeights(switchedStatus, switchedSearch);
            AppearanceModule.updateCommonFontKeys(larger);
            SwingUtilities.updateComponentTreeUI(switchedStatus);
            SwingUtilities.updateComponentTreeUI(switchedSearch);
            ConfigurationUtils.reapplyUnifiedRows();

            h[0] = freshStatus.getPreferredSize().height;
            h[1] = freshSearch.getPreferredSize().height;
            h[2] = switchedStatus.getPreferredSize().height;
            h[3] = switchedSearch.getPreferredSize().height;
        });
        try {
            assertEquals(h[0], h[1], "the fresh row's boxes must be equal to each other");
            assertEquals(h[2], h[3], "the switched row's boxes must be equal to each other");
            assertEquals(h[0], h[2], "the 'Show values' box re-unified after an in-place font change must "
                    + "reach the SAME height as one built fresh under that font (fresh=" + h[0]
                    + ", switched=" + h[2] + ") — the build-time padding must not leak back in and over-pad");
            assertEquals(h[1], h[3], "the 'Search' box re-unified after an in-place font change must "
                    + "reach the SAME height as one built fresh under that font (fresh=" + h[1]
                    + ", switched=" + h[3] + ") — the build-time padding must not leak back in and over-pad");
        } finally {
            // restore the original font so other tests see the default metrics
            SwingUtilities.invokeAndWait(() -> AppearanceModule.updateCommonFontKeys(original[0]));
        }
    }

    @Test
    @DisplayName("createSearchField applies the FlatLaf search look (leading magnifier + placeholder)")
    void createSearchFieldAppliesFlatLafSearchLook() throws Exception {
        final JTextField[] field = new JTextField[1];
        SwingUtilities.invokeAndWait(() -> field[0] = ConfigurationUtils.createSearchField("Search..."));
        assertEquals("Search...",
                field[0].getClientProperty(FlatClientProperties.PLACEHOLDER_TEXT));
        assertTrue(field[0].getClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON)
                        instanceof FlatSearchIcon,
                "the search field must carry FlatLaf's leading magnifier icon");
    }

    @Test
    @DisplayName("applySearchFieldStyle with a blank placeholder sets only the leading icon")
    void applySearchFieldStyleBlankPlaceholderSetsIconOnly() throws Exception {
        final JTextField[] field = new JTextField[1];
        SwingUtilities.invokeAndWait(() -> {
            field[0] = new JTextField();
            ConfigurationUtils.applySearchFieldStyle(field[0], "  ");
        });
        assertNull(field[0].getClientProperty(FlatClientProperties.PLACEHOLDER_TEXT));
        assertTrue(field[0].getClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON)
                        instanceof FlatSearchIcon,
                "the leading magnifier icon must be set regardless of the placeholder");
    }

    @Test
    @DisplayName("createSearchField starts with no clear icon and shows one only while text is present")
    void createSearchFieldClearIconTracksText() throws Exception {
        final JTextField[] field = new JTextField[1];
        SwingUtilities.invokeAndWait(() -> field[0] = ConfigurationUtils.createSearchField("Search..."));
        assertNull(field[0].getClientProperty(FlatClientProperties.TEXT_FIELD_TRAILING_ICON),
                "an empty search field must not show a clear (X) icon");

        SwingUtilities.invokeAndWait(() -> field[0].setText("aut"));
        assertNotNull(field[0].getClientProperty(FlatClientProperties.TEXT_FIELD_TRAILING_ICON),
                "a search field with text must show the clear (X) icon");

        SwingUtilities.invokeAndWait(() -> field[0].setText(""));
        assertNull(field[0].getClientProperty(FlatClientProperties.TEXT_FIELD_TRAILING_ICON),
                "clearing the text must hide the clear (X) icon again");
    }

    @Test
    @DisplayName("clearSearchField empties the field and hides the clear icon")
    void clearSearchFieldClearsText() throws Exception {
        final JTextField[] field = new JTextField[1];
        SwingUtilities.invokeAndWait(() -> {
            field[0] = ConfigurationUtils.createSearchField("Search...");
            field[0].setText("aut");
        });
        SwingUtilities.invokeAndWait(() -> ConfigurationUtils.clearSearchField(field[0]));
        assertEquals("", field[0].getText(), "clearSearchField must empty the field");
        assertNull(field[0].getClientProperty(FlatClientProperties.TEXT_FIELD_TRAILING_ICON),
                "after clearing, the clear (X) icon must be hidden");
    }

    @Test
    @DisplayName("clicking the trailing clear icon clears the field; a click in the text area does not")
    void clickingClearIconClearsField() throws Exception {
        final JTextField[] field = new JTextField[1];
        SwingUtilities.invokeAndWait(() -> {
            field[0] = ConfigurationUtils.createSearchField("Search...");
            field[0].setText("aut");
            field[0].setSize(300, 30);
        });

        SwingUtilities.invokeAndWait(() -> field[0].dispatchEvent(new MouseEvent(field[0],
                MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
                field[0].getWidth() - 6, 10, 1, false, MouseEvent.BUTTON1)));
        assertEquals("", field[0].getText(), "a click on the clear icon must clear the field");

        SwingUtilities.invokeAndWait(() -> field[0].setText("aut"));
        SwingUtilities.invokeAndWait(() -> field[0].dispatchEvent(new MouseEvent(field[0],
                MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0, 20, 10, 1, false, MouseEvent.BUTTON1)));
        assertEquals("aut", field[0].getText(), "a click in the text area must keep the text");
    }

    @Test
    @DisplayName("isOverClearIcon hit-tests only the trailing column of the field")
    void isOverClearIconHitTestsTrailingColumn() throws Exception {
        final JTextField[] field = new JTextField[1];
        SwingUtilities.invokeAndWait(() -> {
            field[0] = ConfigurationUtils.createSearchField("Search...");
            field[0].setSize(300, 30);
        });
        int width = field[0].getWidth();
        int boundary = width - GuiIcons.sizeSmall() - 10; // matches CLEAR_HIT_MARGIN_PX
        assertTrue(ConfigurationUtils.isOverClearIcon(field[0], width - 4, 10),
                "a click at the far right is on the clear icon");
        assertTrue(ConfigurationUtils.isOverClearIcon(field[0], boundary, 10),
                "a click at the hit boundary is on the clear icon");
        assertFalse(ConfigurationUtils.isOverClearIcon(field[0], boundary - 1, 10),
                "a click just left of the boundary is NOT on the clear icon");
        assertFalse(ConfigurationUtils.isOverClearIcon(field[0], 10, 10),
                "a click in the middle is NOT on the clear icon");
        assertFalse(ConfigurationUtils.isOverClearIcon(field[0], width - 4, -1),
                "a click above the field is NOT on the clear icon");
    }

    /** The text field of a combo editor (the editor component itself with
     *  the Basic L&F, its child text field with the Metal one). */
    private static JTextField findEditorTextField(JComponent c) {
        if (c instanceof JTextField tf) {
            return tf;
        }
        if (c instanceof java.awt.Container cont) {
            for (java.awt.Component child : cont.getComponents()) {
                if (child instanceof JTextField tf) {
                    return tf;
                }
            }
        }
        throw new AssertionError("no editor text field found");
    }

    /** The x of {@code child} relative to {@code root} (parent chain). */
    private static int xRelativeTo(JComponent root, JComponent child) {
        int x = 0;
        for (JComponent k = child; k != null && k != root; k = k.getParent() instanceof JComponent p ? p : null) {
            x += k.getBounds().x;
        }
        return x;
    }
}
