package application.module.node.gui.wizard.steps;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.module.node.profile.ProfileNameSuggester;
import application.utils.gui.ConfigurationUtils;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.Color;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * PostgreSQL profile wizard step 1 — the profile name (suggested or custom).
 * Mirrors {@link MariaDBProfileNameStep} for the PostgreSQL engine: the name is
 * decided first (it identifies the profile and its convention area
 * {@code ./database/PostgreSQL/<name>/}). The suggested name is the
 * {@code postgresql} base made unique with the {@code _NN} suffix convention
 * (SSOT: {@link ProfileNameSuggester#nextAvailableName}) against the existing
 * PostgreSQL profiles; a custom name is free text, live-validated. The choice
 * is mirrored into the shared context live; the final name lands in
 * {@link WizardContext#setName} on exit / finish. The "taken names" source is
 * injectable so headless tests can drive the step without the real
 * {@code ./database} tree.
 */
public class PostgresProfileNameStep implements WizardStep {

    /** The suggested-name base of a new PostgreSQL profile (the {@code _NN} suffix convention applies). */
    public static final String SUGGESTED_NAME_BASE = "postgresql";

    private final JPanel panel = new JPanel(new java.awt.BorderLayout()) {
        @Override
        public java.awt.Dimension getPreferredSize() {
            java.awt.Dimension d = super.getPreferredSize();
            return new java.awt.Dimension(0, d.height);
        }
    };
    private final JPanel content = new JPanel();
    private final JRadioButton suggestedRadio = new JRadioButton("Use suggested name", true);
    private final JRadioButton customRadio = new JRadioButton("Custom name");
    private final JTextField nameField = new JTextField(24);
    private final javax.swing.JEditorPane statusLabel = WizardTexts.info("");
    private final Supplier<Set<String>> takenNames;

    /** Live navigation context (bound by the controller; null in standalone use). */
    private WizardContext boundContext = null;
    private final List<Consumer<WizardContext>> changeListeners = new ArrayList<>();
    private boolean programmaticChange = false;
    private String suggestedName;

    /** Production wiring: the existing PostgreSQL profiles as the taken names. */
    public PostgresProfileNameStep() {
        this(PostgresProfileNameStep::repositoryTakenNames);
    }

    /** @param takenNames source of the existing PostgreSQL profile names (injectable for tests). */
    public PostgresProfileNameStep(Supplier<Set<String>> takenNames) {
        this.takenNames = takenNames;
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        panel.setOpaque(false);
        javax.swing.JEditorPane title = WizardTexts.heading("Name the profile");
        title.setAlignmentX(0f);
        title.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        content.add(title);
        javax.swing.JEditorPane blankLine = WizardTexts.info("");
        blankLine.setAlignmentX(0f);
        blankLine.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        content.add(blankLine);
        content.add(Box.createVerticalStrut(12));
        javax.swing.JTextArea info = createInfoArea(
                "The profile name identifies the PostgreSQL profile and its convention area "
                        + "(./database/PostgreSQL/<name>/).");
        info.setAlignmentX(0f);
        content.add(info);
        content.add(Box.createVerticalStrut(6));
        ButtonGroup group = new ButtonGroup();
        group.add(suggestedRadio);
        group.add(customRadio);
        suggestedRadio.addActionListener(e -> {
            if (programmaticChange) return;
            suggestedRadio.setSelected(true);
            customRadio.setSelected(false);
            updateNameField();
            updateStatus();
            fireChange();
        });
        customRadio.addActionListener(e -> {
            if (programmaticChange) return;
            customRadio.setSelected(true);
            suggestedRadio.setSelected(false);
            updateNameField();
            nameField.requestFocusInWindow();
            updateStatus();
            fireChange();
        });
        suggestedRadio.setAlignmentX(0f);
        customRadio.setAlignmentX(0f);
        ConfigurationUtils.styleInputComponent(nameField);
        nameField.setAlignmentX(0f);
        nameField.setMaximumSize(new java.awt.Dimension(WizardTexts.STEP_WRAP_WIDTH,
                nameField.getPreferredSize().height));
        statusLabel.setAlignmentX(0f);
        nameField.setEnabled(false);
        content.add(suggestedRadio);
        content.add(customRadio);
        content.add(Box.createVerticalStrut(12));
        content.add(nameField);
        content.add(statusLabel);
        panel.add(content, java.awt.BorderLayout.NORTH);
        nameField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { if (!programmaticChange) { onChanged(); } }
            @Override public void removeUpdate(DocumentEvent e) { if (!programmaticChange) { onChanged(); } }
            @Override public void changedUpdate(DocumentEvent e) { if (!programmaticChange) { onChanged(); } }
        });
    }

    /** The production taken-names source (SSOT: the database-module discovery). */
    private static Set<String> repositoryTakenNames() {
        return new HashSet<>(
                DatabaseConfigurationUtils.getProfileNames(null, DatabaseEngine.POSTGRESQL.toString()));
    }

    private static javax.swing.JTextArea createInfoArea(String text) {
        javax.swing.JTextArea area = new javax.swing.JTextArea(text);
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setBorder(null);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        application.utils.gui.GuiFontManager.applyDefaultFont(area);
        return area;
    }

    private void onChanged() {
        updateStatus();
        fireChange();
    }

    /**
     * Reflects the current choice in the name field (its single display of the
     * name). Programmatic — guarded so the field's document listener does not
     * fire a spurious change.
     */
    private void updateNameField() {
        programmaticChange = true;
        try {
            if (suggestedRadio.isSelected()) {
                nameField.setText(resolveSuggested(boundContext));
                nameField.setEnabled(false);
            } else {
                nameField.setEnabled(true);
            }
        } finally {
            programmaticChange = false;
        }
    }

    /** Refreshes the (red) validation feedback line; blank while the name is valid. */
    private void updateStatus() {
        String error = validate(boundContext);
        if (error != null) {
            statusLabel.setForeground(Color.RED);
            statusLabel.setText(WizardTexts.wrap(WizardTexts.escape(error)));
        } else {
            Color c = UIManager.getColor("Label.foreground");
            statusLabel.setForeground(c != null ? c : Color.BLACK);
            statusLabel.setText(WizardTexts.wrap(""));
        }
    }

    /**
     * The suggested name for the given context: the {@code postgresql} base made
     * unique against the taken names (the SSOT suffix convention). The initial
     * suggestion remains stable throughout this wizard session.
     */
    public String resolveSuggested(WizardContext context) {
        if (suggestedName == null) {
            suggestedName = context != null && context.getCustomName() == null && context.getName() != null
                    ? context.getName()
                    : ProfileNameSuggester.nextAvailableName(SUGGESTED_NAME_BASE, takenNames.get());
        }
        return suggestedName;
    }

    /** Resolves the profile name for the current UI state (custom or suggested). */
    public String resolveName(WizardContext context) {
        if (customRadio.isSelected()) {
            return nameField.getText().trim();
        }
        return resolveSuggested(context);
    }

    public boolean isCustomName() {
        return customRadio.isSelected();
    }

    public String getCustomName() {
        return nameField.getText().trim();
    }

    /**
     * Prefills the name field with the given custom name (selects the "Custom
     * name" option). Programmatic — the listeners are guarded against spurious
     * change events.
     *
     * @param name the profile name to prefill (non-null, non-blank)
     * @throws IllegalArgumentException when {@code name} is null or blank
     */
    public void prefillName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("The prefilled name must not be blank");
        }
        programmaticChange = true;
        try {
            customRadio.setSelected(true);
            suggestedRadio.setSelected(false);
            nameField.setText(name.trim());
            nameField.setEnabled(true);
        } finally {
            programmaticChange = false;
        }
        updateStatus();
        fireChange();
    }

    @Override
    public String getId() {
        return "postgresql-profile-name";
    }

    @Override
    public String getTitle() {
        return "Profile name";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.TAG;
    }

    @Override
    public JComponent getPanel() {
        return panel;
    }

    @Override
    public String validate(WizardContext context) {
        String name = resolveName(context);
        if (name.isEmpty()) {
            return "Profile name is required.";
        }
        if (!DatabaseConfigurationUtils.isValidProfileName(name)) {
            return "Invalid profile name '" + name + "' (use letters, digits, '-' or '_', "
                    + "starting with a letter or '_').";
        }
        if (takenNames.get().contains(name)
                && (context == null || !context.getSessionDbProfilesCreated().contains(name))) {
            return "A PostgreSQL profile named '" + name + "' already exists.";
        }
        return null;
    }

    @Override
    public void onExit(WizardContext context) {
        String name = resolveName(context);
        context.setCustomName(customRadio.isSelected() ? nameField.getText().trim() : null);
        context.setName(name);
    }

    @Override
    public void onEnter(WizardContext context) {
        updateNameField();
        updateStatus();
    }

    @Override
    public void bindContext(WizardContext context) {
        this.boundContext = context;
        // Pre-fill the name field with the live suggested name (read-only) as
        // soon as the context is bound. The first step is shown without an
        // onEnter call (only subsequent navigation triggers it).
        updateNameField();
    }

    @Override
    public void addChangeListener(Consumer<WizardContext> listener) {
        if (listener != null) {
            changeListeners.add(listener);
        }
    }

    private void fireChange() {
        if (boundContext == null) {
            return;
        }
        String name = resolveName(boundContext);
        boundContext.setCustomName(customRadio.isSelected() ? nameField.getText().trim() : null);
        boundContext.setName(name);
        for (Consumer<WizardContext> listener : changeListeners) {
            listener.accept(boundContext);
        }
    }
}
