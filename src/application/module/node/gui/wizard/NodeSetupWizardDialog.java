package application.module.node.gui.wizard;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Frame;
import java.util.function.Consumer;

/**
 * Modal node setup-wizard dialog (plan §1.5): the shared
 * {@link SetupWizardDialog} shell (redesign plan D1) driven by the node
 * {@link NodeSetupWizardController} state machine.
 * <p>
 * Navigation state is owned by the controller; this class only renders the
 * current step and delegates validation to the navigation. The wizard's
 * <b>title bar shows the chosen profile name and the network live</b> (the
 * name is decided in the first step and the suggested one follows the later
 * network/engine/port selections). Before leaving a step the step's
 * {@link WizardStep#confirmExit} hook is consulted (the node-configuration
 * step confirms unsaved advanced-editor changes). On successful finish the
 * profile is created via {@link WizardFinish#createProfile} and the
 * {@code onFinished} callback (e.g. {@code NodePanel::addProfileTab}) is
 * invoked; on cancel nothing is written (the profile file is created only on
 * Finish — v2, AD-06).
 * </p>
 */
public class NodeSetupWizardDialog extends SetupWizardDialog {

    private static final Logger LOGGER = LoggerFactory.getLogger(NodeSetupWizardDialog.class);

    /** The wizard's state machine (same-package access for the GUI regression tests). */
    private final NodeSetupWizardController controller;

    /**
     * @param parent     parent frame (may be null)
     * @param onFinished called with the created profile name after a successful finish (may be null)
     */
    public NodeSetupWizardDialog(Frame parent, Consumer<String> onFinished) {
        NodeSetupWizardController navigation = new NodeSetupWizardController();
        super(parent, "Create Node Profile", navigation, WizardFinish::createProfile, onFinished);
        this.controller = navigation;
    }

    /**
     * The node wizard's title carries the <b>network</b> (mainnet / testnet —
     * decided in the first step) next to the profile name:
     * {@code "Create Node Profile (mainnet)"} /
     * {@code "Create Node Profile — name (mainnet)"}.
     */
    @Override
    protected String fullTitle(WizardContext context) {
        return super.fullTitle(context) + " (" + context.getNetwork().getDisplayName() + ")";
    }

    /** The wizard's state machine (same-package access for the GUI regression tests). */
    NodeSetupWizardController getController() {
        return controller;
    }
}
