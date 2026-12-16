package application.module.node.gui.wizard.steps;

import application.module.logging.LoggingProfileRepository;
import application.module.logging.gui.LoggingProfileConfigDialog;
import application.module.node.logging.NodeLoggingProfileCreator;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.config.ModuleIds;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.IconFontCache;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Wizard step (G5) — logging-profile selection for the node being created.
 * <p>
 * The user picks the logging profile the new node will use: an <b>existing</b> profile
 * (combo) or a <b>new</b> one created through the standard new-profile name dialog
 * (the "+" icon button next to the combo — the SAME flow the node/profile/logging
 * panel uses, SSOT {@link NodeLoggingProfileCreator#createProfileFromName}).
 * "(default)" leaves the node on the built-in
 * logging defaults (the finish step then seeds the assignment the same way as every
 * other creation path — SSOT {@code ProfileRuntimeService.seedDefaultLoggingAssignment}).
 * </p>
 * <p>
 * The step is top-anchored (the content sits at the NORTH — the dialog stretches every
 * step panel to the full available height, and a centered BoxLayout would hand the extra
 * space to the stretchable text panes, opening a visible blank gap above the control
 * row — the same structure as the other wizard steps): the keyword heading, the
 * one-sentence description and — directly below it, after a normal 8 px margin — the
 * "+" button and the profile combo. The virtual "(default)" entry is rendered
 * <i>italic</i> (the profile-combo convention for the built-in entry, popup AND
 * collapsed). While a REAL (non-default) profile is selected, the settings /
 * configurations gear below the combo (the same icon button and section gap as the
 * database step's SQLite gear) opens the simple logging-profile configuration surface
 * ({@link LoggingProfileConfigDialog} — the {@code SqliteProfileConfigDialog}'s
 * family, logging-relevant content) for the selected profile.
 * </p>
 * <p>
 * The selected profile is mirrored into the shared {@link WizardContext} on exit; the
 * finish step assigns it to the node (SSOT {@code LoggingAssignmentStore}).
 * </p>
 * <p>
 * The profile listing is behind an injectable hook (the production SSOT is
 * {@link LoggingProfileRepository}) so the headless tests can stub the file I/O and
 * drive the selection without touching the real {@code ./conf} tree.
 * </p>
 */
public class LoggingSelectionStep implements WizardStep {

    /** The combo entry that means "no explicit profile — the built-in defaults apply". */
    public static final String DEFAULT_ENTRY = LoggingProfileRepository.RESERVED_PROFILE_NAME;

    /** The vertical separation between the step's sections — identical for every gap. */
    private static final int SECTION_GAP = 8;

    private final JPanel panel = new JPanel(new BorderLayout()) {
        @Override
        public java.awt.Dimension getPreferredSize() {
            return new java.awt.Dimension(0, super.getPreferredSize().height);
        }
    };
    private final JPanel content = new JPanel();
    private final JComboBox<String> profileCombo = new JComboBox<>();
    private final JButton createButton = new JButton();
    /**
     * The settings / configurations gear below the profile combo (the same icon
     * button the database step's SQLite gear uses): opens the simple logging
     * profile configuration surface for the SELECTED logging profile — visible
     * only while a real (non-default) profile is selected.
     */
    private final JButton loggingConfigBtn = new JButton();

    private WizardContext boundContext;
    private final List<Consumer<WizardContext>> changeListeners = new ArrayList<>();
    private boolean rebuilding = false;

    // ── Injectable SSOT hooks (headless-safe: tests stub the file I/O) ──────
    private Supplier<List<String>> profileNames;
    private Supplier<String> profileCreator;
    /**
     * The opener of the logging-profile configuration surface (injectable — the
     * headless tests stub the modal dialog; the production SSOT is
     * {@link LoggingProfileConfigDialog#show}).
     */
    private BiConsumer<Component, String> profileConfigOpener;

    public LoggingSelectionStep() {
        this.profileNames = this::defaultProfileNames;
        this.profileCreator = () -> NodeLoggingProfileCreator.createProfileFromName(panel);
        this.profileConfigOpener = LoggingProfileConfigDialog::show;
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));

        javax.swing.JEditorPane heading = WizardTexts.responsiveHeading("Logging");
        heading.setAlignmentX(0f);
        heading.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        content.add(heading);

        javax.swing.JEditorPane intro = WizardTexts.responsiveInfo("Choose the logging profile this node will use.");
        intro.setAlignmentX(0f);
        intro.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        content.add(intro);

        // The virtual "(default)" entry reads italic — the profile-combo
        // convention for the built-in entry (the list's font is the stable base;
        // deriveFont(style) REPLACES the style bits, so the cue never leaks onto
        // the other rows).
        profileCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(javax.swing.JList<?> list, Object value,
                    int index, boolean isSelected, boolean cellHasFocus) {
                Component cell = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (cell instanceof JLabel label) {
                    String name = value instanceof String s ? s : String.valueOf(value);
                    label.setText(name);
                    Font baseFont = list.getFont() != null ? list.getFont() : label.getFont();
                    if (baseFont != null) {
                        label.setFont(DEFAULT_ENTRY.equals(name)
                                ? baseFont.deriveFont(Font.ITALIC)
                                : baseFont);
                    }
                    if (ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR
                            && profileCombo.isEnabled() && !profileCombo.isEditable()) {
                        java.awt.Color foreground = isSelected ? list.getSelectionForeground()
                                : javax.swing.UIManager.getColor("List.foreground");
                        label.setForeground(ConfigurationUtils.selectedComboColor(
                                profileCombo, value, foreground, false));
                    }
                }
                return cell;
            }
        });

        // The "+" create-profile icon button (the same flat glyph / style as the
        // database step's and the profile toolbar's New Profile button) next to
        // the profile dropdown, which fills the rest of the row.
        JPanel row = new JPanel(new GridBagLayout());
        row.setOpaque(false);
        row.setAlignmentX(0f);
        // The normal 8 px margin between the description and the control row —
        // folded into the row's own border (a Box strut with the default
        // alignmentX would re-trigger the BoxLayout aggregate-alignment trap
        // that pushes every left-aligned sibling away from x=0).
        row.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        createButton.setFocusable(false);
        createButton.setToolTipText(ConfigurationUtils.profileTooltip(
                "Create and select a logging profile."));
        ConfigurationUtils.styleNewProfileButton(createButton);
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = 0;
        gc.anchor = GridBagConstraints.WEST;
        gc.insets = new Insets(0, 0, 0, 8);
        row.add(createButton, gc);
        gc.gridx = 1;
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.weightx = 1;
        row.add(profileCombo, gc);
        content.add(row);
        // The equal section gap above the settings gear (the same size as the
        // database step's gap above its SQLite gear).
        content.add(Box.createVerticalStrut(SECTION_GAP));

        // The settings / configurations gear — the same icon button the database
        // step's SQLite gear uses (FontAwesome cogs, the standard button-icon
        // size / color): opens the simple logging-profile configuration surface
        // for the SELECTED logging profile (the LoggingProfileConfigDialog —
        // the SQLite dialog's family, logging-relevant content).
        loggingConfigBtn.setFocusable(false);
        loggingConfigBtn.setMargin(new Insets(0, 0, 0, 0));
        loggingConfigBtn.setBorderPainted(false);
        loggingConfigBtn.setFocusPainted(false);
        loggingConfigBtn.setContentAreaFilled(false);
        loggingConfigBtn.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        loggingConfigBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        loggingConfigBtn.setIcon(IconFontCache.buildIcon(FontAwesome.COGS, GuiConstants.getButtonIconSize(),
                GuiColors.getButtonIcon()));
        loggingConfigBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Open the logging profile configuration."));
        loggingConfigBtn.setAlignmentX(0f);
        loggingConfigBtn.addActionListener(e -> openLoggingProfileConfig());
        content.add(loggingConfigBtn);

        // Top-anchored: the dialog stretches the step's root panel to the full
        // available height — NORTH keeps the content at its preferred height
        // (the control row sits directly below the description) and leaves the
        // extra space below (the same structure as the other wizard steps).
        panel.add(content, BorderLayout.NORTH);

        profileCombo.addActionListener(e -> {
            // Keep the selection-dependent cues in sync (the collapsed display
            // font and the gear's visibility) on EVERY selection change —
            // including the repopulate passes.
            updateCollapsedStyle();
            updateConfigBtnVisibility();
            if (!rebuilding) {
                notifyChange();
            }
        });
        profileCombo.addPropertyChangeListener("enabled", e -> updateCollapsedStyle());
        profileCombo.addPropertyChangeListener("editable", e -> updateCollapsedStyle());
        profileCombo.addPropertyChangeListener("UI", e -> updateCollapsedStyle());
        createButton.addActionListener(e -> onCreateClicked());
        updateCollapsedStyle();
        updateConfigBtnVisibility();
    }

    // ------------------------------------------------------------------
    // Default SSOT hooks (production)
    // ------------------------------------------------------------------

    private List<String> defaultProfileNames() {
        try {
            return new LoggingProfileRepository().listProfiles(ModuleIds.NODE);
        } catch (Exception e) {
            throw new IllegalStateException("Could not load logging profiles.", e);
        }
    }

    // ------------------------------------------------------------------
    // Selection
    // ------------------------------------------------------------------

    private void onCreateClicked() {
        String created = profileCreator.get();
        if (created == null || created.isBlank()) {
            return; // the user cancelled the wizard
        }
        if (indexOf(created) < 0) {
            profileCombo.addItem(created);
        }
        profileCombo.setSelectedItem(created);
        notifyChange();
    }

    /** @return the selected logging-profile name, or {@code null} for "(default)". */
    String selectedLoggingProfileName() {
        int i = profileCombo.getSelectedIndex();
        return i <= 0 ? null : (String) profileCombo.getSelectedItem();
    }

    /**
     * Styles the profile selector's COLLAPSED (closed) display font. FlatLaf
     * paints the closed combo's value with the combo's own font, so the popup
     * renderer's italic cue is invisible on the collapsed selector — the cue is
     * applied here, from the L&F base font, on every selection change (a
     * cue-less selection reverts to plain, a stale style never survives).
     */
    private void updateCollapsedStyle() {
        Object selected = profileCombo.getSelectedItem();
        profileCombo.setForeground(ConfigurationUtils.selectedComboColor(profileCombo, selected,
                javax.swing.UIManager.getColor("ComboBox.foreground"), false));
        Font baseFont = javax.swing.UIManager.getFont("ComboBox.font");
        if (baseFont == null) {
            baseFont = profileCombo.getFont();
        }
        if (baseFont == null) {
            return;
        }
        boolean defaultEntry = selected instanceof String s && DEFAULT_ENTRY.equals(s);
        int style = defaultEntry ? Font.ITALIC : Font.PLAIN;
        profileCombo.setFont(style == Font.PLAIN ? baseFont : baseFont.deriveFont(style));
    }

    /**
     * Shows / hides the settings gear: visible only while a REAL (non-default)
     * profile is selected — the built-in "(default)" has no profile file to
     * configure.
     */
    private void updateConfigBtnVisibility() {
        loggingConfigBtn.setVisible(selectedLoggingProfileName() != null);
        loggingConfigBtn.revalidate();
    }

    /** Opens the simple logging-profile configuration surface for the selection. */
    private void openLoggingProfileConfig() {
        String name = selectedLoggingProfileName();
        if (name == null || name.isBlank()) {
            return;
        }
        profileConfigOpener.accept(panel, name);
    }

    private int indexOf(String item) {
        for (int i = 0; i < profileCombo.getItemCount(); i++) {
            if (item.equals(profileCombo.getItemAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** (Re)populates the combo from the profile-name SSOT and restores the selection. */
    private void repopulate(WizardContext context) {
        rebuilding = true;
        try {
            String selected = context == null ? null : context.getSelectedLoggingProfileName();
            profileCombo.removeAllItems();
            profileCombo.addItem(DEFAULT_ENTRY);
            for (String name : profileNames.get()) {
                profileCombo.addItem(name);
            }
            if (selected != null && indexOf(selected) >= 0) {
                profileCombo.setSelectedItem(selected);
            } else {
                profileCombo.setSelectedIndex(0);
            }
        } finally {
            rebuilding = false;
        }
    }

    private void notifyChange() {
        if (boundContext == null) {
            return;
        }
        for (Consumer<WizardContext> listener : changeListeners) {
            if (listener != null) {
                listener.accept(boundContext);
            }
        }
    }

    // ------------------------------------------------------------------
    // WizardStep
    // ------------------------------------------------------------------

    @Override
    public String getId() {
        return "logging-selection";
    }

    @Override
    public String getTitle() {
        return "Logging";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.COG;
    }

    @Override
    public JComponent getPanel() {
        return panel;
    }

    @Override
    public String validate(WizardContext context) {
        return null; // the logging choice is always valid (default is a fine selection)
    }

    @Override
    public boolean autoSkip(WizardContext context) {
        return false; // logging is always a step (the node always gets a logging assignment)
    }

    @Override
    public void bindContext(WizardContext context) {
        this.boundContext = context;
    }

    @Override
    public void addChangeListener(Consumer<WizardContext> listener) {
        if (listener != null) {
            changeListeners.add(listener);
        }
    }

    @Override
    public void onEnter(WizardContext context) {
        repopulate(context);
    }

    @Override
    public void onExit(WizardContext context) {
        context.setSelectedLoggingProfileName(selectedLoggingProfileName());
    }

    // ------------------------------------------------------------------
    // Test hooks / accessors (package-private)
    // ------------------------------------------------------------------

    void setProfileNames(Supplier<List<String>> supplier) {
        this.profileNames = supplier != null ? supplier : this::defaultProfileNames;
    }

    void setProfileCreator(Supplier<String> creator) {
        this.profileCreator = creator != null ? creator : () -> NodeLoggingProfileCreator.createProfileFromName(panel);
    }

    JComboBox<String> getProfileCombo() {
        return profileCombo;
    }

    JButton getCreateButton() {
        return createButton;
    }

    /** @return the settings gear (the logging-profile configuration opener). */
    JButton getLoggingConfigButton() {
        return loggingConfigBtn;
    }

    /**
     * Test hook: replaces the logging-profile configuration opener (null
     * restores the default). Lets the headless tests verify the selection →
     * opener wiring without a modal Swing dialog.
     */
    void setProfileConfigOpener(BiConsumer<Component, String> opener) {
        this.profileConfigOpener = opener != null ? opener : LoggingProfileConfigDialog::show;
    }

    String getSelectedLoggingProfileName() {
        return selectedLoggingProfileName();
    }
}
