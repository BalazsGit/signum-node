package application.module.node.logging;

import application.module.logging.LoggingProfileRepository;
import application.utils.config.ModuleIds;
import application.utils.gui.DialogUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.NewProfileNameDialog;
import jiconfont.icons.font_awesome.FontAwesome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.JOptionPane;
import java.awt.Component;
import java.io.IOException;
import java.util.Properties;

/**
 * The single source of truth for <b>node logging profile creation</b> — the profile
 * files in the logging module's convention area ({@code ./conf/node/logging/}).
 * <p>
 * Two entry points:
 * </p>
 * <ul>
 *   <li>{@link #createProfile(String, String, String)} — the single headless file
 *       write (name + root/file log levels). This is the only place the profile file
 *       is written; the GUI never persists it directly (plan AD-03, the same pattern
 *       as the database-profile wizards).</li>
 *   <li>{@link #createProfileFromName(java.awt.Component)} — the standard "new
 *       profile" flow shared with the node/profile/logging panel
 *       ({@code ModuleLoggingProfilePanel}): the shared
 *       {@code NewProfileNameDialog} name prompt (the suggested
 *       {@code "my-profile"} name), the reserved-name protection, the
 *       Overwrite/Cancel confirmation when the name already exists, and creation
 *       with the module's default levels ({@value #DEFAULT_LEVEL}).</li>
 * </ul>
 * <p>
 * The node only <i>references</i> a created profile (its assignment is written by
 * the node setup wizard's finish step, SSOT {@code LoggingAssignmentStore}) — the
 * profile itself is an independent logging-module entity.
 * </p>
 * <p>
 * {@link #createProfile} is headless-safe and unit-testable without the GUI;
 * {@link #createProfileFromName(java.awt.Component)} is the modal GUI flow (its
 * dialogs marshal themselves to the event dispatch thread).
 * </p>
 */
public final class NodeLoggingProfileCreator {

    private static final Logger LOGGER = LoggerFactory.getLogger(NodeLoggingProfileCreator.class);

    /** The default (root) log level of a new logging profile. */
    public static final String DEFAULT_LEVEL = "INFO";

    /** The suggested name of the standard new-profile dialog (the panel's convention). */
    private static final String SUGGESTED_NAME = "my-profile";

    /** The node profile's root logger level key (log4j2). */
    private static final String ROOT_LEVEL_KEY = "rootLogger.level";

    /** The node profile's file-log level key (log4j2; the node's L1 layering key). */
    private static final String FILE_LEVEL_KEY = "node.fileLog.level";

    private NodeLoggingProfileCreator() {
    }

    // ------------------------------------------------------------------
    // Headless creation core (the single source of the file write)
    // ------------------------------------------------------------------

    /**
     * Validates the (name, root level, file level) triple and persists the new logging
     * profile (SSOT {@link LoggingProfileRepository#saveProps}). This is the only place
     * the profile file is written — the GUI just collects values and calls this.
     *
     * @param name      the profile name
     * @param rootLevel the root logger level (blank → {@value #DEFAULT_LEVEL})
     * @param fileLevel the file-log level (blank → follows the root level)
     * @return the created profile name
     * @throws IllegalArgumentException when the name is blank or reserved
     * @throws IOException              on persistence failure
     */
    public static String createProfile(String name, String rootLevel, String fileLevel) throws IOException {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isBlank()) {
            throw new IllegalArgumentException("Profile name is required");
        }
        String root = (rootLevel == null || rootLevel.isBlank()) ? DEFAULT_LEVEL : rootLevel;
        String file = (fileLevel == null || fileLevel.isBlank()) ? root : fileLevel;
        Properties props = new Properties();
        props.setProperty(ROOT_LEVEL_KEY, root);
        props.setProperty(FILE_LEVEL_KEY, file);
        // saveProps rejects reserved names (the canonical "default" / "logging-default")
        // and persists the profile file for the node module (SSOT: LoggingProfileRepository).
        new LoggingProfileRepository().saveProps(ModuleIds.NODE, trimmed, props);
        return trimmed;
    }

    // ------------------------------------------------------------------
    // The standard "new profile" GUI flow (the node/profile/logging convention)
    // ------------------------------------------------------------------

    /**
     * Creates a new node logging profile through the standard name-entry dialog —
     * the SAME flow the node/profile/logging panel's "New" action uses
     * ({@code NewProfileNameDialog} with the suggested {@code "my-profile"} name).
     * <p>
     * The flow: name prompt → reserved-name protection → the Overwrite/Cancel
     * confirmation when a profile with the name already exists (the panel's
     * Save-As convention) → creation with the module's default levels
     * ({@value #DEFAULT_LEVEL} root, the file level following the root).
     * </p>
     *
     * @param parent the owning component (the dialog is modally owned by its window;
     *               may be {@code null} for a root-level dialog)
     * @return the created profile name, or {@code null} when the user cancelled the
     *         name prompt or the overwrite confirmation, or the creation failed
     */
    public static String createProfileFromName(Component parent) {
        String input = NewProfileNameDialog.show(parent, SUGGESTED_NAME);
        if (input == null) {
            return null; // the user cancelled the name prompt
        }
        String name = input.trim();
        if (name.isEmpty() || new LoggingProfileRepository().isReserved(name)) {
            return null; // blank or a reserved name — nothing to create
        }
        LoggingProfileRepository repo = new LoggingProfileRepository();
        if (repo.hasProfile(ModuleIds.NODE, name) && !confirmOverwrite(parent, name)) {
            return null; // the user declined to overwrite the existing profile
        }
        try {
            return createProfile(name, null, null);
        } catch (Exception ex) {
            LOGGER.warn("Could not create the node logging profile '{}'", name, ex);
            JOptionPane.showMessageDialog(parent,
                    "Failed to save profile: " + ex.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
            return null;
        }
    }

    /**
     * The overwrite confirmation — the same dialog the node/profile/logging panel
     * shows before persisting over an existing profile (Overwrite/Cancel), so the
     * wizard's flow behaves identically to the panel instead of failing with a
     * save error.
     *
     * @param parent the owning component
     * @param name   the existing profile name
     * @return true when the user confirms the overwrite
     */
    private static boolean confirmOverwrite(Component parent, String name) {
        return DialogUtils.confirmTwoButtons(parent,
                DialogUtils.actionIcon(FontAwesome.FILE_O, GuiColors.getSaved()),
                "New Empty Profile",
                "Profile '" + name + "' already exists. Do you want to overwrite it?",
                "Overwrite", "Cancel");
    }
}