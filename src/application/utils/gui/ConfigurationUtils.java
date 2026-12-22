package application.utils.gui;

import application.module.appearance.AppearanceModule;
import application.module.appearance.AppearanceProfile;
import application.module.node.Signum;
import application.module.node.gui.configuration.LoggerProfile;
import application.module.node.profile.NodeProfile;
import application.utils.config.ConfigPaths;
import application.utils.config.ModuleIds;
import application.utils.config.PropertiesProfileLoader;
import application.utils.config.ReservedNames;
import application.utils.io.PathUtils;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.icons.FlatSearchIcon;
import com.google.gson.JsonElement;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

import javax.swing.*;
import java.io.FileInputStream;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import java.util.Properties;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class ConfigurationUtils {

    private static final String COMBO_EDITOR_POPUP_DISMISS_LISTENER =
            ConfigurationUtils.class.getName() + ".comboEditorPopupDismissListener";
    private static final String CLICK_POSITION_CARET_LISTENER =
            ConfigurationUtils.class.getName() + ".clickPositionCaretListener";
    /** How long after a click a focus-induced caret jump is still re-asserted. */
    private static final long CLICK_PIN_WINDOW_MS = 500L;

    /**
     * THE single, uniformly adjustable gap between an input field and the
     * action icon sitting next to it — the list editors' "+" add button, the
     * per-item trash icon, the property row's help ("?") icon and the logging
     * profile rows' trash icon. (Password fields reveal/hide through FlatLaf's
     * built-in reveal button — enabled globally by GuiManager#applyDefaultsAfterLaf
     * — and need no adjacent control.) Every one of these field-adjacent icon
     * gaps reads from this constant, so the distance is uniform across the
     * configuration and logging panels and tunable in exactly one place.
     */
    public static final int INPUT_ACTION_GAP = 4;

    /**
     * THE single, shared MigLayout constraint for the horizontal separator that
     * ends a configuration property row — it spans the full content width
     * ({@code span}), grows horizontally ({@code growx}), wraps to the next row
     * ({@code wrap}) and keeps a uniform 2px top/bottom gap. Read from this
     * constant by every configuration panel (node, database) so the row
     * separators look identical everywhere and are tunable in one place.
     */
    public static final String PROPERTY_SEPARATOR_CONSTRAINTS = "span, growx, wrap, gaptop 2, gapbottom 2";

    /**
     * THE single, shared row gap (in pixels) for configuration property panels.
     * Used by the Node Configuration Panel and the SQLite Configuration Panel so
     * the vertical spacing between property rows is identical everywhere.
     */
    public static final int PROPERTY_ROW_GAP = 5;

    /**
     * THE single, shared MigLayout layout-constraints string for configuration
     * property content panels. Defines the insets and the uniform row/column gap.
     * Combined with {@link #PROPERTY_PANEL_COLUMNS} for the full grid.
     */
    public static final String PROPERTY_PANEL_LAYOUT =
            "fillx, insets 10, gap " + PROPERTY_ROW_GAP;

    /**
     * THE single, shared MigLayout column-constraints string for configuration
     * property content panels: a label column (auto) plus a growing input column.
     */
    public static final String PROPERTY_PANEL_COLUMNS = "[]" + GuiConstants.KEY_VALUE_GAP + "[grow]";

    /**
     * THE single, shared horizontal inset (px) for every {@code RowTablePanel}
     * used as a property sheet (node / database / wizard initialization). It is
     * the left/right margin the painted hover band and grid lines are inset from
     * the panel edge for <i>hit-testing</i> ({@code rowAt}), while the band
     * itself always paints edge-to-edge. The Node configuration panel's
     * {@code ViewportWidthPanel} already passes {@code 10}; reading the same
     * value here keeps the hover band's responsive area identical across every
     * row table and tunable in exactly one place.
     */
    public static final int ROW_TABLE_HORIZONTAL_INSET_PX = 10;

    /**
     * THE single, shared MigLayout layout-constraints string for a
     * {@code RowTablePanel} property sheet that also hides empty grid
     * components ({@code hidemode 3}). Equals {@link #PROPERTY_PANEL_LAYOUT}
     * (the Node panel's {@code fillx, insets 10, gap 5}) plus the hidden-mode,
     * so the database / wizard row tables share the Node panel's exact insets
     * and row gap in one place.
     */
    public static final String ROW_TABLE_PANEL_LAYOUT = PROPERTY_PANEL_LAYOUT + ", hidemode 3";

    /**
     * THE single, shared column count (preferred width) of the search field in a
     * configuration panel's search box. Read from this constant by
     * {@link #createSearchField} and the shared {@link SearchMatchPanel} so every
     * panel's search box has the same width and is tunable in one place.
     */
    public static final int SEARCH_FIELD_COLUMNS = 16;

    /**
     * Validates a TCP port value for the inline configuration editors.
     *
     * @param label    the setting label to include in the error
     * @param rawValue the value currently shown by the editor
     * @return a user-facing error, or {@code null} when the value is valid
     */
    public static String portValidationError(String label, String rawValue) {
        int port;
        try {
            port = Integer.parseInt(rawValue == null ? "" : rawValue.trim());
        } catch (NumberFormatException e) {
            return "Invalid " + label + ": enter a whole number from 1 to 65535.";
        }
        if (port < 1 || port > 65535) {
            return "Invalid " + label + ": value must be between 1 and 65535.";
        }
        return null;
    }

    /**
     * Styles input components consistently using the global label font and the
     * unified one-line control metrics.
     * <p>
     * For text inputs (fields / password fields) this is THE single place the
     * regular configuration input's look is defined — the SAME policy the
     * selects use, so a text field and a select of the same row render
     * identically (and the db.URL section's fields no longer differ from
     * every other configuration field):
     * <ul>
     *   <li><b>border</b>: the L&F's own slim field border (the same 1px
     *       border the regular inputs carry) — no extra chrome,</li>
     *   <li><b>height</b>: padded to {@link #standardControlHeight()} — the
     *       plain combo's MEASURED height, so the field grows with the font
     *       exactly like the selects (re-call this after a font / L&F change
     *       to re-derive the padding from the new metrics),</li>
     *   <li><b>left margin</b>: the plain combo's value-text x
     *       ({@link #plainComboTextX()}) — the same text start the state-aware
     *       editable selects align to.</li>
     * </ul>
     *
     * @param comp The component to style.
     */
    public static void styleInputComponent(JComponent comp) {
        comp.setFont(UIManager.getFont("Label.font"));
        if (comp instanceof JTextField || comp instanceof JPasswordField) {
            Border fieldBorder = UIManager.getBorder("TextField.border");
            // Measure the field's natural height with the L&F border ALONE,
            // then pad the difference to the standard (the bottom edge takes
            // the rounding remainder) — measured, not modeled, so any L&F's
            // border / font interplay lands exactly.
            comp.setBorder(fieldBorder);
            int fieldLeft = fieldBorder == null ? 0 : fieldBorder.getBorderInsets(comp).left;
            int left = Math.max(0, plainComboTextX() - fieldLeft);
            padToStandardHeight(comp, fieldBorder, left);
        }
    }

    /**
     * Client-property key: set once the search field's clear (X) behavior has
     * been installed. Guards against double-installing the listeners — the
     * styling is re-applied on every L&amp;F / font change (see the
     * {@link SearchMatchPanel} find field's {@code updateUI} override), so the
     * install must be idempotent.
     */
    private static final String SEARCH_CLEAR_INSTALLED =
            ConfigurationUtils.class.getName() + ".searchClearInstalled";

    /**
     * Client-property key holding the field's current clear (X) icon, refreshed
     * on every {@link #applySearchFieldStyle} call so it tracks the current font
     * size (an L&amp;F / font change yields a new-size icon).
     */
    private static final String SEARCH_CLEAR_ICON_KEY =
            ConfigurationUtils.class.getName() + ".searchClearIcon";

    /**
     * Extra width (px) around the clear (X) icon that still counts as a hit —
     * the field's right content inset (~6px, see {@link #padToStandardHeight})
     * plus the L&amp;F border and a small tap margin, so the whole affordance is
     * comfortably clickable.
     */
    private static final int CLEAR_HIT_MARGIN_PX = 10;

    /**
     * Client-property key holding the field's clear (X) {@link DocumentListener}
     * (created once, then re-attached to the field's live document as needed).
     */
    private static final String SEARCH_CLEAR_DOC_LISTENER =
            ConfigurationUtils.class.getName() + ".searchClearDocListener";

    /**
     * Client-property key: the {@link Document} the clear (X) listener is
     * currently attached to — used to detect (and re-attach on) the document
     * replacement that happens while the {@link SearchMatchPanel} field is
     * still being constructed (see {@link #installSearchFieldClearBehavior}).
     */
    private static final String SEARCH_CLEAR_DOC =
            ConfigurationUtils.class.getName() + ".searchClearDoc";

    /**
     * Creates a search / filter text field with the FlatLaf search-field
     * look — the SAME recipe the FlatLaf demo's "Basic components" panel
     * uses for its search box: FlatLaf's leading magnifier icon (tinted
     * with the field's foreground color automatically) plus the given
     * placeholder text. THE single place this look is defined, so every
     * configuration search field (the node / logging / database / color
     * panels and the unified {@link SearchMatchPanel} find box) renders
     * identically.
     *
     * @param placeholderText the placeholder shown while the field is empty
     *                        (null/blank: no placeholder)
     */
    public static JTextField createSearchField(String placeholderText) {
        JTextField field = new JTextField();
        // Uniform search-box width (the shared column count) so every panel's
        // search field has the same size — see SEARCH_FIELD_COLUMNS.
        field.setColumns(SEARCH_FIELD_COLUMNS);
        applySearchFieldStyle(field, placeholderText);
        return field;
    }

    /**
     * Applies the FlatLaf search-field look to an existing field (see
     * {@link #createSearchField}).
     * <p>
     * Like {@link #styleInputComponent} the field gets the label font and
     * the standard control height, but WITHOUT the combo-aligned left
     * margin: the leading icon must sit flush at the field's left edge.
     *
     * @param placeholderText the placeholder shown while the field is empty
     *                        (null/blank: no placeholder)
     */
    public static void applySearchFieldStyle(JTextField field, String placeholderText) {
        field.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, new FlatSearchIcon());
        // Refresh the clear (X) icon so it tracks the current font size; the
        // trailing affordance itself is shown/hidden from the live text below.
        field.putClientProperty(SEARCH_CLEAR_ICON_KEY, GuiIcons.cross(GuiIcons.sizeSmall()));
        if (placeholderText != null && !placeholderText.isBlank()) {
            field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholderText);
        }
        field.setFont(UIManager.getFont("Label.font"));
        Border fieldBorder = UIManager.getBorder("TextField.border");
        field.setBorder(fieldBorder);
        padToStandardHeight(field, fieldBorder, 0);
        installSearchFieldClearBehavior(field);
    }

    /**
     * Installs the central one-click <b>clear (X)</b> behavior on a search field:
     * a trailing close icon that appears while the field has text and, on a
     * single click, clears the field and returns focus to it.
     * <p>
     * Idempotent: the listeners are added only once (the styling — and therefore
     * this install — is re-applied on every L&amp;F / font change, see the
     * {@link SearchMatchPanel} find field's {@code updateUI} override), but the
     * trailing icon's visibility is re-synced from the current text on every
     * call. Both {@link #createSearchField(String)} and the {@link SearchMatchPanel}
     * find box route through here, so every search field in the node / database /
     * logging / color panels gains the affordance in exactly one place.
     *
     * @param field the styled search field (must not be null)
     */
    public static void installSearchFieldClearBehavior(JTextField field) {
        // The clear (X) MouseListener is added once (idempotent) — re-styling
        // (an L&F / font change re-applies this) must not stack another listener.
        if (!Boolean.TRUE.equals(field.getClientProperty(SEARCH_CLEAR_INSTALLED))) {
            field.putClientProperty(SEARCH_CLEAR_INSTALLED, Boolean.TRUE);
            field.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    // Intercept the click only while the clear icon is actually
                    // shown (the field has text); otherwise a click in the field's
                    // right area should place the caret, not clear an empty box.
                    if (!field.getText().isEmpty() && isOverClearIcon(field, e.getX(), e.getY())) {
                        clearSearchField(field);
                    }
                }
            });
        }
        // The clear (X) DocumentListener must live on the field's CURRENT document.
        // During the SearchMatchPanel field's construction its updateUI() override
        // re-runs this styling on a still-transient document, so a one-shot install
        // would attach the listener to a document that is later replaced and left
        // orphaned — the typed text would then never re-show the icon. Re-attach to
        // the live document on every call; the construction's final call lands it on
        // the document setText actually updates.
        Document currentDoc = field.getDocument();
        DocumentListener docListener = (DocumentListener) field.getClientProperty(SEARCH_CLEAR_DOC_LISTENER);
        if (docListener == null) {
            docListener = new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    syncSearchClearIcon(field);
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    syncSearchClearIcon(field);
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    syncSearchClearIcon(field);
                }
            };
            field.putClientProperty(SEARCH_CLEAR_DOC_LISTENER, docListener);
        }
        if (currentDoc != null) {
            Object attachedTo = field.getClientProperty(SEARCH_CLEAR_DOC);
            if (attachedTo != currentDoc) {
                if (attachedTo instanceof Document oldDoc) {
                    oldDoc.removeDocumentListener(docListener);
                }
                currentDoc.addDocumentListener(docListener);
                field.putClientProperty(SEARCH_CLEAR_DOC, currentDoc);
            }
        }
        syncSearchClearIcon(field);
    }

    /**
     * Clears a search field's text in one step and returns focus to it, so the
     * user can immediately type a new query. The document listeners fire (the
     * trailing icon hides and the owning panel re-derives its filtered state).
     *
     * @param field the search field to clear (must not be null)
     */
    public static void clearSearchField(JTextField field) {
        field.setText("");
        field.requestFocusInWindow();
    }

    /**
     * Shows the trailing clear (X) icon while the field has text and hides it
     * otherwise, so a fresh / cleared search box carries no affordance.
     *
     * @param field the styled search field (must not be null)
     */
    private static void syncSearchClearIcon(JTextField field) {
        boolean hasText = !field.getText().isEmpty();
        field.putClientProperty(FlatClientProperties.TEXT_FIELD_TRAILING_ICON,
                hasText ? field.getClientProperty(SEARCH_CLEAR_ICON_KEY) : null);
    }

    /**
     * Hit-test for the trailing clear (X) icon: the icon sits in the field's
     * right area (a square of the current icon size, inset from the right
     * edge), so the whole trailing column of the field's height is the
     * clickable region.
     *
     * @param field the styled search field (must not be null)
     * @param x     the click x in the field's coordinate space
     * @param y     the click y in the field's coordinate space
     * @return {@code true} while the click lands on the trailing clear icon
     */
    static boolean isOverClearIcon(JTextField field, int x, int y) {
        int width = field.getWidth();
        int height = field.getHeight();
        if (width <= 0 || y < 0 || y >= height) {
            return false;
        }
        int iconSize = GuiIcons.sizeSmall();
        return x >= width - iconSize - CLEAR_HIT_MARGIN_PX;
    }

    /**
     * Pads the field's (already applied) L&F border so its preferred height
     * equals the standard one-line control height — the vertical half of
     * {@link #styleInputComponent}, extracted because the search-field
     * variant needs the same height but a flush left edge.
     */
    private static void padToStandardHeight(JComponent field, Border fieldBorder, int leftInset) {
        int naturalH = field.getPreferredSize().height;
        int extra = Math.max(0, standardControlHeight() - naturalH);
        int top = extra / 2;
        int bottom = extra - top;
        field.setBorder(BorderFactory.createCompoundBorder(fieldBorder,
                BorderFactory.createEmptyBorder(top, leftInset, bottom, 6)));
    }

    /**
     * Cache for the L&F-derived metrics below ({@link #standardControlHeight()}
     * and {@link #plainComboTextX()}). Each metric is probed by building a
     * throwaway one-item JComboBox — on its own a full L&F install (editor
     * field, document, renderer), which must NOT be repeated for every input
     * row of a panel (NodeConfigurationPanel.initUI calls these ~200+ times).
     * The metrics are pure functions of the current L&F and default control
     * font; a font / L&F change yields a new key and exactly one re-probe.
     * Accessed on the EDT only (same contract as the probe methods).
     */
    private static String metricsCacheKey;
    private static int cachedStandardControlHeight;
    private static int cachedPlainComboTextX;

    /**
     * Client-property key: the border a titled box had BEFORE
     * {@link #unifyTitledBoxHeights} added its unification padding. Captured on
     * the first unify. For a {@link TitledBorder} box this is the LIVE border
     * object that the padding below mutates in place (via
     * {@code TitledBorder#setBorder}), so it is {@link #UNIFIED_BASE_INNER} —
     * not this object alone — that keeps the re-unify idempotent.
     */
    private static final Object UNIFIED_BASE_BORDER = new Object();

    /**
     * Client-property key: the INNER border of a {@link TitledBorder} box in its
     * pre-unification state (the pristine value — {@code null} for a plain
     * titled box). The padding below calls
     * {@code titled.setBorder(createCompoundBorder(titled.getBorder(), inner))}
     * on the SAME {@link TitledBorder} instance, so the inner border must be
     * reset back to this pristine value before every re-measure; otherwise the
     * previous padding (computed for the previous font) leaks into the next
     * measurement and over-pads the box.
     */
    private static final Object UNIFIED_BASE_INNER = new Object();

    /**
     * Client-property key ({@link Boolean}): whether {@link #UNIFIED_BASE_BORDER}
     * has already been captured for the box — a base border may itself be
     * {@code null}, so a separate flag distinguishes "not captured yet" from
     * "captured as null".
     */
    private static final Object UNIFIED_BASE_CAPTURED = new Object();

    /**
     * Every row of titled boxes unified by {@link #unifyTitledBoxHeights}, keyed
     * WEAKLY by each of the row's boxes and mapped to the row's boxes as a list
     * of {@link WeakReference}s — the single place that lets a runtime
     * appearance / font change re-unify them (via {@link #reapplyUnifiedRows}).
     * <p>
     * The row is held only through WEAK references to its boxes, never through
     * a strongly-referenced {@code JComponent[]}: a strong row array keeps its
     * elements — which are the map's own keys — strongly reachable and defeats
     * the weak keying (a {@code WeakHashMap} whose values reference their keys
     * never purges). Referring to the boxes weakly means a disposed panel's row
     * is fully garbage-collectable (no leak), while a live row (every box still
     * in a displayed panel) is re-unified on the next appearance change. A box
     * whose reference has been cleared is skipped on re-apply, so a fully
     * collected row is simply dropped.
     */
    private static final Map<JComponent, List<WeakReference<JComponent>>> UNIFIED_ROWS =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** Latch for the lazily-registered appearance re-apply listener (see below). */
    private static volatile boolean appearanceReapplyRegistered;

    private static void ensureMetricsCached() {
        // The probe combo's measured height / text-start margin are driven by the
        // combo's own font (ComboBox.font) plus the L&F's border and renderer —
        // key the cache on exactly those so a font or L&F change re-probes once.
        String key = UIManager.getLookAndFeel().getClass().getName()
                + '|' + UIManager.getFont("ComboBox.font");
        if (key.equals(metricsCacheKey)) {
            return;
        }
        // one item, so the combo's preferred HEIGHT is the real one-line value
        // height (an empty model measures as border-only)
        JComboBox<Object> plain = new JComboBox<>(new Object[]{ "X" });
        cachedStandardControlHeight = plain.getPreferredSize().height;
        Border plainBorder = plain.getBorder();
        int plainBorderLeft = plainBorder == null ? 0 : plainBorder.getBorderInsets(plain).left;
        @SuppressWarnings("unchecked")
        ListCellRenderer<Object> probeRenderer = plain.getRenderer() != null
                ? (ListCellRenderer<Object>) plain.getRenderer()
                : new DefaultListCellRenderer();
        java.awt.Component probeCell = probeRenderer.getListCellRendererComponent(
                new JList<>(new String[0]), "X", 0, false, false);
        cachedPlainComboTextX = plainBorderLeft + (probeCell instanceof JComponent jc ? jc.getInsets().left : 0);
        metricsCacheKey = key;
    }

    /**
     * Where a plain (non-editable) combo of the current L&F starts its value
     * text: the combo border's left inset plus the renderer cell's left
     * margin — probed on throwaway components (one item, so its preferred
     * height is the real one-line value height).
     * <p>
     * THE single place that text-start margin is defined: the editable
     * selects ({@link #styleComboEditor}), the text inputs
     * ({@link #styleInputComponent}) and the JDBC section's frameless URL
     * preview all align their text to it.
     */
    public static int plainComboTextX() {
        ensureMetricsCached();
        return cachedPlainComboTextX;
    }

    /**
     * Styles the EDITOR text field of an editable combo. With the Metal L&F the
     * combo's editor component is a panel WRAPPING the text field, so
     * {@link #styleInputComponent} applied to the editor component never
     * reaches the text field itself (default font / border would remain).
     * <p>
     * The field carries NO border of its own: the combo's own L&F border
     * already frames the whole control, exactly like a regular
     * (non-editable) combo — the field's own bevel would read as a stray
     * inner frame (lines around the text, a vertical line by the dropdown
     * arrow) that the built-in combos do not have.
     * <p>
     * The left padding is computed so the text starts at the SAME x as the
     * value text of a regular combo of the current L&F. Both x offsets are
     * MEASURED for real (a fixed assumption like "the renderer adds 2 px"
     * indents the editable text further than the built-in combos):
     * <ul>
     *   <li>the TARGET is the plain combo's border left inset plus its
     *       renderer cell's left margin (that is where Basic L&Fs place the
     *       displayed value label),</li>
     *   <li>the CURRENT position of the editor text field is found by laying
     *       the combo out off-screen and walking the field's x up to the
     *       combo (the L&F decides where the editor sits — inside the combo
     *       border, behind a wrapper panel, ...) plus the field's own border
     *       insets.</li>
     * </ul>
     * The difference is absorbed by the empty border's left inset. (The field
     * has no L&F border at all, so its own insets are 0 and the current x is
     * simply the field's layout offset; the clamp to 0 covers an exotic L&F
     * that places the editor deeper than the plain combo's text.)
     * <p>
     * The top / bottom padding is computed so the combo's own preferred
     * HEIGHT equals the plain combo's preferred height EXACTLY (an editable
     * combo's height is driven by its editor field, a plain combo's by its
     * value renderer — the two do not necessarily agree): the missing pixels
     * are MEASURED and split over both edges (the bottom edge takes the
     * rounding remainder), with one correction pass for an L&F that absorbs
     * part of the padding.
     */
    public static void styleComboEditor(JComboBox<?> combo) {
        JComponent editorComponent = (JComponent) combo.getEditor().getEditorComponent();
        editorComponent.setFont(UIManager.getFont("Label.font"));
        JTextField textField = findEditorTextField(editorComponent);
        if (textField == null) {
            return;
        }
        installEditableComboPopupDismissal(combo, textField);
        installClickPositionCaret(textField);
        textField.setFont(UIManager.getFont("Label.font"));
        // TARGET: where a plain (non-editable) combo of this L&F starts its
        // value text — the shared, single-place measurement (the text inputs
        // of {@link #styleInputComponent} align to the very same x).
        int targetX = plainComboTextX();
        // CURRENT: no field border (see above) → the field's own insets are 0
        // and its x (walked up to the combo, under the L&F's own layout) IS
        // where its text starts.
        textField.setBorder(null);
        combo.setSize(200, 30);
        combo.doLayout();
        int currentX = xRelativeTo(combo, textField);
        // LEFT: the empty border pads the text up to the plain combo's text
        // x (and provides the regular input's right look). Clamped: a layout
        // offset deeper than the target (an exotic L&F) just gets 0.
        int left = Math.max(0, targetX - currentX);
        // TOP / BOTTOM: an editable combo's height is driven by its editor
        // field, while a plain combo's is driven by its value renderer — the
        // two do not necessarily agree (a font override in particular makes
        // the field shorter, so the editable combo renders LOWER than its
        // non-editable siblings). Pad the field vertically so the combo's
        // OWN preferred height equals the plain combo's — measured, not
        // modeled, so every L&F's border / button / renderer interplay is
        // handled as-is — and EXACTLY: the missing pixels are computed from
        // the measured shortfall and split over both edges (the bottom edge
        // takes the rounding remainder). The former grow-until-reached loop
        // broke at the first padding that reached the target and could
        // overshoot by a pixel or two, so editable selects rendered TALLER
        // than their plain siblings. Where the L&F drives the height from
        // something the field cannot influence, the math just lands short by
        // that fixed offset — the field cannot do more.
        // the SINGLE standard height (one-place definition — the plain
        // combo above has one item, so it measures exactly this value)
        int plainH = standardControlHeight();
        textField.setBorder(BorderFactory.createEmptyBorder(0, left, 0, 6));
        combo.setPreferredSize(null);
        int base = combo.getPreferredSize().height;
        int top = 0;
        int bottom = 0;
        int delta = plainH - base;
        if (delta > 0) {
            top = delta / 2;
            bottom = delta - top;
        }
        textField.setBorder(BorderFactory.createEmptyBorder(top, left, bottom, 6));
        combo.setPreferredSize(null);
        int h = combo.getPreferredSize().height;
        if (h < plainH) {
            // an L&F that absorbed part of the padding (a wrapper inset, a
            // fixed arrow-button height, ...) — add the missing pixels to
            // the bottom edge and re-measure once
            bottom += plainH - h;
            textField.setBorder(BorderFactory.createEmptyBorder(top, left, bottom, 6));
            combo.setPreferredSize(null);
        }
        // leave the preferred size UNSET: the reads above cached a size
        // measured at the (possibly empty) creation-time model — the panel
        // must compute the width from the live model at layout time.
        combo.setPreferredSize(null);
    }

    /**
     * Makes clicking an editable combo's text area dismiss its open popup.
     * Some look-and-feel popup implementations treat the editor as part of the
     * combo and therefore do not close when the click moves from the popup list
     * back into the text area. Call again after an L&F update that replaces the
     * editor component.
     */
    public static void installEditableComboPopupDismissal(JComboBox<?> combo) {
        if (!combo.isEditable()) {
            return;
        }
        JTextField textField = findEditorTextField((Component) combo.getEditor().getEditorComponent());
        if (textField != null) {
            installEditableComboPopupDismissal(combo, textField);
        }
    }

    private static void installEditableComboPopupDismissal(JComboBox<?> combo, JTextField textField) {
        if (Boolean.TRUE.equals(textField.getClientProperty(COMBO_EDITOR_POPUP_DISMISS_LISTENER))) {
            return;
        }
        textField.putClientProperty(COMBO_EDITOR_POPUP_DISMISS_LISTENER, Boolean.TRUE);
        textField.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent event) {
                if (combo.isPopupVisible()) {
                    combo.hidePopup();
                }
            }
        });
    }

    /**
     * Guarantees that a single left click inside the field places the caret exactly
     * at the clicked offset. Some look-and-feels / focus side effects move the caret
     * to the text end when the editor gains focus; the pin is asserted on every
     * mouse event of the click sequence AND on the focus transition while the click
     * is still "fresh", so any placement that races the click loses. Double /
     * triple click keeps the default word / paragraph selection behaviour.
     *
     * @param field the editable text field whose click caret is pinned to the click
     *              offset; a no-op for null fields and for repeated installs
     */
    public static void installClickPositionCaret(JTextField field) {
        if (field == null || Boolean.TRUE.equals(field.getClientProperty(CLICK_POSITION_CARET_LISTENER))) {
            return;
        }
        field.putClientProperty(CLICK_POSITION_CARET_LISTENER, Boolean.TRUE);
        final long[] lastClick = { 0L };
        final int[] clickOffset = { -1 };
        field.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent event) {
                if (isSingleLeftClick(event)) {
                    lastClick[0] = System.currentTimeMillis();
                    clickOffset[0] = field.viewToModel(event.getPoint());
                    field.setCaretPosition(clickOffset[0]);
                }
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent event) {
                reassertClickCaret(field, lastClick, clickOffset);
            }

            @Override
            public void mouseClicked(java.awt.event.MouseEvent event) {
                reassertClickCaret(field, lastClick, clickOffset);
            }
        });
        // The click's focus transition can move the caret after mousePressed (an
        // L&F focus side effect); re-assert the pin while the click is fresh.
        field.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusGained(java.awt.event.FocusEvent event) {
                reassertClickCaret(field, lastClick, clickOffset);
            }
        });
    }

    private static boolean isSingleLeftClick(java.awt.event.MouseEvent event) {
        return event.getButton() == java.awt.event.MouseEvent.BUTTON1 && event.getClickCount() == 1;
    }

    private static void reassertClickCaret(JTextField field, long[] lastClick, int[] clickOffset) {
        if (lastClick[0] > 0 && clickOffset[0] >= 0
                && System.currentTimeMillis() - lastClick[0] <= CLICK_PIN_WINDOW_MS) {
            field.setCaretPosition(clickOffset[0]);
        }
    }

    /**
     * THE standard one-line control height of the current L&F — the
     * preferred height of a plain, non-editable, one-item combo, measured
     * LIVE, so a font / L&F change is picked up on the next call.
     * <p>
     * This is the SINGLE place the "standard combo height" is defined:
     * both the editable dropdowns ({@link #styleComboEditor}) and the
     * compact titled boxes ({@link #unifyTitledBoxHeights}) are unified
     * against this one value — if the standard metric ever changes, only
     * this method is touched, no caller and no panel is.
     *
     * @return the standard one-line control height in pixels (EDT)
     */
    public static int standardControlHeight() {
        ensureMetricsCached();
        return cachedStandardControlHeight;
    }

    /**
     * A one-line text input whose HEIGHT live-tracks {@link #standardControlHeight()}:
     * the preferred and minimum height are re-derived from the CURRENT standard on
     * every size query, while the width stays content-driven.
     * <p>
     * The border padding of {@link #styleInputComponent} is measured ONCE and goes
     * stale on a runtime appearance / font change: the field then keeps the height
     * it was padded to while its plain-combo siblings (whose natural height follows
     * the live font) grow or shrink, and the inputs of one row no longer sit in the
     * same line (a non-default appearance profile's font is exactly this scenario).
     * Deriving the height from the live standard at layout time makes the field keep
     * matching its combo siblings on the next layout pass — no re-styling required.
     * (The static padding of {@code styleInputComponent} then computes a zero
     * shortfall and becomes a no-op for the height; its font / border / left-margin
     * work is unaffected.)
     */
    public static class StandardHeightTextField extends JTextField {

        public StandardHeightTextField() {
            super();
        }

        public StandardHeightTextField(String text) {
            super(text);
        }

        public StandardHeightTextField(int columns) {
            super(columns);
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.height = standardControlHeight();
            return d;
        }

        @Override
        public Dimension getMinimumSize() {
            Dimension d = super.getMinimumSize();
            d.height = standardControlHeight();
            return d;
        }
    }

    /**
     * A one-line combo box whose HEIGHT live-tracks {@link #standardControlHeight()}
     * (see {@link StandardHeightTextField} for the rationale): editable and
     * non-editable combos, and rows with custom renderers, all report exactly the
     * standard height at layout time, so every input of a panel — text fields and
     * dropdowns alike — sits in the same line under any appearance profile's font.
     */
    public static class StandardHeightComboBox<E> extends JComboBox<E> {

        public StandardHeightComboBox() {
            super();
        }

        public StandardHeightComboBox(E[] items) {
            super(items);
        }

        public StandardHeightComboBox(DefaultComboBoxModel<E> model) {
            super(model);
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.height = standardControlHeight();
            return d;
        }

        @Override
        public Dimension getMinimumSize() {
            Dimension d = super.getMinimumSize();
            d.height = standardControlHeight();
            return d;
        }
    }

    /**
     * Places the status filter and search box together at their own (fixed)
     * widths: the trailing glue claims the row's free width, so the search box
     * keeps the shared 16-column field width of every configuration panel
     * instead of stretching to the row width.
     */
    public static JPanel compactSearchFilterRow(JComponent statuses, SearchMatchPanel search) {
        JPanel filters = new JPanel(new GridBagLayout());
        filters.setOpaque(false);
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.anchor = GridBagConstraints.WEST;
        filters.add(statuses, constraints);
        constraints.gridx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.insets = new Insets(0, 4, 0, 0);
        filters.add(search, constraints);
        constraints.gridx = 2;
        constraints.weightx = 1;
        constraints.insets = new Insets(0, 0, 0, 0);
        filters.add(Box.createHorizontalGlue(), constraints);
        unifyTitledBoxHeights(statuses, search);
        return filters;
    }

    /**
     * Unifies the preferred HEIGHT of a group of compact titled boxes
     * ({@link TitledBorder} panels — e.g. the "Show values" checkbox group
     * and the "Search" box of the configuration's search row) so the boxes of
     * one row are the same height and track the standard control height — the
     * box-level counterpart of {@link #styleComboEditor}, which unifies the
     * dropdowns the same way.
     * <p>
     * The unified height is the LARGEST of
     * <ul>
     *   <li>each box's own natural preferred height — measured with ALL of
     *       its children temporarily VISIBLE, so a child that is hidden at
     *       build time but shown later (the search match counter and chevron
     *       buttons) can never outgrow the box and get clipped;</li>
     *   <li>{@link #standardControlHeight()} — the standard one-line control
     *       height the dropdowns are unified to (the single place it is
     *       defined).</li>
     * </ul>
     * The target is rounded up to an even pixel height, avoiding one-pixel
     * differences between otherwise equivalent rows when a look-and-feel
     * reports fractional font/border metrics differently.
     * A box shorter than the unified height is padded with a BOTTOM
     * EmptyBorder INSIDE its TitledBorder (the L&F's TitledBorder ignores
     * the inner border's top inset — the title owns the top edge — but
     * counts its bottom inset, so all padding goes there): the box's WIDTH
     * keeps growing with its content, and the box's border remains a plain
     * {@link TitledBorder}. A box that is naturally taller (e.g. a wrapped
     * checkbox row) is kept as-is — nothing is ever clipped.
     * <p>
     * The method is <b>idempotent</b> and <b>re-applies on a runtime appearance
     * or font change</b>: the padding is baked into the {@link TitledBorder}
     * itself, so each box's {@link TitledBorder} inner border is reset to its
     * captured pristine value before re-padding (restoring the outer border
     * object alone would bring the previous, old-font padding back with it and
     * over-pad after a font change). The row is registered so the appearance
     * listener ({@link AppearanceModule}) re-unifies it with the new metrics on
     * the next profile switch — no panel rebuild is required, and the boxes
     * track the dropdowns identically to {@link #styleComboEditor}.
     *
     * @param boxes the titled boxes of one row to unify (EDT)
     */
    public static void unifyTitledBoxHeights(JComponent... boxes) {
        if (boxes == null || boxes.length == 0) {
            return;
        }
        // Remember the row so a runtime appearance / font change re-unifies it
        // (see ensureAppearanceReapplyRegistered), and reset each box to its
        // pristine pre-unification border so this call is IDEMPOTENT: a re-call
        // re-pads from scratch instead of stacking on the previous padding.
        // (The bug this fixes: the padding is baked into the TitledBorder in
        // place, so a runtime L&F / font switch that re-unifies without a rebuild
        // must first strip the previous padding — which was measured for the
        // previous font — or it leaks into the new measurement.)
        ensureAppearanceReapplyRegistered();
        for (JComponent box : boxes) {
            Border base = box.getBorder();
            if (!Boolean.TRUE.equals(box.getClientProperty(UNIFIED_BASE_CAPTURED))) {
                box.putClientProperty(UNIFIED_BASE_BORDER, base);
                // The padding below mutates the TitledBorder's inner border in
                // place on the SAME instance, so capture it pristine (null for a
                // plain titled box) to be able to strip the padding on re-unify.
                box.putClientProperty(UNIFIED_BASE_INNER,
                        base instanceof TitledBorder titled ? titled.getBorder() : null);
                box.putClientProperty(UNIFIED_BASE_CAPTURED, Boolean.TRUE);
            } else {
                Border capturedBase = (Border) box.getClientProperty(UNIFIED_BASE_BORDER);
                if (capturedBase instanceof TitledBorder titled) {
                    // Restore the pristine inner border; the TitledBorder object
                    // is unchanged, only its (previously mutated) inner is reset.
                    titled.setBorder((Border) box.getClientProperty(UNIFIED_BASE_INNER));
                } else {
                    box.setBorder(capturedBase);
                }
            }
            // TitledBorder is mutated in place above, so invalidate the
            // component before measuring its natural size for the new L&F.
            box.revalidate();
        }
        // Remember the row so a runtime appearance / font change re-unifies it
        // (registered WEAKLY — see UNIFIED_ROWS; a strong row array would keep
        // its boxes, the map's keys, alive and leak).
        registerUnifiedRow(boxes);
        // the SINGLE standard height — see standardControlHeight
        int target = standardControlHeight();
        int[] natural = new int[boxes.length];
        for (int i = 0; i < boxes.length; i++) {
            // the padding decision uses the box's CURRENT natural height
            // (hidden children included in neither) — the TARGET must cover
            // the all-children-visible height, so a later-shown child (the
            // search chevrons) can never outgrow the unified height.
            natural[i] = boxes[i].getPreferredSize().height;
            int allVisible = naturalHeightWithAllChildrenVisible(boxes[i]);
            if (allVisible > target) {
                target = allVisible;
            }
        }
        if ((target & 1) != 0) {
            target++;
        }
        for (int i = 0; i < boxes.length; i++) {
            int extra = target - natural[i];
            if (extra <= 0) {
                continue;
            }
            // ALL the padding goes on the BOTTOM: a TitledBorder's own insets
            // computation ignores the inner border's TOP inset (the title owns
            // the top edge) but does count bottom / left / right — measured,
            // not modeled, on the L&F's TitledBorder.
            Border inner = BorderFactory.createEmptyBorder(0, 0, extra, 0);
            Border border = boxes[i].getBorder();
            if (border instanceof TitledBorder titled) {
                titled.setBorder(BorderFactory.createCompoundBorder(titled.getBorder(), inner));
            } else {
                boxes[i].setBorder(BorderFactory.createCompoundBorder(border, inner));
            }
        }
        // The titled border is updated in place, so setBorder() cannot
        // invalidate the box's cached layout. Invalidate the changed
        // components themselves so their nearest Swing validate root lays
        // them out with the newly measured preferred height.
        for (JComponent box : boxes) {
            box.revalidate();
            box.repaint();
        }
    }

    /**
     * The box's natural preferred height with EVERY child visible — the
     * height a child that starts hidden (the search match counter and
     * chevrons) would demand once shown. The original visibilities are
     * restored.
     */
    private static int naturalHeightWithAllChildrenVisible(JComponent box) {
        if (!(box instanceof java.awt.Container container)) {
            return box.getPreferredSize().height;
        }
        List<java.awt.Component> hidden = new ArrayList<>();
        for (java.awt.Component child : container.getComponents()) {
            if (!child.isVisible()) {
                hidden.add(child);
            }
        }
        try {
            for (java.awt.Component child : hidden) {
                child.setVisible(true);
            }
            return box.getPreferredSize().height;
        } finally {
            for (java.awt.Component child : hidden) {
                child.setVisible(false);
            }
        }
    }

    /**
     * Registers the single appearance listener that re-unifies every previously
     * unified row after a runtime theme / font change. Registered lazily on the
     * first {@link #unifyTitledBoxHeights} call (so a process that never uses the
     * boxes stays listener-free) and never removed (it is stateless and cheap).
     */
    private static void ensureAppearanceReapplyRegistered() {
        if (appearanceReapplyRegistered) {
            return;
        }
        synchronized (ConfigurationUtils.class) {
            if (!appearanceReapplyRegistered) {
                AppearanceModule.registerAppearanceListener(ConfigurationUtils::reapplyUnifiedRows);
                appearanceReapplyRegistered = true;
            }
        }
    }

    /**
     * Registers a just-unified row in {@link #UNIFIED_ROWS} so the appearance
     * listener re-unifies it on the next runtime theme / font change. The row's
     * boxes are stored as {@link WeakReference}s shared by every box of the row
     * (see {@link #UNIFIED_ROWS} for why a strong row array would leak). A row
     * already registered for all of its boxes is left untouched.
     */
    private static void registerUnifiedRow(JComponent... boxes) {
        for (JComponent box : boxes) {
            if (UNIFIED_ROWS.get(box) == null) {
                List<WeakReference<JComponent>> row = new ArrayList<>(boxes.length);
                for (JComponent b : boxes) {
                    row.add(new WeakReference<>(b));
                }
                for (JComponent b : boxes) {
                    UNIFIED_ROWS.put(b, row);
                }
                return;
            }
        }
    }

    /**
     * Re-runs {@link #unifyTitledBoxHeights} for every previously unified row
     * with the CURRENT (possibly new) metrics — the box-level counterpart of the
     * dropdown re-styling after an appearance change, so the "Show values" /
     * "Search" boxes of every search row stay even after a profile switch without
     * a panel rebuild. Runs on the EDT (hops to it otherwise).
     * <p>
     * The re-unify mutates each box's preferred height (its unification padding).
     * Since {@link TitledBorder#setBorder(Border)} changes the existing border in
     * place, each box is explicitly revalidated after its new padding is applied.
     * {@link AppearanceModule#updateAllUIs()} then performs its normal global
     * revalidation after all appearance listeners have run, so the new preferred
     * heights are used in that same appearance update.
     * <p>
     * Package-private so the unification tests can drive a re-unify without a
     * live appearance module.
     */
    static void reapplyUnifiedRows() {
        Runnable task = () -> {
            List<List<WeakReference<JComponent>>> rows;
            synchronized (UNIFIED_ROWS) {
                rows = new ArrayList<>(UNIFIED_ROWS.values());
            }
            Set<List<WeakReference<JComponent>>> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
            for (List<WeakReference<JComponent>> row : rows) {
                if (!distinct.add(row)) {
                    continue;
                }
                // Dereference the row's weakly-held boxes; a null entry is a box
                // whose panel has been disposed (its reference was collected).
                JComponent[] live = new JComponent[row.size()];
                int count = 0;
                boolean complete = true;
                for (WeakReference<JComponent> ref : row) {
                    JComponent box = ref.get();
                    if (box == null) {
                        complete = false;
                    } else {
                        live[count++] = box;
                    }
                }
                // A row whose boxes are (partly) collected is non-complete — it
                // no longer describes a live search row, so it is skipped and its
                // remaining weak entries are purged by the map.
                if (!complete || count == 0) {
                    continue;
                }
                unifyTitledBoxHeights(live);
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeLater(task);
        }
    }

    /**
     * The x of {@code child} relative to {@code root} (walking the parent
     * chain) — for a component laid out inside {@code root}.
     */
    private static int xRelativeTo(JComponent root, JComponent child) {
        int x = 0;
        for (JComponent k = child; k != null && k != root; k = k.getParent() instanceof JComponent p ? p : null) {
            x += k.getBounds().x;
        }
        return x;
    }

    /** Finds the text field used by a combo editor, including wrapped editors. */
    public static JTextField findEditorTextField(Component c) {
        if (c instanceof JTextField tf) {
            return tf;
        }
        if (c instanceof Container cont) {
            for (Component child : cont.getComponents()) {
                JTextField textField = findEditorTextField(child);
                if (textField != null) {
                    return textField;
                }
            }
        }
        return null;
    }

    /**
     * Styles a read-only JDBC URL preview as a readable "code chip": monospaced text on
     * a subtle contrasting background with a 1px border and padding. The background is
     * derived from the current L&F text background so it works in both light and dark
     * themes.
     *
     * @param field The preview text field to style.
     */
    public static void styleJdbcPreview(JTextField field) {
        field.setEditable(false);
        field.setOpaque(true);
        Color base = UIManager.getColor("TextField.background");
        if (base == null)
            base = Color.WHITE;
        double luminance = 0.299 * base.getRed() + 0.587 * base.getGreen() + 0.114 * base.getBlue();
        Color adjust = luminance > 128 ? Color.BLACK : Color.WHITE;
        int mix = 12;
        field.setBackground(new Color(
                (base.getRed() * (255 - mix) + adjust.getRed() * mix) / 255,
                (base.getGreen() * (255 - mix) + adjust.getGreen() * mix) / 255,
                (base.getBlue() * (255 - mix) + adjust.getBlue() * mix) / 255));
        field.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(GuiColors.getSeparator(), 1),
                new EmptyBorder(4, 8, 4, 8)));
        field.setFont(new Font(Font.MONOSPACED, Font.PLAIN, Math.max(11, field.getFont().getSize())));
    }

    /**
     * Calculates and sets a fixed height for a component based on font metrics and
     * standard icon sizes to ensure consistent UI layout across different systems.
     * <p>
     * One-line controls are the exception: they size themselves from the LIVE
     * metrics — a plain combo's natural height IS {@link #standardControlHeight()}
     * (the very metric a plain combo measures), an editable one is padded to that
     * same value by {@link #styleComboEditor} and a text input by
     * {@link #styleInputComponent}. Pinning them would freeze the control at the
     * font size it was built with (a later font growth would clip its text
     * instead of growing the control), so for those only stale pins are cleared.
     * <p>
     * Containers are the second exception: a panel input (the db.URL section's
     * wrapper) keeps its NATURAL multi-line height — pinning it to a one-line
     * height squashes its whole content (the section's fields disappear).
     *
     * @param comp The component whose size should be fixed.
     */
    public static void fixComponentSize(JComponent comp) {
        comp.setPreferredSize(null);
        comp.setMinimumSize(null);
        comp.setMaximumSize(null);

        if (comp instanceof JPanel
                || comp instanceof JComboBox
                || comp instanceof JTextField || comp instanceof JPasswordField) {
            return;
        }

        // Buttons / checkboxes: the font-metric pin (unchanged).
        Font font = comp.getFont() != null ? comp.getFont() : UIManager.getFont("Label.font");
        FontMetrics fm = comp.getFontMetrics(font);
        int fontHeight = fm.getHeight();

        // Ensure height is at least enough for the help icons used in the rows (usually
        // 16-18px)
        int iconHeight = Math.round(GuiConstants.getHelpIconSize());
        int targetHeight = Math.max(fontHeight + 10, iconHeight + 6);

        Dimension currentPref = comp.getPreferredSize();
        Dimension size = new Dimension(currentPref.width + 4, targetHeight);
        comp.setPreferredSize(size);
        comp.setMinimumSize(size);
        comp.setMaximumSize(new Dimension(Short.MAX_VALUE, targetHeight));
    }

    /**
     * Creates a custom {@link ListCellRenderer} for profile selection combo boxes.
     * Highlights the running and active profiles using bold fonts and
     * status-specific colors.
     *
     * @param runningProfileSupplier Supplier for the name of the currently running
     *                               profile.
     * @param activeProfileSupplier  Supplier for the name of the currently active
     *                               (applied) profile.
     * @return A custom cell renderer.
     */
    public static ListCellRenderer<Object> createProfileComboBoxRenderer(Supplier<String> runningProfileSupplier,
            Supplier<String> activeProfileSupplier) {
        return createProfileComboBoxRenderer(runningProfileSupplier, activeProfileSupplier, null);
    }

    /**
     * The profile combo renderer with the unsaved-changes marker: in addition to
     * the running / active highlighting, a profile whose name is in the supplied
     * unsaved set is displayed with a trailing {@code " *"} — the node / logging
     * panel convention for profiles that carry unsaved (editor) changes. The
     * running / active status colors are applied even while the item is selected
     * (hovered in the open dropdown) — only the background follows the selection
     * state, so the user always sees which profile is running / loaded.
     *
     * @param runningProfileSupplier   Supplier for the name of the currently running
     *                                 profile.
     * @param activeProfileSupplier    Supplier for the name of the currently active
     *                                 (applied) profile.
     * @param unsavedProfilesSupplier  Supplier for the set of profile names that
     *                                 currently carry unsaved changes (may be null
     *                                 for the plain running / active highlighting).
     * @return A custom cell renderer.
     */
    public static ListCellRenderer<Object> createProfileComboBoxRenderer(Supplier<String> runningProfileSupplier,
            Supplier<String> activeProfileSupplier, Supplier<Set<String>> unsavedProfilesSupplier) {
        return createProfileComboBoxRenderer(runningProfileSupplier, activeProfileSupplier, unsavedProfilesSupplier,
                null);
    }

    /**
     * The profile combo renderer with the unsaved-changes marker AND the
     * initialized (launch) profile cue: the profile the application started
     * with is displayed BOLD — the appearance / logging / node profile menus'
     * consistent cue.
     *
     * @param runningProfileSupplier  Supplier for the name of the currently running
     *                                profile.
     * @param activeProfileSupplier   Supplier for the name of the currently active
     *                                (applied) profile.
     * @param unsavedProfilesSupplier Supplier for the set of profile names that
     *                                 currently carry unsaved changes (may be null
     *                                 for the plain running / active highlighting).
     * @param initProfileSupplier     Supplier for the initialized (launch) profile
     *                                name (may be null for no launch cue).
     * @return A custom cell renderer.
     */
    public static ListCellRenderer<Object> createProfileComboBoxRenderer(Supplier<String> runningProfileSupplier,
            Supplier<String> activeProfileSupplier, Supplier<Set<String>> unsavedProfilesSupplier,
            Supplier<String> initProfileSupplier) {
        return createProfileComboBoxRenderer(runningProfileSupplier, activeProfileSupplier,
                unsavedProfilesSupplier, initProfileSupplier, null);
    }

    /**
     * Creates a profile renderer that identifies the combo's selected value
     * independently of the highlighted popup row.
     */
    public static ListCellRenderer<Object> createProfileComboBoxRenderer(Supplier<String> runningProfileSupplier,
            Supplier<String> activeProfileSupplier, Supplier<Set<String>> unsavedProfilesSupplier,
            Supplier<String> initProfileSupplier, JComboBox<?> combo) {
        return new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean isSelected, boolean cellHasFocus) {
                Component c = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                String valStr = (value != null) ? value.toString().trim() : "";
                if (!valStr.isEmpty()) {
                    String running = runningProfileSupplier.get();
                    String active = activeProfileSupplier.get();
                    boolean isRunning = valStr.equals(running);
                    boolean isActive = valStr.equals(active);
                    // The initialized (launch) profile carries the BOLD cue —
                    // the appearance / logging / node profile menus' consistent
                    // rule (the running / active status colors stay as before).
                    boolean isInit = initProfileSupplier != null && valStr.equals(initProfileSupplier.get());

                    if (isRunning || isActive || isInit) {
                        c.setFont(c.getFont().deriveFont(Font.BOLD));
                    }
                    Color base = isSelected ? c.getForeground() : GuiColors.getUnsaved();
                    if (isRunning) {
                        c.setForeground(GuiColors.getApplied());
                    } else if (combo != null) {
                        c.setForeground(selectedComboColor(combo, value, base, false));
                    } else {
                        c.setForeground(SHOW_SELECTED_COMBO_COLOR && isActive ? GuiColors.getSelected() : base);
                    }
                    // A profile with unsaved (editor) changes carries the trailing
                    // star — the node / logging panel convention.
                    if (unsavedProfilesSupplier != null && c instanceof JLabel label
                            && unsavedProfilesSupplier.get().contains(valStr)) {
                        label.setText(valStr + " *");
                    }
                }
                return c;
            }
        };
    }

    /**
     * Saves a set of properties to a file while attempting to preserve the existing
     * formatting and comments found in the original file.
     *
     * @param file        The path to the properties file.
     * @param props       The properties to save.
     * @param managedKeys A set of keys that are managed by the application. Keys
     *                    not in this
     *                    set found in the file will be preserved if not present in
     *                    the props.
     * @throws IOException If an I/O error occurs.
     */
    public static void savePropertiesPreservingFormat(Path file, Properties props, Set<String> managedKeys)
            throws IOException {
        List<String> lines = Files.exists(file) ? Files.readAllLines(file) : new ArrayList<>();
        List<String> newLines = new ArrayList<>();
        Set<String> processedKeys = new HashSet<>();

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                newLines.add(line);
                continue;
            }

            int sepIdx = -1;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '\\') {
                    i++;
                    continue;
                }
                if (c == '=' || c == ':' || Character.isWhitespace(c)) {
                    sepIdx = i;
                    break;
                }
            }

            if (sepIdx != -1) {
                String key = line.substring(0, sepIdx).trim();
                if (props.containsKey(key)) {
                    String val = props.getProperty(key);
                    newLines.add(key + "=" + escapePropertyValueForStorage(val));
                    processedKeys.add(key);
                } else {
                    if (managedKeys == null || !managedKeys.contains(key)) {
                        newLines.add(line);
                    }
                }
            } else {
                newLines.add(line);
            }
        }

        for (String key : props.stringPropertyNames()) {
            if (!processedKeys.contains(key)) {
                newLines.add(key + "=" + escapePropertyValueForStorage(props.getProperty(key)));
            }
        }
        Files.write(file, newLines);
    }

    private static String escapePropertyValueForStorage(String value) {
        String escaped = escapePropertyValue(value);
        if (value == null || value.isEmpty()) {
            return escaped;
        }
        int leadingSpaces = 0;
        while (leadingSpaces < value.length() && value.charAt(leadingSpaces) == ' ') {
            leadingSpaces++;
        }
        int trailingSpaces = 0;
        while (trailingSpaces < value.length()
                && value.charAt(value.length() - trailingSpaces - 1) == ' ') {
            trailingSpaces++;
        }
        StringBuilder result = new StringBuilder(escaped.length() + leadingSpaces + trailingSpaces);
        for (int i = 0; i < escaped.length(); i++) {
            if (i < leadingSpaces || i >= escaped.length() - trailingSpaces) {
                result.append("\\ ");
            } else {
                result.append(escaped.charAt(i));
            }
        }
        return result.toString();
    }

    /**
     * Escapes special characters (tab, newline, etc.) in a string for safe storage
     * in a properties file.
     *
     * @param value The value to escape.
     * @return The escaped string.
     */
    public static String escapePropertyValue(String value) {
        if (value == null)
            return "";
        StringBuilder escaped = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            switch (current) {
                case '\\' -> escaped.append("\\\\");
                case '\t' -> escaped.append("\\t");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\f' -> escaped.append("\\f");
                default -> {
                    if (Character.isISOControl(current)) {
                        escaped.append(String.format(java.util.Locale.ROOT, "\\u%04X", (int) current));
                    } else {
                        escaped.append(current);
                    }
                }
            }
        }
        return escaped.toString();
    }

    /**
     * Makes control characters and literal backslashes visible in an editable
     * property value using Java-properties escapes.
     */
    public static String propertyValueForEditing(String value) {
        return escapePropertyValue(value);
    }

    public static String debugTraceSeparatorForEditing(String value) {
        return escapePropertyValue(value).replace(" ", "\\u0020");
    }

    public static String encodeWhitespaceForEditing(String value) {
        if (value == null || value.isEmpty()) {
            return value == null ? "" : value;
        }
        StringBuilder encoded = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            switch (current) {
                case ' ' -> encoded.append("\\u0020");
                case '\t' -> encoded.append("\\t");
                case '\n' -> encoded.append("\\n");
                case '\r' -> encoded.append("\\r");
                case '\f' -> encoded.append("\\f");
                default -> {
                    if (Character.isISOControl(current)) {
                        encoded.append(String.format(java.util.Locale.ROOT, "\\u%04X", (int) current));
                    } else {
                        encoded.append(current);
                    }
                }
            }
        }
        return encoded.toString();
    }

    /**
     * Decodes Java-properties escapes entered in an editable property value.
     */
    public static String propertyValueFromEditing(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder decoded = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current != '\\' || i + 1 >= value.length()) {
                decoded.append(current);
                continue;
            }
            char escaped = value.charAt(++i);
            switch (escaped) {
                case 't' -> decoded.append('\t');
                case 'n' -> decoded.append('\n');
                case 'r' -> decoded.append('\r');
                case 'f' -> decoded.append('\f');
                case '\\' -> decoded.append('\\');
                case 'u' -> {
                    if (i + 4 < value.length()) {
                        String hex = value.substring(i + 1, i + 5);
                        try {
                            decoded.append((char) Integer.parseInt(hex, 16));
                            i += 4;
                        } catch (NumberFormatException e) {
                            decoded.append('\\').append(escaped);
                        }
                    } else {
                        decoded.append('\\').append(escaped);
                    }
                }
                default -> decoded.append('\\').append(escaped);
            }
        }
        return decoded.toString();
    }

    /**
     * Ensures that a configuration file exists. Creates parent directories and an
     * empty file if it's missing.
     *
     * @param file The path to the file.
     */
    public static void ensureConfigFileExists(Path file) {
        if (!Files.exists(file)) {
            try {
                Files.createDirectories(file.getParent());
                Files.createFile(file);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    /**
     * Converts a {@link Color} object to a hexadecimal color string (e.g.,
     * "#ff0000").
     *
     * @param color The color to convert.
     * @return The hex string representation.
     */
    public static String toHex(Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }

    /**
     * Resolves the absolute path to a profile file within a specific configuration
     * structure.
     *
     * @param confFolder The base configuration folder.
     * @param subFolder  The sub-folder (e.g., "node", "logging" — use {@link ModuleIds} constants).
     * @param fileName   The name of the file.
     * @return The resolved {@link Path}.
     * @deprecated Use resolveNodeProfilePath() or resolveLoggingProfilePath() for unified path resolution.
     */
    @Deprecated
    public static Path resolveProfilePath(String confFolder, String subFolder, String fileName) {
        return PathUtils.resolvePath(confFolder).resolve(subFolder).resolve(fileName);
    }

    /**
     * Resolves a node profile file using the unified PropertiesProfileLoader.
     * Path schema: ../conf/node/profiles/{profileName}.properties
     *
     * @param profileName Profile name without extension
     * @return The resolved Path to the profile file
     */
    public static Path resolveNodeProfilePath(String profileName) {
        return PropertiesProfileLoader.resolveProfileFile(
                ConfigPaths.RUNTIME_CONF_ROOT, ModuleIds.NODE, ModuleIds.CATEGORY_PROFILES, profileName);
    }

    /**
     * Resolves a logging profile file using the unified PropertiesProfileLoader.
     * Path schema: ../conf/node/logging/{profileName}.properties
     *
     * @param profileName Profile name without extension
     * @return The resolved Path to the logging profile file
     */
    public static Path resolveLoggingProfilePath(String profileName) {
        return PropertiesProfileLoader.resolveProfileFile(
                ConfigPaths.RUNTIME_CONF_ROOT, ModuleIds.NODE, ModuleIds.CATEGORY_LOGGING, profileName);
    }

    /**
     * Returns the path to the node profiles directory.
     * Path schema: ../conf/node/profiles/
     */
    public static Path getNodeProfilesDir() {
        return PropertiesProfileLoader.resolveProfileDir(
                ConfigPaths.RUNTIME_CONF_ROOT, ModuleIds.NODE, ModuleIds.CATEGORY_PROFILES);
    }

    /**
     * Returns the path to the node logging directory.
     * Path schema: ../conf/node/logging/
     */
    public static Path getNodeLoggingDir() {
        return PropertiesProfileLoader.resolveProfileDir(
                ConfigPaths.RUNTIME_CONF_ROOT, ModuleIds.NODE, ModuleIds.CATEGORY_LOGGING);
    }

    /**
     * Loads the name of the applied profile from a metadata JSON file.
     *
     * @param profileJson Path to the profile.json metadata file.
     * @return The name of the applied profile, or null if not found.
     */
    public static String loadAppliedProfile(Path profileJson) {
        if (Files.exists(profileJson)) {
            try (BufferedReader reader = Files.newBufferedReader(profileJson, StandardCharsets.UTF_8)) {
                JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                if (json.has("appliedProfile")) {
                    return json.get("appliedProfile").getAsString();
                }
            } catch (Exception e) {
                // Ignore parse errors
            }
        }
        return null;
    }

    /**
     * Updates the metadata JSON file with the name of the currently applied
     * profile.
     *
     * @param profileJson Path to the profile.json metadata file.
     * @param profileName The name of the profile being applied.
     */
    public static void updateAppliedProfile(Path profileJson, String profileName) {
        try {
            JsonObject metadata;
            if (Files.exists(profileJson)) {
                try (BufferedReader reader = Files.newBufferedReader(profileJson, StandardCharsets.UTF_8)) {
                    metadata = JsonParser.parseReader(reader).getAsJsonObject();
                } catch (Exception e) {
                    metadata = new JsonObject();
                }
            } else {
                metadata = new JsonObject();
            }

            metadata.addProperty("appliedProfile", profileName);
            if (Files.notExists(profileJson.getParent())) {
                Files.createDirectories(profileJson.getParent());
            }
            try (BufferedWriter writer = Files.newBufferedWriter(profileJson, StandardCharsets.UTF_8)) {
                new GsonBuilder().setPrettyPrinting().create().toJson(metadata, writer);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Renames a profile file. Checks if the destination file already exists before
     * moving.
     *
     * @param parent  The parent component for showing error dialogs.
     * @param oldFile Path to the existing profile file.
     * @param newFile Path to the new profile destination.
     * @param oldName Original profile name.
     * @param newName New profile name.
     * @return true if the rename was successful.
     * @throws IOException If a file movement error occurs.
     */
    public static boolean confirmAndRenameProfile(Component parent, Path oldFile, Path newFile, String oldName,
            String newName) throws IOException {
        if (Files.exists(newFile)) {
            JOptionPane.showMessageDialog(parent, "A profile with the name '" + newName + "' already exists.", "Error",
                    JOptionPane.ERROR_MESSAGE);
            return false;
        }
        if (Files.exists(oldFile)) {
            Files.move(oldFile, newFile);
            return true;
        }
        return false;
    }

    /**
     * Configures a set of profile-management toolbar buttons as icon-only,
     * flat buttons in the node profile toolbar's icon-button pattern
     * (see {@code NodeToolbar#createIconButton}): a FontAwesome glyph at the
     * application's toolbar icon size that grows on hover
     * ({@link HoverScaleIcon}) without any layout shift, on a transparent,
     * unfilled button. The tooltip is the single source of information about
     * each action (set by the callers).
     *
     * @param newBtn             Button for creating a new profile.
     * @param saveBtn            Button for saving the current profile.
     * @param applyBtn           Button for applying the profile.
     * @param renameBtn          Button for renaming the profile.
     * @param deleteBtn          Button for deleting the profile.
     * @param reloadBtn          Button for reloading from disk.
     * @param refreshBtn         Button for refreshing the profile list.
     * @param resetToDefaultsBtn Button for resetting to application defaults.
     * @param copyBtn            Button for copying another profile's data.
     * @param saveAsBtn          Button for saving the editor state to a new profile.
     */
    public static void configureProfileToolbar(
            JButton newBtn, JButton saveBtn, JButton applyBtn,
            JButton renameBtn, JButton deleteBtn, JButton reloadBtn, JButton refreshBtn,
            JButton resetToDefaultsBtn, JButton copyBtn, JButton saveAsBtn) {
        float iconSize = GuiConstants.getToolBarIconSize();

        // Every action — including the "+" (New Profile) — is the same kind of
        // profile-toolbar button: a glyph at the toolbar icon size that grows on
        // hover by the shared {@link HoverScaleIcon#DEFAULT_SCALE}. The "+" renders
        // into the same non-square font-metric box as its FontAwesome siblings, so
        // the row's margins stay uniform and it grows in step with them.
        styleProfileActionButton(newBtn, ProfileActionIcon.NEW_PROFILE, iconSize);
        styleProfileActionButton(saveBtn, ProfileActionIcon.SAVE_PROFILE, iconSize);
        styleProfileActionButton(applyBtn, ProfileActionIcon.APPLY_PROFILE, iconSize);
        styleProfileActionButton(renameBtn, ProfileActionIcon.RENAME_PROFILE, iconSize);
        // delete stands out in the palette's contrast red (a destructive action)
        styleProfileActionButton(deleteBtn, ProfileActionIcon.DELETE_PROFILE, iconSize);
        styleProfileActionButton(reloadBtn, ProfileActionIcon.RELOAD_PROFILE, iconSize);
        styleProfileActionButton(refreshBtn, ProfileActionIcon.REFRESH_PROFILES, iconSize);
        styleProfileActionButton(resetToDefaultsBtn, ProfileActionIcon.RESET_PROFILE_TO_DEFAULTS, iconSize);
        styleProfileActionButton(copyBtn, ProfileActionIcon.COPY_PROFILE, iconSize);
        styleProfileActionButton(saveAsBtn, ProfileActionIcon.SAVE_AS_PROFILE, iconSize);
    }

    /**
     * Styles the New Profile action with the shared thin plus glyph
     * ({@link ProfileActionIcon#NEW_PROFILE}) and the standard profile-toolbar button
     * treatment — the same size and hover growth as the other profile actions, so
     * the "+" lines up and grows exactly like its siblings.
     */
    public static void styleNewProfileButton(JButton button) {
        styleProfileActionButton(button, ProfileActionIcon.NEW_PROFILE, GuiConstants.getToolBarIconSize());
    }

    /**
     * Styles a profile action with its semantic catalog icon and standard
     * profile-toolbar button treatment.
     */
    public static void styleProfileIconButton(JButton button, ProfileActionIcon icon, float iconSize) {
        styleProfileActionButton(button, icon, iconSize);
    }

    private static void styleProfileActionButton(JButton button, ProfileActionIcon icon, float iconSize) {
        if (button == null) {
            return;
        }
        icon.install(button, iconSize);
        styleProfileButtonSurface(button);
    }

    /**
     * Styles one profile-toolbar button in the node profile toolbar's flat
     * icon-button pattern (a glyph at the toolbar icon size, hover-grow,
     * no fill, a slim uniform border). This is the SINGLE method that defines
     * every profile toolbar button's look — the icon, the border, the fill AND
     * the cursor ({@link #PROFILE_TOOLBAR_CURSOR}: the standard arrow, never a
     * hand/pointer) — so the profile-action rows of all panels (node
     * configuration, the module logging profile panels, appearance, ...) keep
     * one identical appearance. A {@code null} button is skipped — the callers
     * pass only the buttons they own.
     */
    public static void styleProfileIconButton(JButton button, FontAwesome iconCode, Color color, float iconSize) {
        if (button == null) {
            return;
        }
        // P8 (delete-repro fix): route the profile-toolbar glyphs through the shared
        // IconFontCache — jiconfont re-inflates the ~165 KB FontAwesome TTF on every
        // buildIcon call, and this method styles EVERY profile-toolbar button across
        // all panels, so uncached builds thrash the IconFontSwing class lock.
        HoverScaleIcon.install(button,
                IconFontCache.buildIcon(iconCode, iconSize, color),
                IconFontCache.buildIcon(iconCode, iconSize * HoverScaleIcon.DEFAULT_SCALE, color));
        styleProfileButtonSurface(button);
    }

    private static void styleProfileButtonSurface(JButton button) {
        button.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        button.setMargin(profileToolbarButtonMargin());
        button.setOpaque(false);
        button.setContentAreaFilled(false);
        button.setCursor(PROFILE_TOOLBAR_CURSOR);
    }

    /**
     * The custom-glyph variant of {@link #styleProfileIconButton(JButton, FontAwesome, Color, float)}:
     * the same flat profile-toolbar icon-button styling (hover-grow pair, slim uniform
     * border, unfilled surface, standard arrow cursor) around a caller-provided
     * {@link Icon} glyph instead of a FontAwesome code — e.g. the app's thin hand-drawn
     * plus ({@link PlusGlyphIcon}), which is not a FontAwesome glyph.
     *
     * @param button      the button to style (a {@code null} button is skipped)
     * @param normalGlyph the glyph used in the normal (non-hover) state
     * @param hoverGlyph  the glyph used in the rollover (hover) state (typically the
     *                    same glyph rendered at {@link HoverScaleIcon#DEFAULT_SCALE})
     */
    public static void styleProfileIconButton(JButton button, Icon normalGlyph, Icon hoverGlyph) {
        if (button == null) {
            return;
        }
        HoverScaleIcon.install(button, normalGlyph, hoverGlyph);
        styleProfileButtonSurface(button);
    }

    /**
     * The margin of EVERY profile-toolbar button: the standard L&F button
     * margin (FlatLaf's {@code Button.margin = 2,14,2,14}) — the same value a
     * plain {@link JButton} receives from its UI delegate. Pinned HERE, the
     * single source of truth, so buttons that override their own margin (the
     * appearance toolbar's {@link HelpButton} zeroes it in its constructor)
     * still end up with exactly the same geometry as a plain JButton in the
     * other toolbars — the ? glyph then sits at the same distance from the
     * profile selector in every profile row.
     */
    private static Insets profileToolbarButtonMargin() {
        Insets margin = UIManager.getInsets("Button.margin");
        return margin != null ? margin : new Insets(2, 14, 2, 14);
    }

    /**
     * Uniform gap between the profile-action toolbar buttons — the SAME
     * spacing the node profile toolbar (Start/Stop/Restart/...) uses, so the
     * profile-action rows of every panel (node configuration, the module
     * logging profile panels, ...) line up visually.
     */
    public static final int PROFILE_TOOLBAR_GAP = 5;

    /**
     * The standard top/left/bottom/right insets of a profile-action toolbar
     * row wrapped in its responsive scroll pane (the shared
     * {@link GuiConstants#TOOLBAR_INSETS}: top=5, left=10, bottom=2, right=5).
     * Every profile-action toolbar in the app (node configuration, module
     * logging profiles) must wrap its button row with these insets so the
     * rows have identical margins.
     */
    public static final Insets PROFILE_TOOLBAR_INSETS = GuiConstants.TOOLBAR_INSETS;

    /**
     * The cursor EVERY profile-action toolbar button uses: the STANDARD arrow
     * (never the hand/pointer). Defined ONCE here so the profile-action rows
     * of every panel (node configuration, the module logging profile panels,
     * appearance, ...) share one identical cursor — the "manage it in a single
     * place" anchor for the row's look, applied by
     * {@link #styleProfileIconButton}.
     */
    public static final Cursor PROFILE_TOOLBAR_CURSOR = Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR);

    /**
     * Maximum width (pixels) of the profile-action toolbar tooltips — the
     * mouse-over helper boxes of the New / Save / Apply / ... icon buttons in
     * the node configuration, logging, module logging and appearance rows. A
     * single, central value that is a <em>maximum</em>, not a fixed size: a
     * tooltip sizes itself to its text and is only capped (and wrapped onto
     * several lines) once the text would be wider than this maximum.
     */
    public static final int PROFILE_TOOLTIP_MAX_WIDTH = 360;

    /**
     * Builds the HTML tooltip shared by every button in the profile-action
     * toolbars (node configuration, logging, module logging and appearance).
     * The box sizes itself to the text: if the text's natural (widest line)
     * width fits within {@link #PROFILE_TOOLTIP_MAX_WIDTH} it is rendered at
     * that natural width, with no dead padding; if it would exceed the maximum
     * the body is pinned to the maximum so the long text wraps onto several
     * lines instead of stretching the box across the screen.
     *
     * @param text the tooltip body (plain text; use {@code <br>} for hard line breaks)
     * @return the ready-to-set HTML tooltip string, or {@code null} for a {@code null} body
     */
    public static String profileTooltip(String text) {
        if (text == null) {
            return null;
        }
        if (naturalTooltipWidth(text) <= PROFILE_TOOLTIP_MAX_WIDTH) {
            return "<html>" + text + "</html>";
        }
        return "<html><body width='" + PROFILE_TOOLTIP_MAX_WIDTH + "'>" + text + "</body></html>";
    }

    /**
     * The natural (unwrapped) preferred width of an HTML tooltip body, in the
     * default UI font: the width the widest {@code <br>} line would need to be
     * laid out on a single line. {@link #profileTooltip(String)} uses it to
     * decide whether the box renders at the text's natural width or is pinned
     * to {@link #PROFILE_TOOLTIP_MAX_WIDTH} (and wrapped).
     *
     * <p>Measured with a throwaway {@link JLabel} that shares the tooltip's HTML
     * rendering; it is created at button-construction time (a one-shot cost per
     * tooltip, not a per-frame one) and carries no border, so the width is the
     * pure HTML content width.
     */
    private static int naturalTooltipWidth(String text) {
        JLabel probe = new JLabel("<html>" + text + "</html>");
        probe.setBorder(BorderFactory.createEmptyBorder());
        return probe.getPreferredSize().width;
    }

    /**
     * Creates the profile-action toolbar ROW: a left-aligned button strip with
     * zero internal insets and the uniform {@link #PROFILE_TOOLBAR_GAP}
     * between buttons (the node/profile/configuration pattern).
     *
     * @return the row panel; add the icon buttons (styled with
     *         {@link #styleProfileIconButton}) to it in display order
     */
    public static JPanel createProfileToolbarRow() {
        net.miginfocom.swing.MigLayout layout =
                new net.miginfocom.swing.MigLayout("insets 0, gap " + PROFILE_TOOLBAR_GAP);
        JPanel row = new JPanel(layout);
        row.setBorder(BorderFactory.createEmptyBorder());
        return row;
    }

    /**
     * Wraps a profile-action toolbar row in the STANDARD responsive scroll
     * wrapper: the shared {@link #PROFILE_TOOLBAR_INSETS} margins, a
     * horizontal scrollbar only when the row outgrows the window, no vertical
     * scrollbar, and a fully transparent (borderless, non-opaque) pane — the
     * exact wrapper the node configuration panel and the module logging
     * profile panels use, so the toolbar rows have identical geometry
     * (button sizes, gaps and top/bottom/side margins) everywhere.
     *
     * @param row the toolbar row (see {@link #createProfileToolbarRow()})
     * @return the ready-to-add scroll pane
     */
    public static JScrollPane wrapProfileToolbarRow(JPanel row) {
        ResponsiveToolbarScrollPane scroll = new ResponsiveToolbarScrollPane(row, PROFILE_TOOLBAR_INSETS);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        return scroll;
    }

    /**
     * Creates a {@link JPanel} containing a visual legend for the configuration
     * status colors.
     *
     * @param parent The parent component used for help dialog positioning.
     * @return A panel showing color boxes and descriptions.
     */
    public static JPanel createLegendPanel(Component parent) {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 15, 0));
        panel.setBorder(new EmptyBorder(0, 0, 5, 0));

        panel.add(createLegendItem(GuiColors.getUnsaved(), "Unsaved values"));
        panel.add(createLegendItem(GuiColors.getSaved(), "Saved values"));
        panel.add(createLegendItem(GuiColors.getApplied(), "Applied values"));

        JButton helpBtn = new HelpButton();
        helpBtn.setToolTipText("Show values information");
        helpBtn.addActionListener(e -> showColorLegendHelp(parent));
        panel.add(helpBtn);

        return panel;
    }

    /**
     * Helper to create an individual legend item consisting of a color box and
     * label.
     *
     * @param color The status color.
     * @param text  The description of what the color signifies.
     * @return A configured {@link JPanel}.
     */
    private static JPanel createLegendItem(Color color, String text) {
        JPanel item = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        JLabel colorBox = new JLabel("\u25A0");
        colorBox.setForeground(color);
        item.add(colorBox);
        item.add(new JLabel(text));
        return item;
    }

    /**
     * Shows a detailed information dialog explaining the color-coding scheme used
     * in
     * configuration panels.
     *
     * @param parent The component used as the dialog's owner.
     */
    public static void showColorLegendHelp(Component parent) {
        HelpDialog.showValues(parent,
                "Choose which value states to show. The colors compare the current value with the saved profile "
                        + "and the configuration currently used by the node.",
                java.util.List.of(
                        new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                "Modified in the editor and not yet saved. The row label has a trailing <b>*</b>."),
                        new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                "Saved in the selected profile, but differs from the configuration currently in use."),
                        new HelpDialog.LegendItem(GuiColors.getApplied(), "Applied",
                                "Matches the configuration currently in use. Most changes take effect after restart.")));
    }

    /**
     * Updates the foreground color of a profile selection combo box. The running
     * profile takes priority over the optional selected-value color.
     *
     * @param combo   The combo box to update.
     * @param running The name of the running profile.
     * @param active  The name of the active editor profile.
     */
    public static void updateProfileComboBoxColor(JComboBox<String> combo, String running, String active) {
        String selected = (String) combo.getSelectedItem();
        if (selected != null && selected.trim().equals(running)) {
            combo.setForeground(GuiColors.getApplied());
        } else {
            combo.setForeground(selectedComboColor(combo, selected, UIManager.getColor("ComboBox.foreground"), false));
        }
    }

    /**
     * Resolves the path to the profile metadata JSON file for a specific
     * configuration category.
     *
     * @param confFolder Base configuration folder.
     * @param subFolder  Configuration sub-folder (e.g., "node").
     * @return The path to profile.json.
     */
    public static Path getProfileMetadataPath(String confFolder, String subFolder) {
        return PathUtils.resolvePath(confFolder).resolve(subFolder).resolve("profile.json");
    }

    /**
     * Scans a directory for properties-based configuration profiles.
     *
     * @param folder          The directory to scan.
     * @param excludeFileName A filename to exclude (usually the base default file).
     * @return A list of profile names found (filename minus extension).
     */
    public static List<String> fetchProfileNames(Path folder, String excludeFileName) {
        if (Files.notExists(folder))
            return new ArrayList<>();
        try (Stream<Path> stream = Files.list(folder)) {
            return stream.filter(p -> !Files.isDirectory(p))
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".properties") && !name.equals(excludeFileName))
                    .map(name -> name.substring(0, name.length() - 11))
                    .sorted()
                    .collect(Collectors.toList());
        } catch (IOException e) {
            return new ArrayList<>();
        }
    }

    /**
     * Reads the logging configuration according to the two-layer model:
     * <pre>
     *   L0: hardcoded internal defaults ({@link LoggerProfile#applyInternalDefaults()}).
     *   L2: {confFolder}/node/logging/{profileName}.properties, falling back to
     *       the shared "logging.properties" — its active lines override L0.
     * </pre>
     * Path schema: {confFolder}/node/logging/{profileName}.properties
     *
     * @param confFolder  the base configuration root (e.g. "./conf"), never null
     * @param profileName the logging profile name to load
     * @return the effective LoggerProfile (L0 + the active lines of L2)
     */
    public static LoggerProfile loadEffectiveLoggerProfile(String confFolder, String profileName) {
        LoggerProfile effective = new LoggerProfile(profileName);
        effective.applyInternalDefaults();

        // L2: the profile's own file, falling back to the shared "logging" file.
        Path pathToLoad = PropertiesProfileLoader.resolveProfileFile(
                confFolder, ModuleIds.NODE, ModuleIds.CATEGORY_LOGGING, profileName);
        if (!Files.exists(pathToLoad) && !Signum.LOGGING_PROPERTIES_NAME.equals(profileName)) {
            Path fallbackPath = PropertiesProfileLoader.resolveProfileFile(
                    confFolder, ModuleIds.NODE, ModuleIds.CATEGORY_LOGGING, Signum.LOGGING_PROPERTIES_NAME);
            if (Files.exists(fallbackPath)) {
                pathToLoad = fallbackPath;
            }
        }
        loadLoggingLayer(effective, pathToLoad);
        return effective;
    }

    /**
     * Loads the named logging layer: {confFolder}/node/logging/{profileName}.properties,
     * when it exists.
     */
    private static void loadLoggingLayer(LoggerProfile target, String confFolder, String profileName) {
        loadLoggingLayer(target, PropertiesProfileLoader.resolveProfileFile(confFolder,
                ModuleIds.NODE, ModuleIds.CATEGORY_LOGGING, profileName));
    }

    /**
     * Loads one logging layer from an already-resolved path, tolerating a
     * missing or unreadable file (the layers below stay effective).
     */
    private static void loadLoggingLayer(LoggerProfile target, Path path) {
        if (!Files.exists(path)) {
            return; // layer absent
        }
        try (FileInputStream is = new FileInputStream(path.toFile())) {
            Properties fileProps = new Properties();
            fileProps.load(is);
            target.getProperties().putAll(fileProps);
        } catch (IOException e) {
            // Logger initialization has not happened yet, using System.err
            System.err.println("Failed to load logger properties from " + path + ": " + e.getMessage());
        }
    }

    /**
     * Reads the node configuration according to the priority order.
     * Path schema: ../conf/node/profiles/{profileName}.properties
     */
    public static NodeProfile loadEffectiveNodeProfile(String confFolder, String profileName) {
        NodeProfile effective = new NodeProfile(profileName);

        // 1. Search based on the active name using unified loader
        Path specificPath = PropertiesProfileLoader.resolveProfileFile(
                ConfigPaths.RUNTIME_CONF_ROOT, ModuleIds.NODE, ModuleIds.CATEGORY_PROFILES, profileName);
        if (Files.exists(specificPath)) {
            try (FileInputStream is = new FileInputStream(specificPath.toFile())) {
                effective.getProperties().load(is);
            } catch (IOException e) {
                System.err.println("Failed to load node profile: " + e.getMessage());
            }
        } else {
            // 2. Fallback to "node" profile
            if (!Signum.PROPERTIES_NAME.equals(profileName)) {
                Path fallbackPath = PropertiesProfileLoader.resolveProfileFile(
                        ConfigPaths.RUNTIME_CONF_ROOT, ModuleIds.NODE, ModuleIds.CATEGORY_PROFILES, Signum.PROPERTIES_NAME);
                if (Files.exists(fallbackPath)) {
                    try (FileInputStream is = new FileInputStream(fallbackPath.toFile())) {
                        effective.getProperties().load(is);
                    } catch (IOException e) {
                        System.err.println("Failed to load fallback node profile: " + e.getMessage());
                    }
                }
            }
        }
        return effective;
    }

    /**
     * Reads a Look and Feel profile from the gui-settings.json file.
     */
    public static AppearanceProfile loadLookAndFeelProfile(Path settingsPath, String profileName) {
        AppearanceProfile profile = new AppearanceProfile(profileName);
        if (Files.notExists(settingsPath))
            return profile;

        try (BufferedReader reader = Files.newBufferedReader(settingsPath, StandardCharsets.UTF_8)) {
            JsonObject settings = JsonParser.parseReader(reader).getAsJsonObject();
            if (settings.has("lookAndFeelProfiles")) {
                JsonObject profiles = settings.getAsJsonObject("lookAndFeelProfiles");
                if (profiles.has(profileName)) {
                    JsonObject data = profiles.getAsJsonObject(profileName);

                    if (data.has("theme")) {
                        profile.setThemeClassName(data.get("theme").getAsString());
                    }
                    if (data.has("font")) {
                        profile.setGlobalFont(parseJsonFont(data.getAsJsonObject("font")));
                    }
                    if (data.has("consoleFont")) {
                        profile.setConsoleFont(parseJsonFont(data.getAsJsonObject("consoleFont")));
                    }
                    if (data.has("colorOverrides")) {
                        Map<String, Color> overrides = new java.util.HashMap<>();
                        JsonObject colors = data.getAsJsonObject("colorOverrides");
                        for (Map.Entry<String, JsonElement> entry : colors.entrySet()) {
                            overrides.put(entry.getKey(), Color.decode(entry.getValue().getAsString()));
                        }
                        profile.setColorOverrides(overrides);
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("Failed to load LAF profile: " + e.getMessage());
        }
        return profile;
    }

    private static Font parseJsonFont(JsonObject obj) {
        if (obj == null)
            return null;
        try {
            return new Font(
                    obj.get("family").getAsString(),
                    obj.get("style").getAsInt(),
                    obj.get("size").getAsInt());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * When {@code false}, the BOLD init-value cue is disabled everywhere:
     * no BOLD font style on the closed value display or dropdown items,
     * no "Init value: X" line in any tooltip, and no init value added to
     * the dropdown entry list. Set to {@code false} to suppress the entire
     * init-value feature across all configuration surfaces.
     */
    public static boolean SHOW_INIT_CUE = true;

    /**
     * When {@code false}, the ITALIC default-value cue is disabled everywhere:
     * no ITALIC font style on the closed value display or dropdown items,
     * no "Default value: X" line in any tooltip, and no default value added
     * to the dropdown entry list. Set to {@code false} to suppress the entire
     * default-value feature across all configuration surfaces.
     */
    public static boolean SHOW_DEFAULT_CUE = true;

    /** Enables the selected-value color for supported non-editable dropdowns. */
    public static boolean SHOW_SELECTED_COMBO_COLOR = true;

    /**
     * Applies selected blue only when no higher-priority state color is present.
     */
    public static Color selectedComboColor(JComboBox<?> combo, Object item, Color stateColor,
            boolean hasPriorityState) {
        return SHOW_SELECTED_COMBO_COLOR && combo.isEnabled() && !combo.isEditable()
                && item != null && java.util.Objects.equals(item, combo.getSelectedItem()) && !hasPriorityState
                        ? GuiColors.getSelected() : stateColor;
    }

    /**
     * The shared 2-state value-state font style bits (the appearance profile
     * combo's per-row font rule): BOLD for the initialized (saved / launch)
     * value, ITALIC for the built-in default value, composing to bold-italic.
     * Respects the {@link #SHOW_INIT_CUE} and {@link #SHOW_DEFAULT_CUE}
     * feature flags: a disabled cue contributes no style bits.
     *
     * @param initialized whether the value equals the initialized (saved) baseline
     * @param isDefault   whether the value equals the built-in default
     * @return the derived font style ({@code Font.PLAIN} / BOLD / ITALIC / both)
     */
    public static int valueStateStyle(boolean initialized, boolean isDefault) {
        int style = Font.PLAIN;
        if (initialized && SHOW_INIT_CUE) {
            style |= Font.BOLD;
        }
        if (isDefault && SHOW_DEFAULT_CUE) {
            style |= Font.ITALIC;
        }
        return style;
    }

    /**
     * When sizing a non-editable combo's DISPLAY area the L&F invokes the
     * renderer with a NULL list (BasicComboBoxUI.getDisplaySize), and this JDK's
     * DefaultListCellRenderer does not tolerate that (NPE) — a shared throwaway
     * list stands in.
     */
    private static final JList<?> RENDERER_FALLBACK_LIST = new JList<>(new String[0]);

    /**
     * The shared dropdown renderer of the state-aware value selects (the
     * appearance profile combo's per-row font rule in its value form): every
     * popup entry is colored by the state of its OWN value (saved yellow,
     * unsaved the normal text color) and its font style is re-derived per
     * entry — BOLD for the initialized (saved) value, ITALIC for the built-in
     * default, composing to bold-italic — so no derived font leaks between
     * rows (the popup list's font would otherwise inherit the combo's).
     *
     * @param currentValue the supplier of the row's current (editor/selected) value
     * @param saved        the supplier of the row's saved (initialized) baseline (may return null)
     * @param defaultValue the supplier of the row's built-in default value (may return null)
     * @return the state-aware dropdown renderer
     */
    public static DefaultListCellRenderer stateAwareDropdownRenderer(
            Supplier<String> currentValue, Supplier<String> saved, Supplier<String> defaultValue) {
        return stateAwareDropdownRenderer(currentValue, saved, defaultValue, null);
    }

    /**
     * The shared dropdown renderer of the state-aware value selects, with a
     * session-stable initialized-value supplier: when non-null, the BOLD cue
     * marks the value the session initialized with (the saved value at open
     * time) instead of the live saved baseline, so saving later in the session
     * never moves the cue.
     *
     * @param currentValue        the supplier of the row's current (editor/selected) value
     * @param saved               the supplier of the row's saved (live) baseline (may return null)
     * @param defaultValue        the supplier of the row's built-in default value (may return null)
     * @param initializedSupplier the supplier of the session-stable initialized value (nullable ->
     *                            falls back to the live saved baseline for the BOLD cue)
     * @return the state-aware dropdown renderer
     */
    public static DefaultListCellRenderer stateAwareDropdownRenderer(
            Supplier<String> currentValue, Supplier<String> saved, Supplier<String> defaultValue,
            Supplier<String> initializedSupplier) {
        return new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean isSelected, boolean cellHasFocus) {
                Component c = super.getListCellRendererComponent(
                        list == null ? RENDERER_FALLBACK_LIST : list, value, index, isSelected, cellHasFocus);
                if (value instanceof String item) {
                    String savedBaseline = saved.get();
                    c.setForeground(item.equals(savedBaseline) ? GuiColors.getSaved() : GuiColors.getUnsaved());
                    Font baseFont = list != null ? list.getFont() : null;
                    if (baseFont == null) {
                        baseFont = UIManager.getFont("List.font");
                    }
                    if (baseFont != null) {
                        boolean initialized = initializedSupplier != null
                                ? item.equals(initializedSupplier.get())
                                : item.equals(savedBaseline);
                        c.setFont(baseFont.deriveFont(valueStateStyle(
                                initialized, item.equals(defaultValue.get()))));
                    }
                }
                return c;
            }
        };
    }
}
