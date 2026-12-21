package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchPanel;
import application.utils.io.PathUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JLabel;
import javax.swing.JComboBox;
import javax.swing.JCheckBox;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import java.awt.Dimension;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicHTML;
import javax.swing.text.StyledDocument;
import javax.swing.text.View;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * The unified search of the MariaDB configuration surface (redesign plan
 * §3.2 / §3.3): cross-section matching with an accurate "current/total"
 * counter, wrap-around navigation, honest counters for gated (hidden)
 * sections, cleared highlights on reset, and the shared rule that password
 * content is never matched.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class MariaDBConfigurationPanelSearchTest {

    /** A unique admin password value — known to live ONLY in the password field. */
    private static final String UNIQUE_PASSWORD = "zzz-unique-pass-987";

    @Test
    void searchFindsMatchesAcrossSections() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            SearchMatchPanel search = panel.getSearchPanel();
            // "signum" is the auto-created account label in the Users section.
            search.setSearchText("signum");
            assertTrue(search.getMatchIndicatorText().matches("1/\\d+"),
                    "expected 1/N indicator, got '" + search.getMatchIndicatorText() + "'");
            assertTrue(search.getNextMatchButton().isVisible(), "chevrons visible while matches exist");
        });
    }

    @Test
    void highlightedComboDoesNotThrowOnNarrowBaseline() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            JComboBox<?> combo = findFirst(panel, JComboBox.class, c -> c.getItemCount() > 0 && c.getSelectedItem() != null);
            assertNotNull(combo, "expected at least one populated combo box");
            String item = String.valueOf(combo.getSelectedItem());
            panel.getSearchPanel().setSearchText(item);
            // Triggers BasicComboBoxUI.getBaseline -> BasicLabelUI.getBaseline ->
            // negative inner size after subtracting insets -> BasicHTML.getHTMLBaseline
            assertTrue(combo.getBaseline(0, 20) >= -1);
            assertTrue(combo.getBaseline(1, 20) >= -1);
            assertTrue(combo.getBaseline(10, 20) >= -1);
            assertTrue(combo.getBaseline(10, 1) >= -1);
            assertTrue(combo.getBaseline(10, 0) >= -1);
            @SuppressWarnings("unchecked")
            javax.swing.ListCellRenderer<Object> renderer = (javax.swing.ListCellRenderer<Object>) combo.getRenderer();
            Component rendered = renderer.getListCellRendererComponent(new JList<>(), combo.getSelectedItem(), -1, false, false);
            assertEquals(-1, rendered.getBaseline(0, 20));
            assertEquals(-1, rendered.getBaseline(10, 0));
        });
    }

    @Test
    void navigationWrapsAround() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            SearchMatchPanel search = panel.getSearchPanel();
            // "a" matches in many labels / fields — guaranteed multi-match.
            search.setSearchText("a");
            String indicator = search.getMatchIndicatorText();
            assertTrue(indicator.startsWith("1/"), "first match active, got '" + indicator + "'");
            int total = Integer.parseInt(indicator.substring(2));
            assertTrue(total >= 2, "expected at least 2 matches for 'a', got " + total);

            search.getNextMatchButton().doClick();
            assertEquals("2/" + total, search.getMatchIndicatorText());

            search.getPreviousMatchButton().doClick();
            assertEquals("1/" + total, search.getMatchIndicatorText());

            search.getPreviousMatchButton().doClick();
            assertEquals(total + "/" + total, search.getMatchIndicatorText(), "wrap-around to last");
        });
    }

    @Test
    void passwordsAreNeverMatched() {
        onEdt(() -> {
            MariadbProfile profile = initializeProfile(true);
            profile.setAdminPassword(UNIQUE_PASSWORD);
            MariaDBConfigurationPanel panel = buildPanel(profile);
            // The value exists only in the admin JPasswordField — search must ignore it.
            panel.getSearchPanel().setSearchText(UNIQUE_PASSWORD);
            assertEquals("", panel.getSearchPanel().getMatchIndicatorText(),
                    "password content is out of search scope");
        });
    }

    @Test
    void disabledSectionsKeepTheirContentVisible() {
        onEdt(() -> {
            // Not initialized: the Users & Grants section is disabled (grayed)
            // but its content must stay VISIBLE — the "signum" account label is
            // searchable because it is on screen.
            MariaDBConfigurationPanel panel = buildPanel(false);
            panel.getSearchPanel().setSearchText("signum@localhost");
            assertTrue(panel.getSearchPanel().getMatchIndicatorText().matches("1/\\d+"),
                    "disabled-but-visible content is searchable, got '"
                            + panel.getSearchPanel().getMatchIndicatorText() + "'");
        });
    }

    @Test
    void searchMarksOnlyTheMatchedRangeOnPlainLabels() {
        onEdt(() -> {
            // The Engine section's plain (non-SearchMatchLabel) status label:
            // only the matched word must be marked — never the whole label.
            MariaDBConfigurationPanel panel = buildPanel(true);
            String original = "Downloaded MariaDB version: 10.11.9 null null";
            JLabel plain = findFirst(panel, JLabel.class, label -> original.equals(label.getText())
                    && !(label instanceof SearchMatchLabel));
            assertNotNull(plain, "the plain engine status label exists");

            panel.getSearchPanel().setSearchText("Downloaded");
            String rendered = plain.getText();
            assertTrue(rendered.contains(">Downloaded</span>"),
                    "the matched word is wrapped in a span, got: " + rendered);
            assertEquals(original, stripSpans(rendered),
                    "the non-matched text stays intact around the span");

            panel.getSearchPanel().setSearchText("");
            assertEquals(original, plain.getText(), "clearing restores the plain text");
        });
    }

    @Test
    void multipleOccurrencesRemainIndividuallyHighlightedAcrossNavigation() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            try {
                String original = "Downloaded MariaDB version: 10.11.9 null null";
                JLabel label = findFirst(panel, JLabel.class, l -> original.equals(l.getText()));
                assertNotNull(label);
                boolean originallyOpaque = label.isOpaque();
                panel.getSearchPanel().setSearchText("null");
                assertEquals(2, label.getText().split("<span", -1).length - 1);
                label.setSize(label.getPreferredSize());
                java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                        label.getWidth(), label.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
                java.awt.Graphics2D graphics = image.createGraphics();
                try {
                    label.paint(graphics);
                } finally {
                    graphics.dispose();
                }
                boolean painted = false;
                for (int y = 0; y < image.getHeight() && !painted; y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        if (similarColor(image.getRGB(x, y), application.utils.gui.GuiColors.getSearchActiveMatch())) {
                            painted = true;
                            break;
                        }
                    }
                }
                assertTrue(painted, "plain label matches must actually be painted");
                panel.getSearchPanel().getNextMatchButton().doClick();
                assertEquals(2, label.getText().split("<span", -1).length - 1);
                assertEquals(originallyOpaque, label.isOpaque());
                panel.getSearchPanel().setSearchText("");
                assertEquals(original, label.getText());
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void htmlSearchHighlightsOnlyMatchesAcrossMarkupAndRestoresStyles() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            JPanel section = findFirst(panel, JPanel.class,
                    p -> p.getBorder() instanceof javax.swing.border.TitledBorder t
                            && "Engine & Installation".equals(t.getTitle()));
            String html = "<html>before <b>unique</b>marker after uniquemarker</html>";
            JLabel label = new JLabel(html);
            section.add(label, java.awt.BorderLayout.EAST);
            try {
                View view = (View) label.getClientProperty(BasicHTML.propertyKey);
                StyledDocument document = (StyledDocument) view.getDocument();
                String text = document.getText(0, document.getLength());
                int first = text.indexOf("uniquemarker");
                int second = text.indexOf("uniquemarker", first + 1);
                assertTrue(first >= 0 && second > first);
                var before = document.getCharacterElement(first - 1).getAttributes().copyAttributes();
                var bold = document.getCharacterElement(first).getAttributes().copyAttributes();
                panel.getSearchPanel().setSearchText("uniquemarker");
                assertEquals("1/2", panel.getSearchPanel().getMatchIndicatorText());
                assertEquals(html, label.getText());
                assertEquals(bold, document.getCharacterElement(first).getAttributes());
                assertEquals(before, document.getCharacterElement(first - 1).getAttributes());
                label.setSize(label.getPreferredSize());
                java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                        label.getWidth(), label.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
                java.awt.Graphics2D graphics = image.createGraphics();
                try {
                    label.paint(graphics);
                } finally {
                    graphics.dispose();
                }
                boolean activePainted = false;
                boolean inactivePainted = false;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        int rgb = image.getRGB(x, y) & 0xffffff;
                        activePainted |= similarColor(rgb, application.utils.gui.GuiColors.getSearchActiveMatch());
                        inactivePainted |= similarColor(rgb, application.utils.gui.GuiColors.getSearchMatch());
                    }
                }
                assertTrue(activePainted, "the active match background must actually be painted");
                assertTrue(inactivePainted, "the other match background must actually be painted");
                panel.getSearchPanel().getNextMatchButton().doClick();
                java.awt.image.BufferedImage nextImage = new java.awt.image.BufferedImage(
                        label.getWidth(), label.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
                graphics = nextImage.createGraphics();
                try {
                    label.paint(graphics);
                } finally {
                    graphics.dispose();
                }
                boolean changed = false;
                for (int y = 0; y < image.getHeight() && !changed; y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        if (image.getRGB(x, y) != nextImage.getRGB(x, y)) {
                            changed = true;
                            break;
                        }
                    }
                }
                assertTrue(changed, "navigation must repaint the active occurrence");
                panel.getSearchPanel().setSearchText("");
                assertEquals(bold, document.getCharacterElement(first).getAttributes());
                assertEquals(html, label.getText());
            } catch (javax.swing.text.BadLocationException e) {
                throw new IllegalStateException(e);
            } finally {
                panel.dispose();
            }

        });
    }

    private static boolean similarColor(int rgb, java.awt.Color expected) {
        return Math.abs(((rgb >> 16) & 255) - expected.getRed()) <= 1
                && Math.abs(((rgb >> 8) & 255) - expected.getGreen()) <= 1
                && Math.abs((rgb & 255) - expected.getBlue()) <= 1;
    }

    @Test
    void liveTextChangesRefreshMatchesAndNavigationDoesNotAccumulateHighlights() {
        MariaDBConfigurationPanel[] panel = new MariaDBConfigurationPanel[1];
        JTextField[] field = new JTextField[1];
        onEdt(() -> {
            panel[0] = buildPanel(true);
            field[0] = findFirst(panel[0], JTextField.class, f -> "databases.newName".equals(f.getName()));
            assertNotNull(field[0]);
            field[0].setText("uniquemarker uniquemarker");
            panel[0].getSearchPanel().setSearchText("uniquemarker");
            assertEquals("1/2", panel[0].getSearchPanel().getMatchIndicatorText());
            panel[0].getSearchPanel().getNextMatchButton().doClick();
            assertEquals(2, field[0].getHighlighter().getHighlights().length);
            field[0].setText("uniquemarker");
        });
        onEdt(() -> {
            try {
                assertEquals("1/1", panel[0].getSearchPanel().getMatchIndicatorText());
                assertEquals(1, field[0].getHighlighter().getHighlights().length);
                panel[0].getSearchPanel().setSearchText("");
                assertEquals(0, field[0].getHighlighter().getHighlights().length);
            } finally {
                panel[0].dispose();
            }
        });
    }

    @Test
    void selectedComboValueIsSearchableAndRestoresItsRenderer() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            JComboBox<String> combo = new JComboBox<>(new String[]{"combo-unique-value"});
            var original = combo.getRenderer();
            JPanel section = findFirst(panel, JPanel.class,
                    p -> p.getBorder() instanceof javax.swing.border.TitledBorder t
                            && "Engine & Installation".equals(t.getTitle()));
            assertNotNull(section);
            section.add(combo, java.awt.BorderLayout.EAST);
            try {
                panel.getSearchPanel().setSearchText("unique");
                assertEquals("1/1", panel.getSearchPanel().getMatchIndicatorText());
                JLabel rendered = (JLabel) combo.getRenderer().getListCellRendererComponent(
                        new JList<>(), combo.getItemAt(0), -1, false, false);
                assertTrue(rendered.getText().contains(">unique</span>"));
                panel.getSearchPanel().setSearchText("");
                assertEquals(original, combo.getRenderer());
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void navigatingToMatchRevealsAllNestedViewports() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            JPanel inside = new JPanel();
            inside.setLayout(new BoxLayout(inside, BoxLayout.Y_AXIS));
            inside.add(Box.createVerticalStrut(400));
            JTextField target = new JTextField("nested match");
            inside.add(target);
            JScrollPane inner = new JScrollPane(inside);
            inner.setPreferredSize(new Dimension(200, 100));
            inner.setMaximumSize(new Dimension(200, 100));
            JPanel outside = new JPanel();
            outside.setLayout(new BoxLayout(outside, BoxLayout.Y_AXIS));
            outside.add(Box.createVerticalStrut(400));
            outside.add(inner);
            JScrollPane outer = new JScrollPane(outside);
            JFrame frame = new JFrame();
            try {
                frame.setContentPane(outer);
                frame.setSize(300, 180);
                frame.setVisible(true);
                frame.validate();
                var method = MariaDBConfigurationPanel.class.getDeclaredMethod(
                        "revealActiveMatch", javax.swing.JComponent.class, int.class);
                method.setAccessible(true);
                method.invoke(panel, target, 1);
                assertTrue(inner.getVerticalScrollBar().getValue() > 0);
                assertTrue(outer.getVerticalScrollBar().getValue() > 0);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            } finally {
                frame.dispose();
                panel.dispose();
            }
        });
    }

    @Test
    void clearingRemovesHighlights() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            SearchMatchPanel search = panel.getSearchPanel();
            search.setSearchText("signum");
            SearchMatchLabel account = findFirst(panel, SearchMatchLabel.class,
                    label -> label.getText() != null && label.getText().contains("signum"));
            assertNotNull(account, "the signum account label exists in the Users section");
            assertFalse(account.getHighlightBands().isEmpty(), "match band painted on the label");

            search.setSearchText("");
            assertTrue(account.getHighlightBands().isEmpty(), "clearing removes the label band");
            assertEquals("", search.getMatchIndicatorText(), "clearing empties the counter");
            assertFalse(search.getNextMatchButton().isVisible(), "clearing hides the chevrons");
        });
    }

    @Test
    void embeddedStepSearchIsHiddenInConfigContext() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            List<SearchMatchPanel> all = findAll(panel, SearchMatchPanel.class);
            assertTrue(all.size() >= 2, "the panel's own search + the embedded steps' searches");
            assertTrue(panel.getSearchPanel().isVisible(), "the unified search toolbar is visible");
            for (SearchMatchPanel candidate : all) {
                if (candidate != panel.getSearchPanel()) {
                    assertFalse(candidate.isVisible(),
                            "the embedded step search is hidden in the configuration context");
                }
            }
        });
    }

    @Test
    void globalStateFilterUpdatesAllEditorsAndSearchWithoutDiscardingDrafts() {
        onEdt(() -> {
            MariaDBConfigurationPanel panel = buildPanel(true);
            try {
                JCheckBox unsaved = findFirst(panel, JCheckBox.class,
                        box -> "configuration.showUnsaved".equals(box.getName()));
                JCheckBox saved = findFirst(panel, JCheckBox.class,
                        box -> "configuration.showSaved".equals(box.getName()));
                JPanel database = findFirst(panel, JPanel.class,
                        row -> "databases.row".equals(row.getName()));
                JPanel user = findFirst(panel, JPanel.class, row -> "users.row".equals(row.getName()));
                JPanel instance = findFirst(panel, JPanel.class,
                        section -> section.getBorder() instanceof javax.swing.border.TitledBorder border
                                && "Instance".equals(border.getTitle()));
                assertNotNull(instance);
                MariaDBLegacyProfilePanel initializer = findFirst(instance, MariaDBLegacyProfilePanel.class,
                        candidate -> true);
                assertNotNull(unsaved);
                assertNotNull(saved);
                assertNotNull(database);
                assertNotNull(user);
                assertNotNull(initializer);
                var port = initializer.getAllPropertyRows().stream()
                        .filter(row -> "port".equals(row.propertyKey)).findFirst().orElseThrow();
                assertTrue(port.input.isVisible());
                assertTrue(database.isVisible());
                assertTrue(user.isVisible());
                panel.getSearchPanel().setSearchText("signum@localhost");
                assertTrue(panel.getSearchPanel().getMatchIndicatorText().matches("1/\\d+"));

                unsaved.doClick();
                assertFalse(port.input.isVisible());
                assertFalse(database.isVisible());
                assertFalse(user.isVisible());
                assertEquals("", panel.getSearchPanel().getMatchIndicatorText());

                saved.doClick();
                unsaved.doClick();
                assertTrue(port.input.isVisible());
                assertTrue(database.isVisible());
                assertTrue(user.isVisible());
                assertTrue(panel.getSearchPanel().getMatchIndicatorText().matches("1/\\d+"));
            } finally {
                panel.dispose();
            }
        });
    }

    @Test
    void globalStateFilterTracksInitializationEditsAgainstSavedValues(@TempDir Path root) {
        onEdt(() -> {
            try (MockedStatic<PathUtils> paths = mockStatic(PathUtils.class, CALLS_REAL_METHODS)) {
                paths.when(() -> PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR))
                        .thenReturn(root);
                MariadbProfile profile = MariadbProfile.forInstallation("filter-test");
                profile.setInstalledVersion("11.4");
                Files.createDirectories(profile.getConfigPath().getParent());
                Files.writeString(profile.getConfigPath(), "[mysqld]\nport=3306\ndatadir=./data\n");
                profile.loadSettingsFromConfig();
                MariaDBConfigurationPanel panel = buildPanel(profile);
                try {
                    JPanel instance = findFirst(panel, JPanel.class,
                            section -> section.getBorder() instanceof javax.swing.border.TitledBorder border
                                    && "Instance".equals(border.getTitle()));
                    MariaDBLegacyProfilePanel initializer = findFirst(instance, MariaDBLegacyProfilePanel.class,
                            candidate -> true);
                    var port = initializer.getAllPropertyRows().stream()
                            .filter(row -> "port".equals(row.propertyKey)).findFirst().orElseThrow();
                    var data = initializer.getAllPropertyRows().stream()
                            .filter(row -> "datadir".equals(row.propertyKey)).findFirst().orElseThrow();
                    JCheckBox saved = findFirst(panel, JCheckBox.class,
                            box -> "configuration.showSaved".equals(box.getName()));
                    saved.doClick();
                    assertFalse(port.input.isVisible());
                    assertFalse(data.input.isVisible());
                    saved.doClick();
                    Object input = initializer.getPropertyComponents().get("port");
                    JTextField editor = input instanceof JComboBox<?> combo
                            ? (JTextField) combo.getEditor().getEditorComponent() : (JTextField) input;
                    editor.setText("4406");
                    saved.doClick();
                    assertTrue(port.input.isVisible());
                    assertFalse(data.input.isVisible());
                    assertEquals("4406", editor.getText());
                } finally {
                    panel.dispose();
                }
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    /** Runs the action on the Swing EDT and rethrows any failure as unchecked. */
    private static void onEdt(Runnable action) {
        try {
            SwingUtilities.invokeAndWait(action);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the EDT", e);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new IllegalStateException("The EDT action failed", e.getCause());
        }
    }

    /** Strips the generated highlight markup (spans + html wrapper) back to plain text. */
    private static String stripSpans(String html) {
        return html.replace("<html>", "").replace("</html>", "")
                   .replaceAll("<span[^>]*>", "").replace("</span>", "");
    }

    /** Builds the panel on the current (Swing) thread with a fresh profile. */
    private static MariaDBConfigurationPanel buildPanel(boolean initialized) {
        return buildPanel(initializeProfile(initialized));
    }

    private static MariaDBConfigurationPanel buildPanel(MariadbProfile profile) {
        MariaDBServerTasks tasks = new MariaDBServerTasks(profile);
        MariaDBConfigurationPanel panel = new MariaDBConfigurationPanel(profile, tasks);
        panel.setSize(900, 700);
        panel.doLayout();
        return panel;
    }

    private static MariadbProfile initializeProfile(boolean initialized) {
        MariadbProfile profile = MariadbProfile.forInstallation("search-" + java.util.UUID.randomUUID());
        profile.setInstalledVersion("10.11.9");
        if (initialized) {
            profile.setInstanceInitialized(true);
        }
        return profile;
    }

    @BeforeAll
    static void registerIconFont() {
        IconFontSwing.register(FontAwesome.getIconFont());
    }

    /** The first component of the given type in the tree matching the predicate. */
    private static <T extends Component> T findFirst(Container root, Class<T> type, Predicate<T> predicate) {
        for (T candidate : findAll(root, type)) {
            if (predicate.test(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** Every component of the given type in the tree (depth-first). */
    private static <T extends Component> List<T> findAll(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        collect(root, type, found);
        return found;
    }

    private static <T extends Component> void collect(Container root, Class<T> type, List<T> sink) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                sink.add(type.cast(child));
            }
            if (child instanceof Container nested) {
                collect(nested, type, sink);
            }
        }
    }
}