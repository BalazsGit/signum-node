package application.module.node.gui;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import application.utils.logging.ConsoleColorScheme;
import application.utils.logging.LogScope;
import application.utils.logging.event.CompositeFilter;
import application.utils.logging.event.LogEvent;
import application.utils.logging.event.LogFilter;
import application.utils.logging.event.LogLevel;
import application.utils.gui.SearchMatchPanel;

/**
 * Unit tests for {@link ConsoleFilterHeader}.
 * <p>
 * Focuses on the non-UI filter-building logic. Since Swing components require
 * EDT access, we test the public API methods that manipulate state and the
 * resulting filter expressions.
 * </p>
 */
@DisplayName("ConsoleFilterHeader Tests")
class ConsoleFilterHeaderTest {

    private ConsoleFilterHeader header;
    private AtomicReference<LogFilter> callbackFilter;
    private int callbackCount;

    private Consumer<LogFilter> mockCallback = filter -> {
        callbackFilter = new AtomicReference<>(filter);
        callbackCount++;
    };

    @BeforeEach
    void setUp() {
        callbackFilter = new AtomicReference<>();
        callbackCount = 0;
        header = new ConsoleFilterHeader(mockCallback);
    }

    @AfterEach
    void tearDown() {
        if (header != null) {
            header.removeAll();
        }
    }

    // ── Constructor & Basic State ────────────────────────────────────────

    @Nested
    @DisplayName("Constructor")
    class ConstructorTests {

        @Test
        void constructor_NodeConsoleLayout_usesSharedGapAndEqualTitledBoxHeights() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader nodeHeader = new ConsoleFilterHeader(null, false, false);
                JScrollPane scrollPane = (JScrollPane) nodeHeader.getComponent(0);
                JPanel contentWrapper = (JPanel) scrollPane.getViewport().getView();
                JPanel row = (JPanel) contentWrapper.getComponent(0);

