package application.module.node.gui.wizard;

import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.Point;
import java.util.function.Consumer;

/**
 * The shared modal setup-wizard shell: step panels + Back / Next(Finish) / Cancel.
 * <p>
 * Navigation state is owned by the wizard's {@link WizardNavigation} state
 * machine; this class only renders the current step, delegates validation to
 * the navigation and runs the wizard-specific <b>create action</b> on finish
 * (the node wizard persists the node profile via
 * {@link WizardFinish#createProfile}; the MariaDB wizard delegates to the
 * server-database profile SSOT). The step's
 * {@link WizardStep#confirmExit} hook is consulted before leaving a step (and
 * before finishing); on successful finish the {@code onFinished} callback
 * (e.g. {@code NodePanel::addProfileTab} /
 * {@code MariaDBPanel::addProfileTab}) is invoked.
 * </p>
 * <p>
 * The window title is derived from the wizard's title base plus the resolved
 * profile name ({@link #fullTitle(WizardContext)} — overridable, the node
 * wizard appends the network); the "Step X of Y — Title" indicator follows the
 * navigation's <b>effective</b> (auto-skip filtered) step sequence and is
 * refreshed on live context changes without requesting focus.
 * </p>
 */
public class SetupWizardDialog extends JDialog {

    /**
     * The finish-time create action of a wizard (the single headless entry
     * point that persists the profile from the collected
     * {@link WizardContext} — AD-03). Checked exceptions are allowed (the
     * node profile persistence throws {@code Exception}).
     */
    @FunctionalInterface
    public interface CreateAction {

        /**
         * Creates the profile from the (validated, complete) context.
         *
         * @param context the wizard's shared state
         * @return the created profile name
         * @throws Exception on validation failure or persistence failure
         */
        String create(WizardContext context) throws Exception;
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(SetupWizardDialog.class);

    /** Horizontal outer inset of the wizard content pane (px, per side). */
    private static final int DIALOG_HORIZONTAL_INSETS_PX = 16;

    /** Minimum dialog width (px) — below this the content is too narrow to be usable. */
    private static final int MIN_DIALOG_WIDTH_PX = 360;

    /** Minimum dialog height (px). */
    private static final int MIN_DIALOG_HEIGHT_PX = 420;

    /** Default dialog width (px). */
    private static final int DEFAULT_DIALOG_WIDTH_PX = 780;

    /** Default dialog height (px). */
    private static final int DEFAULT_DIALOG_HEIGHT_PX = 640;

