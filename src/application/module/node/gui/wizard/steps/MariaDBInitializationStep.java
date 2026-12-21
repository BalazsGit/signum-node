package application.module.node.gui.wizard.steps;

import application.module.database.gui.MariaDBLegacyProfilePanel;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import jiconfont.icons.font_awesome.FontAwesome;
import net.miginfocom.swing.MigLayout;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.ScrollPaneConstants;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * MariaDB profile wizard step — <b>Initialize the database</b> (the {@code my.ini}
 * configuration: port, data directory, parameters) of the profile being created.
 * <p>
 * This is the step that follows the "Download &amp; Install" step: the engine has already
 * been downloaded/extracted into the profile folder, and this step configures and
 * initializes the local instance. It embeds the <b>existing</b> Database-module
 * initialization content ({@link MariaDBLegacyProfilePanel#initializeContent(String)} —
 * the same {@code my.ini} editor the full configuration surface uses, in
 * {@link MariaDBLegacyProfilePanel.Mode#INITIALIZE_ONLY} scope, so the wizard does not
 * duplicate that UI).
 * </p>
 * <p>
 * Initialization is required before proceeding. The primary wizard button starts it,
 * then saves any subsequent edits before advancing.
 * </p>
 * <p>
 * The embedded panel factory is injectable so headless unit tests can drive the step
 * without building the heavyweight real panel.
 * </p>
 */
public class MariaDBInitializationStep implements WizardStep {

    /** The step's left/right content inset (px): the visible margin around the
     *  embedded initialization content (the configuration-panel style). */
    private static final int STEP_SIDE_INSET_PX = 16;
    /** The step's top/bottom border (px). */
    private static final int STEP_BORDER_PX = 4;

    private final JPanel panel = new JPanel(new BorderLayout(0, 8)) {
        @Override
        public Dimension getPreferredSize() {
            return new Dimension(super.getMinimumSize().width, super.getPreferredSize().height);
        }
    };
    private final JPanel embeddedSlot = new JPanel(new BorderLayout());
    private final EmbeddedPanelFactory embeddedFactory;
    private final Predicate<MariaDBLegacyProfilePanel> currentProfileCheck;

    private String currentProfileName = null;
    private String builtForProfileName;
    private boolean built = false;
    private JComponent embeddedPanel;
    private WizardContext boundContext;
    private final List<Consumer<WizardContext>> changeListeners = new ArrayList<>();

    /** Production wiring: the real Database-module initialization content. */
    public MariaDBInitializationStep() {
        this(MariaDBInitializationStep::defaultEmbeddedPanel);
    }

    /**
     * @param embeddedFactory builds the initialization UI for the (in-progress) profile
     *                        name (SSOT: the Database module's own panel)
     */
    public MariaDBInitializationStep(EmbeddedPanelFactory embeddedFactory) {
        this(embeddedFactory, panel -> true);
    }

    public MariaDBInitializationStep(EmbeddedPanelFactory embeddedFactory,
            Predicate<MariaDBLegacyProfilePanel> currentProfileCheck) {
        this.embeddedFactory = embeddedFactory;
        this.currentProfileCheck = currentProfileCheck;

        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(STEP_BORDER_PX, STEP_SIDE_INSET_PX,
                STEP_BORDER_PX, STEP_SIDE_INSET_PX));

        // The embedded row tables carry the shared 10 px content inset
        // (ConfigurationUtils.ROW_TABLE_PANEL_LAYOUT), so the intro text keeps the
        // same left inset: the heading, the status line and the property labels
        // stay on one shared left edge instead of the text sitting 10 px left.
        JPanel introduction = new JPanel(new MigLayout("fillx, wrap, insets 0 10", "[grow]", "[]28[]"));
        introduction.setOpaque(false);
        JEditorPane heading = WizardTexts.responsiveHeading("Initialize the database");
        heading.setMinimumSize(new Dimension(0, 0));
        introduction.add(heading, "growx");
        JEditorPane intro = WizardTexts.responsiveInfo(
                "Configure the port, data directory and other settings for this MariaDB instance.<br>"
                        + "Initialize the database when ready.");
        intro.setMinimumSize(new Dimension(0, 0));
        introduction.add(intro, "growx");
        panel.add(introduction, BorderLayout.NORTH);

        embeddedSlot.setOpaque(false);
        panel.add(embeddedSlot, BorderLayout.CENTER);
    }

    /** The SSOT initialization UI (the Database module's own {@code my.ini} editor). */
    public static JComponent defaultEmbeddedPanel(String profileName) {
        return MariaDBLegacyProfilePanel.initializeContent(profileName);
    }

    /** Lazily builds the embedded initialization panel for the current profile. */
    private void ensureEmbeddedPanel() {
        if (built && Objects.equals(builtForProfileName, currentProfileName)
                && (!(embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel)
                    || currentProfileCheck.test(mariaDBPanel))) {
            if (embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel) {
                mariaDBPanel.refreshInitializationState();
            }
            return;
        }
        if (embeddedPanel instanceof MariaDBLegacyProfilePanel oldPanel) {
            oldPanel.setStateChangeCallback(null);
        }
        embeddedSlot.removeAll();
        // The embedded content panel already carries its own inner vertical
        // scroll surface. The outer pane scrolls horizontally when the wizard
        // is narrowed below the content's minimum width — its minimum tracks
        // the content's minimum (a plain JScrollPane reports a near-zero one),
        // so the dialog surfaces a horizontal scrollbar instead of squeezing
        // the content and clipping its right edge.
        embeddedPanel = embeddedFactory.create(currentProfileName);
        if (embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel) {
            mariaDBPanel.setStateChangeCallback(this::fireChangeListeners);
        }
        JScrollPane scroll = new JScrollPane(embeddedPanel,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED) {
            @Override
            public Dimension getMinimumSize() {
                Dimension size = super.getMinimumSize();
                JViewport viewport = getViewport();
                Component view = (viewport == null) ? null : viewport.getView();
                if (view != null) {
                    size.width = Math.max(size.width, view.getMinimumSize().width);
                    size.height = Math.max(size.height, view.getMinimumSize().height);
                }
                return size;
            }
        };
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setOpaque(false);
        embeddedSlot.add(scroll, BorderLayout.CENTER);
        built = true;
        builtForProfileName = currentProfileName;
        panel.revalidate();
        panel.repaint();
    }

    @Override
    public String getId() {
        return "mariadb-initialization";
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

    @Override
    public String validate(WizardContext context) {
        String name = context == null ? null : context.getName();
        if (name == null || name.isBlank()) {
            return "The profile name is missing — go back and name the profile.";
        }
        // Attach session (follow-up plan §2): the profile already exists — the
        // initialization gate does not apply (we never initialize on selection).
        if (context.isAttachToExistingProfile()) {
            return null;
        }
        if (!(embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel)
                || !Objects.equals(builtForProfileName, name)
                || mariaDBPanel.getProfile() == null || !mariaDBPanel.getProfile().isInstanceInitialized()) {
            return "Initialize the database before continuing.";
        }
        return null;
    }

    @Override
    public void onEnter(WizardContext context) {
        boundContext = context;
        currentProfileName = context == null ? null : context.getName();
        ensureEmbeddedPanel();
    }

    @Override
    public void bindContext(WizardContext context) {
        boundContext = context;
    }

    @Override
    public void addChangeListener(Consumer<WizardContext> listener) {
        changeListeners.add(listener);
    }

    private void fireChangeListeners() {
        for (Consumer<WizardContext> listener : changeListeners) {
            listener.accept(boundContext);
        }
    }

    @Override
    public String getPrimaryButtonLabel(WizardContext context) {
        // Attach session (follow-up plan §2): no initialize action — the
        // profile already exists, so normal navigation applies.
        if (context != null && context.isAttachToExistingProfile()) {
            return null;
        }
        boolean unsaved = embeddedPanel instanceof MariaDBLegacyProfilePanel panel
                && panel.getProfile() != null && panel.hasUnsavedInitializationValues();
        boolean initialized = embeddedPanel instanceof MariaDBLegacyProfilePanel panel
                && panel.getProfile() != null && panel.getProfile().isInstanceInitialized();
        if (!initialized) {
            return unsaved ? "Save & Initialize Database" : "Initialize Database";
        }
        return unsaved ? "Save & Next" : null;
    }

    @Override
    public boolean performPrimaryAction(Window parent, WizardContext context) {
        if (!(embeddedPanel instanceof MariaDBLegacyProfilePanel mariaDBPanel)
                || !Objects.equals(builtForProfileName, context.getName())
                || mariaDBPanel.getProfile() == null) {
            return true;
        }
        if (!mariaDBPanel.getProfile().isInstanceInitialized()) {
            mariaDBPanel.triggerInitialization();
            return true;
        }
        return mariaDBPanel.hasUnsavedInitializationValues() && !mariaDBPanel.saveInitializationValues();
    }

    /**
     * Builds the initialization UI for the (in-progress) profile name.
     *
     * @param profileName the profile to initialize (its {@code my.ini})
     * @return the initialization UI to embed in the step
     */
    @FunctionalInterface
    public interface EmbeddedPanelFactory {

        /**
         * @param profileName the profile to initialize
         * @return the initialization UI to embed in the step
         */
        JComponent create(String profileName);
    }
}