                assertEquals(0, ((FlowLayout) row.getLayout()).getHgap());
                assertEquals(3, row.getComponentCount());
                assertTrue(row.getComponent(2) instanceof SearchMatchPanel);
                assertEquals(4, row.getComponent(1).getPreferredSize().width);
                assertEquals(row.getComponent(0).getPreferredSize().height,
                        row.getComponent(2).getPreferredSize().height);
            });
        }

        @Test
        void constructor_LevelFilterIsTitledShowLevelsWithoutRedundantShowLabel() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader nodeHeader = new ConsoleFilterHeader(null, false, false);
                JScrollPane scrollPane = (JScrollPane) nodeHeader.getComponent(0);
                JPanel contentWrapper = (JPanel) scrollPane.getViewport().getView();
                JPanel row = (JPanel) contentWrapper.getComponent(0);
                JPanel levelPanel = (JPanel) row.getComponent(0);
                TitledBorder border = (TitledBorder) levelPanel.getBorder();

                assertEquals("Show levels", border.getTitle());
                assertEquals(5, levelPanel.getComponentCount(),
                        "the checkboxes should be the only controls inside the level filter");
                assertEquals(levelPanel.getPreferredSize().height,
                        row.getComponent(2).getPreferredSize().height,
                        "the level filter and Search box should remain equal height");
                assertEquals(4, row.getComponent(1).getPreferredSize().width,
                        "the gap between adjacent filter boxes should remain 4px");
            });
        }

        @Test
        void profileSection_isTitledShowProfiles() throws Exception {
            final AtomicReference<String> titleRef = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader h = new ConsoleFilterHeader(null, true, true);
                try {
                    JScrollPane scrollPane = (JScrollPane) h.getComponent(0);
                    JPanel contentWrapper = (JPanel) scrollPane.getViewport().getView();
                    JPanel row = (JPanel) contentWrapper.getComponent(0);
                    // Profile section shown => [levels, strut, profiles, strut, search].
                    assertEquals(5, row.getComponentCount(),
                            "profile section shown must yield five row children");
                    JPanel profilePanel = (JPanel) row.getComponent(2);
                    assertTrue(profilePanel.getBorder() instanceof TitledBorder);
                    titleRef.set(((TitledBorder) profilePanel.getBorder()).getTitle());
                } finally {
                    h.removeAll();
                }
            });
            assertEquals("Show profiles", titleRef.get(),
                    "the profile section must be titled 'Show profiles' (parallel to 'Show levels')");
        }

        @Test
        void constructor_WithNullCallback_doesNotThrow() {
            assertDoesNotThrow(() -> new ConsoleFilterHeader(null));
        }

        @Test
        void constructor_DefaultState_hasExpectedLevelsSelected() {
            Set<LogLevel> levels = header.getSelectedLevels();
            assertTrue(levels.contains(LogLevel.TRACE), "TRACE should be checked by default");
            assertTrue(levels.contains(LogLevel.DEBUG), "DEBUG should be checked by default");
            assertTrue(levels.contains(LogLevel.INFO), "INFO should be checked by default");
            assertTrue(levels.contains(LogLevel.WARN), "WARN should be checked by default");
            assertTrue(levels.contains(LogLevel.ERROR), "ERROR should be checked by default");
        }

        @Test
        void constructor_DefaultState_allLevelsSelected_meansNoFilter() {
            // With all 5 levels selected there is nothing to filter
            assertNull(header.getCurrentFilter());
        }

        @Test
        void constructor_SearchDoesNotFilter_textChangeKeepsFilterNull() {
            // Search is a live highlight — it must not produce a filter
            assertNull(header.getCurrentFilter());
            header.setSearchText("error");
            assertNull(header.getCurrentFilter(), "Search text must not create a filter");
        }

        @Test
        void constructor_SearchTextChange_firesSearchListener() {
            AtomicReference<String> received = new AtomicReference<>("sentinel");
            header.setSearchTextListener(received::set);

            header.setSearchText("keyword");

            assertEquals("keyword", received.get());
        }

        @Test
        void constructor_DefaultState_profileTextIsEmptyOrAll() {
            String profile = header.getProfileText();
            assertTrue(profile.isEmpty() || profile.equals("(all)"),
                "Default profile should be empty or (all), got: " + profile);
        }

        @Test
        void constructor_DefaultState_moduleTextIsEmpty() {
            assertEquals("", header.getModuleText());
        }

        @Test
        void constructor_DefaultState_searchTextIsEmpty() {
            assertEquals("", header.getSearchText());
        }
    }

    // ── Level Selection ──────────────────────────────────────────────────

    @Nested
    @DisplayName("Level Selection")
    class LevelSelectionTests {

        @Test
        void setSelectedLevels_AllLevels_selectedSetContainsAll() {
            Set<LogLevel> all = new HashSet<>();
            all.add(LogLevel.TRACE);
            all.add(LogLevel.DEBUG);
            all.add(LogLevel.INFO);
            all.add(LogLevel.WARN);
            all.add(LogLevel.ERROR);

            header.setSelectedLevels(all);

            assertEquals(5, header.getSelectedLevels().size());
        }

        @Test
        void setSelectedLevels_EmptySet_blocksAll() {
            header.setSelectedLevels(Set.of());
            header.rebuildFilter();

            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter);

            // Create a test event and verify it's blocked
            LogEvent event = LogEvent.fromText("test");
            assertFalse(filter.matches(event), "Empty level set should block all events");
        }

        @Test
        void setSelectedLevels_OnlyError_blocksInfo() {
            header.setSelectedLevels(Set.of(LogLevel.ERROR));
            header.rebuildFilter();

            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter);

            LogEvent infoEvent = LogEvent.fromText("info message");
            // INFO events should be blocked when only ERROR is selected
            assertFalse(filter.matches(infoEvent));
        }

        @Test
        void setSelectedLevels_TriggerRebuild_callsCallback() {
            int before = callbackCount;
            header.setSelectedLevels(Set.of(LogLevel.ERROR));

            assertTrue(callbackCount > before, "Callback should be called");
        }

        @Test
        void setSelectedLevels_FourOfFive_producesFilterExcludingTheUnselected() {
            // Regression: with 4 of 5 levels selected the old code produced NO
            // filter at all, so the unselected level was still visible.
            Set<LogLevel> allButInfo = new HashSet<>();
            allButInfo.add(LogLevel.TRACE);
            allButInfo.add(LogLevel.DEBUG);
            allButInfo.add(LogLevel.WARN);
            allButInfo.add(LogLevel.ERROR);

            header.setSelectedLevels(allButInfo);
            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter, "4-of-5 selection must produce a level filter");

            // INFO events must be blocked, WARN events must pass
            LogEvent infoEvent = LogEvent.fromText("info message");
            assertFalse(filter.matches(infoEvent), "INFO should be excluded when unselected");

            LogEvent warnEvent = new LogEvent.Builder()
                    .level(LogLevel.WARN)
                    .message("warn message")
                    .build();
            assertTrue(filter.matches(warnEvent), "WARN should pass when selected");
        }
    }

    // ── Profile Selection ────────────────────────────────────────────────

    @Nested
    @DisplayName("Profile Selection")
    class ProfileSelectionTests {

        @Test
        void setProfiles_List_populatesCombo() {
            header.setProfiles("mainnet", "testnet", "devnet");

            String text = header.getProfileText();
            assertTrue(text.equals("(all)"), "Default should still be (all): " + text);
        }

        @Test
        void setProfiles_Varargs_populatesCombo() {
            assertDoesNotThrow(() -> header.setProfiles("alpha", "beta"));
        }

        @Test
        void setProfiles_NullList_onlyShowsAll() {
            header.setProfiles((List<String>) null);

            String text = header.getProfileText();
            assertTrue(text.equals("(all)"), "With null list, default should be (all): " + text);
        }

        @Test
        void setProfiles_EmptyList_onlyShowsAll() {
            header.setProfiles((String[]) new String[0]);
            // "(all)" is always present
            assertDoesNotThrow(() -> header.getProfileText());
        }

        @Test
        void setProfileText_Null_resetsToAll() {
            assertDoesNotThrow(() -> header.setProfileText(null));
        }

        @Test
        void setProfileText_EmptyString_resetsToAll() {
            assertDoesNotThrow(() -> header.setProfileText(""));
        }

        @Test
        void setProfileText_ValidName_triggersCallback() {
            header.setProfiles("mainnet", "testnet"); // known node scopes
            int before = callbackCount;
            header.setProfileText("node.testnet");

            assertTrue(callbackCount > before, "Callback should be called");
        }
    }

    // ── Module Filter ────────────────────────────────────────────────────

    @Nested
    @DisplayName("Module Filter")
    class ModuleFilterTests {

        @Test
        void setModuleText_IsNoOp_moduleFieldWasRemoved() {
            int before = callbackCount;
            header.setModuleText("application.node");

            // The free-text module filter was replaced by the grouped profile
            // selector, so this no longer changes the filter (no callback fires).
            assertEquals(before, callbackCount, "setModuleText must not change the filter");
            assertEquals("", header.getModuleText());
        }

        @Test
        void setModuleText_Null_setsEmptyString() {
            header.setModuleText(null);
            assertEquals("", header.getModuleText());
        }

        @Test
        void getModuleText_DefaultIsEmpty() {
            assertEquals("", header.getModuleText());
        }
    }

    // ── Search (live highlight, not a filter) ────────────────────────────

    @Nested
    @DisplayName("Search")
    class SearchTests {

        @Test
        void setSearchText_ValidText_doesNotTriggerFilterCallback() {
            // Search is a live highlight — changing the text must NOT change
            // the combined filter (no extra callback for unchanged filter state).
            int before = callbackCount;
            header.setSearchText("error");

            assertEquals(before, callbackCount, "Search text must not trigger the filter callback");
        }

        @Test
        void setSearchText_Null_setsEmptyString() {
            header.setSearchText(null);
            assertEquals("", header.getSearchText());
        }

        @Test
        void setSearchText_Cleared_firesSearchListenerWithEmpty() {
            AtomicReference<String> received = new AtomicReference<>("sentinel");
            header.setSearchTextListener(received::set);

            header.setSearchText("abc");
            header.setSearchText("");

            assertEquals("", received.get(), "Clearing the search must notify with empty text");
        }

        @Test
        void chevronButtons_fireNavigationListener() {
            AtomicReference<Boolean> received = new AtomicReference<>(null);
            header.setSearchNavigationListener(received::set);

            // Click the "Next match" chevron (down) button
            JButton nextButton = findButtonByTooltip(header, "Next match");
            assertNotNull(nextButton, "Next match button should exist");
            nextButton.doClick();
            assertEquals(Boolean.TRUE, received.get(), "Next chevron should fire with true");

            // Click the "Previous match" chevron (up) button
            JButton prevButton = findButtonByTooltip(header, "Previous match");
            assertNotNull(prevButton, "Previous match button should exist");
            prevButton.doClick();
            assertEquals(Boolean.FALSE, received.get(), "Previous chevron should fire with false");
        }

        // NOTE: the Enter-key-to-listener wiring cannot be verified in this
        // environment: the reduced JDK does not deliver dispatched (synthetic)
        // KeyEvents to key listeners or key bindings (probed explicitly). The
        // production wiring is a plain KeyAdapter on the search field, and the
        // listener contract itself is covered by UnifiedConsolePanelSearchIndicatorTest.

        @Test
        void searchMatchIndicator_InitiallyHidden() {
            assertEquals("", header.getSearchMatchIndicatorText(),
                    "the match counter must be hidden before any search");
        }

        @Test
        void setSearchMatchIndicatorText_NonEmpty_showsText() {
            header.setSearchMatchIndicatorText("1/23");
            assertEquals("1/23", header.getSearchMatchIndicatorText());
        }

        @Test
        void setSearchMatchIndicatorText_NullOrEmpty_hidesLabel() {
            header.setSearchMatchIndicatorText("2/5");
            header.setSearchMatchIndicatorText(null);
            assertEquals("", header.getSearchMatchIndicatorText(), "null text must hide the label");
            header.setSearchMatchIndicatorText("3/9");
            header.setSearchMatchIndicatorText("");
            assertEquals("", header.getSearchMatchIndicatorText(), "empty text must hide the label");
        }

        @Test
        void chevrons_OnlyVisibleWhileSearchHasMatches() throws Exception {
            // JComponent#isVisible() also requires the component to be
            // displayable, so the header must live in a shown frame (the same
            // pattern NodeConfigurationPanelUnsavedFilterTest uses).
            final AtomicReference<JFrame> ownerRef = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                JFrame owner = new JFrame("chevron-visibility-test-owner");
                owner.add(header);
                owner.setSize(500, 200);
                owner.setVisible(true);
                ownerRef.set(owner);
            });
            try {
                JButton next = findButtonByTooltip(header, "Next match");
                JButton prev = findButtonByTooltip(header, "Previous match");
                assertNotNull(next, "Next match button should exist");
                assertNotNull(prev, "Previous match button should exist");

                // Before any search there is nothing to navigate to: both
                // chevrons must start hidden.
                assertFalse(next.isVisible(), "before any search the next chevron must be hidden");
                assertFalse(prev.isVisible(), "before any search the previous chevron must be hidden");

                header.setSearchChevronsVisible(true);
                assertTrue(next.isVisible(), "with matches the next chevron must be visible");
                assertTrue(prev.isVisible(), "with matches the previous chevron must be visible");

                header.setSearchChevronsVisible(false);
                assertFalse(next.isVisible(), "without matches the next chevron must be hidden");
                assertFalse(prev.isVisible(), "without matches the previous chevron must be hidden");
            } finally {
                SwingUtilities.invokeAndWait(() -> {
                    JFrame owner = ownerRef.get();
                    if (owner != null) {
                        owner.setVisible(false);
                        owner.dispose();
                    }
                });
            }
        }
    }

    // ── Filter Building Logic ────────────────────────────────────────────

    @Nested
    @DisplayName("Filter Building")
    class FilterBuildingTests {

        @Test
        void rebuildFilter_OnlyLevelSelected_producesLevelFilter() {
            header.setSelectedLevels(Set.of(LogLevel.ERROR));

            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter);

            // ERROR event should pass
            LogEvent errorEvent = createErrorEvent();
            assertTrue(filter.matches(errorEvent));

            // INFO event should be blocked
            LogEvent infoEvent = LogEvent.fromText("info msg");
            assertFalse(filter.matches(infoEvent));
        }

        @Test
        void rebuildFilter_LevelAndProfile_producesCompositeFilter() {
            header.setProfileScopes(java.util.List.of(
                    LogScope.of("node", "mainnet"),
                    LogScope.of("node", "testnet")));
            header.setSelectedLevels(Set.of(LogLevel.ERROR, LogLevel.WARN));
            header.setVisibleProfiles(Set.of("node.mainnet"));

            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter);
            assertTrue(filter instanceof CompositeFilter, "level + profile subset must combine");
        }

        @Test
        void rebuildFilter_SearchText_doesNotAffectFilter() {
            // Search is a live highlight, not part of the combined filter
            header.setSelectedLevels(Set.of(LogLevel.ERROR));
            LogFilter filterBefore = header.getCurrentFilter();

            header.setSearchText("connection");

            LogFilter filterAfter = header.getCurrentFilter();
            assertNotNull(filterAfter);
            assertSame(filterBefore, filterAfter, "Search text must not change the filter");
            assertFalse(filterAfter instanceof CompositeFilter,
                "Search must not add a composite filter component");
        }

        @Test
        void rebuildFilter_NoActiveFilters_returnsNull() {
            // All 5 levels selected (no level filter needed), no module, no search
            Set<LogLevel> allLevels = new HashSet<>();
            allLevels.add(LogLevel.TRACE);
            allLevels.add(LogLevel.DEBUG);
            allLevels.add(LogLevel.INFO);
            allLevels.add(LogLevel.WARN);
            allLevels.add(LogLevel.ERROR);
            header.setSelectedLevels(allLevels);

            // Clear module and search (already empty by default)
            header.setModuleText("");
            header.setSearchText("");

            LogFilter filter = header.getCurrentFilter();
            assertNull(filter, "No active filters should produce null");
        }
    }

    // ── Grouped profile selector (module/profile checkboxes) ──────────────

    @Nested
    @DisplayName("Grouped profile selector")
    class GroupedProfileSelectorTests {

        @Test
        void setProfileScopes_AllVisibleByDefault_noProfileFilter() {
            header.setProfileScopes(java.util.List.of(
                    LogScope.of("node", "testnet"),
                    LogScope.of("node", "mainnet"),
                    LogScope.of("database", "mainnet")));

            assertEquals(3, header.getVisibleProfiles().size(), "all scopes start visible");
            assertTrue(header.getVisibleProfiles().contains("node.mainnet"));
            assertTrue(header.getVisibleProfiles().contains("node.testnet"));
            assertTrue(header.getVisibleProfiles().contains("database.mainnet"));
            // Everything visible => no profile filter (accept all).
            assertNull(header.getCurrentFilter());
        }

        @Test
        void setVisibleProfiles_Subset_hidesUncheckedProfiles() {
            header.setProfileScopes(java.util.List.of(
                    LogScope.of("node", "mainnet"),
                    LogScope.of("node", "testnet")));
            header.setVisibleProfiles(java.util.Set.of("node.mainnet"));

            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter, "a strict subset must produce a profile filter");
            assertTrue(filter.matches(eventWithScope("node", "mainnet")), "checked profile passes");
            assertFalse(filter.matches(eventWithScope("node", "testnet")), "unchecked profile is hidden");
        }

        @Test
        void submoduleProfilesRemainDistinctFromDottedProfileNames() {
            LogScope direct = LogScope.of("database", "mariadb.mainnet");
            LogScope nested = LogScope.of("database", "mariadb", "mainnet");
            header.setProfileScopes(java.util.List.of(direct, nested));
            header.setVisibleProfiles(java.util.Set.of(nested.qualifiedName()));

            LogEvent directEvent = eventWithScope("database", "mariadb.mainnet");
            LogEvent nestedEvent = new LogEvent.Builder().module("database").submodule("mariadb")
                    .profileName("mainnet").message("nested").build();
            assertEquals(nested, nestedEvent.toBuilder().build().getScope());
            assertTrue(header.getCurrentFilter().matches(nestedEvent));
            assertFalse(header.getCurrentFilter().matches(directEvent));
        }

        @Test
        void setVisibleProfiles_None_hidesProfiledButNotSystemLines() {
            header.setProfileScopes(java.util.List.of(LogScope.of("node", "mainnet")));
            header.setVisibleProfiles(java.util.Set.of());

            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter);
            // A profile-scoped line is hidden...
            assertFalse(filter.matches(eventWithScope("node", "mainnet")));
            // ...but a system (null-profile) line still passes.
            assertTrue(filter.matches(LogEvent.fromText("system line")));
        }

        @Test
        void setProfileScopes_PreservesCheckStatesAndAddsNewAsVisible() {
            header.setProfileScopes(java.util.List.of(
                    LogScope.of("node", "mainnet"),
                    LogScope.of("node", "testnet")));
            header.setVisibleProfiles(java.util.Set.of("node.mainnet")); // hide testnet

            // Re-populate with the same scopes plus a new one: testnet stays hidden,
            // devnet (new) starts visible.
            header.setProfileScopes(java.util.List.of(
                    LogScope.of("node", "mainnet"),
                    LogScope.of("node", "testnet"),
                    LogScope.of("node", "devnet")));

            assertEquals(java.util.Set.of("node.mainnet", "node.devnet"), header.getVisibleProfiles());
        }

        @Test
        void systemScope_VisibleByDefault_passesNullProfileLines() {
            header.setProfileScopes(java.util.List.of(LogScope.of("node", "mainnet")));

            assertTrue(header.isSystemVisible(), "the System scope must be visible by default");
            assertNull(header.getCurrentFilter(), "all profiles + system visible => no filter");
        }

        @Test
        void setSystemVisible_False_hidesSystemLinesButKeepsCheckedProfiles() {
            header.setProfileScopes(java.util.List.of(
                    LogScope.of("node", "mainnet"),
                    LogScope.of("node", "testnet")));
            header.setVisibleProfiles(java.util.Set.of("node.mainnet"));

            header.setSystemVisible(false);

            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter);
            // The checked profile still passes...
            assertTrue(filter.matches(eventWithScope("node", "mainnet")));
            // ...the unchecked profile is still hidden...
            assertFalse(filter.matches(eventWithScope("node", "testnet")));
            // ...and system (null-profile) lines are now blocked.
            assertFalse(filter.matches(LogEvent.fromText("system line")));
        }

        @Test
        void setSystemVisible_False_allProfilesVisible_producesFilter() {
            header.setProfileScopes(java.util.List.of(LogScope.of("node", "mainnet")));
            // Every profile visible, but the system scope is hidden => a filter
            // must exist (the old code returned null here and kept system lines).
            header.setSystemVisible(false);

            LogFilter filter = header.getCurrentFilter();
            assertNotNull(filter, "hiding the system scope must produce a filter");
            assertTrue(filter.matches(eventWithScope("node", "mainnet")), "profile lines still pass");
            assertFalse(filter.matches(LogEvent.fromText("system line")), "system lines are hidden");
        }

        @Test
        void setSystemVisible_True_restoresSystemLines() {
            header.setProfileScopes(java.util.List.of(LogScope.of("node", "mainnet")));
            header.setSystemVisible(false);
            header.setSystemVisible(true);

            assertTrue(header.isSystemVisible());
            assertNull(header.getCurrentFilter(), "everything visible again => no filter");
        }

        @Test
        void togglingSystem_firesFilterCallback() {
            header.setProfileScopes(java.util.List.of(LogScope.of("node", "mainnet")));
            int before = callbackCount;

            header.setSystemVisible(false);

            assertTrue(callbackCount > before, "toggling the System scope must rebuild the filter");
        }
    }

    // ── Profile row coloring (matches the System Console) ─────────────────

    @Nested
    @DisplayName("Profile row coloring")
    class ProfileColoringTests {

        @Test
        void profileRows_areColoredWithTheConsoleColorScheme() throws Exception {
            final AtomicReference<Color> fgRef = new AtomicReference<>();
            final AtomicReference<Color> expectedRef = new AtomicReference<>();
            // A fresh scheme (NOT the global singleton) so the test is isolated.
            ConsoleColorScheme scheme = new ConsoleColorScheme();
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader h = new ConsoleFilterHeader(null, true, true, true, scheme);
                try {
                    h.setProfileScopes(java.util.List.of(LogScope.of("node", "mainnet")));
                    JCheckBox item = profileItems(h).get("node.mainnet");
                    assertNotNull(item, "the profile row must exist for node.mainnet");
                    fgRef.set(item.getForeground());
                    // The exact call the SystemConsoleSubscriber makes for the same profile.
                    expectedRef.set(scheme.resolveEventColor("node.mainnet", "mainnet"));
                } finally {
                    h.removeAll();
                }
            });
            assertNotNull(fgRef.get());
            assertEquals(expectedRef.get(), fgRef.get(),
                    "the dropdown row must use the console's per-profile color");
        }

        @Test
        void profileRows_useDistinctColorsPerProfile() throws Exception {
            final AtomicReference<Color> firstRef = new AtomicReference<>();
            final AtomicReference<Color> secondRef = new AtomicReference<>();
            ConsoleColorScheme scheme = new ConsoleColorScheme();
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader h = new ConsoleFilterHeader(null, true, true, true, scheme);
                try {
                    h.setProfileScopes(java.util.List.of(
                            LogScope.of("node", "alpha"),
                            LogScope.of("node", "beta")));
                    Map<String, JCheckBox> items = profileItems(h);
                    firstRef.set(items.get("node.alpha").getForeground());
                    secondRef.set(items.get("node.beta").getForeground());
                } finally {
                    h.removeAll();
                }
            });
            assertNotNull(firstRef.get());
            assertNotNull(secondRef.get());
            assertNotEquals(firstRef.get(), secondRef.get(),
                    "two profiles must not share the same palette color");
        }
    }

    // ── Profile menu: module-header alignment + stays open on toggle ──────

    @Nested
    @DisplayName("Profile menu behavior")
    class ProfileMenuBehaviorTests {

        @Test
        void moduleHeader_sitsAtTheCheckboxColumn() throws Exception {
            final AtomicReference<JLabel> headerRef = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader h = new ConsoleFilterHeader(null, true, true);
                try {
                    h.setProfileScopes(List.of(LogScope.of("node", "mainnet")));
                    headerRef.set(moduleHeaderOf(h));
                } finally {
                    h.removeAll();
                }
            });
            JLabel header = headerRef.get();
            assertNotNull(header, "a bold module-name header row must exist under a module");
            assertTrue(header.getFont().isBold(),
                    "the module-name header must be bold");
            assertTrue(header.getBorder() instanceof EmptyBorder,
                    "the module header must carry a left border");
            java.awt.Insets insets = header.getBorder().getBorderInsets(header);
            assertEquals(0, insets.left,
                    "the module name must sit at the checkbox column (no indent, like the "
                            + "System / Select all boxes); the profile rows are the indented ones, got "
                            + (insets == null ? "null" : String.valueOf(insets.left)));
        }

        @Test
        void togglingProfileCheckbox_keepsMenuOpen_andOutsideClickCloses() throws Exception {
            if (GraphicsEnvironment.isHeadless()) {
                return; // showing the popup requires a real display
            }
            final AtomicReference<JFrame> ownerRef = new AtomicReference<>();
            final AtomicReference<Boolean> afterToggleRef = new AtomicReference<>();
            final AtomicReference<Boolean> afterOutsideRef = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader h = new ConsoleFilterHeader(null, true, true);
                h.setProfileScopes(List.of(LogScope.of("node", "mainnet")));
                JFrame owner = new JFrame("profile-menu-stay-open-test");
                owner.add(h);
                owner.setSize(600, 200);
                owner.setVisible(true);
                ownerRef.set(owner);
                JPopupMenu menu = (JPopupMenu) field(h, "profileMenu");
                invokeVoid(h, "showProfileMenu");
                long deadline = System.currentTimeMillis() + 2000;
                while (!menu.isShowing() && System.currentTimeMillis() < deadline) {
                    sleepQuietly(10);
                }
                JCheckBox checkbox = firstProfileCheckbox(h);
                assertNotNull(checkbox, "a profile checkbox must exist to toggle");
                click(checkbox);
                afterToggleRef.set(menu.isShowing());
                clickOutside(owner);
                afterOutsideRef.set(menu.isShowing());
                menu.setVisible(false);
            });
            try {
                assertTrue(afterToggleRef.get(),
                        "the profile menu must stay open after toggling a checkbox (multi-select)");
                assertFalse(afterOutsideRef.get(),
                        "the profile menu must close when the user clicks outside it");
            } finally {
                SwingUtilities.invokeAndWait(() -> {
                    JFrame owner = ownerRef.get();
                    if (owner != null) {
                        owner.setVisible(false);
                        owner.dispose();
                    }
                });
            }
        }
        @Test
        void profilesButton_opensWhenClosed_andStaysClosedWhenAlreadyOpen() throws Exception {
            if (GraphicsEnvironment.isHeadless()) {
                return; // showing the popup requires a real display
            }
            final AtomicReference<JFrame> ownerRef = new AtomicReference<>();
            final AtomicReference<Boolean> afterOpenRef = new AtomicReference<>();
            final AtomicReference<Boolean> afterCloseRef = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader h = new ConsoleFilterHeader(null, true, true);
                h.setProfileScopes(List.of(LogScope.of("node", "mainnet")));
                JFrame owner = new JFrame("profiles-button-toggle-test");
                owner.add(h);
                owner.setSize(600, 200);
                owner.setVisible(true);
                ownerRef.set(owner);
                JPopupMenu menu = (JPopupMenu) field(h, "profileMenu");
                JButton button = findButtonByTooltip(h, "Show/hide log lines by module and profile");
                assertNotNull(button, "the Profiles button must exist");

                // closed -> open: the action opens the dropdown.
                click(button);
                long deadline = System.currentTimeMillis() + 2000;
                while (!menu.isShowing() && System.currentTimeMillis() < deadline) {
                    sleepQuietly(10);
                }
                afterOpenRef.set(menu.isShowing());

                // open -> close: the button press triggers the popup's native click-away
                // dismissal, which hides the menu through hide() (recording the hide time).
                // Simulate that dismissal, then fire the button's action on release, which
                // must NOT re-show the menu (the dismiss-then-reshow flicker reported).
                press(button);
                menu.hide(); // the click-away dismissal
                release(button);
                sleepQuietly(150);
                afterCloseRef.set(menu.isShowing());
                menu.setVisible(false);
            });
            try {
                assertTrue(afterOpenRef.get(), "clicking the Profiles button must open the dropdown");
                assertFalse(afterCloseRef.get(),
                        "clicking the Profiles button again while open must keep the dropdown closed");
            } finally {
                SwingUtilities.invokeAndWait(() -> {
                    JFrame owner = ownerRef.get();
                    if (owner != null) {
                        owner.setVisible(false);
                        owner.dispose();
                    }
                });
            }
        }



        private static JLabel moduleHeaderOf(ConsoleFilterHeader header) {
            JPopupMenu menu = (JPopupMenu) field(header, "profileMenu");
            if (menu == null || menu.getComponentCount() == 0) {
                return null;
            }
            return firstLabel((java.awt.Container) menu.getComponent(0));
        }

        /** The first {@link JLabel} under the given container (the bold module-name header). */
        private static JLabel firstLabel(java.awt.Container container) {
            for (java.awt.Component c : container.getComponents()) {
                if (c instanceof JLabel label) {
                    return label;
                }
                if (c instanceof java.awt.Container child) {
                    JLabel found = firstLabel(child);
                    if (found != null) {
                        return found;
                    }
                }
            }
            return null;
        }

        private static JCheckBox firstProfileCheckbox(ConsoleFilterHeader header) {
            return profileItems(header).values().iterator().next();
        }

        private static void click(java.awt.Component target) {
            long t = System.currentTimeMillis();
            int cx = target.getWidth() / 2;
            int cy = target.getHeight() / 2;
            target.dispatchEvent(new java.awt.event.MouseEvent(target, java.awt.event.MouseEvent.MOUSE_PRESSED,
                    t, 0, cx, cy, 1, false, java.awt.event.MouseEvent.BUTTON1));
            target.dispatchEvent(new java.awt.event.MouseEvent(target, java.awt.event.MouseEvent.MOUSE_RELEASED,
                    t + 60, 0, cx, cy, 1, false, java.awt.event.MouseEvent.BUTTON1));
        }
        /** Dispatches a mouse press to the target's center (no release). */
        private static void press(java.awt.Component target) {
            dispatchAtCenter(target, java.awt.event.MouseEvent.MOUSE_PRESSED);
        }

        /** Dispatches a mouse release to the target's center. */
        private static void release(java.awt.Component target) {
            dispatchAtCenter(target, java.awt.event.MouseEvent.MOUSE_RELEASED);
        }

        private static void dispatchAtCenter(java.awt.Component target, int id) {
            int cx = target.getWidth() / 2;
            int cy = target.getHeight() / 2;
            target.dispatchEvent(new java.awt.event.MouseEvent(target, id,
                    System.currentTimeMillis(), 0, cx, cy, 1, false, java.awt.event.MouseEvent.BUTTON1));
        }



        private static void clickOutside(JFrame frame) {
            long t = System.currentTimeMillis();
            frame.dispatchEvent(new java.awt.event.MouseEvent(frame, java.awt.event.MouseEvent.MOUSE_PRESSED,
                    t, 0, 5, 5, 1, false, java.awt.event.MouseEvent.BUTTON1));
            frame.dispatchEvent(new java.awt.event.MouseEvent(frame, java.awt.event.MouseEvent.MOUSE_RELEASED,
                    t + 60, 0, 5, 5, 1, false, java.awt.event.MouseEvent.BUTTON1));
        }

        private static void sleepQuietly(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ── Reset ────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Reset")
    class ResetTests {

        @Test
        void resetToDefaults_clearsAllFilters() {
            header.setSelectedLevels(Set.of(LogLevel.ERROR));
            header.setModuleText("something");
            header.setSearchText("keyword");

            header.resetToDefaults();

            String module = header.getModuleText();
            String search = header.getSearchText();
            assertEquals("", module);
            assertEquals("", search);
        }

        @Test
        void resetToDefaults_restoresDefaultLevelSelection() {
            header.setSelectedLevels(Set.of());
            header.resetToDefaults();

            Set<LogLevel> levels = header.getSelectedLevels();
            assertTrue(levels.contains(LogLevel.TRACE));
            assertTrue(levels.contains(LogLevel.DEBUG));
            assertTrue(levels.contains(LogLevel.INFO));
            assertTrue(levels.contains(LogLevel.WARN));
            assertTrue(levels.contains(LogLevel.ERROR));
        }
    }

    // ── Hidden Sections (node console: no profile/module) ────────────────

    @Nested
    @DisplayName("Hidden Sections")
    class HiddenSectionTests {

        @Test
        void constructor_hiddenProfileAndModule_apiIsSafe() {
            ConsoleFilterHeader nodeHeader = new ConsoleFilterHeader(mockCallback, false, false);
            try {
                // API must remain callable (no NPE) even though sections are hidden
                assertEquals("", nodeHeader.getProfileText());
                assertDoesNotThrow(() -> nodeHeader.setProfileText("mainnet"));
                assertDoesNotThrow(() -> nodeHeader.setProfiles("mainnet", "testnet"));
                assertEquals("", nodeHeader.getModuleText());
                assertDoesNotThrow(() -> nodeHeader.setModuleText("node"));
                assertDoesNotThrow(nodeHeader::resetToDefaults);
            } finally {
                nodeHeader.removeAll();
            }
        }

        @Test
        void constructor_hiddenSections_allLevelsSelected_filterIsNull() {
            ConsoleFilterHeader nodeHeader = new ConsoleFilterHeader(mockCallback, false, false);
            try {
                assertNull(nodeHeader.getCurrentFilter(),
                    "All levels selected + no profile/module sections = no filter");
            } finally {
                nodeHeader.removeAll();
            }
        }

        @Test
        void constructor_hiddenSections_levelFilterStillWorks() {
            ConsoleFilterHeader nodeHeader = new ConsoleFilterHeader(mockCallback, false, false);
            try {
                nodeHeader.setSelectedLevels(Set.of(LogLevel.ERROR));
                LogFilter filter = nodeHeader.getCurrentFilter();
                assertNotNull(filter);
                assertFalse(filter.matches(LogEvent.fromText("info msg")));
            } finally {
                nodeHeader.removeAll();
            }
        }
    }

    // ── Callback Deduplication ───────────────────────────────────────────

    @Nested
    @DisplayName("Callback Invocation")
    class CallbackTests {

        @Test
        void callback_WithNullCallback_doesNotThrow() {
            ConsoleFilterHeader noCallback = new ConsoleFilterHeader(null);
            assertDoesNotThrow(() -> noCallback.rebuildFilter());
            noCallback.removeAll();
        }

        @Test
        void rebuildFilter_IdempotentWhenSameState_noExtraCalls() {
            // Reset counter after constructor calls
            int before = callbackCount;
            // Call rebuild twice without changing state
            header.rebuildFilter();
            header.rebuildFilter();

            // Since the filter hasn't changed, no additional callbacks (idempotent)
            assertEquals(before, callbackCount, "No extra callbacks for same state");
        }
    }

    // ── toString ─────────────────────────────────────────────────────────

    @Nested
    @DisplayName("toString")
    class ToStringTests {

        @Test
        void toString_ContainsClassName() {
            assertTrue(header.toString().contains("ConsoleFilterHeader"));
        }

        @Test
        void toString_ContainsFilterInfo() {
            assertTrue(header.toString().contains("filter="));
        }
    }

    // ── Honest Level Section (streams without real levels, plan §3.1.1) ───

    @Nested
    @DisplayName("Honest Level Section (showLevel=false)")
    class HonestLevelSectionTests {

        @Test
        void showLevelFalse_noLevelPanelAndLevelApiIsSafe() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader h = new ConsoleFilterHeader(null, false, false, false);
                try {
                    // profile/module/level all hidden ⇒ only the search section remains
                    JScrollPane scrollPane = (JScrollPane) h.getComponent(0);
                    JPanel contentWrapper = (JPanel) scrollPane.getViewport().getView();
                    JPanel row = (JPanel) contentWrapper.getComponent(0);
                    assertEquals(1, row.getComponentCount(),
                            "with profile, module and level all hidden only the search section remains");
                    assertTrue(row.getComponent(0) instanceof SearchMatchPanel);
                    assertTrue(h.getSelectedLevels().isEmpty(),
                            "no level checkboxes exist, so no level can be selected");
                    assertNull(h.getCurrentFilter(),
                            "a hidden level section must never build a level filter");
                    assertDoesNotThrow(h::resetToDefaults,
                            "programmatic reset must stay callable on a level-less header");
                    assertDoesNotThrow(() -> h.setSelectedLevels(Set.of(LogLevel.ERROR)),
                            "the level API must stay callable (safe no-op) without a level section");
                    assertNull(h.getCurrentFilter(),
                            "setSelectedLevels without a level section must not materialize a filter");
                } finally {
                    h.removeAll();
                }
            });
        }

        @Test
        void addActionButton_appendsTitledSectionToFilterRow() throws Exception {
            AtomicReference<JButton> buttonRef = new AtomicReference<>();
            AtomicReference<Boolean> actionRan = new AtomicReference<>(false);
            SwingUtilities.invokeAndWait(() -> {
                ConsoleFilterHeader h = new ConsoleFilterHeader(null, false, false);
                try {
                    JButton button = h.addActionButton("Log file", "Tail", "Append the last 500 lines",
                            () -> actionRan.set(true));
                    buttonRef.set(button);
                    assertEquals("Tail", button.getText());
                    assertEquals("Append the last 500 lines", button.getToolTipText());
                    button.doClick();

                    JScrollPane scrollPane = (JScrollPane) h.getComponent(0);
                    JPanel contentWrapper = (JPanel) scrollPane.getViewport().getView();
                    JPanel row = (JPanel) contentWrapper.getComponent(0);
                    // [level, strut, search, strut, logFile]
                    assertEquals(5, row.getComponentCount(),
                            "the action section is appended after the search section");
                    JPanel section = (JPanel) row.getComponent(4);
                    assertTrue(section.getBorder() instanceof TitledBorder,
                            "the action section must use the same titled-box look");
                    assertEquals("Log file", ((TitledBorder) section.getBorder()).getTitle());
                    assertEquals(row.getComponent(2).getPreferredSize().height,
                            section.getPreferredSize().height,
                            "the new section must be unified to the existing box height");
                } finally {
                    h.removeAll();
                }
            });
            assertTrue(actionRan.get(), "clicking the action button fires its action");
        }
    }

    // ── Test Helpers ─────────────────────────────────────────────────────

    /**
     * Finds a JButton inside the component tree by its tooltip text.
     */
    private static JButton findButtonByTooltip(java.awt.Container root, String tooltip) {
        java.util.Deque<java.awt.Component> queue = new java.util.ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            java.awt.Component c = queue.poll();
            if (c instanceof JButton) {
                JButton button = (JButton) c;
                if (tooltip.equals(button.getToolTipText())) {
                    return button;
                }
            }
            if (c instanceof java.awt.Container) {
                for (java.awt.Component child : ((java.awt.Container) c).getComponents()) {
                    queue.add(child);
                }
            }
        }
        return null;
    }

    /**
     * Reflects the header's private {@code profileItems} map (qualified
     * {@code module.profile} name -> its checkbox row) for assertions on the
     * dropdown's per-profile colors.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, JCheckBox> profileItems(ConsoleFilterHeader header) {
        try {
            java.lang.reflect.Field field = ConsoleFilterHeader.class.getDeclaredField("profileItems");
            field.setAccessible(true);
            return (Map<String, JCheckBox>) field.get(header);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot access ConsoleFilterHeader.profileItems", e);
        }
    }

    /** Reflects a private field of {@code obj} by name. */
    private static Object field(Object obj, String name) {
        try {
            java.lang.reflect.Field f = obj.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(obj);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot access field " + name, e);
        }
    }

    /** Invokes a private no-arg method of {@code obj} by name. */
    private static void invokeVoid(Object obj, String name) {
        try {
            java.lang.reflect.Method m = obj.getClass().getDeclaredMethod(name);
            m.setAccessible(true);
            m.invoke(obj);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot invoke " + name, e);
        }
    }

    private static LogEvent createErrorEvent() {
        return new LogEvent.Builder()
                .level(LogLevel.ERROR)
                .message("Connection refused")
                .build();
    }

    /** Builds an INFO event carrying a {@code (module, profile)} scope. */
    private static LogEvent eventWithScope(String module, String profile) {
        return new LogEvent.Builder()
                .level(LogLevel.INFO)
                .message("message")
                .module(module)
                .profileName(profile)
                .build();
    }
}