    private final WizardNavigation navigation;
    /** The step wrappers (one per step id) — swapped into {@link #stepsPanel} on show. */
    private final java.util.Map<String, JComponent> stepWrappers = new java.util.LinkedHashMap<>();
    private final JPanel stepsPanel = new JPanel(new BorderLayout());
    private final JScrollPane stepsScroll = new JScrollPane(stepsPanel,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    private final JLabel stepIndicator = new JLabel();
    private final JLabel headerIconLabel = new JLabel();
    private final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
    private final JButton backButton = new JButton("Back");
    private final JButton nextButton = new JButton("Next");
    private final JButton cancelButton = new JButton("Cancel");
    private final CreateAction createAction;
    private final Consumer<String> onFinished;
    private final String titleBase;

    /**
     * @param parent     parent frame (may be null)
     * @param titleBase  the wizard's title base (e.g. "Create Node Profile")
     * @param navigation the wizard's navigation state machine (must not be null)
     * @param createAction the finish-time create action (must not be null)
     * @param onFinished called with the created profile name after a successful
     *                   finish (may be null)
     */
    protected SetupWizardDialog(Frame parent, String titleBase, WizardNavigation navigation,
                                CreateAction createAction, Consumer<String> onFinished) {
        super(parent, titleBase, true);
        if (navigation == null) {
            throw new IllegalArgumentException("navigation must not be null");
        }
        if (createAction == null) {
            throw new IllegalArgumentException("createAction must not be null");
        }
        this.titleBase = titleBase;
        this.navigation = navigation;
        this.createAction = createAction;
        this.onFinished = onFinished;
        // Live context changes (e.g. the profile name, an engine radio) alter
        // which steps are visible — refresh the "Step X of Y" indicator and the
        // title bar without disturbing focus (no card switch, no focus request).
        this.navigation.addChangeListener(ctx -> updateIndicator());
        initialize();
        showStep();
    }

    /** The wizard's navigation state machine (same-package access for tests). */
    protected WizardNavigation getNavigation() {
        return navigation;
    }

    /** @return the wizard's title base (e.g. "Create Node Profile"). */
    protected String getTitleBase() {
        return titleBase;
    }

    /**
     * The window title for the current context: the title base plus the
     * resolved profile name ({@code null}/blank: the base alone). Subclasses
     * may append wizard-specific details (the node wizard adds the network).
     */
    protected String fullTitle(WizardContext context) {
        String name = context == null ? null : context.getName();
        if (name == null || name.isBlank()) {
            return titleBase;
        }
        return titleBase + " — " + name;
    }

    /** Cancellation hook (default: nothing to clean up — the profile is created only on Finish). */
    protected void onCanceled() {
    }

    private void initialize() {
        setLayout(new net.miginfocom.swing.MigLayout(
                "fill, insets 12 " + DIALOG_HORIZONTAL_INSETS_PX + " 12 " + DIALOG_HORIZONTAL_INSETS_PX + ", wrap",
                "[grow]", "[]8[grow]8[]"));
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(DEFAULT_DIALOG_WIDTH_PX, DEFAULT_DIALOG_HEIGHT_PX);
        setLocationRelativeTo(getParent());

        // Row 1: step indicator (icon + "Step x of Y — Title")
        stepIndicator.setFont(GuiFontManager.getBoldScaledDefaultFont(WizardStep.KEYWORD_FONT_SCALE));
        JPanel indicatorPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        indicatorPanel.setOpaque(false);
        headerIconLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
        indicatorPanel.add(headerIconLabel);
        indicatorPanel.add(stepIndicator);
        add(indicatorPanel);

        // Row 2: scrollable step content (grows vertically)
        stepsPanel.setBorder(BorderFactory.createEmptyBorder());
        for (WizardStep step : navigation.getSteps()) {
            JPanel wrapper = new JPanel(new BorderLayout());
            wrapper.add(step.getPanel(), BorderLayout.CENTER);
            stepWrappers.put(step.getId(), wrapper);
        }
        stepsScroll.setBorder(BorderFactory.createEmptyBorder());
        add(stepsScroll, "grow");

        // Row 3: action buttons
        buttons.setOpaque(false);
        backButton.setFocusable(false);
        nextButton.setFocusable(false);
        cancelButton.setFocusable(false);
        // Back navigation consults the same exit confirmation as Next / Finish
        // (follow-up plan §2.2): a step with pending edits can offer
        // save / discard / cancel before the wizard leaves it. The default
        // hook allows the exit, so existing steps are unaffected.
        backButton.addActionListener(e -> {
            if (!navigation.currentStep().confirmExit(this, navigation.getContext())) {
                return;
            }
            navigation.back();
            showStep();
        });
        nextButton.addActionListener(e -> handleNext());
        cancelButton.addActionListener(e -> handleCancel());
        buttons.add(backButton);
        buttons.add(nextButton);
        buttons.add(cancelButton);
        add(buttons, "growx");

        setMinimumSize(new Dimension(MIN_DIALOG_WIDTH_PX, MIN_DIALOG_HEIGHT_PX));

        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                handleCancel();
            }
        });
    }

    /** Shows the navigation's current step and updates indicator/button states. */
    protected void showStep() {
        WizardStep step = navigation.currentStep();
        // Swap in the current step's wrapper (the panel's preferred size then
        // follows the VISIBLE step — the vertical scrollbar only appears when
        // this step's content really does not fit).
        stepsPanel.removeAll();
        JComponent wrapper = stepWrappers.get(step.getId());
        if (wrapper != null) {
            stepsPanel.add(wrapper, BorderLayout.CENTER);
        }
        stepsScroll.getViewport().setViewPosition(new Point(0, 0));
        stepsPanel.revalidate();
        stepsPanel.repaint();
        FontAwesome headerIcon = step.getHeaderIcon() != null
                ? step.getHeaderIcon() : FontAwesome.INFO_CIRCLE;
        headerIconLabel.setIcon(IconFontSwing.buildIcon(headerIcon, GuiConstants.ICON_SIZE_DIALOG,
                GuiColors.getButtonIcon()));
        backButton.setEnabled(!navigation.isFirstStep());
        updateIndicator();
        nextButton.requestFocusInWindow();
    }

    /**
     * Refreshes the "Step X of Y — Title" indicator, the Next/Finish label
     * and the <b>title bar (the chosen profile name)</b> from the navigation's
     * <b>effective</b> step sequence, so auto-skipped steps are never counted.
     * Also called on live context changes — it deliberately does NOT request
     * focus, so the user's interaction with the step's controls is not
     * interrupted.
     */
    private void updateIndicator() {
        WizardStep step = navigation.currentStep();
        stepIndicator.setText("Step " + navigation.getCurrentVisibleIndex() + " of "
                + navigation.getVisibleStepCount() + " — " + step.getTitle());
        // A step may override the primary button label with a step-specific action
        // (e.g. the database-installation step shows "Download & Install" until the
        // engine is installed). When no custom label is declared the default
        // "Next"/"Finish" is kept.
        String custom = step.getPrimaryButtonLabel(navigation.getContext());
        nextButton.setText(custom != null && !custom.isBlank() ? custom
                : (navigation.isLastStep() ? "Finish" : "Next"));
        // A step with a custom primary action may hold the button disabled until
        // the action is actually possible (e.g. the database-installation step
        // while the version list is still being fetched). The state-change
        // refresh re-evaluates this and re-enables the button when ready.
        nextButton.setEnabled(custom == null || custom.isBlank()
                || step.isPrimaryActionEnabled(navigation.getContext()));
        setTitle(fullTitle(navigation.getContext()));
        updateMinimumDialogSize();
    }

    /**
     * Keeps the wizard's minimum width large enough for the current action
     * buttons so Back / primary / Cancel are never clipped when narrowed.
     */
    private void updateMinimumDialogSize() {
        java.awt.Insets frameInsets = getInsets();
        int buttonsMinWidth = buttons.getPreferredSize().width
                + (DIALOG_HORIZONTAL_INSETS_PX * 2)
                + frameInsets.left + frameInsets.right;
        int minWidth = Math.max(MIN_DIALOG_WIDTH_PX, buttonsMinWidth);
        Dimension currentMin = getMinimumSize();
        if (currentMin == null || currentMin.width != minWidth || currentMin.height != MIN_DIALOG_HEIGHT_PX) {
            setMinimumSize(new Dimension(minWidth, MIN_DIALOG_HEIGHT_PX));
        }
        if (isShowing() && getWidth() < minWidth) {
            setSize(minWidth, getHeight());
        }
    }

    private void handleNext() {
        WizardStep step = navigation.currentStep();
        // A step may declare a step-specific primary action (e.g. "Download & Install"
        // on the database-installation step). When present, run it instead of the
        // default "validate + advance"; the step reports whether to stay (true) or
        // proceed (false, fall through to normal navigation below).
        if (step.getPrimaryButtonLabel(navigation.getContext()) != null
                && step.performPrimaryAction(this, navigation.getContext())) {
            updateIndicator();
            return;
        }
        // On the LAST visible step the button reads "Finish" and completes the
        // wizard. Only then is the profile created — every other click validates
        // and advances, so the final step is actually shown.
        if (navigation.isLastStep()) {
            handleFinish();
            return;
        }
        // The step may ask for an explicit confirmation before leaving
        // (unsaved changes in an embedded editor).
        if (!navigation.currentStep().confirmExit(this, navigation.getContext())) {
            return;
        }
        String error = navigation.next();
        if (error != null) {
            JOptionPane.showMessageDialog(this, error, "Please fix the highlighted input",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        showStep();
    }

    private void handleFinish() {
        // Same exit confirmation on the last step (e.g. unsaved changes in an
        // embedded editor while finishing).
        if (!navigation.currentStep().confirmExit(this, navigation.getContext())) {
            return;
        }
        String error = navigation.finish();
        if (error != null) {
            JOptionPane.showMessageDialog(this, error, "Please fix the highlighted input",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        try {
            String name = createAction.create(navigation.getContext());
            LOGGER.info("Wizard finished: profile '{}' created", name);
            dispose();
            if (onFinished != null) {
                onFinished.accept(name);
            }
        } catch (Exception e) {
            LOGGER.error("Wizard finish failed", e);
            JOptionPane.showMessageDialog(this,
                    "Failed to create the profile:\n" + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Closes the wizard without creating the profile: the profile file is
     * created only on Finish, so a cancel leaves nothing to clean up by
     * default (subclasses may override {@link #onCanceled()} for wizard-specific
     * session cleanup).
     */
    private void handleCancel() {
        onCanceled();
        dispose();
    }
}

