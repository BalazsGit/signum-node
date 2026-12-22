package application.module.node.gui.wizard.steps;

import application.module.database.profile.PostgresProfile;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.CheckboxGroupPanel;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.FilteredComboBoxModel;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.IconFontCache;
import application.utils.gui.RowTablePanel;
import application.utils.gui.SearchMatchLabel;
import application.utils.gui.SearchMatchNavigator;
import application.utils.gui.SearchMatchPanel;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Icon;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.LayoutManager;
import java.awt.Window;
import java.awt.event.ActionListener;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Configures and initializes the newly installed PostgreSQL instance.
 * <p>
 * Mirrors the MariaDB initialization step's parameter editor: a toolbar of
 * icon actions (reset to defaults, reset to saved, open postgresql.conf),
 * a "Show values" (Unsaved/Saved) filter, a parameter-name search, one row
 * per value (port, administrator, password and any added server parameters)
 * with per-row help, an "Add Parameter" quick-add row and a status line with
 * a success/error icon.
 * </p>
 * <p>
 * Each part is gated by a {@link PostgresInitializationFeatures} flag
 * (default enabled), so the feature set stays visible in code and easy to
 * customize; {@link PostgresInitializationFeatures#none()} reproduces the
 * classic three-field form. The flags are presentation-only.
 * </p>
 * <p>
 * The saved baseline is the value loaded from the profile when the step
 * entered. Unsaved values differ from it and are marked with the unsaved
 * color and a label asterisk. Initializing the instance collects the port
 * and every displayed parameter into the profile, then runs initdb; an
 * existing data directory is never overwritten.
 * </p>
 *
 * @see PostgresInitializationFeatures
 * @see MariaDBInitializationStep
 */
public class PostgresInitializationStep implements WizardStep {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresInitializationStep.class);

    /** Row key of the administrator username (not a server parameter). */
    private static final String KEY_ADMIN = "adminUsername";
    /** Row key of the administrator password (not a server parameter). */
    private static final String KEY_PASSWORD = "adminPassword";
    /** The gap between the status text and its icon (px, the MariaDB inline-icon gap). */
    private static final int STATUS_ICON_GAP_PX = 4;
    /** The minimum width of a value-suggestion dropdown (px, the MariaDB value-combo width). */
    private static final int VALUE_COMBO_MIN_WIDTH_PX = 80;
    /** The step's left/right content inset (px): the visible margin around the
     *  filter row, the rows and the status line (the configuration-panel style). */
    private static final int STEP_SIDE_INSET_PX = 16;
    /** The step's top/bottom border (px). */
    private static final int STEP_BORDER_PX = 4;

    private final PostgresInitializationFeatures features;
    private final JPanel panel = new JPanel(new BorderLayout(0, 8)) {
        @Override
        public Dimension getPreferredSize() {
            // The MariaDB initialization-step pattern: the step never demands
            // more WIDTH than its content's minimum — the wizard's display texts
            // report the full step wrap width, which would give the wizard's
            // scroll pane a horizontal scrollbar. Instead the step's content
            // compresses to the available width (its height keeps the preferred).
            return new Dimension(super.getMinimumSize().width, super.getPreferredSize().height);
        }
    };
    private final JPanel header = new JPanel(new MigLayout("fillx, wrap, insets 0", "[grow]", "[]28[]"));
    private final JPanel content = new JPanel(new MigLayout("fillx, wrap, insets 0, gap 6 6", "[grow]", "")) {
        @Override
        public Dimension getMinimumSize() {
            // MigLayout does not fold spanning children's minimum width into the
            // container's minimum; anchor it to the widest visible child so the
            // wizard's horizontal scrollbar can reach the right edge of every row.
            Dimension size = super.getMinimumSize();
            for (Component child : getComponents()) {
                if (child.isVisible()) {
                    Dimension min = child.getMinimumSize();
                    size.width = Math.max(size.width, min.width);
                }
            }
            return size;
        }
    };
    /** The shared row table (MariaDB-style): grid lines, hover and one uniform column set for every row. */
    private RowTablePanel rowTable;
    private final List<PropertyRow> rows = new ArrayList<>();
    private final Map<String, PropertyRow> rowsByKey = new LinkedHashMap<>();
    /** The saved value per key (port, admin, password and saved parameters), captured in {@link #onEnter}. */
    private final Map<String, String> baseline = new LinkedHashMap<>();
    private final List<Consumer<WizardContext>> listeners = new ArrayList<>();

    private JButton resetDefaultsBtn;
    private JButton resetSavedBtn;
    private JButton openConfigBtn;
    private JCheckBox showUnsaved;
    private JCheckBox showSaved;
    private JTextField search;
    private SearchMatchPanel searchPanel;
    private final SearchMatchNavigator searchNavigator = new SearchMatchNavigator();
    private final List<SearchMatch> searchMatches = new ArrayList<>();
    private FilteredComboBoxModel<String> addNameModel;
    private JComboBox<String> addNameCombo;
    private JTextField addValueField;
    private JButton addButton;
    private final JLabel statusIcon = new JLabel();
    /** The status display text (the wizard's display-text pane; wraps inside the step width). */
    private JEditorPane status;
    private final javax.swing.JProgressBar busy = new javax.swing.JProgressBar();

    private WizardContext context;
    private PostgresProfile profile;
    private String profileName;
    private String loadError;
    private boolean running;
    private boolean started;

    public PostgresInitializationStep() {
        this(PostgresInitializationFeatures.defaults());
    }

    /**
     * @param features the feature flags gating the parameter-editor parts (never null)
     */
    public PostgresInitializationStep(PostgresInitializationFeatures features) {
        this.features = Objects.requireNonNull(features, "features");
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(STEP_BORDER_PX, STEP_SIDE_INSET_PX,
                STEP_BORDER_PX, STEP_SIDE_INSET_PX));
        buildHeader();
        buildContent();
    }

    private void buildHeader() {
        header.setOpaque(false);
        JComponent heading = WizardTexts.responsiveHeading("Initialize the database");
        heading.setMinimumSize(new Dimension(0, 0));
        JComponent intro = WizardTexts.responsiveInfo(
                "Configure the port, administrator and other settings for this PostgreSQL instance.<br>"
                        + "Initialize the database when ready. An existing data directory is never overwritten.");
        intro.setMinimumSize(new Dimension(0, 0));
        header.add(heading, "growx");
        header.add(intro, "growx");
        panel.add(header, BorderLayout.NORTH);
    }

    private void buildContent() {
        content.setOpaque(false);
        if (features.hasToolbarActions()) {
            content.add(buildToolbar(), "span, growx, wrap");
        }
        if (features.showValues() || features.search()) {
            content.add(buildFilterRow(), "span, growx, wrap");
        }
        // The shared row table (the MariaDB "initialization.properties" pattern): a
        // single uniform column set for every row, grid lines and a hover band.
        // The layout and horizontal inset are the shared, single-place values the
        // Node configuration panel uses, so the band length and row margins match.
        rowTable = new RowTablePanel(new MigLayout(ConfigurationUtils.ROW_TABLE_PANEL_LAYOUT,
                ConfigurationUtils.PROPERTY_PANEL_COLUMNS, ""),
                ConfigurationUtils.ROW_TABLE_HORIZONTAL_INSET_PX, RowTablePanel.RowSeparator.class);
        rowTable.setName("initialization.properties");
        rowTable.setOpaque(false);
        rowTable.trackAncestorViewport();
        content.add(rowTable.createLayer(), "span, growx, wrap");
        createRow(PostgresProfile.CFG_PORT, "Port", false, false);
        createRow(KEY_ADMIN, "Admin user", false, false);
        createRow(KEY_PASSWORD, "Admin password", true, false);
        rebuildRows();
        if (features.addParameter()) {
            content.add(buildAddParameterSection(), "span, growx, wrap, gaptop 5");
        }
        content.add(buildStatusRow(), "span, growx, wrap, gaptop 2");
        busy.setIndeterminate(true);
        busy.setVisible(false);
        content.add(busy, "span, growx");
        panel.add(content, BorderLayout.CENTER);
    }

    /** The icon toolbar (each button gated by its own feature flag, MariaDB-style). */
    private JPanel buildToolbar() {
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        actions.setOpaque(false);
        if (features.resetDefaults()) {
            resetDefaultsBtn = new JButton();
            resetDefaultsBtn.setName("initialization.resetDefaults");
            ConfigurationUtils.configureProfileToolbar(null, null, null, null, null, null, null,
                    resetDefaultsBtn, null, null);
            resetDefaultsBtn.setToolTipText("Reset displayed parameters with known defaults (does not save)");
            resetDefaultsBtn.addActionListener(e -> resetToDefaults());
            actions.add(resetDefaultsBtn);
        }
        if (features.showValues()) {
            resetSavedBtn = new JButton();
            resetSavedBtn.setName("initialization.resetSaved");
            ConfigurationUtils.styleProfileIconButton(resetSavedBtn, FontAwesome.HDD_O, GuiColors.getSaved(),
                    GuiConstants.getToolBarIconSize());
            resetSavedBtn.setToolTipText("Reset displayed parameters to the saved values");
            resetSavedBtn.addActionListener(e -> resetToSaved());
            actions.add(resetSavedBtn);
        }
        if (features.openConfig()) {
            openConfigBtn = new JButton();
            openConfigBtn.setName("initialization.openConfig");
            ConfigurationUtils.styleProfileIconButton(openConfigBtn, FontAwesome.FOLDER_OPEN, GuiColors.getButtonIcon(),
                    GuiConstants.getToolBarIconSize());
            openConfigBtn.setToolTipText("Open postgresql.conf");
            openConfigBtn.setEnabled(false);
            openConfigBtn.addActionListener(e -> openConfigFile());
            actions.add(openConfigBtn);
        }
        HelpButton help = new HelpButton();
        help.setToolTipText("PostgreSQL initialization editor help");
        help.addActionListener(e -> HelpDialog.show(help, "PostgreSQL initialization",
                HelpDialog.profileContent("Initialization",
                        "Unsaved values differ from the saved profile values; Saved values match them. "
                                + "Search matches parameter names, not values; Show values filters the "
                                + "displayed rows. The icon actions reset displayed values to known "
                                + "defaults, reset them to the saved values, or open postgresql.conf once "
                                + "it exists. Resetting does not save. The primary button saves all "
                                + "displayed values and initializes the instance, which is required before "
                                + "continuing.")));
        actions.add(help);
        return actions;
    }

    /** The "Show values" filter and the parameter-name search, MariaDB-style. */
    private JComponent buildFilterRow() {
        CheckboxGroupPanel statuses = null;
        if (features.showValues()) {
            statuses = new CheckboxGroupPanel("Show values");
            showUnsaved = statuses.addCheckbox("Unsaved", GuiColors.getUnsaved(), true);
            showSaved = statuses.addCheckbox("Saved", GuiColors.getSaved(), true);
            showUnsaved.addActionListener(e -> applyFilters());
            showSaved.addActionListener(e -> applyFilters());
            HelpButton valuesHelp = new HelpButton();
            valuesHelp.setName("initialization.valuesHelp");
            valuesHelp.setToolTipText("Show values information");
            valuesHelp.addActionListener(e -> HelpDialog.showValues(valuesHelp,
                    "Choose which values to show. Status compares the current editor value with the "
                            + "value loaded from the profile; a missing entry is unsaved. Unsaved rows "
                            + "carry the unsaved color and a label asterisk.",
                    List.of(new HelpDialog.LegendItem(GuiColors.getUnsaved(), "Unsaved",
                                    "The value differs from the saved value, or the parameter was added in this editor."),
                            new HelpDialog.LegendItem(GuiColors.getSaved(), "Saved",
                                    "The value matches the saved value loaded from the profile."))));
            statuses.add(valuesHelp);
        }
        if (features.search()) {
            searchPanel = new SearchMatchPanel("Filter PostgreSQL parameter names; values are not searched.");
            search = searchPanel.getSearchField();
            search.setName("initialization.search");
            // The search box keeps the configuration panel's FIXED width (the
            // shared 16-column field): it must not stretch to the row width and
            // it must not be compressed below it — below the row's minimum the
            // wizard shows a horizontal scrollbar instead of clipping controls.
            searchPanel.setMinimumSize(searchPanel.getPreferredSize());
            searchPanel.setSearchTextListener(ignored -> applyFilters());
            searchPanel.setSearchNavigationListener(this::navigateSearch);
            searchPanel.setEnterListener(() -> navigateSearch(true));
        }
        if (statuses != null && searchPanel != null) {
            return ConfigurationUtils.compactSearchFilterRow(statuses, searchPanel);
        }
        return statuses != null ? statuses : searchPanel;
    }

    /**
     * Creates one parameter row (label, value input and its optional trailing
     * remove/help controls), registers it in the row list. It does not re-render
     * the table — the caller triggers {@link #rebuildRows()} when the set of rows
     * changes.
     *
     * @param key       the stable row key (parameter name or core field key)
     * @param labelText the human-readable row label
     * @param password  whether the value input is a password field
     * @param removable whether the row carries a remove action (added parameters)
     * @return the created row
     */
    private PropertyRow createRow(String key, String labelText, boolean password, boolean removable) {
        SearchMatchLabel label = new SearchMatchLabel(labelText);
        JComponent input = password ? new JPasswordField() : new JTextField();
        input.setName("initialization." + key);
        ConfigurationUtils.styleInputComponent(input);
        ConfigurationUtils.fixComponentSize(input);
        attachChangeListener(input);
        // MariaDB parity: a value-suggestion dropdown around every non-password
        // field (the password row keeps its plain masked field).
        JComboBox<String> valueCombo = !password ? createValueCombo(key, (JTextField) input) : null;
        if (valueCombo != null) {
            valueCombo.setName("initialization.value." + key);
        }
        JButton remove = null;
        JPanel actionPanel = null;
        if (removable) {
            remove = new JButton(IconFontCache.buildIcon(FontAwesome.TRASH, GuiConstants.getHelpIconSize(),
                    GuiColors.getContrastRed()));
            remove.setName("initialization.remove." + key);
            remove.setContentAreaFilled(false);
            remove.setBorderPainted(false);
            remove.setFocusPainted(false);
            remove.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            remove.setToolTipText("Remove this parameter from the instance configuration");
            remove.addActionListener(e -> removeExtraRow(key));
            actionPanel = new JPanel(new MigLayout("insets 0, gap 2"));
            actionPanel.setOpaque(false);
            actionPanel.add(remove);
        }
        HelpButton help = features.rowHelp() ? createRowHelp(key, labelText) : null;
        PropertyRow row = new PropertyRow(key, labelText, label, input, valueCombo, remove, actionPanel, help,
                new RowTablePanel.RowSeparator(), removable);
        rows.add(row);
        rowsByKey.put(key, row);
        return row;
    }

    /**
     * Wraps a row's text field in an editable dropdown offering the current,
     * saved (profile) and documented default values — the MariaDB
     * {@code createInitializationValueCombo} pattern. The field stays the
     * value's source of truth (its document listener drives the unsaved
     * tracking); the dropdown is only a suggestion affordance, and its
     * candidates are (re)built every time the popup opens.
     *
     * @param key   the row key (used to look up the saved value and default)
     * @param field the row's text field (the combo's editor component)
     * @return the editable combo wrapping the field
     */
    private JComboBox<String> createValueCombo(String key, JTextField field) {
        ValueCombo combo = new ValueCombo();
        combo.setEditable(true);
        javax.swing.ComboBoxEditor editor = new javax.swing.ComboBoxEditor() {
            @Override
            public Component getEditorComponent() {
                return field;
            }

            @Override
            public void setItem(Object item) {
                String text = item == null ? "" : item.toString();
                if (!combo.rebuilding && !field.getText().equals(text)) {
                    field.setText(text);
                }
            }

            @Override
            public Object getItem() {
                return field.getText();
            }

            @Override
            public void selectAll() {
                field.selectAll();
            }

            @Override
            public void addActionListener(ActionListener l) {
                field.addActionListener(l);
            }

            @Override
            public void removeActionListener(ActionListener l) {
                field.removeActionListener(l);
            }
        };
        combo.retainedEditor = editor;
        // Installed borderless so the L&F adds the same field margin as the plain rows.
        field.setBorder(null);
        combo.rebuilding = true;
        try {
            combo.setEditor(editor);
            ConfigurationUtils.styleComboEditor(combo);
        } finally {
            combo.rebuilding = false;
        }
        combo.setMinimumSize(new Dimension(VALUE_COMBO_MIN_WIDTH_PX, combo.getMinimumSize().height));
        combo.setRenderer(ConfigurationUtils.stateAwareDropdownRenderer(
                field::getText,
                () -> baseline.get(key),
                () -> PostgresProfile.KNOWN_DEFAULTS.get(key)));
        combo.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                Set<String> choices = new LinkedHashSet<>();
                choices.add(field.getText());
                choices.add(baseline.get(key));
                choices.add(PostgresProfile.KNOWN_DEFAULTS.get(key));
                String current = field.getText();
                combo.rebuilding = true;
                try {
                    combo.removeAllItems();
                    for (String choice : choices) {
                        if (choice != null && !choice.isEmpty()) {
                            combo.addItem(choice);
                        }
                    }
                    combo.setSelectedIndex(-1);
                    combo.getEditor().setItem(current);
                } finally {
                    combo.rebuilding = false;
                }
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
            }
        });
        return combo;
    }

    /** Adds one row's components to the shared table (the MariaDB row constraint pattern). */
    private void addRowToTable(PropertyRow row) {
        rowTable.add(row.label, "align label");
        int split = 1 + (row.removable ? 1 : 0) + (row.help != null ? 1 : 0);
        rowTable.add(row.visibleInput(), "split " + split + ", growx, height pref!");
        if (row.actionPanel != null) {
            rowTable.add(row.actionPanel, "gapleft 2");
        }
        if (row.help != null) {
            rowTable.add(row.help, "wrap");
        }
        rowTable.add(row.separator, "span, growx, wrap, gaptop 2, gapbottom 2");
    }

    /** Re-renders the shared row table from the row list (core rows first, then extras). */
    private void rebuildRows() {
        rowTable.removeAll();
        for (PropertyRow row : rows) {
            addRowToTable(row);
        }
        rowTable.revalidate();
        rowTable.repaint();
    }

    /** The "Add Parameter:" quick-add section (MariaDB-style), gated by {@code addParameter}. */
    private JComponent buildAddParameterSection() {
        // MariaDB INITIALIZE_ONLY layout: the label spans row 1, then the name
        // combo, the value field, the add button and the help button share row 2.
        JPanel section = new JPanel(new MigLayout("fillx, insets 0, gap 5", "[grow][grow][][]", ""));
        section.setOpaque(false);
        section.add(new JLabel("Add Parameter:"), "span, wrap");
        addNameModel = new FilteredComboBoxModel<>(availableCandidates());
        addNameCombo = new JComboBox<>(addNameModel);
        addNameCombo.setName("initialization.addName");
        addNameCombo.setEditable(true);
        addNameCombo.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXXXX");
        addNameCombo.setMaximumRowCount(10);
        ConfigurationUtils.styleInputComponent(addNameCombo);
        ConfigurationUtils.fixComponentSize(addNameCombo);
        // The L&F may wrap the editor field in a panel — find the field for
        // every look (the shared wrapped-editor lookup).
        JTextField editor = addNameCombo.getEditor() == null ? null
                : ConfigurationUtils.findEditorTextField(
                        (java.awt.Component) addNameCombo.getEditor().getEditorComponent());
        if (editor != null) {
            // MariaDB's quick-add behavior: a click on the editor opens the
            // candidate popup (filtered by the typed text), every edit re-filters
            // and keeps the popup open while the text is a partial match, and
            // opening the popup with an exact match offers every other candidate.
            editor.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mousePressed(java.awt.event.MouseEvent event) {
                    String text = editor.getText() == null ? "" : editor.getText().trim();
                    filterQuickAddCandidates(text);
                    if (isExactQuickAddCandidate(text)) {
                        addNameModel.setFilter("");
                    }
                    if (addNameModel.getSize() > 0) {
                        addNameCombo.showPopup();
                    } else if (addNameCombo.isPopupVisible()) {
                        addNameCombo.hidePopup();
                    }
                }
            });
            editor.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                private void filterAndShow() {
                    SwingUtilities.invokeLater(() -> {
                        String text = editor.getText();
                        if (text == null) {
                            return;
                        }
                        String filterText = text.trim();
                        filterQuickAddCandidates(filterText);
                        // Only the user's own typing steers the popup — a
                        // programmatic edit (add / remove a parameter) must
                        // not pop it up or close it.
                        if (!editor.isFocusOwner()) {
                            return;
                        }
                        if (!filterText.isEmpty() && !isExactQuickAddCandidate(filterText)
                                && addNameModel.getSize() > 0) {
                            addNameCombo.showPopup();
                        } else if (addNameCombo.isPopupVisible()) {
                            addNameCombo.hidePopup();
                        }
                    });
                }

                @Override
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    filterAndShow();
                }

                @Override
                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    filterAndShow();
                }

                @Override
                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    filterAndShow();
                }
            });
            addNameCombo.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
                @Override
                public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                    String text = editor.getText() == null ? "" : editor.getText().trim();
                    if (isExactQuickAddCandidate(text)) {
                        // MariaDB parity: an exact match is the value being typed —
                        // offer every other candidate instead of an empty list.
                        filterQuickAddCandidates(text);
                        addNameModel.setFilter("");
                        addNameCombo.setMaximumRowCount(Math.min(10, Math.max(1, addNameModel.getSize())));
                    }
                }

                @Override
                public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
                }

                @Override
                public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
                }
            });
        }
        section.add(addNameCombo, "w 40::, growx");
        addValueField = new JTextField();
        addValueField.setName("initialization.addValue");
        addValueField.putClientProperty("JTextField.placeholderText", "Value");
        ConfigurationUtils.styleInputComponent(addValueField);
        ConfigurationUtils.fixComponentSize(addValueField);
        section.add(addValueField, "w 40::, growx");
        addButton = new JButton();
        addButton.setName("initialization.add");
        ConfigurationUtils.styleNewProfileButton(addButton);
        addButton.setToolTipText("Add selected parameter to the instance configuration.");
        addButton.getAccessibleContext().setAccessibleName("Add parameter");
        addButton.addActionListener(e -> addParameter());
        section.add(addButton);
        HelpButton help = new HelpButton();
        help.setToolTipText("Add parameter information");
        help.addActionListener(e -> HelpDialog.show(help, "PostgreSQL Parameter Information",
                HelpDialog.profileContent("Add Parameter",
                        "Select or type a PostgreSQL server parameter, enter its value, and click add. "
                                + "The parameter is written to postgresql.conf during initialization. "
                                + "Consult the PostgreSQL documentation for supported parameters and values.")));
        section.add(help, "wrap");
        return section;
    }

    /**
     * The status line — MariaDB pattern: the wrapping text, the inline gap and
     * the optional success/error icon right after it (left-aligned, not pinned
     * to the row's right edge).
     */
    private JComponent buildStatusRow() {
        // The text claims its natural width (a short state line stays compact)
        // but wraps at the step width when it is long (a startup error).
        status = WizardTexts.cappedInfo(WizardTexts.escape("PostgreSQL instance not initialized."),
                WizardTexts.STEP_WRAP_WIDTH);
        status.setName("initialization.status");
        status.setForeground(GuiColors.getFaintText());
        JPanel statusRow = new JPanel(new StatusRowLayout());
        statusRow.setOpaque(false);
        statusRow.add(status);
        if (features.statusIcon()) {
            statusIcon.setName("initialization.statusIcon");
            statusIcon.setIcon(errorIcon());
            statusRow.add(statusIcon);
        }
        return statusRow;
    }

    /**
     * The status row's layout (the MariaDB inline status look): the text takes
     * as much width as it needs — a long error wraps at the row width instead
     * of overflowing — and the status icon sits right after it with the
     * {@code STATUS_ICON_GAP_PX} gap, vertically centered.
     */
    private static final class StatusRowLayout implements LayoutManager {

        @Override
        public void addLayoutComponent(String name, Component component) {
        }

        @Override
        public void removeLayoutComponent(Component component) {
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            // The status line is one sentence of information — it must never be
            // clipped: the row's minimum is the text's full natural width (plus
            // the inline icon), so below it the wizard offers a horizontal
            // scrollbar instead of cutting the message off.
            Component text = firstVisible(parent);
            if (text == null) {
                return new Dimension(0, 0);
            }
            Dimension textSize = text.getPreferredSize();
            Dimension size = new Dimension(textSize.width, textSize.height);
            Component icon = nextVisible(parent);
            if (icon != null) {
                Dimension iconSize = icon.getPreferredSize();
                size.width += STATUS_ICON_GAP_PX + iconSize.width;
                size.height = Math.max(size.height, iconSize.height);
            }
            return size;
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Component text = firstVisible(parent);
            if (text == null) {
                return new Dimension(0, 0);
            }
            Dimension textSize = text.getPreferredSize();
            Dimension size = new Dimension(textSize.width, textSize.height);
            Component icon = nextVisible(parent);
            if (icon != null) {
                Dimension iconSize = icon.getPreferredSize();
                size.width += STATUS_ICON_GAP_PX + iconSize.width;
                size.height = Math.max(size.height, iconSize.height);
            }
            return size;
        }

        @Override
        public void layoutContainer(Container parent) {
            Component text = firstVisible(parent);
            if (text == null) {
                return;
            }
            Component icon = nextVisible(parent);
            int textWidth = Math.max(0, text.getPreferredSize().width);
            if (icon != null) {
                Dimension iconSize = icon.getPreferredSize();
                // The text yields the icon's width plus the inline gap, so a
                // long error wraps instead of pushing the icon out of the row.
                textWidth = Math.min(textWidth, parent.getWidth() - STATUS_ICON_GAP_PX - iconSize.width);
            }
            text.setBounds(0, 0, Math.max(0, textWidth), parent.getHeight());
            if (icon != null) {
                Dimension iconSize = icon.getPreferredSize();
                int iconX = Math.max(0, textWidth) + STATUS_ICON_GAP_PX;
                icon.setBounds(iconX, Math.max(0, (parent.getHeight() - iconSize.height) / 2),
                        iconSize.width, iconSize.height);
            }
        }

        private static Component firstVisible(Container parent) {
            if (parent.getComponentCount() > 0) {
                Component component = parent.getComponent(0);
                if (component.isVisible()) {
                    return component;
                }
            }
            return null;
        }

        private static Component nextVisible(Container parent) {
            if (parent.getComponentCount() > 1) {
                Component component = parent.getComponent(1);
                if (component.isVisible()) {
                    return component;
                }
            }
            return null;
        }
    }

    @Override
    public String getId() {
        return "postgresql-initialization";
    }

    @Override
    public String getTitle() {
        return "Initialize the database";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.COG;
    }

    @Override
    public JComponent getPanel() {
        return panel;
    }

    /** Removes the wizard title and introduction when the step is hosted by a titled section. */
    public void hideEmbeddedHeading() {
        header.setVisible(false);
        header.revalidate();
    }

    @Override
    public boolean autoSkip(WizardContext context) {
        return context != null && context.isAttachToExistingProfile();
    }

    @Override
    public void onEnter(WizardContext context) {
        this.context = context;
        String name = context == null ? null : context.getName();
        if (profile != null && Objects.equals(profileName, name)) {
            return;
        }
        profile = null;
        started = false;
        loadError = null;
        profileName = name;
        try {
            profile = PostgresProfile.loadExisting(name);
            loadBaseline();
            setCoreTexts();
            boolean initialized = profile.isStep2Completed();
            status.setForeground(GuiColors.getFaintText());
            setStatusText(initialized ? "PostgreSQL instance initialized." : "PostgreSQL instance not initialized.");
            setStatusIcon(initialized);
            setFieldsEnabled(!initialized);
        } catch (IOException | IllegalArgumentException ex) {
            LOG.warn("Cannot load PostgreSQL profile for initialization", ex);
            loadError = "Cannot load the PostgreSQL profile: " + ex.getMessage();
            setFieldsEnabled(false);
            showError(loadError);
        }
        refreshAddCandidates();
        updateAllStates();
        fireChanged();
    }

    /**
     * Captures the saved baseline (port, administrator, password and the saved
     * parameters) and rebuilds the extra rows for the profile being created.
     */
    private void loadBaseline() {
        baseline.clear();
        baseline.put(PostgresProfile.CFG_PORT, profile.getPort());
        baseline.put(KEY_ADMIN, Objects.requireNonNullElse(profile.getAdminUsername(), ""));
        baseline.put(KEY_PASSWORD, Objects.requireNonNullElse(profile.getAdminPassword(), ""));
        rows.removeIf(row -> !isCore(row.key));
        rowsByKey.keySet().removeIf(key -> !isCore(key));
        for (String key : profile.getVisibleProperties()) {
            if (PostgresProfile.CFG_PORT.equals(key)) {
                continue;
            }
            baseline.put(key, Objects.requireNonNullElse(profile.getConfiguration().get(key), ""));
            addExtraRow(key, baseline.get(key));
        }
        rebuildRows();
    }

    @Override
    public String validate(WizardContext context) {
        if (loadError != null) {
            return loadError;
        }
        if (context == null || profile == null || !Objects.equals(profileName, context.getName())) {
            return "The PostgreSQL profile is not loaded.";
        }
        if (!profile.isStep2Completed()) {
            return "Initialize the database before continuing.";
        }
        if (!started) {
            return "Start this PostgreSQL instance before continuing.";
        }
        return null;
    }

    @Override
    public String getPrimaryButtonLabel(WizardContext context) {
        if (profile == null || !profile.isStep2Completed()) {
            return hasUnsavedChanges() ? "Save & Initialize Database" : "Initialize Database";
        }
        return started ? null : "Start Database";
    }

    @Override
    public boolean isPrimaryActionEnabled(WizardContext context) {
        return profile != null && !running && loadError == null;
    }

    @Override
    public boolean performPrimaryAction(Window parent, WizardContext context) {
        if (!isPrimaryActionEnabled(context)) {
            return true;
        }
        if (profile.isStep2Completed()) {
            startInstance();
            return true;
        }
        final String adminName = textOf(KEY_ADMIN);
        final String secret = textOf(KEY_PASSWORD);
        final Map<String, String> settings = stagedSettings();
        PostgresProfile target = profile;
        try {
            target.configureInitialization(adminName, secret, settings);
        } catch (IllegalArgumentException | IllegalStateException | IOException ex) {
            showError(ex.getMessage());
            return true;
        }
        running = true;
        setFieldsEnabled(false);
        showInfo("Initializing database...");
        fireChanged();
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                target.initializeInstance((message, progress) -> { });
                return null;
            }

            @Override
            protected void done() {
                running = false;
                try {
                    get();
                    showSuccess("PostgreSQL instance initialized. Start this instance to continue.");
                    setFieldsEnabled(false);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    showError("Initialization was interrupted; inspect the data directory.");
                } catch (java.util.concurrent.ExecutionException ex) {
                    LOG.error("PostgreSQL initialization failed", ex.getCause());
                    showError("Initialization failed: " + ex.getCause().getMessage());
                    setFieldsEnabled(true);
                }
                fireChanged();
            }
        }.execute();
        return true;
    }

    private void startInstance() {
        PostgresProfile target = profile;
        running = true;
        showInfo("Starting database...");
        fireChanged();
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                target.startProfileInstance((message, progress) -> { });
                return null;
            }

            @Override
            protected void done() {
                running = false;
                try {
                    get();
                    started = true;
                    showSuccess("Database started.");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    showError("Starting the database was interrupted; check its state.");
                } catch (java.util.concurrent.ExecutionException ex) {
                    LOG.error("PostgreSQL startup failed", ex.getCause());
                    showError("Could not start the database: " + ex.getCause().getMessage());
                }
                fireChanged();
            }
        }.execute();
    }

    /**
     * @return {@code true} if any displayed value differs from the saved baseline
     *         (or a saved parameter was removed / a new one added in the editor)
     */
    public boolean hasUnsavedChanges() {
        if (loadError != null || profile == null) {
            return false;
        }
        for (PropertyRow row : rows) {
            if (isUnsaved(row.key)) {
                return true;
            }
        }
        for (String key : baseline.keySet()) {
            if (!isCore(key) && !rowsByKey.containsKey(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param key the row key
     * @return {@code true} if the displayed value differs from the saved baseline
     *         (a removed parameter has no row and therefore counts as unsaved)
     */
    private boolean isUnsaved(String key) {
        return !Objects.equals(textOf(key), baseline.get(key));
    }

    private boolean isCore(String key) {
        return PostgresProfile.CFG_PORT.equals(key) || KEY_ADMIN.equals(key) || KEY_PASSWORD.equals(key);
    }

    /** The port plus every displayed parameter, in display order (for {@code configureInitialization}). */
    private Map<String, String> stagedSettings() {
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put(PostgresProfile.CFG_PORT, Objects.requireNonNullElse(textOf(PostgresProfile.CFG_PORT), ""));
        for (PropertyRow row : rows) {
            if (!isCore(row.key)) {
                settings.put(row.key, Objects.requireNonNullElse(textOf(row.key), ""));
            }
        }
        return settings;
    }

    /** Restores the documented defaults on the rows that have them (does not save). */
    private void resetToDefaults() {
        setText(PostgresProfile.CFG_PORT, PostgresProfile.DEFAULT_PORT);
        setText(KEY_ADMIN, "postgres");
        for (PropertyRow row : rows) {
            if (isCore(row.key)) {
                continue;
            }
            String defaultValue = PostgresProfile.KNOWN_DEFAULTS.get(row.key);
            if (defaultValue != null) {
                setText(row.key, defaultValue);
            }
        }
        updateAllStates();
        fireChanged();
    }

    /** Restores the saved values, removes added parameters and re-adds removed ones. */
    private void resetToSaved() {
        for (PropertyRow row : new ArrayList<>(rows)) {
            if (!isCore(row.key) && !baseline.containsKey(row.key)) {
                profile.removeProperty(row.key);
                rows.remove(row);
                rowsByKey.remove(row.key);
            }
        }
        for (String key : new ArrayList<>(baseline.keySet())) {
            if (isCore(key) || rowsByKey.containsKey(key)) {
                continue;
            }
            profile.addVisibleProperty(key, baseline.get(key));
            addExtraRow(key, baseline.get(key));
        }
        setText(PostgresProfile.CFG_PORT, baseline.get(PostgresProfile.CFG_PORT));
        setText(KEY_ADMIN, baseline.get(KEY_ADMIN));
        setText(KEY_PASSWORD, baseline.get(KEY_PASSWORD));
        rebuildRows();
        refreshAddCandidates();
        updateAllStates();
        fireChanged();
    }

    /** Adds the selected parameter to the profile and the editor (MariaDB quick-add semantics). */
    private void addParameter() {
        if (addNameCombo.getEditor() == null) {
            return;
        }
        JTextField editor = (JTextField) addNameCombo.getEditor().getEditorComponent();
        String key = editor.getText().trim();
        if (key.isEmpty()) {
            return;
        }
        if (rowsByKey.containsKey(key)) {
            JOptionPane.showMessageDialog(panel, "That parameter is already present.", "Add Parameter",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!key.matches("[A-Za-z_][A-Za-z0-9_.]*")) {
            JOptionPane.showMessageDialog(panel, "Invalid parameter name: " + key, "Add Parameter",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        profile.addVisibleProperty(key, addValueField.getText().trim());
        addExtraRow(key, addValueField.getText().trim());
        rebuildRows();
        editor.setText("");
        addValueField.setText("");
        refreshAddCandidates();
        updateAllStates();
        fireChanged();
    }

    /** Removes an added parameter from the profile and the editor. */
    private void removeExtraRow(String key) {
        PropertyRow row = rowsByKey.get(key);
        if (row == null || isCore(key)) {
            return;
        }
        profile.removeProperty(key);
        rows.remove(row);
        rowsByKey.remove(key);
        rebuildRows();
        refreshAddCandidates();
        updateAllStates();
        fireChanged();
    }

    /** Creates an extra row for the parameter and sets its value (the caller re-renders the table). */
    private void addExtraRow(String key, String value) {
        createRow(key, key, false, true);
        setText(key, value);
    }

    private void openConfigFile() {
        if (profile == null || profile.getConfigFilePath() == null) {
            return;
        }
        try {
            java.awt.Desktop.getDesktop().open(application.utils.io.PathUtils.resolvePath(profile.getConfigFilePath()).toFile());
        } catch (Exception ex) {
            LOG.warn("Cannot open the PostgreSQL configuration", ex);
            JOptionPane.showMessageDialog(panel, "Cannot open the PostgreSQL configuration: " + ex.getMessage(),
                    "Open configuration", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void attachChangeListener(JComponent input) {
        javax.swing.text.JTextComponent text = input instanceof JTextField field ? field
                : input instanceof JPasswordField secret ? secret : null;
        if (text == null) {
            return;
        }
        text.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                onValueChange();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                onValueChange();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                onValueChange();
            }
        });
    }

    private void onValueChange() {
        updateAllStates();
        fireChanged();
    }

    /** Refreshes the state colors, the unsaved asterisks, the toolbar and the filters together. */
    private void updateAllStates() {
        for (PropertyRow row : rows) {
            boolean unsaved = isUnsaved(row.key);
            Color stateColor = unsaved ? GuiColors.getUnsaved() : GuiColors.getSaved();
            row.label.setText(unsaved ? row.labelText + " *" : row.labelText);
            row.label.setForeground(stateColor);
            row.input.setForeground(stateColor);
            if (row.valueCombo != null) {
                row.valueCombo.setForeground(stateColor);
            }
        }
        updateToolbarStates();
        applyFilters();
    }

    private void updateToolbarStates() {
        boolean editable = profile != null && loadError == null && !running && !profile.isStep2Completed();
        if (resetDefaultsBtn != null) {
            resetDefaultsBtn.setEnabled(editable);
        }
        if (resetSavedBtn != null) {
            resetSavedBtn.setEnabled(editable);
        }
        if (openConfigBtn != null) {
            openConfigBtn.setEnabled(profile != null && profile.getConfigFilePath() != null);
        }
        if (addButton != null) {
            addButton.setEnabled(editable);
        }
        if (addNameCombo != null) {
            addNameCombo.setEnabled(editable);
        }
        if (addValueField != null) {
            addValueField.setEnabled(editable);
        }
    }

    /** Applies the search (row name) and the Show values (state) filters together. */
    private void applyFilters() {
        if (showUnsaved == null && search == null) {
            return;
        }
        String query = search == null ? "" : search.getText().trim().toLowerCase(Locale.ROOT);
        searchMatches.clear();
        for (PropertyRow row : rows) {
            row.label.clearHighlightBands();
            boolean nameMatch = row.labelText.toLowerCase(Locale.ROOT).contains(query);
            boolean stateMatch = showUnsaved == null
                    || (isUnsaved(row.key) ? showUnsaved.isSelected() : showSaved.isSelected());
            boolean visible = nameMatch && stateMatch;
            row.setVisible(visible);
            if (visible && !query.isEmpty()) {
                collectMatches(row, query);
            }
        }
        searchNavigator.setMatchCount(searchMatches.size());
        paintSearchMatches();
        rowTable.revalidate();
        rowTable.repaint();
    }

    private void collectMatches(PropertyRow row, String query) {
        String text = row.labelText;
        for (int offset = 0; offset <= text.length() - query.length(); ) {
            if (text.regionMatches(true, offset, query, 0, query.length())) {
                searchMatches.add(new SearchMatch(row, offset, query.length()));
                offset += query.length();
            } else {
                offset++;
            }
        }
    }

    private void navigateSearch(boolean next) {
        searchNavigator.navigate(next);
        paintSearchMatches();
        showActiveSearchMatch();
    }

    private void paintSearchMatches() {
        Map<PropertyRow, List<SearchMatchLabel.HighlightBand>> bandsByRow = new LinkedHashMap<>();
        for (int i = 0; i < searchMatches.size(); i++) {
            SearchMatch match = searchMatches.get(i);
            Color color = i == searchNavigator.activeIndex()
                    ? GuiColors.getSearchActiveMatch() : GuiColors.getSearchMatch();
            bandsByRow.computeIfAbsent(match.row(), ignored -> new ArrayList<>())
                    .add(new SearchMatchLabel.HighlightBand(match.start(), match.length(), color));
        }
        for (PropertyRow row : rows) {
            List<SearchMatchLabel.HighlightBand> bands = bandsByRow.get(row);
            if (bands != null) {
                row.label.setHighlightBands(bands);
            } else {
                row.label.clearHighlightBands();
            }
        }
        if (searchPanel != null) {
            searchPanel.setMatchIndicatorText(searchNavigator.indicator());
            searchPanel.setChevronsVisible(searchNavigator.hasMatches());
            searchPanel.setMinimumSize(searchPanel.getPreferredSize());
        }
    }

    private void showActiveSearchMatch() {
        if (!searchNavigator.hasMatches()) {
            return;
        }
        PropertyRow row = searchMatches.get(searchNavigator.activeIndex()).row();
        row.label.scrollRectToVisible(new java.awt.Rectangle(0, 0, row.label.getWidth(), row.label.getHeight()));
    }

    private List<String> availableCandidates() {
        List<String> candidates = new ArrayList<>(PostgresProfile.KNOWN_DEFAULTS.keySet());
        candidates.removeAll(rowsByKey.keySet());
        return candidates;
    }

    private void refreshAddCandidates() {
        if (addNameModel == null) {
            return;
        }
        // Reset the combo's selection before mutating the model: on every
        // contents-changed event the UI (BasicComboBoxUI in JDK 25) re-applies
        // the model's selection to the editor, so a selection the new candidate
        // list no longer contains (the key just added or removed) would
        // resurrect its text in the field.
        if (addNameCombo != null) {
            addNameCombo.setSelectedItem(null);
        }
        addNameModel.setItems(availableCandidates());
        addNameModel.setFilter("");
        if (addNameCombo != null) {
            addNameCombo.setMaximumRowCount(10);
        }
    }

    /**
     * Re-filters the quick-add candidates for the typed text (the MariaDB
     * quick-add pattern): the exact match — if any — is excluded from the list
     * (the user is typing it; it needs no suggestion of itself) and the
     * remaining candidates are filtered by the text.
     */
    private void filterQuickAddCandidates(String filterText) {
        if (addNameModel == null || addNameCombo == null) {
            return;
        }
        // Keep the selection aligned with the typed text before mutating the
        // model: the contents-changed handler re-applies the model's selection
        // to the editor, so a stale selection would resurrect the old text.
        addNameCombo.setSelectedItem(filterText);
        addNameModel.setSelectedItem(filterText);
        addNameModel.setItems(candidatesExcluding(filterText));
        addNameModel.setFilter(filterText);
        addNameCombo.setMaximumRowCount(Math.min(10, Math.max(1, addNameModel.getSize())));
    }

    /** The addable candidates with the given (case-insensitive) key removed. */
    private List<String> candidatesExcluding(String key) {
        List<String> candidates = new ArrayList<>(availableCandidates());
        candidates.removeIf(candidate -> candidate.equalsIgnoreCase(key));
        return candidates;
    }

    /** Whether the given text is exactly a known server parameter name. */
    private boolean isExactQuickAddCandidate(String key) {
        for (String candidate : PostgresProfile.KNOWN_DEFAULTS.keySet()) {
            if (candidate.equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    private void setText(String key, String value) {
        PropertyRow row = rowsByKey.get(key);
        if (row != null) {
            ((JTextComponent) row.input).setText(value);
        }
    }

    private String textOf(String key) {
        PropertyRow row = rowsByKey.get(key);
        return row == null ? null : ((JTextComponent) row.input).getText();
    }

    private void setCoreTexts() {
        setText(PostgresProfile.CFG_PORT, baseline.get(PostgresProfile.CFG_PORT));
        setText(KEY_ADMIN, baseline.get(KEY_ADMIN));
        setText(KEY_PASSWORD, baseline.get(KEY_PASSWORD));
    }

    private void setFieldsEnabled(boolean enabled) {
        for (PropertyRow row : rows) {
            row.input.setEnabled(enabled);
            if (row.valueCombo != null) {
                row.valueCombo.setEnabled(enabled);
            }
        }
        if (addButton != null) {
            addButton.setEnabled(enabled);
        }
        if (addNameCombo != null) {
            addNameCombo.setEnabled(enabled);
        }
        if (addValueField != null) {
            addValueField.setEnabled(enabled);
        }
        updateToolbarStates();
    }

    /**
     * Sets the status display text. The message is plain text: the HTML
     * special characters are escaped so an error message containing
     * {@code <}, {@code >} or {@code &} renders literally (and wraps at the
     * step width, like every other wizard display text).
     */
    private void setStatusText(String text) {
        status.setText(WizardTexts.wrap(WizardTexts.escape(text)));
    }

    private void showError(String text) {
        status.setForeground(GuiColors.getContrastRed());
        setStatusText(text);
        setStatusIcon(false);
        busy.setVisible(running);
        updateToolbarStates();
    }

    private void showSuccess(String text) {
        status.setForeground(GuiColors.getStatusConsistent());
        setStatusText(text);
        setStatusIcon(true);
        busy.setVisible(running);
        updateToolbarStates();
    }

    private void showInfo(String text) {
        status.setForeground(GuiColors.getFaintText());
        setStatusText(text);
        setStatusIcon(false);
        busy.setVisible(running);
        updateToolbarStates();
    }

    private void setStatusIcon(boolean success) {
        if (features.statusIcon()) {
            statusIcon.setIcon(success ? successIcon() : errorIcon());
        }
    }

    /** The shared success validation icon (the database panels' VALIDATION_SUCCESS entry). */
    private static Icon successIcon() {
        return IconFontCache.buildIcon(FontAwesome.CHECK_CIRCLE, GuiConstants.getHelpIconSize(), GuiColors.getApplied());
    }

    /** The shared error validation icon (the database panels' VALIDATION_ERROR entry). */
    private static Icon errorIcon() {
        return IconFontCache.buildIcon(FontAwesome.TIMES_CIRCLE, GuiConstants.getHelpIconSize(), GuiColors.getContrastRed());
    }

    /** The per-row parameter help button (the MariaDB panel's per-property help pattern). */
    private HelpButton createRowHelp(String key, String labelText) {
        HelpButton help = new HelpButton();
        help.setToolTipText("Information about " + labelText);
        help.addActionListener(e -> showParameterHelp(help, key, labelText));
        return help;
    }

    /** The per-row parameter help content (the MariaDB panel's per-property help pattern). */
    private void showParameterHelp(JComponent owner, String key, String labelText) {
        String description;
        if (PostgresProfile.CFG_PORT.equals(key)) {
            description = "The TCP port on which the PostgreSQL server listens for connections. "
                    + "The documented default is " + PostgresProfile.DEFAULT_PORT + ".";
        } else if (KEY_ADMIN.equals(key)) {
            description = "The superuser role created by initdb (the profile's administrator). "
                    + "The default is postgres. The wizard uses it for the database and user steps.";
        } else if (KEY_PASSWORD.equals(key)) {
            description = "The password for the superuser role. It must not be empty; the wizard "
                    + "stores it in the profile metadata and uses it for the database and user steps.";
        } else {
            description = "A PostgreSQL server parameter written to postgresql.conf during initialization. "
                    + "Consult the PostgreSQL documentation for supported values.";
            String defaultValue = PostgresProfile.KNOWN_DEFAULTS.get(key);
            if (defaultValue != null) {
                description += " The documented default is " + defaultValue + ".";
            }
        }
        HelpDialog.show(owner, labelText, HelpDialog.profileContent(labelText, description));
    }

    @Override
    public boolean confirmExit(Window parent, WizardContext context) {
        return !running;
    }

    @Override
    public void onExit(WizardContext context) {
        if (profile != null && profile.isStep2Completed()) {
            context.setAdminUsername(profile.getAdminUsername());
            context.setAdminPassword(profile.getAdminPassword());
            context.setDbPort(Integer.parseInt(profile.getPort()));
        }
    }

    @Override
    public void bindContext(WizardContext context) {
        this.context = context;
    }

    @Override
    public void addChangeListener(Consumer<WizardContext> listener) {
        listeners.add(listener);
    }

    private void fireChanged() {
        for (Consumer<WizardContext> listener : listeners) {
            listener.accept(context);
        }
    }

    /**
     * Editable combo whose editor is the row's text field; survives look-and-feel
     * changes (the default UI swap would replace the field-backed editor).
     */
    private static final class ValueCombo extends JComboBox<String> {
        private javax.swing.ComboBoxEditor retainedEditor;
        private boolean rebuilding;

        @Override
        public void updateUI() {
            boolean was = rebuilding;
            rebuilding = true;
            try {
                super.updateUI();
                if (retainedEditor != null) {
                    ((JComponent) retainedEditor.getEditorComponent()).setBorder(null);
                    setEditor(retainedEditor);
                    ConfigurationUtils.styleComboEditor(this);
                }
            } finally {
                rebuilding = was;
            }
        }
    }

    private record SearchMatch(PropertyRow row, int start, int length) {
    }

    /** One editor row: the label, the value input and its optional trailing controls. */
    private static final class PropertyRow {
        final String key;
        final String labelText;
        final SearchMatchLabel label;
        /** The value field (the single source of truth: {@code JTextField} / {@code JPasswordField}). */
        final JComponent input;
        /** The optional suggestion dropdown wrapping the field (null for the password row). */
        final JComboBox<String> valueCombo;
        final JButton remove;
        final JPanel actionPanel;
        final HelpButton help;
        final RowTablePanel.RowSeparator separator;
        final boolean removable;

        PropertyRow(String key, String labelText, SearchMatchLabel label, JComponent input, JComboBox<String> valueCombo,
                JButton remove, JPanel actionPanel, HelpButton help, RowTablePanel.RowSeparator separator,
                boolean removable) {
            this.key = key;
            this.labelText = labelText;
            this.label = label;
            this.input = input;
            this.valueCombo = valueCombo;
            this.remove = remove;
            this.actionPanel = actionPanel;
            this.help = help;
            this.separator = separator;
            this.removable = removable;
        }

        /** The component displayed in the value column (the dropdown when present, else the field). */
        JComponent visibleInput() {
            return valueCombo != null ? valueCombo : input;
        }

        /** The table components making up this row, shown or hidden together by the filters. */
        List<JComponent> parts() {
            List<JComponent> parts = new ArrayList<>(5);
            parts.add(label);
            parts.add(visibleInput());
            if (actionPanel != null) {
                parts.add(actionPanel);
            }
            if (help != null) {
                parts.add(help);
            }
            parts.add(separator);
            return parts;
        }

        /**
         * Shows or hides the whole row (every table component that belongs to it).
         * When the field is wrapped in a dropdown, the field's own visibility flag
         * must be toggled too: {@code isVisible()} reports only a component's own
         * flag, so hiding the combo alone would leave the field "visible".
         */
        void setVisible(boolean visible) {
            parts().forEach(part -> part.setVisible(visible));
            if (valueCombo != null) {
                input.setVisible(visible);
            }
        }
    }
}