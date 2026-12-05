package application.module.appearance.gui;

import application.module.node.props.Props;
import application.module.appearance.AppearanceDefaults;
import application.module.appearance.AppearanceModule;
import application.module.appearance.AppearanceProfile;
import application.module.appearance.AppearanceProfileRepository;
import application.module.appearance.gui.laf.FlatLafPanel;
import application.module.node.gui.ColorSettingsPanel;
import application.utils.gui.ColorPaletteManager;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.DialogUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import application.utils.gui.GuiUtils;
import application.utils.gui.HelpButton;
import application.utils.gui.HelpDialog;
import application.utils.gui.ProfileCopyDialog;
import application.utils.io.PathUtils;

import com.formdev.flatlaf.*;
import com.formdev.flatlaf.extras.FlatAnimatedLafChange;
import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import com.formdev.flatlaf.themes.FlatMacLightLaf;
import com.formdev.flatlaf.util.LoggingFacade;
import com.formdev.flatlaf.util.SystemInfo;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import net.miginfocom.swing.MigLayout;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import javax.swing.*;
import javax.swing.UIManager.LookAndFeelInfo;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.MouseMotionListener;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AppearancePanel extends JPanel {

    private static AppearancePanel instance;
    private final Runnable backAction;
    private JComboBox<String> profileComboBox;
    private JButton newProfileBtn;
    private JButton saveAsBtn;
    private JButton copyProfileBtn;
    private JButton resetToDefaultBtn;
    /**
     * The "Reset to Saved" toolbar button: restores the live appearance from the
     * selected profile's SAVED (on-disk) baseline, discarding that profile's
     * in-memory (unsaved) workspace state. The disk glyph in the saved (yellow)
     * state color — the same pairing as the module logging profile panel's
     * {@code resetSavedBtn}.
     */
    private JButton resetSavedBtn;
    private JButton renameProfileBtn;
    private JButton deleteProfileBtn;
    private ColorSettingsPanel colorSettingsPanel;
    private JButton saveProfileBtn;
    private JButton reloadProfileBtn;
    private HelpButton helpBtn;
    private JTabbedPane tabbedPane;

    /** The assignment check-icon press hook bound to the popup list (rebound on L&F changes). */
    private MouseListener boundAssignmentIconClickAdapter;
    /** The popup list {@link #boundAssignmentIconClickAdapter} is bound to (null while unbound). */
    private JList<?> boundAssignmentIconClickList;
    /** The assignment check-icon press hook bound to the COLLAPSED profile combo. */
    private MouseListener boundCollapsedComboToggleHook;
    /** The hand-cursor motion listener {@link #boundCollapsedComboToggleHook} pairs with. */
    private MouseMotionListener boundCollapsedComboToggleMotion;

    public static final String DEFAULT_PROFILE_NAME = AppearanceDefaults.DEFAULT_PROFILE_NAME;
    private static final String LEGACY_DEFAULT_PROFILE_NAME = "gui";
    private static final String LEGACY_DEFAULT_PROFILE_NAME_OLD = "Default";
    /**
     * The virtual {@code (default)} profile name as an italic HTML fragment, for
     * the popup information windows (help dialog / message dialogs): the name
     * is painted italic there, matching the profile-combo convention where the
     * built-in {@code (default)} entry is always rendered italic.
     */
    private static final String DEFAULT_PROFILE_NAME_HTML = AppearanceDefaults.DEFAULT_PROFILE_NAME_HTML;

    /**
     * Normalizes a stored profile name to the current {@code (default)} sentinel:
     * the legacy {@code gui} and the pre-rename {@code Default} values both mean
     * the built-in {@code (default)} profile. Any other name is returned as-is.
     *
     * @param raw the raw stored name (may be null)
     * @return the normalized profile name (never null)
     */
    public static String normalizeProfileName(String raw) {
        if (raw == null) {
            return DEFAULT_PROFILE_NAME;
        }
        if (LEGACY_DEFAULT_PROFILE_NAME.equals(raw) || LEGACY_DEFAULT_PROFILE_NAME_OLD.equals(raw)) {
            return DEFAULT_PROFILE_NAME;
        }
        return raw;
    }

    private AppearanceProfile savedProfile;
    /**
     * The profile the app starts with ({@code appearance.startupProfile}) — the
     * source of the combo's assignment marker. In-memory so the cell renderer
     * never reads disk per cell; refreshed on construction and on every
     * assignment change (toggle / delete / rename).
     */
    private String assignedProfileName = DEFAULT_PROFILE_NAME;
    /**
     * The profile the appearance editor was initialized with — the launch profile
     * resolved at construction (the same value as {@code assignedProfileName} at
     * that moment). Captured ONCE and never reassigned: it marks the profile the
     * app STARTED with, which the cell renderer paints BOLD so the user can
     * distinguish the launch profile from the one currently applied.
     */
    private final String initialProfileName;
    private boolean isProgrammaticChange = false;
    private boolean lastUnsavedStatus = false;
    private final AppearanceProfileRepository profileRepository;

    /**
     * The per-profile in-memory (unsaved) appearance workspace: profile name to the
     * full {@link AppearanceProfile} the live UI held for that profile while the user
     * worked on another one. Mirrors the module logging profile panel's
     * {@code profileWorkspace}. This includes the virtual {@code (default)} profile:
     * its edits are kept for this panel's lifetime but are never written to disk.
     * Switching profiles persists the outgoing profile's dirty state here (no
     * "unsaved changes" prompt), and loading a profile restores its state from here
     * (the saved or built-in baseline is the fallback).
     */
    private final Map<String, AppearanceProfile> appearanceWorkspace = new LinkedHashMap<>();

    /**
     * The effective saved baseline for each profile, with L0 font defaults
     * materialized at the time the profile is loaded. Keeping this snapshot fixed
     * lets dirty checks detect later font changes even when the profile stores no
     * explicit font override.
     */
    private final Map<String, AppearanceProfile> appearanceBaselines = new LinkedHashMap<>();

    /**
     * The profile names carrying unsaved (in-memory) changes — the workspace keys.
     * The combo renderer stars them; "Reset to Saved" clears the current profile's
     * entry and reloads it from disk.
     */
    private final Set<String> dirtyProfiles = new LinkedHashSet<>();

    // GPU acceleration checkbox (requires restart to take effect)
    private JCheckBox gpuAccelerationCheckBox;

    private static final Logger LOGGER = LoggerFactory.getLogger(AppearancePanel.class);

    public static AppearancePanel getInstance() {
        return instance;
    }

    public ColorSettingsPanel getColorSettingsPanel() {
        return colorSettingsPanel;
    }

    public AppearancePanel(Runnable restartAction, Runnable backAction) {
        super(new BorderLayout());
        this.backAction = backAction;
        instance = this;
        this.profileRepository = new AppearanceProfileRepository("conf");
        profileRepository.ensureDirExists();

        // Determine the startup (assigned) profile BEFORE the UI is created: the
        // single appearance.startupProfile pointer (the legacy lastSelectedLafProfile
        // is migrated once), falling back to the built-in (default).
        String lastProfile = readStartupProfile();
        assignedProfileName = lastProfile;
        // The launch profile (the one the app STARTED with) is captured once here,
        // before any assignment toggle, and kept immutable: the renderer paints it
        // bold. At construction it equals the assigned profile; they diverge only
        // if the assignment is later toggled.
        this.initialProfileName = lastProfile;
        migrateStartupProfileSetting(lastProfile);
        updateLoadedStateFromProfile(lastProfile);

        isProgrammaticChange = true;
        initUI();
        isProgrammaticChange = false;
        updateProfileButtonStates();

        // Listen for LookAndFeel changes globally
        UIManager.addPropertyChangeListener(e -> {
            if ("lookAndFeel".equals(e.getPropertyName()) && !isProgrammaticChange) {
                // Only trigger dirty status update if the change was manual (not during profile
                // load)
                updateDirtyStatus();
            }
        });
    }

    private void initUI() {
        // --- Profile Panel ---
        JPanel profilePanel = ConfigurationUtils.createProfileToolbarRow();
        profilePanel.setBorder(BorderFactory.createEmptyBorder()); // ResponsiveToolbarScrollPane handles padding

        profileComboBox = new JComboBox<>() {
            @Override
            public void updateUI() {
                super.updateUI();
                // A runtime profile switch (performLoadProfileNow -> setLookAndFeel +
                // AppearanceModule.updateAllUIs -> SwingUtilities.updateComponentTreeUI)
                // re-installs this combo's UI, which adds a FRESH UI mouse listener
                // directly on the combo. That listener opens the dropdown on ANY press -
                // including the left check-icon zone - bypassing the wrapper the
                // constructor bound (now stale: its captured `originals` are the old,
                // disposed UI's listener). The popupMenuWillBecomeVisible re-bind is "one
                // interaction late" (it only fires when the popup actually shows), which is
                // why clicking out of the menu once first masked the bug. Re-wrap the fresh
                // listener immediately so the collapsed check-icon zone stays inert right
                // after a profile switch.
                bindCollapsedComboIconToggle(this);
            }
        };
        profileComboBox.setEditable(false);
        profileComboBox.setRenderer(new ProfileCellRenderer());
        profileComboBox.setPrototypeDisplayValue("XXXXXXXXXXXXXXXXXXXX");
        fixProfileComboSize();
        profileComboBox.setToolTipText(ConfigurationUtils.profileTooltip("Select the appearance profile to edit.<br>"
                + DEFAULT_PROFILE_NAME_HTML + " is the built-in baseline."));

        newProfileBtn = new JButton();
        newProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip("New Profile<br><br>"
                + "Creates a new appearance profile initialized with the application default appearance."));
        newProfileBtn.addActionListener(e -> createNewProfile());
        profilePanel.add(newProfileBtn);

        copyProfileBtn = new JButton();
        copyProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Copy Configuration<br><br>Loads another profile's appearance into "
                + "the current editor as unsaved changes."));
        copyProfileBtn.addActionListener(e -> copyProfile());
        profilePanel.add(copyProfileBtn);

        resetToDefaultBtn = new JButton();
        resetToDefaultBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Default<br><br>Copies the application's default appearance "
                        + "values into the current editor (unsaved). Press Save to persist."));
        resetToDefaultBtn.addActionListener(e -> resetToDefault());
        profilePanel.add(resetToDefaultBtn);

        // The "Reset to Saved" button sits next to "Reset to Default" (the module
        // logging profile panel's position): each restores the editor from one
        // specific baseline (application default / saved on-disk). The disk glyph
        // in the saved state color is styled in updateProfileButtonsUI().
        resetSavedBtn = new JButton();
        resetSavedBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Reset to Saved<br><br>Restores the live appearance from the selected profile's "
                        + "saved (on-disk) content, discarding that profile's in-memory unsaved "
                        + "changes. Does not save — only resets the editor. On the "
                        + DEFAULT_PROFILE_NAME_HTML + " baseline — which has no on-disk file — "
                        + "it plays the role of Reset to Default."));
        resetSavedBtn.addActionListener(e -> resetFromSaved());
        profilePanel.add(resetSavedBtn);

        renameProfileBtn = new JButton();
        renameProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip("Rename Profile<br><br>"
                + "Renames the selected profile."));
        renameProfileBtn.addActionListener(e -> renameProfile((String) profileComboBox.getSelectedItem()));
        profilePanel.add(renameProfileBtn);

        saveProfileBtn = new JButton();
        saveProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip("Save Profile<br><br>"
                + "Saves the current appearance to the selected profile."));
        saveProfileBtn.addActionListener(e -> saveCurrentProfile());
        profilePanel.add(saveProfileBtn);

        // Save As (the former "Clone Configuration"): saves the current appearance
        // to a NEW profile. Grouped immediately after Save (both are save-family
        // actions; Save is the primary). The FILE_O (new document) glyph (vs
        // Save's floppy) + saved color signal "save to a new destination".
        saveAsBtn = new JButton();
        saveAsBtn.setToolTipText(ConfigurationUtils.profileTooltip(
                "Save As<br><br>Saves the current appearance, including unsaved changes, to a NEW "
                        + "profile, and selects the new profile."));
        saveAsBtn.addActionListener(e -> saveAsProfile());
        profilePanel.add(saveAsBtn);

        reloadProfileBtn = new JButton();
        reloadProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip("Refresh<br><br>"
                + "Refreshes the available profile list and reloads the selected profile from disk. "
                + "Any unsaved changes are discarded only after confirmation."));
        reloadProfileBtn.addActionListener(e -> refreshAndReloadProfile());
        profilePanel.add(reloadProfileBtn);

        deleteProfileBtn = new JButton();
        deleteProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip("Delete Profile<br><br>"
                + "Permanently deletes the selected profile."));
        deleteProfileBtn.addActionListener(e -> deleteProfile((String) profileComboBox.getSelectedItem()));
        profilePanel.add(deleteProfileBtn);

        helpBtn = new HelpButton();
        // The help button is restyled on every L&F change by
        // updateProfileButtonsUI() (ConfigurationUtils.styleProfileIconButton —
        // standard button margin + a symmetric HoverScaleIcon grow pair), so mark
        // it externally styled: otherwise HelpButton.updateUI() reverts it to its
        // flat zero-margin look and the ? glyph slides under the profile selector.
        helpBtn.setExternallyStyled(true);
        helpBtn.setToolTipText(ConfigurationUtils.profileTooltip("Help<br><br>"
                + "Explains appearance profiles and their actions."));
        helpBtn.addActionListener(e -> showProfileHelp());
        profilePanel.add(helpBtn);

        // The profile selector at the row's RIGHT end (after the buttons):
        // the SAME geometry the module logging profile panels use — the
        // shared row gap (ConfigurationUtils.PROFILE_TOOLBAR_GAP) and the
        // same combo sizing (prototype display value + fixComponentSize).
        profilePanel.add(profileComboBox);

        updateProfileButtonsUI();
        profileComboBox.addActionListener(e -> {
            if (isProgrammaticChange) {
                return;
            }
            String selected = (String) profileComboBox.getSelectedItem();
            if (selected != null) {
                loadProfile(selected);
            }
            updateProfileButtonStates();
            updateProfileComboCollapsedStyle();
        });

        // The startup-assignment check icon (the leading icon of every row, the
        // module logging profile combo's scheme): clicking the icon zone assigns /
        // unassigns that profile as the startup profile WITHOUT changing the
        // selection (switching is a separate, immediate action, R5). Re-bound on
        // every popup show to survive an L&F recreation of the combo's UI.
        profileComboBox.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                bindAssignmentIconClickHandler(profileComboBox);
                bindCollapsedComboIconToggle(profileComboBox);
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
            }
        });
        bindAssignmentIconClickHandler(profileComboBox);
        bindCollapsedComboIconToggle(profileComboBox);

        JScrollPane profileScrollPane = ConfigurationUtils.wrapProfileToolbarRow(profilePanel);

        JPanel northWrapper = new JPanel(new BorderLayout());
        northWrapper.add(profileScrollPane, BorderLayout.CENTER);
        northWrapper.add(new JSeparator(SwingConstants.HORIZONTAL), BorderLayout.SOUTH);

        add(northWrapper, BorderLayout.NORTH);

        tabbedPane = new JTabbedPane();
        GuiUtils.applyDefaultTabLayoutPolicy(tabbedPane);

        FlatLafPanel themePanel = new FlatLafPanel();
        themePanel.setOnChangeListener(this::updateDirtyStatus);
        themePanel.setCloseAction(() -> checkUnsavedChangesAndProceed(true, backAction, null));
        tabbedPane.addTab("Themes & Fonts", themePanel);

        colorSettingsPanel = new ColorSettingsPanel();
        // Sync the color settings panel with the overrides loaded from the profile
        // to prevent false "unsaved changes" detection on startup.
        colorSettingsPanel.setProfileOverrides(savedProfile != null ? savedProfile.getColorOverrides() : null);
        colorSettingsPanel.setOnChangeListener(this::updateDirtyStatus);
        tabbedPane.addTab("Color Settings", colorSettingsPanel);

        add(tabbedPane, BorderLayout.CENTER);

        // GPU Acceleration section at the bottom
        JPanel gpuPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 5));
        gpuPanel.setOpaque(false);
        gpuPanel.setBorder(BorderFactory.createEmptyBorder(8, 4, 4, 4));

        gpuAccelerationCheckBox = new JCheckBox("GPU Acceleration (sun.java2d.opengl)");
        gpuAccelerationCheckBox.setToolTipText("<html>Enable GPU acceleration for Java 2D rendering.<br>"
                + "Requires an application restart to take effect.<br>"
                + "When enabled, sets sun.java2d.opengl=true at startup.</html>");
        GuiFontManager.applyDefaultFont(gpuAccelerationCheckBox);

        gpuAccelerationCheckBox.addItemListener(e -> {
            saveGpuAccelerationSetting(gpuAccelerationCheckBox.isSelected());
        });

        // Load current GPU acceleration setting
        gpuAccelerationCheckBox.setSelected(loadGpuAccelerationSetting());

        gpuPanel.add(gpuAccelerationCheckBox);

        // Add separator and GPU panel at SOUTH
        JPanel southWrapper = new JPanel(new BorderLayout());
        southWrapper.setOpaque(false);
        southWrapper.add(new JSeparator(SwingConstants.HORIZONTAL), BorderLayout.NORTH);
        southWrapper.add(gpuPanel, BorderLayout.CENTER);
        add(southWrapper, BorderLayout.SOUTH);

        loadProfiles(profileComboBox);
        updateProfileComboCollapsedStyle();
    }

    private void updateProfileButtonStates() {
        if (profileComboBox == null || renameProfileBtn == null || deleteProfileBtn == null || saveProfileBtn == null) {
            return;
        }
        Object selected = profileComboBox.getSelectedItem();
        boolean hasSelection = selected != null;
        // The (default) entry is non-mutable (R1): Rename / Delete / Save are
        // disabled on it (Save As is always the way to persist it to a new profile).
        boolean onDefault = hasSelection && DEFAULT_PROFILE_NAME.equals(selected);
        renameProfileBtn.setEnabled(hasSelection && !onDefault);
        deleteProfileBtn.setEnabled(hasSelection && !onDefault);
        // Reset to Saved is available on EVERY selection: on the (default)
        // baseline (which has no on-disk file) its "saved" content IS the
        // built-in L0 baseline, so there it plays the same role as
        // Reset to Default (resetFromSaved() delegates on it).
        if (resetSavedBtn != null) {
            resetSavedBtn.setEnabled(hasSelection);
        }
        saveProfileBtn.setEnabled(hasSelection && !onDefault && hasUnsavedChanges());
        // Copy Configuration is only available when there is at least one
        // non-default profile to copy from.
        if (copyProfileBtn != null) {
            int count = 0;
            for (int i = 0; i < profileComboBox.getItemCount(); i++) {
                if (!DEFAULT_PROFILE_NAME.equals(profileComboBox.getItemAt(i))) {
                    count++;
                }
            }
            copyProfileBtn.setEnabled(count > 0);
        }
    }

    private void applyCachedBaselineFonts(AppearanceProfile baseline) {
        AppearanceProfile cached = appearanceBaselines.get(baseline.getName());
        if (cached == null) {
            return;
        }
        String themeClassName = baseline.getThemeClassName() != null
                ? baseline.getThemeClassName()
                : FlatDarkLaf.class.getName();
        if (!themeClassName.equals(cached.getThemeClassName())) {
            return;
        }
        if (baseline.getGlobalFont() == null) {
            baseline.setGlobalFont(cached.getGlobalFont());
        }
        if (baseline.getConsoleFont() == null) {
            baseline.setConsoleFont(cached.getConsoleFont());
        }
    }

    private void materializeBaselineFonts(AppearanceProfile baseline) {
        UIDefaults lookAndFeelDefaults = UIManager.getLookAndFeelDefaults();
        if (baseline.getGlobalFont() == null) {
            Font font = lookAndFeelDefaults.getFont("Label.font");
            baseline.setGlobalFont(font != null ? font : UIManager.getFont("Label.font"));
        }
        if (baseline.getConsoleFont() == null) {
            Font font = lookAndFeelDefaults.getFont("TextArea.font");
            baseline.setConsoleFont(font != null ? font : UIManager.getFont("TextArea.font"));
        }
    }

    /**
     * Styles the profile combo's COLLAPSED (closed) display. FlatLaf paints the closed
     * combo's value with the combo's own font and foreground (see
     * {@code FlatComboBoxUI.paintCurrentValue}: it calls {@code setFont(comboBox.getFont())}
     * and {@code setForeground(comboBox.getForeground())} on the renderer's component), so
     * the {@link ProfileCellRenderer} font/foreground are IGNORED for the closed combo —
     * they only drive the icon and the open dropdown. The closed combo always shows the
     * applied (selected) profile (switching a profile applies it live), so its text is the
     * applied (green) color; it is <b>bold</b> when that profile is the launch (init)
     * profile and <i>italic</i> when it is the (default) baseline.
     *
     * <p>The font change would normally change the combo's intrinsic (preferred) width —
     * the 18-char prototype display value is measured with the combo's font, so the bold
     * launch profile used to widen the selector — but {@link #fixProfileComboSize()}
     * pins the combo's size to the widest style up front, so the selector width stays
     * constant no matter which profile's cue is shown.
     */
    private void updateProfileComboCollapsedStyle() {
        if (profileComboBox == null) {
            return;
        }
        String selected = (String) profileComboBox.getSelectedItem();
        if (selected == null) {
            return;
        }
        boolean applied = savedProfile != null && selected.equals(savedProfile.getName());
        profileComboBox.setForeground(applied
                ? GuiColors.getApplied()
                : GuiColors.getSelected());
        // FlatLaf syncs the popup list's foreground with the combo's own foreground (the
        // closed combo's status color). Without this reset, EVERY non-applied dropdown row
        // would inherit the combo's selected/applied color.
        if (boundAssignmentIconClickList != null) {
            boundAssignmentIconClickList.setForeground(UIManager.getColor("List.foreground"));
        }
        boolean init = selected.equals(initialProfileName);
        boolean isDefault = DEFAULT_PROFILE_NAME.equals(selected);
        Font baseFont = UIManager.getFont("ComboBox.font");
        if (baseFont == null) {
            baseFont = profileComboBox.getFont();
        }
        int style = Font.PLAIN;
        if (init) {
            style |= Font.BOLD;
        }
        if (isDefault) {
            style |= Font.ITALIC;
        }
        profileComboBox.setFont(style == Font.PLAIN ? baseFont : baseFont.deriveFont(style));
    }

    /**
     * Pins the profile selector's size so it NEVER changes with the selected
     * profile's cue. The collapsed display is styled bold (launch profile) /
     * italic (default) by changing the combo's OWN font (FlatLaf's
     * {@code FlatComboBoxUI.paintCurrentValue} copies the combo's font onto the
     * value cell), and the 18-char prototype display value is measured with the
     * combo's font — so a bold selection used to widen the selector (and it
     * shrank back when another profile was opened). The WIDEST style
     * (bold-italic, both cues at once) is measured once against the prototype
     * and the combo's preferred, minimum and maximum width are pinned to it —
     * the selector then renders at that width for every profile. Re-run on
     * every L&F change (font metrics may change) via {@link #updateProfileButtonsUI()}.
     */
    private void fixProfileComboSize() {
        Font baseFont = UIManager.getFont("ComboBox.font");
        if (baseFont == null) {
            baseFont = profileComboBox.getFont();
        }
        Font previous = profileComboBox.getFont();
        // Clear any previous pin FIRST: getPreferredSize() returns the explicitly
        // set preferred size (a stale pin) instead of measuring — the re-run on an
        // L&F change (font metrics may change) must measure the NATURAL size.
        profileComboBox.setPreferredSize(null);
        profileComboBox.setMinimumSize(null);
        profileComboBox.setMaximumSize(null);
        profileComboBox.setFont(baseFont.deriveFont(Font.BOLD | Font.ITALIC));
        Dimension widest = profileComboBox.getPreferredSize();
        profileComboBox.setFont(previous);
        profileComboBox.setPreferredSize(widest);
        profileComboBox.setMinimumSize(widest);
        profileComboBox.setMaximumSize(new Dimension(widest.width, Short.MAX_VALUE));
    }

    private boolean hasUnsavedChanges() {
        if (savedProfile == null)
            return false;
        return !currentUIProfile(savedProfile.getName()).equals(savedProfile);
    }

    /**
     * Captures the current live UI appearance (theme class, global/console fonts,
     * color overrides) as an {@link AppearanceProfile} — the workspace's storage
     * format and the exact fields {@link #hasUnsavedChanges()} compares against the
     * loaded baseline.
     *
     * @param name the profile name to attribute the captured state to
     * @return the captured live UI state (never null)
     */
    private AppearanceProfile currentUIProfile(String name) {
        AppearanceProfile profile = new AppearanceProfile(name);
        profile.setThemeClassName(UIManager.getLookAndFeel().getClass().getName());
        profile.setGlobalFont(UIManager.getFont("Label.font"));
        // Fallback for console font if not explicitly set in UIManager
        profile.setConsoleFont(UIManager.getFont("TextArea.font"));
        profile.setColorOverrides(
                colorSettingsPanel != null ? colorSettingsPanel.getCurrentOverrides() : new HashMap<>());
        return profile;
    }

    /**
     * The name of the profile currently loaded into the editor (the live-applied
     * baseline), or null before the first load.
     */
    private String currentProfileName() {
        return savedProfile != null ? savedProfile.getName() : null;
    }

    /**
     * Records the given profile's current editor (UI) state in the workspace when it
     * carries unsaved changes (and marks it dirty), or clears both when it is clean.
     * A null profile is a no-op. Called for the OUTGOING profile on every profile
     * switch so its unsaved edits survive the switch (mirrors the module logging
     * profile panel's {@code persistWorkspaceFor}).
     */
    private void persistAppearanceWorkspaceFor(String profileName) {
        if (profileName == null) {
            return;
        }
        if (hasUnsavedChanges()) {
            appearanceWorkspace.put(profileName, currentUIProfile(profileName));
            dirtyProfiles.add(profileName);
        } else {
            appearanceWorkspace.remove(profileName);
            dirtyProfiles.remove(profileName);
        }
        if (profileComboBox != null) {
            profileComboBox.repaint();
        }
    }

    /**
     * Sets the loaded baseline ({@code savedProfile}) for dirty detection — the disk
     * content (or the built-in default), NEVER the dirty workspace state. Unlike
     * {@link #updateLoadedStateFromProfile(String)} it does not touch the color panel:
     * the caller has already applied the to-apply color overrides to the live UI.
     *
     * @param baseline the profile's on-disk baseline (never null)
     */
    private void setSavedBaseline(AppearanceProfile baseline) {
        applyCachedBaselineFonts(baseline);
        this.savedProfile = baseline;
        if (this.savedProfile.getThemeClassName() == null) {
            this.savedProfile.setThemeClassName(FlatDarkLaf.class.getName());
        }
        materializeBaselineFonts(this.savedProfile);
        appearanceBaselines.put(this.savedProfile.getName(), this.savedProfile.copy(this.savedProfile.getName()));
        lastUnsavedStatus = false;
        if (profileComboBox != null) {
            profileComboBox.repaint();
        }
    }

    private void updateDirtyStatus() {
        if (isProgrammaticChange || savedProfile == null)
            return;
        boolean dirty = hasUnsavedChanges();
        // The (default) profile is non-mutable (R1): Save stays disabled on it even
        // while dirty — Save As is the way to persist its edits to a new profile.
        boolean onDefault = DEFAULT_PROFILE_NAME.equals(savedProfile.getName());
        saveProfileBtn.setToolTipText(ConfigurationUtils.profileTooltip("Save Profile" + (dirty ? " *" : "")
                + "<br><br>Saves the current appearance to the selected profile."));
        saveProfileBtn.setEnabled(!onDefault && dirty);

        // Mark tabs with an asterisk if there are unsaved changes
        boolean colorsDirty = colorSettingsPanel != null
                && !colorSettingsPanel.getCurrentOverrides().equals(savedProfile.getColorOverrides());
        boolean themeDirty = !UIManager.getLookAndFeel().getClass().getName().equals(savedProfile.getThemeClassName())
                || !fontsMatch(UIManager.getFont("Label.font"), savedProfile.getGlobalFont())
                || !fontsMatch(UIManager.getFont("TextArea.font"), savedProfile.getConsoleFont());

        updateTabTitle(0, "Themes & Fonts", themeDirty);
        updateTabTitle(1, "Color Settings", colorsDirty);
        // The loaded profile's cell carries the unsaved star — repaint the
        // CLOSED combo so its selected cell picks the star up (the module
        // logging profile combo's refresh pattern).
        fixProfileComboSize();
        updateProfileComboCollapsedStyle();
        profileComboBox.repaint();
    }

    private void updateTabTitle(int index, String baseTitle, boolean dirty) {
        String currentTitle = tabbedPane.getTitleAt(index);
        String newTitle = dirty ? baseTitle + " *" : baseTitle;
        if (!currentTitle.equals(newTitle)) {
            tabbedPane.setTitleAt(index, newTitle);
        }
    }

    private void createNewProfile() {
        checkUnsavedChangesAndProceed(false, () -> { // allowKeepUnsaved = false
            String name = (String) JOptionPane.showInputDialog(this, "Enter new profile name:", "New Profile",
                    JOptionPane.PLAIN_MESSAGE, null, null, "");
            if (name == null || name.trim().isEmpty())
                return;
            String profileName = name.trim();
            if (containsProfile(profileName) || profileExistsInSettings(profileName)) {
                JOptionPane.showMessageDialog(this, "Profile '" + profileName + "' already exists.",
                        "Profile Already Exists", JOptionPane.WARNING_MESSAGE);
                return;
            }

            // Create new profile with default values
            SwingUtilities.invokeLater(() -> {
                resetToDefaultNow();
                saveProfileInternal(profileName, false);
            });
        }, null);
    }

    /**
     * The name to pre-fill the "Save As" input dialog with: the currently loaded
     * profile's name (so the user can create a variant of it, or overwrite it), or
     * the empty string when the loaded profile is the virtual {@code (default)}
     * baseline (reserved, cannot be saved) or there is no selection.
     *
     * @param selected the currently selected (loaded) profile name, or null
     * @return the initial value for the Save As name field
     */
    public static String saveAsInitialName(String selected) {
        return (selected != null && !selected.isBlank() && !DEFAULT_PROFILE_NAME.equals(selected))
                ? selected
                : "";
    }

    private void saveAsProfile() {
        // Pre-fill with the currently loaded profile's name (create a variant, or
        // overwrite it), or empty on the reserved (default) baseline.
        String name = (String) JOptionPane.showInputDialog(this, "Name for the new profile:",
                "Save As", JOptionPane.PLAIN_MESSAGE, null, null,
                saveAsInitialName((String) profileComboBox.getSelectedItem()));
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        name = name.trim();
        if (DEFAULT_PROFILE_NAME.equals(name)) {
            JOptionPane.showMessageDialog(this,
                    "<html>The built-in " + DEFAULT_PROFILE_NAME_HTML
                            + " profile name is reserved and cannot be used.</html>",
                    "Action Not Allowed", JOptionPane.WARNING_MESSAGE);
            return;
        }
        // The name already exists: confirm overwriting it (the save-as icon,
        // Overwrite/Cancel) before persisting the current appearance on top of it.
        if (profileExistsInSettings(name) && !DialogUtils.confirmTwoButtons(this,
                DialogUtils.actionIcon(FontAwesome.FILE_O, GuiColors.getSaved()),
                "Save As",
                "Profile '" + name + "' already exists. Do you want to overwrite it?",
                "Overwrite", "Cancel")) {
            return;
        }
        saveProfileInternal(name, false);
    }

    private void copyProfile() {
        List<String> profiles = copySourceProfiles();
        // No profiles to copy from: the button should have been disabled,
        // but guard defensively.
        if (profiles.isEmpty()) {
            return;
        }
        String current = (String) profileComboBox.getSelectedItem();
        String source = ProfileCopyDialog.show(this, profiles, current, initialProfileName, DEFAULT_PROFILE_NAME);
        if (source == null) {
            return;
        }
        if (hasUnsavedChanges()) {
            int confirm = DialogUtils.confirm(this,
                    DialogUtils.actionIcon(FontAwesome.CLIPBOARD, GuiColors.getButtonIcon()),
                    "Copy Configuration",
                    "The current appearance has unsaved changes that will be replaced. Continue?",
                    JOptionPane.YES_NO_OPTION, null, null);
            if (confirm != JOptionPane.YES_OPTION) {
                return;
            }
        }
        AppearanceProfile sourceProfile = resolveCopySource(source);
        if (sourceProfile == null) {
            JOptionPane.showMessageDialog(this, "Failed to load profile '" + source + "'.",
                    "Copy Configuration", JOptionPane.ERROR_MESSAGE);
            return;
        }
        SwingUtilities.invokeLater(() -> {
            applyAppearanceProfile(sourceProfile);
            updateDirtyStatus();
        });
    }

    /**
     * The profiles the "Copy Configuration" dialog offers as a source: every
     * entry in the main profile combo, INCLUDING the virtual (default) entry.
     * Copying from (default) is a valid action — it resets the editor to the
     * built-in L0 appearance — so it is not filtered out the way a plain
     * on-disk profile list would be.
     */
    List<String> copySourceProfiles() {
        List<String> profiles = new ArrayList<>();
        for (int i = 0; i < profileComboBox.getItemCount(); i++) {
            profiles.add(profileComboBox.getItemAt(i));
        }
        return profiles;
    }

    /**
     * Resolves the profile to copy into the editor for the given source name.
     * The virtual (default) entry has no on-disk file — it is the built-in L0
     * baseline; every other name is a real profile loaded from disk.
     *
     * @param source the selected source profile name
     * @return the profile to copy, or {@code null} when a real profile cannot be loaded
     */
    private AppearanceProfile resolveCopySource(String source) {
        if (DEFAULT_PROFILE_NAME.equals(source)) {
            return AppearanceDefaults.createDefaultProfile();
        }
        AppearanceProfile loaded = profileRepository.loadProfile(source);
        if (loaded == null || !profileExistsInSettings(source)) {
            return null;
        }
        return loaded;
    }

    private void applyAppearanceProfile(AppearanceProfile profile) {
        boolean snapshotShown = false;
        try {
            FlatAnimatedLafChange.showSnapshot();
            snapshotShown = true;
            String theme = profile.getThemeClassName() != null
                    ? profile.getThemeClassName()
                    : FlatDarkLaf.class.getName();
            UIManager.setLookAndFeel(theme);
            AppearanceModule.updateCommonFontKeys(profile.getGlobalFont());
            AppearanceModule.updateCommonConsoleFontKeys(profile.getConsoleFont());
            ColorPaletteManager.updatePalette(profile.getColorOverrides());
            colorSettingsPanel.setProfileOverrides(profile.getColorOverrides());
            AppearanceModule.updateAllUIs();
            FlatAnimatedLafChange.hideSnapshotWithAnimation();
            snapshotShown = false;
        } catch (Exception e) {
            LOGGER.error("Failed to copy appearance profile '{}'", profile.getName(), e);
            JOptionPane.showMessageDialog(this, "Failed to copy profile '" + profile.getName()
                    + "': " + e.getMessage(), "Copy Configuration", JOptionPane.ERROR_MESSAGE);
        } finally {
            if (snapshotShown) {
                FlatAnimatedLafChange.hideSnapshotWithAnimation();
            }
        }
    }

    private void saveCurrentProfile() {
        String selected = (String) profileComboBox.getSelectedItem();
        if (selected == null || DEFAULT_PROFILE_NAME.equals(selected)) {
            JOptionPane.showMessageDialog(this,
                    "<html>The built-in " + DEFAULT_PROFILE_NAME_HTML
                            + " profile cannot be overwritten. Use Save As to save a copy.</html>",
                    "Action Not Allowed", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!hasUnsavedChanges()) {
            return;
        }
        saveProfileInternal(selected, false);
    }

    private void refreshProfileList() {
        boolean wasProgrammatic = isProgrammaticChange;
        try {
            isProgrammaticChange = true;
            String currentSelection = (String) profileComboBox.getSelectedItem();
            profileComboBox.removeAllItems();
            loadProfiles(profileComboBox);
            if (containsProfile(currentSelection)) {
                profileComboBox.setSelectedItem(currentSelection);
            } else {
                profileComboBox.setSelectedItem(DEFAULT_PROFILE_NAME);
            }
        } finally {
            isProgrammaticChange = wasProgrammatic;
        }
        updateProfileButtonStates();
        updateProfileComboCollapsedStyle();
    }

    private void refreshAndReloadProfile() {
        if (hasUnsavedChanges()) {
            boolean confirmed = DialogUtils.confirmTwoButtons(this,
                    DialogUtils.actionIcon(FontAwesome.REFRESH, GuiColors.getButtonIcon()),
                    "Refresh Appearance Profiles",
                    "Refresh the profile list and reload the selected profile from disk?\n"
                            + "Unsaved changes will be discarded.",
                    "Refresh", "Cancel");
            if (!confirmed) {
                return;
            }
        }
        String selected = (String) profileComboBox.getSelectedItem();
        refreshProfileList();
        if (containsProfile(selected)) {
            profileComboBox.setSelectedItem(selected);
        }
        String profileToReload = (String) profileComboBox.getSelectedItem();
        if (profileToReload != null) {
            // The reload is an explicit discard (the user confirmed): drop the
            // in-memory (unsaved) state so the reload reads the disk content
            // (performLoadProfileNow would otherwise restore the workspace state).
            appearanceWorkspace.remove(profileToReload);
            dirtyProfiles.remove(profileToReload);
            appearanceBaselines.remove(profileToReload);
            performLoadProfile(profileToReload);
        }
    }

    private boolean containsProfile(String name) {
        if (name == null) {
            return false;
        }
        for (int i = 0; i < profileComboBox.getItemCount(); i++) {
            if (name.equals(profileComboBox.getItemAt(i))) {
                return true;
            }
        }
        return false;
    }

    private boolean profileExistsInSettings(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        return profileRepository.getProfileDir().resolve(name + ".properties").toFile().exists();
    }

    private void updateLoadedStateFromProfile(String profileName) {
        AppearanceProfile loaded = DEFAULT_PROFILE_NAME.equals(profileName)
                ? AppearanceDefaults.createDefaultProfile()
                : profileRepository.loadProfile(profileName);
        if (loaded != null) {
            applyCachedBaselineFonts(loaded);
            if (loaded.getThemeClassName() == null) {
                loaded.setThemeClassName(FlatDarkLaf.class.getName());
            }
            materializeBaselineFonts(loaded);
            appearanceBaselines.put(profileName, loaded.copy(profileName));
        }
        this.savedProfile = loaded;
        if (colorSettingsPanel != null) {
            colorSettingsPanel.setProfileOverrides(savedProfile.getColorOverrides());
        }
        lastUnsavedStatus = false;
        // The applied marker (check icon / color / star) moves with the
        // loaded profile — repaint the CLOSED combo so its selected cell
        // reflects the new profile.
        if (profileComboBox != null) {
            profileComboBox.repaint();
        }
    }

    private void updateProfileButtonsUI() {
        if (profileComboBox != null) {
            // Re-pin the pinned size after the L&F change (the font metrics —
            // hence the widest-style width — may have changed).
            fixProfileComboSize();
            // The applied (check) marker and the unsaved star are recomputed
            // on every L&F change — repaint the CLOSED combo so its selected
            // cell reflects them.
            profileComboBox.repaint();
            // Re-apply the collapsed text style (green + launch/default bold/italic)
            // after the L&F change (the base font and the applied color may have changed).
            updateProfileComboCollapsedStyle();
        }
        ConfigurationUtils.configureProfileToolbar(newProfileBtn, saveProfileBtn, null, renameProfileBtn,
                deleteProfileBtn, null, reloadProfileBtn, resetToDefaultBtn, copyProfileBtn, saveAsBtn);
        // The "Reset to Saved" button carries the disk glyph in the saved (yellow)
        // state color — the SAME pairing as the module logging profile panel's
        // resetSavedBtn (styled separately because it is not one of the
        // configureProfileToolbar's fixed slots).
        ConfigurationUtils.styleProfileIconButton(resetSavedBtn, FontAwesome.HDD_O, GuiColors.getSaved(),
                GuiConstants.getToolBarIconSize());
        // The toolbar's help icon follows the SAME flat icon-button look as
        // every other toolbar button (the module logging profile toolbar's
        // pattern): the button-icon color, the toolbar icon size, the uniform
        // 2/6/2/6 border and the standard button margin — so the question mark
        // sits at the same distance from the profile selector as in the
        // logging module.
        // Re-applied here because HelpButton.updateUI restores its own
        // palette-colored, borderless icon after every L&F change.
        ConfigurationUtils.styleProfileIconButton(helpBtn, FontAwesome.QUESTION_CIRCLE,
                GuiColors.getButtonIcon(), GuiConstants.getToolBarIconSize());
        updateProfileButtonStates();
    }

    /**
     * Profile combo renderer — every row carries a leading marker (green
     * check-circle = the assigned startup profile, gray circle = not) followed by
     * the profile name (with the dirty star). Four orthogonal cues let the user
     * tell the profiles apart at a glance:
     * <ul>
     *   <li><b>applied</b> — the profile the running app currently shows (the
     *       combo's selection; switching applies it live) is painted in the applied
     *       (green) color and carries the dirty star while it has unsaved edits;</li>
     *   <li><b>init</b> — the profile the app STARTED with (the launch profile,
     *       {@link #initialProfileName}) is painted <b>bold</b>;</li>
     *   <li><b>default</b> — the hardcoded {@code (default)} baseline (the code-only
     *       virtual profile, R1) is painted <i>italic</i>;</li>
     *   <li><b>assignment</b> — the startup pointer ({@code assignedProfileName})
     *       is marked by the check icon only (no status color).</li>
     * </ul>
     * A profile that is both init and default is bold-italic. The applied (green)
     * color stays visible even while the item is highlighted by the mouse in the
     * open dropdown (the database/Sqlite profile combo convention): only the
     * background follows the selection state.
     * <p>
     * Extends {@link DefaultListCellRenderer} (the L&F-standard cell renderer) so
     * the combo measures the L&F-standard cell size — the same reason the logging
     * profile combo's renderer does, so the two profile selectors keep identical
     * sizing.
     */
    private final class ProfileCellRenderer extends DefaultListCellRenderer {
        /** The width of the clickable assignment icon zone (icon plus padding). */
        static final int ASSIGNMENT_ICON_ZONE_WIDTH = 20;

        private final Icon assignedIcon = IconFontSwing.buildIcon(FontAwesome.CHECK_CIRCLE,
                GuiConstants.getHelpIconSize(), GuiColors.getApplied());
        private final Icon unassignedIcon = IconFontSwing.buildIcon(FontAwesome.CIRCLE_O,
                GuiConstants.getHelpIconSize(), GuiColors.getUnsavedApplied());

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                int index, boolean isSelected, boolean cellHasFocus) {
            JLabel cell = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            String name = (String) value;
            // The profile the running app currently shows (the combo's selection;
            // switching applies it live) — the applied (green) color.
            boolean applied = name != null && savedProfile != null && name.equals(savedProfile.getName());
            boolean selected = name != null && name.equals(profileComboBox.getSelectedItem());
            // The profile the app STARTED with (the immutable launch profile) — bold.
            boolean init = name != null && name.equals(initialProfileName);
            boolean isDefault = DEFAULT_PROFILE_NAME.equals(name);
            // The startup assignment (R2): a green check-circle on the assigned
            // profile, a gray circle otherwise, shown on EVERY row (exactly like the
            // system/node logging selector). It is the assignment marker only — the
            // applied/init/default cues below carry the status.
            boolean assigned = isAssignedProfile(name);
            cell.setIcon(assigned ? assignedIcon : unassignedIcon);
            cell.setIconTextGap(6);
            cell.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
            // The unsaved star follows the live editor for its current profile and
            // the workspace for profiles edited before switching away.
            boolean isCurrentProfile = name != null && name.equals(currentProfileName());
            boolean isDirty = isCurrentProfile ? hasUnsavedChanges() : dirtyProfiles.contains(name);
            cell.setText(name + (isDirty ? " *" : ""));
            // Font style: the init (launch) profile is BOLD, the (default) baseline
            // is ITALIC, and a profile that is both is bold-italic. The list's font is
            // used only as the family/size base; the style is always re-derived per row.
            Font baseFont = list.getFont();
            if (baseFont == null) {
                baseFont = UIManager.getFont("List.font");
            }
            int style = Font.PLAIN;
            if (init) {
                style |= Font.BOLD;
            }
            if (isDefault) {
                style |= Font.ITALIC;
            }
            // Derive EVERY row with deriveFont(style): it REPLACES the style, so a popup
            // list whose font FlatLaf synced to the combo's bold (launch) font cannot leak
            // bold onto the non-launch rows. Exactly the launch profile is bold, the
            // (default) baseline italic, and every other row plain.
            cell.setFont(baseFont.deriveFont(style));
            // The applied (green) color is shown in BOTH the selected and the
            // unselected state (it stays visible while the item is highlighted);
            // only the background follows the selection. Non-applied rows use the L&F's
            // default list text color — NOT list.getForeground(), which FlatLaf syncs with
            // the combo's own (applied green) foreground and would tint EVERY row green.
            cell.setForeground(applied
                    ? GuiColors.getApplied()
                    : (selected ? GuiColors.getSelected()
                            : (isSelected ? list.getSelectionForeground() : UIManager.getColor("List.foreground"))));
            cell.setBackground(isSelected ? list.getSelectionBackground() : list.getBackground());
            cell.setToolTipText(assignmentTooltip(name));
            return cell;
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        // Re-apply icons and recalculate sizes based on new font metrics
        updateProfileButtonsUI();
    }

    public JComboBox<String> getProfileComboBox() {
        return profileComboBox;
    }

    public boolean saveProfile() {
        String currentProfile = (String) profileComboBox.getSelectedItem();
        String suggestedName = currentProfile != null ? currentProfile : "";

        JTextField nameField = new JTextField(suggestedName);
        // Reserved names are rejected by saveProfileInternal().

        JPanel panel = new JPanel(new MigLayout("wrap 1, fillx, insets 0", "[grow]", "[]5[]5[]"));
        panel.add(new JLabel("Enter profile name:"));
        panel.add(nameField, "growx");

        JButton saveBtn = new JButton("Save");
        JButton discardBtn = new JButton("Discard");
        JButton cancelBtn = new JButton("Cancel");

        String report = getUnsavedChangesReport();
        if (report != null) {
            JLabel reportLabel = new JLabel(report);
            JScrollPane scroll = new JScrollPane(reportLabel);
            scroll.setPreferredSize(new Dimension(450, 150));
            scroll.setBorder(BorderFactory.createTitledBorder("Changes to be saved"));
            panel.add(scroll, "growx, gaptop 10");
        }

        Object[] options = { saveBtn, discardBtn, cancelBtn };

        JOptionPane pane = new JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.YES_NO_CANCEL_OPTION, null,
                options, saveBtn);
        JDialog dialog = pane.createDialog(this, "Save Profile As");

        saveBtn.addActionListener(e -> {
            pane.setValue(saveBtn);
            dialog.setVisible(false);
        });
        discardBtn.addActionListener(e -> {
            pane.setValue(discardBtn);
            dialog.setVisible(false);
        });
        cancelBtn.addActionListener(e -> {
            pane.setValue(cancelBtn);
            dialog.setVisible(false);
        });

        Runnable validate = () -> {
            String text = nameField.getText().trim();
            saveBtn.setEnabled(!text.isEmpty());
            dialog.pack();
        };

        nameField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                validate.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                validate.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                validate.run();
            }
        });

        validate.run();

        try {
            while (true) {
                pane.setValue(JOptionPane.UNINITIALIZED_VALUE);
                dialog.setVisible(true);
                Object value = pane.getValue();

                if (value == saveBtn) {
                    String name = nameField.getText().trim();
                    if (saveProfileInternal(name, true)) {
                        return true;
                    }
                } else if (value == discardBtn) {
                    performLoadProfile(savedProfile != null ? savedProfile.getName() : DEFAULT_PROFILE_NAME);
                    return false;
                } else {
                    return false;
                }
            }
        } finally {
            dialog.dispose();
        }
    }

    private boolean saveProfileInternal(String name, boolean confirmOverwrite) {
        if (name == null || name.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "Profile name must not be empty.",
                    "Action Not Allowed", JOptionPane.WARNING_MESSAGE);
            return false;
        }
        name = name.trim();
        try {
            if (confirmOverwrite && profileRepository.getProfileDir().resolve(name + ".properties").toFile().exists()) {
                int choice = DialogUtils.confirm(this,
                        DialogUtils.actionIcon(FontAwesome.FLOPPY_O, GuiColors.getButtonIcon()),
                        "Override profile settings",
                        "Profile '" + name + "' already exists. Do you want to overwrite it?",
                        JOptionPane.YES_NO_OPTION, null, null);
                if (choice != JOptionPane.YES_OPTION) {
                    return false;
                }
            }

            // Persist the outgoing profile's dirty state (only when saving to a
            // DIFFERENT name — Save As) so it survives the save: the combo selection
            // change below is programmatic (isProgrammaticChange = true), so the combo
            // listener does not persist it.
            String currentName = currentProfileName();
            if (currentName != null && !currentName.equals(name)) {
                persistAppearanceWorkspaceFor(currentName);
            }

            // Build the profile from current UI state
            AppearanceProfile profileToSave = new AppearanceProfile(name);
            profileToSave.setThemeClassName(UIManager.getLookAndFeel().getClass().getName());
            Font font = UIManager.getFont("Label.font");
            profileToSave.setGlobalFont(font);
            Font consoleFont = UIManager.getFont("TextArea.font");
            profileToSave.setConsoleFont(consoleFont);
            Map<String, Color> overrides = colorSettingsPanel.getCurrentOverrides();
            profileToSave.setColorOverrides(overrides);

            profileRepository.saveProfile(name, profileToSave);

            // The saved profile is clean now (the disk state matches the UI state).
            appearanceWorkspace.remove(name);
            dirtyProfiles.remove(name);

            isProgrammaticChange = true;
            try {
                updateLoadedStateFromProfile(name);

                // Update combobox
                boolean exists = false;
                for (int i = 0; i < profileComboBox.getItemCount(); i++) {
                    if (profileComboBox.getItemAt(i).equals(name)) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    profileComboBox.addItem(name);
                }
                profileComboBox.setSelectedItem(name);
            } finally {
                isProgrammaticChange = false;
            }

            JOptionPane.showMessageDialog(this, "Profile '" + name + "' saved successfully.", "Success",
                    JOptionPane.INFORMATION_MESSAGE);
            return true;

        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Error saving profile: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
            LOGGER.error("Failed to save appearance profile '{}'", name, e);
            return false;
        }
    }

    /**
     * Persists the startup profile assignment ({@code appearance.startupProfile})
     * and drops the legacy root-level {@code lastSelectedLafProfile} key (there is
     * no "last selected" concept — the assignment is the single pointer, R3).
     *
     * @param name the profile name to start the app with (never null)
     */
    private void saveStartupProfile(String name) {
        try {
            Path settingsPath = getGuiSettingsPath();
            JsonObject settings;
            if (Files.exists(settingsPath)) {
                try (BufferedReader reader = Files.newBufferedReader(settingsPath, StandardCharsets.UTF_8)) {
                    settings = JsonParser.parseReader(reader).getAsJsonObject();
                }
            } else {
                settings = new JsonObject();
            }
            if (!settings.has("appearance") || !settings.get("appearance").isJsonObject()) {
                settings.add("appearance", new JsonObject());
            }
            settings.getAsJsonObject("appearance").addProperty("startupProfile", name);
            settings.remove("lastSelectedLafProfile");
            if (Files.notExists(settingsPath.getParent())) {
                Files.createDirectories(settingsPath.getParent());
            }
            try (BufferedWriter writer = Files.newBufferedWriter(settingsPath, StandardCharsets.UTF_8)) {
                Gson gson = new GsonBuilder().setPrettyPrinting().create();
                writer.write(gson.toJson(settings));
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to persist the appearance startup profile", e);
        }
    }

    /**
     * Reads the effective startup profile from the app-level settings: the
     * {@code appearance.startupProfile} assignment first, falling back to the
     * legacy {@code lastSelectedLafProfile}, then the built-in {@code (default)}.
     * Legacy sentinels normalize to {@code (default)}; a stale (deleted)
     * assignment also falls back to {@code (default)}.
     *
     * @return the effective startup profile name (never null)
     */
    private String readStartupProfile() {
        try {
            Path settingsPath = getGuiSettingsPath();
            if (Files.exists(settingsPath)) {
                try (BufferedReader reader = Files.newBufferedReader(settingsPath, StandardCharsets.UTF_8)) {
                    JsonObject settings = JsonParser.parseReader(reader).getAsJsonObject();
                    String name = AppearanceModule.resolveStartupProfileName(settings);
                    if (!DEFAULT_PROFILE_NAME.equals(name)
                            && !profileRepository.getProfileDir().resolve(name + ".properties").toFile().exists()) {
                        return DEFAULT_PROFILE_NAME; // stale assignment (profile deleted)
                    }
                    return name;
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read the startup appearance profile; using '{}'", DEFAULT_PROFILE_NAME, e);
        }
        return DEFAULT_PROFILE_NAME;
    }

    /**
     * One-time migration of the legacy {@code lastSelectedLafProfile} key to the
     * new {@code appearance.startupProfile} pointer (best-effort; never fatal).
     * Writes only when the new key is absent/different or the legacy key is
     * present, so it is effectively a single write per settings file.
     *
     * @param effectiveName the effective startup profile to persist
     */
    private void migrateStartupProfileSetting(String effectiveName) {
        try {
            Path settingsPath = getGuiSettingsPath();
            if (!Files.exists(settingsPath)) {
                return; // no settings file yet — nothing to migrate
            }
            JsonObject settings;
            try (BufferedReader reader = Files.newBufferedReader(settingsPath, StandardCharsets.UTF_8)) {
                settings = JsonParser.parseReader(reader).getAsJsonObject();
            }
            boolean needsWrite = false;
            JsonObject appearanceObj = settings.has("appearance") && settings.get("appearance").isJsonObject()
                    ? settings.getAsJsonObject("appearance") : null;
            boolean hasCurrentKey = appearanceObj != null && appearanceObj.has("startupProfile")
                    && appearanceObj.get("startupProfile").isJsonPrimitive()
                    && effectiveName.equals(appearanceObj.get("startupProfile").getAsString());
            if (!hasCurrentKey) {
                if (appearanceObj == null) {
                    appearanceObj = new JsonObject();
                    settings.add("appearance", appearanceObj);
                }
                appearanceObj.addProperty("startupProfile", effectiveName);
                needsWrite = true;
            }
            if (settings.has("lastSelectedLafProfile")) {
                settings.remove("lastSelectedLafProfile");
                needsWrite = true;
            }
            if (needsWrite) {
                try (BufferedWriter writer = Files.newBufferedWriter(settingsPath, StandardCharsets.UTF_8)) {
                    Gson gson = new GsonBuilder().setPrettyPrinting().create();
                    writer.write(gson.toJson(settings));
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to migrate the appearance startup profile setting", e);
        }
    }

    /**
     * Whether the given profile is the current startup assignment. The built-in
     * {@code (default)} is "assigned" when no other profile is (the fallback).
     *
     * @param name the profile name
     * @return true when the profile is the startup assignment
     */
    private boolean isAssignedProfile(String name) {
        if (name == null) {
            return false;
        }
        if (DEFAULT_PROFILE_NAME.equals(name)) {
            return DEFAULT_PROFILE_NAME.equals(assignedProfileName);
        }
        return name.equals(assignedProfileName);
    }

    /**
     * Toggles the startup assignment on the profile menu's check icon (WITHOUT
     * changing the selection, R5): clicking a not-assigned profile assigns it;
     * clicking the assigned profile unassigns it (back to {@code (default)}).
     * The built-in {@code (default)} is the fallback: clicking its icon while
     * another profile is assigned DELETES that assignment (the app then starts
     * with {@code (default)}); clicking it while it is already the assignment is
     * a no-op (there is nothing else to fall back to).
     *
     * @param profileName the profile the icon was clicked on
     */
    private void toggleAssignment(String profileName) {
        if (profileName == null || profileName.isBlank()) {
            return;
        }
        boolean wasAssigned = isAssignedProfile(profileName);
        // A non-default profile: assign it, or unassign it (back to (default)).
        // The (default) fallback: assigning it deletes the current assignment;
        // when it is already the assignment the toggle is a no-op.
        String newValue = wasAssigned ? DEFAULT_PROFILE_NAME : profileName;
        if (newValue.equals(assignedProfileName)) {
            return; // no change (e.g. clicking the already-assigned (default) fallback)
        }
        saveStartupProfile(newValue);
        assignedProfileName = newValue;
        LOGGER.info("Appearance startup profile set to '{}'", newValue);
        refreshAssignmentDisplay();
    }

    /**
     * Forces every profile-selector surface to re-read the (single) startup
     * assignment and repaint itself: the collapsed combo (its selected row) and,
     * while the popup is open, the popup list. Each row re-renders its check from
     * {@link #isAssignedProfile}, so after this call exactly the assigned profile
     * keeps its green check and every previously-assigned row reverts to the gray
     * circle — the single {@link #assignedProfileName} pointer is the only source
     * of truth for the check.
     * <p>
     * Centralized here (called from {@link #toggleAssignment}) so the refresh is
     * identical no matter which surface triggered the toggle: toggling from the
     * collapsed combo's icon used to repaint only the combo, leaving the open
     * popup list with a stale check on the previously-assigned row. The popup list
     * is painted with an immediate full-bounds pass (not just the clicked row),
     * because a plain async {@code repaint()} can be clipped to the dirty region
     * and leave a stale check on a row that was not re-painted.
     * </p>
     */
    private void refreshAssignmentDisplay() {
        if (profileComboBox == null) {
            return;
        }
        // The collapsed combo shows the selected row; repaint it so its check
        // reflects the new single assignment.
        profileComboBox.repaint();
        // While the popup is open, force the popup list to fully re-render EVERY
        // row so the stale check from a previous assignment is cleared.
        JList<?> list = popupList(profileComboBox);
        if (list == null) {
            return;
        }
        int width = Math.max(1, list.getWidth());
        int height = Math.max(1, list.getHeight());
        if (list.isShowing()) {
            list.paintImmediately(0, 0, width, height);
        } else {
            list.repaint(0, 0, width, height);
        }
    }

    /**
     * The profile row tooltip: notes which status cues apply to this profile
     * (applied = what the app shows now, init = what it started with, default =
     * the built-in baseline) and then the assignment (check icon) hint — the icon
     * zone toggles the startup assignment without changing the selection.
     */
    private String assignmentTooltip(String name) {
        boolean applied = name != null && savedProfile != null && name.equals(savedProfile.getName());
        boolean init = name != null && name.equals(initialProfileName);
        boolean isDefault = DEFAULT_PROFILE_NAME.equals(name);
        StringBuilder sb = new StringBuilder();
        if (applied) {
            sb.append("Applied now. ");
        }
        if (init) {
            sb.append("Start profile. ");
        }
        if (isDefault) {
            sb.append("Built-in ").append(DEFAULT_PROFILE_NAME_HTML).append(". ");
        }
        sb.append(isDefault
                ? (isAssignedProfile(name)
                        ? "The current startup profile (no other profile is assigned)."
                        : "Click the icon to delete the current assignment - the app then starts with the built-in "
                                + DEFAULT_PROFILE_NAME_HTML + ".")
                : (isAssignedProfile(name)
                        ? "Starts the app. Click the icon to unassign it - the app then starts with the built-in "
                                + DEFAULT_PROFILE_NAME_HTML + "."
                        : "Click the icon to assign this profile as the one the app starts with."));
        // The tooltip renders HTML, so the name fragment carries its <i> style.
        return "<html>" + sb + "</html>";
    }

    /**
     * Wires the profile menu's check-icon click handling onto the popup's list: a
     * click inside the left icon zone toggles the startup assignment of the
     * clicked row WITHOUT changing the profile selection (the press over the icon
     * is CONSUMED, so the popup stays open); a click on the row's name keeps the
     * normal selection behavior (which loads the profile, R5). The L&amp;F's UI
     * delegate recreates the popup on a runtime Look-and-Feel change, so this is
     * invoked on every popup show (and once from the constructor) and is a no-op
     * while the bound list is unchanged. Package-private so tests can bind it
     * without showing the popup (headless).
     *
     * @param combo the profile combo whose popup list carries the check icons
     */
    void bindAssignmentIconClickHandler(JComboBox<String> combo) {
        JList<?> list = popupList(combo);
        if (list == null) {
            return; // the L&F does not expose a ComboPopup — the check icon is display-only
        }
        if (list == boundAssignmentIconClickList) {
            return; // the popup survived (no L&F change) — already bound
        }
        MouseListener[] originals = list.getMouseListeners();
        for (MouseListener original : originals) {
            list.removeMouseListener(original);
        }
        MouseListener hook = new MouseListener() {
            @Override
            public void mousePressed(MouseEvent e) {
                int index = assignmentIconRowIndex(list, e);
                if (index < 0) {
                    for (MouseListener original : originals) {
                        original.mousePressed(e);
                    }
                    return; // the row's name — the normal selection behavior
                }
                Object element = list.getModel().getElementAt(index);
                if (!(element instanceof String name) || name.isBlank()) {
                    for (MouseListener original : originals) {
                        original.mousePressed(e);
                    }
                    return;
                }
                // Toggle the assignment of THIS row only and consume the press:
                // no selection, no popup close. toggleAssignment refreshes every
                // selector surface (the popup list and the collapsed combo).
                toggleAssignment(name);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (assignmentIconRowIndex(list, e) < 0) {
                    for (MouseListener original : originals) {
                        original.mouseReleased(e);
                    }
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (assignmentIconRowIndex(list, e) < 0) {
                    for (MouseListener original : originals) {
                        original.mouseClicked(e);
                    }
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                for (MouseListener original : originals) {
                    original.mouseEntered(e);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                for (MouseListener original : originals) {
                    original.mouseExited(e);
                }
            }
        };
        list.addMouseListener(hook);
        list.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int index = assignmentIconRowIndex(list, e);
                boolean overIcon = index >= 0;
                list.setCursor(overIcon
                        ? java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
                        : java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.DEFAULT_CURSOR));
                if (overIcon) {
                    Object element = list.getModel().getElementAt(index);
                    if (element instanceof String name) {
                        list.setToolTipText(assignmentTooltip(name));
                        return;
                    }
                }
                list.setToolTipText(null);
            }
        });
        boundAssignmentIconClickAdapter = hook;
        boundAssignmentIconClickList = list;
    }

    /**
     * The index of the profile menu row under the point of the given event, when
     * that point is over the row's left icon zone (the assignment check icon),
     * else -1. A point past the icon zone keeps the normal selection behavior.
     *
     * @param list the profile menu's popup list
     * @param e    the mouse event
     * @return the row index over that row's icon, else -1
     */
    private static int assignmentIconRowIndex(JList<?> list, MouseEvent e) {
        int index = list.locationToIndex(e.getPoint());
        if (index < 0) {
            return -1;
        }
        return e.getX() - list.getInsets().left > ProfileCellRenderer.ASSIGNMENT_ICON_ZONE_WIDTH
                ? -1 : index;
    }

    /**
     * Whether the point of the given event is over the left icon zone of the
     * COLLAPSED profile combo (the assignment check icon on the selected row) —
     * the same zone the popup rows use.
     *
     * @param combo the collapsed profile combo
     * @param e     the mouse event
     * @return true when the point is over the combo's left icon zone
     */
    private static boolean isOverCollapsedIconZone(JComboBox<?> combo, MouseEvent e) {
        int x = e.getX() - combo.getInsets().left;
        return x >= 0 && x <= ProfileCellRenderer.ASSIGNMENT_ICON_ZONE_WIDTH;
    }

    /**
     * Makes the assignment check icon on the COLLAPSED profile combo clickable: a
     * press over the left icon zone toggles the selected profile's assignment
     * (check on / off) WITHOUT opening the dropdown, while any other press keeps
     * the combo's normal open-dropdown behavior. Mirrors the popup's
     * {@link #bindAssignmentIconClickHandler} but targets the combo itself. The
     * combo's UI mouse listener is wrapped (removed and re-invoked by the hook);
     * the previously bound hook and motion listener are removed first, and this is
     * re-invoked on every popup show to survive an L&amp;F recreation of the combo's
     * UI (which re-installs its own mouse listener). The hook also captures the
     * combo's UI instance at bind time and, once a Look-and-Feel change re-installs
     * it, stops re-invoking the captured listeners: the old UI's popup is disposed
     * (its {@code comboBox} is null) so re-invoking them would throw, while the
     * combo's new UI mouse listener — left in the event multicaster — opens the
     * dropdown on its own. Package-private so tests can bind it without showing
     * the popup (headless).
     *
     * @param combo the profile combo whose collapsed icon zone toggles the assignment
     */
    void bindCollapsedComboIconToggle(JComboBox<String> combo) {
        if (boundCollapsedComboToggleHook != null) {
            combo.removeMouseListener(boundCollapsedComboToggleHook);
        }
        if (boundCollapsedComboToggleMotion != null) {
            combo.removeMouseMotionListener(boundCollapsedComboToggleMotion);
        }
        MouseListener[] originals = combo.getMouseListeners();
        for (MouseListener original : originals) {
            combo.removeMouseListener(original);
        }
        // Capture the combo's current UI so the hook can detect a later Look-and-Feel
        // change: re-installing the combo's UI (AppearanceModule.updateAllUIs on a
        // theme change) disposes the old combo popup, so the captured `originals`
        // (the old UI's mouse listener) become stale — re-invoking one of them
        // reaches the disposed popup's getDisplaySize, whose comboBox is null.
        final javax.swing.plaf.ComponentUI uiAtBind = combo.getUI();
        MouseListener hook = new MouseListener() {
            /** Whether the combo still carries the UI captured at bind time (no L&F change). */
            private boolean uiUnchanged() {
                return combo.getUI() == uiAtBind;
            }

            @Override
            public void mousePressed(MouseEvent e) {
                if (isOverCollapsedIconZone(combo, e)) {
                    String selected = (String) combo.getSelectedItem();
                    if (selected != null && !selected.isBlank()) {
                        // toggleAssignment refreshes both the combo and the open
                        // popup list, so no separate repaint is needed here.
                        toggleAssignment(selected);
                    }
                    return; // consume the press: the dropdown stays closed
                }
                // After an L&F change the captured `originals` are the disposed old UI's
                // mouse listener — re-invoking them NPEs. Do nothing instead: the
                // combo's current UI mouse listener (in the event multicaster) opens the
                // dropdown on its own.
                if (!uiUnchanged()) {
                    return;
                }
                for (MouseListener original : originals) {
                    original.mousePressed(e);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (!isOverCollapsedIconZone(combo, e) && uiUnchanged()) {
                    for (MouseListener original : originals) {
                        original.mouseReleased(e);
                    }
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (!isOverCollapsedIconZone(combo, e) && uiUnchanged()) {
                    for (MouseListener original : originals) {
                        original.mouseClicked(e);
                    }
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                if (!uiUnchanged()) {
                    return;
                }
                for (MouseListener original : originals) {
                    original.mouseEntered(e);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (!uiUnchanged()) {
                    return;
                }
                for (MouseListener original : originals) {
                    original.mouseExited(e);
                }
            }
        };
        combo.addMouseListener(hook);
        MouseMotionListener motion = new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                boolean overIcon = isOverCollapsedIconZone(combo, e);
                combo.setCursor(overIcon
                        ? java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
                        : java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.DEFAULT_CURSOR));
                if (overIcon) {
                    String selected = (String) combo.getSelectedItem();
                    combo.setToolTipText(selected != null ? assignmentTooltip(selected) : null);
                    return;
                }
                combo.setToolTipText(null);
            }
        };
        combo.addMouseMotionListener(motion);
        boundCollapsedComboToggleHook = hook;
        boundCollapsedComboToggleMotion = motion;
    }

    /**
     * The popup list the check-icon click handler is currently bound to
     * (package-private for tests; null while unbound).
     *
     * @return the bound popup list, or null
     */
    JList<?> getBoundAssignmentIconClickList() {
        return boundAssignmentIconClickList;
    }

    /**
     * The profile menu's popup list — the component the check icons are painted
     * on. The list is owned by the L&amp;F's UI delegate (the {@code ComboPopup} the
     * {@code BasicComboBoxUI} creates) and has no direct public access, so this
     * reaches it through the UI delegate's accessible children (child 0 is the
     * popup) — the same route the JDK's own {@code JComboBox} accessible context
     * uses.
     *
     * @param combo the profile combo
     * @return the popup's list, or null when the L&F does not expose a
     *         {@code ComboPopup} as its accessible popup child
     */
    private static JList<?> popupList(JComboBox<?> combo) {
        try {
            javax.accessibility.Accessible child = combo.getUI().getAccessibleChild(combo, 0);
            return (child instanceof javax.swing.plaf.basic.ComboPopup popup)
                    ? popup.getList() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void loadProfiles(JComboBox<String> comboBox) {
        try {
            // The virtual (default) entry is ALWAYS present (first, italic, non-mutable).
            if (!comboHasItem(comboBox, DEFAULT_PROFILE_NAME)) {
                comboBox.addItem(DEFAULT_PROFILE_NAME);
            }
            for (String profileName : profileRepository.discoverProfiles()) {
                if (!comboHasItem(comboBox, profileName)) {
                    comboBox.addItem(profileName);
                }
            }
            // Select the startup (assigned) profile.
            String startup = readStartupProfile();
            if (comboHasItem(comboBox, startup)) {
                comboBox.setSelectedItem(startup);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to load appearance profiles from disk", e);
        }
    }

    private static boolean comboHasItem(JComboBox<String> comboBox, String name) {
        for (int i = 0; i < comboBox.getItemCount(); i++) {
            if (name.equals(comboBox.getItemAt(i))) {
                return true;
            }
        }
        return false;
    }

    public void renameProfile(String oldProfileName) {
        if (oldProfileName == null || oldProfileName.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "No profile selected to rename.", "Rename Profile",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }

        String newProfileName = (String) JOptionPane.showInputDialog(
                this,
                "Enter new name for profile '" + oldProfileName + "':",
                "Rename Profile",
                JOptionPane.PLAIN_MESSAGE,
                null,
                null,
                oldProfileName);

        if (newProfileName == null || newProfileName.trim().isEmpty()
                || newProfileName.trim().equals(oldProfileName)) {
            return; // User cancelled or entered the same name
        }
        newProfileName = newProfileName.trim();

        try {
            if (profileRepository.getProfileDir().resolve(newProfileName + ".properties").toFile().exists()) {
                JOptionPane.showMessageDialog(this, "A profile with the name '" + newProfileName + "' already exists.",
                        "Error", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (!profileRepository.getProfileDir().resolve(oldProfileName + ".properties").toFile().exists()) {
                JOptionPane.showMessageDialog(this, "Profile '" + oldProfileName + "' not found.", "Error",
                        JOptionPane.ERROR_MESSAGE);
                return;
            }

            profileRepository.renameProfile(oldProfileName, newProfileName);

            // Move the in-memory (unsaved) workspace entry under the new name (the
            // updateLoadedStateFromProfile / combo change below is programmatic, so
            // the combo listener does not re-record it).
            AppearanceProfile renamedDirty = appearanceWorkspace.remove(oldProfileName);
            dirtyProfiles.remove(oldProfileName);
            if (renamedDirty != null) {
                appearanceWorkspace.put(newProfileName, renamedDirty);
                dirtyProfiles.add(newProfileName);
            }
            AppearanceProfile renamedBaseline = appearanceBaselines.remove(oldProfileName);
            if (renamedBaseline != null) {
                appearanceBaselines.put(newProfileName, renamedBaseline.copy(newProfileName));
            }

            // Maintain the startup assignment pointer if it pointed to the old name.
            if (oldProfileName.equals(assignedProfileName)) {
                saveStartupProfile(newProfileName);
                assignedProfileName = newProfileName;
            }

            updateLoadedStateFromProfile(newProfileName);
            // Update combobox
            profileComboBox.removeItem(oldProfileName);
            profileComboBox.addItem(newProfileName);
            profileComboBox.setSelectedItem(newProfileName);
            updateProfileButtonStates();

            JOptionPane.showMessageDialog(this,
                    "Profile '" + oldProfileName + "' renamed to '" + newProfileName + "' successfully.", "Success",
                    JOptionPane.INFORMATION_MESSAGE);

        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Error renaming profile: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
            LOGGER.error("Failed to rename appearance profile '{}' to '{}'", oldProfileName, newProfileName, e);
        }
    }

    public void loadProfile(String profileName) {
        if (profileName == null || profileName.trim().isEmpty()
                || (savedProfile != null && profileName.equals(savedProfile.getName())))
            return;

        // Switch = immediate (the module logging profile panel's convention): the
        // outgoing profile's unsaved (dirty) appearance is persisted into the
        // per-profile workspace first (so it is restored on the switch back), and
        // the target profile is loaded directly — no "unsaved changes" prompt. The
        // target is read from its workspace state when it is dirty, otherwise from
        // disk (performLoadProfileNow).
        persistAppearanceWorkspaceFor(currentProfileName());
        performLoadProfile(profileName);
    }

    public boolean checkUnsavedChangesAndProceed(boolean allowKeepUnsaved, Runnable onProceed, Runnable onCancel) {
        return checkUnsavedChangesAndProceed(allowKeepUnsaved, true, onProceed, onCancel);
    }

    /**
     * Like {@link #checkUnsavedChangesAndProceed(boolean, Runnable, Runnable)}, but with control over
     * what "Discard" does: when {@code reloadCurrentOnDiscard} is {@code true} (the default) the
     * current profile is reloaded from disk first (restoring its saved state); when {@code false}
     * the discard is implicit — the caller's {@code onProceed} continuation is expected to fully
     * re-specify the appearance (e.g. by loading another profile), so no intermediate reload
     * of the current profile happens.
     */
    private boolean checkUnsavedChangesAndProceed(boolean allowKeepUnsaved, boolean reloadCurrentOnDiscard,
            Runnable onProceed, Runnable onCancel) {
        String report = getUnsavedChangesReport();
        if (report == null) {
            if (onProceed != null)
                onProceed.run();
            return true;
        }

        Object[] message = {
                "You have unsaved changes in profile '"
                        + (savedProfile != null ? savedProfile.getName() : DEFAULT_PROFILE_NAME) + "'.",
                report,
                "What would you like to do?"
        };
        Object[] options;
        if (allowKeepUnsaved) {
            options = new Object[] { "Save Profile As", "Keep Unsaved", "Discard", "Cancel" };
        } else {
            options = new Object[] { "Save Profile As", "Discard", "Cancel" };
        }

        int result = JOptionPane.showOptionDialog(this, message, "Unsaved Changes",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, options, options[0]);

        if (result == 0) { // Save Profile As
            if (saveProfile()) {
                if (onProceed != null)
                    onProceed.run();
                return true;
            }
            return false;
        }

        int discardIndex = allowKeepUnsaved ? 2 : 1;
        int keepUnsavedIndex = 1;

        if (allowKeepUnsaved && result == keepUnsavedIndex) {
            if (onProceed != null)
                onProceed.run();
            return true;
        } else if (result == discardIndex) {
            if (reloadCurrentOnDiscard) {
                // "Discard" restores the current profile's saved state in the UI.
                // (When false, the onProceed continuation fully re-specifies the
                // appearance — see the 4-arg overload's javadoc.) Drop the in-memory
                // (unsaved) state first so the reload reads the disk content
                // (performLoadProfileNow would otherwise restore the workspace state).
                String discardName = savedProfile != null ? savedProfile.getName() : DEFAULT_PROFILE_NAME;
                appearanceWorkspace.remove(discardName);
                dirtyProfiles.remove(discardName);
                performLoadProfile(discardName);
            }
            if (onProceed != null) {
                SwingUtilities.invokeLater(onProceed);
            }
            return true;
        } else { // Cancel
            if (onCancel != null)
                onCancel.run();
            return false;
        }
    }

    private String getUnsavedChangesReport() {
        if (savedProfile == null)
            return null;
        StringBuilder report = new StringBuilder(
                "<html><b>Unsaved changes in Look and Feel Settings (Profile: '" + savedProfile.getName()
                        + "'):</b><ul>");
        boolean changesFound = false;

        // Check theme
        String currentTheme = UIManager.getLookAndFeel().getClass().getName();
        if (!currentTheme.equals(savedProfile.getThemeClassName())) {
            changesFound = true;
            String oldName = getLookAndFeelName(savedProfile.getThemeClassName());
            String newName = UIManager.getLookAndFeel().getName();
            report.append("<li>Theme: '").append(oldName).append("' &rarr; '").append(newName).append("'</li>");
        }

        // Check global font
        Font currentGlobal = AppearanceModule.getActiveCustomFont();
        if (!fontsMatch(currentGlobal, savedProfile.getGlobalFont())) {
            changesFound = true;
            report.append("<li>Global font: '").append(formatFont(savedProfile.getGlobalFont())).append("' &rarr; '")
                    .append(formatFont(currentGlobal)).append("'</li>");
        }

        // Check console font
        Font currentConsole = AppearanceModule.getActiveConsoleFont();
        if (!fontsMatch(currentConsole, savedProfile.getConsoleFont())) {
            changesFound = true;
            report.append("<li>Console font: '").append(formatFont(savedProfile.getConsoleFont())).append("' &rarr; '")
                    .append(formatFont(currentConsole)).append("'</li>");
        }

        // Check colors
        Map<String, Color> currentColors = colorSettingsPanel != null ? colorSettingsPanel.getCurrentOverrides()
                : Collections.emptyMap();
        if (!currentColors.equals(savedProfile.getColorOverrides())) {
            changesFound = true;
            report.append("<li>Color modifications:<ul>");

            // Find added or modified overrides
            for (Map.Entry<String, Color> entry : currentColors.entrySet()) {
                String key = entry.getKey();
                Color newVal = entry.getValue();
                Color oldVal = savedProfile.getColorOverrides().get(key);

                if (oldVal == null) {
                    Color themeColor = ColorPaletteManager.getThemeColor(key);
                    report.append("<li>").append(key).append(": default ").append(toHexString(themeColor))
                            .append(" &rarr; ").append(toHexString(newVal)).append("</li>");
                } else if (!oldVal.equals(newVal)) {
                    report.append("<li>").append(key).append(": '").append(toHexString(oldVal)).append("' &rarr; '")
                            .append(toHexString(newVal)).append("'</li>");
                }
            }

            // Find removed overrides (reverted to palette default)
            for (String key : savedProfile.getColorOverrides().keySet()) {
                if (!currentColors.containsKey(key)) {
                    Color themeColor = ColorPaletteManager.getThemeColor(key);
                    report.append("<li>").append(key).append(": '")
                            .append(toHexString(savedProfile.getColorOverrides().get(key)))
                            .append("' &rarr; default ").append(toHexString(themeColor)).append("</li>");
                }
            }
            report.append("</ul></li>");
        }

        report.append("</ul></html>");
        return changesFound ? report.toString() : null;
    }

    private String getLookAndFeelName(String className) {
        if (className == null) {
            className = FlatDarkLaf.class.getName();
        }
        for (UIManager.LookAndFeelInfo laf : UIManager.getInstalledLookAndFeels()) {
            if (laf.getClassName().equals(className)) {
                return laf.getName();
            }
        }
        // Fallback to simple class name if not found in installed LAFs
        int lastDot = className.lastIndexOf('.');
        return lastDot != -1 ? className.substring(lastDot + 1) : className;
    }

    private String formatFont(Font f) {
        if (f == null)
            return "Default";
        return f.getFamily() + " " + f.getSize();
    }

    private void performLoadProfile(String profileName) {
        // Let the current selector/button event finish before FlatLaf captures
        // the visible windows for its animated theme transition.
        SwingUtilities.invokeLater(() -> performLoadProfileNow(profileName));
    }

    private void performLoadProfileNow(String profileName) {
        LOGGER.info("Loading Look and Feel profile: '{}'", profileName);
        isProgrammaticChange = true;
        boolean snapshotShown = false;
        try {
            // The editor's source: the profile's dirty workspace state (the unsaved
            // edits held while the user worked on another profile) wins over the disk
            // content (or the built-in L0 values for (default)). The baseline
            // (savedProfile) is ALWAYS the saved/built-in state — the dirty detection
            // compares the live UI state to it, so dirty edits stay dirty across a
            // switch round-trip.
            AppearanceProfile baseline = DEFAULT_PROFILE_NAME.equals(profileName)
                    ? AppearanceDefaults.createDefaultProfile()
                    : profileRepository.loadProfile(profileName);
            if (baseline == null) {
                throw new IllegalArgumentException("Appearance profile '" + profileName + "' was not found.");
            }
            applyCachedBaselineFonts(baseline);
            AppearanceProfile dirty = dirtyProfiles.contains(profileName)
                    ? appearanceWorkspace.get(profileName)
                    : null;
            AppearanceProfile toApply = (dirty != null) ? dirty : baseline;

            FlatAnimatedLafChange.showSnapshot();
            snapshotShown = true;

            String themeClassName = toApply.getThemeClassName();
            if (themeClassName != null) {
                UIManager.setLookAndFeel(themeClassName);
            }

            AppearanceModule.updateCommonFontKeys(toApply.getGlobalFont());
            AppearanceModule.updateCommonConsoleFontKeys(toApply.getConsoleFont());

            // Apply the to-apply color overrides to the live palette and the color
            // panel BEFORE updateAllUIs (it reads the panel's current overrides and
            // re-paints the palette from them) — the same order as
            // applyAppearanceProfile.
            ColorPaletteManager.updatePalette(toApply.getColorOverrides());
            colorSettingsPanel.setProfileOverrides(toApply.getColorOverrides());
            AppearanceModule.updateAllUIs();
            // The baseline (savedProfile) is the disk content — it must NOT be the
            // dirty workspace state, or the dirty detection would report clean.
            setSavedBaseline(baseline);
            profileComboBox.setSelectedItem(profileName);

            // Switching does NOT change the startup assignment — only the profile
            // menu's check icon does (D1: "switch = immediate" and "assign =
            // startup" are orthogonal; there is no "last selected" to persist).
            FlatAnimatedLafChange.hideSnapshotWithAnimation();
            snapshotShown = false;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.error("Failed to load appearance profile '{}'", profileName, e);
            JOptionPane.showMessageDialog(this, "Error loading profile: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
        } finally {
            if (snapshotShown) {
                FlatAnimatedLafChange.hideSnapshotWithAnimation();
            }
            isProgrammaticChange = false;
            updateDirtyStatus();
        }
    }

    private void resetToDefault() {
        SwingUtilities.invokeLater(this::resetToDefaultNow);
    }

    /**
     * The "Reset to Saved" action: discards the selected profile's in-memory (unsaved)
     * workspace state and reloads it from disk. Does NOT save — it only resets the
     * live editor (the module logging profile panel's {@code resetFromSaved} analog).
     * The virtual {@code (default)} baseline has no on-disk file: its "saved" content
     * IS the built-in L0 baseline, so on it the action delegates to
     * {@link #resetToDefault()} — the same role, by user request.
     */
    private void resetFromSaved() {
        String name = currentProfileName();
        if (name == null) {
            return;
        }
        if (DEFAULT_PROFILE_NAME.equals(name)) {
            resetToDefault();
            return;
        }
        // Drop the in-memory (unsaved) state: the reload below then reads the disk
        // content (the profile becomes clean).
        appearanceWorkspace.remove(name);
        dirtyProfiles.remove(name);
        performLoadProfile(name);
    }

    private void resetToDefaultNow() {
        isProgrammaticChange = true;
        try {
            resetToDefaultInternal();
            if (DEFAULT_PROFILE_NAME.equals(currentProfileName())) {
                appearanceWorkspace.remove(DEFAULT_PROFILE_NAME);
                dirtyProfiles.remove(DEFAULT_PROFILE_NAME);
            }
        } finally {
            isProgrammaticChange = false;
            updateDirtyStatus();
        }
    }

    private void resetToDefaultInternal() {
        boolean snapshotShown = false;
        try {
            FlatAnimatedLafChange.showSnapshot();
            snapshotShown = true;
            // Reset to a known default theme, e.g., FlatDarkLaf
            UIManager.setLookAndFeel(FlatDarkLaf.class.getName());
            // Restore the effective L0 fonts captured for (default), rather than
            // re-reading mutable UIManager defaults after a user font edit.
            AppearanceProfile defaultBaseline = appearanceBaselines.get(DEFAULT_PROFILE_NAME);
            AppearanceModule.updateCommonFontKeys(
                    defaultBaseline != null ? defaultBaseline.getGlobalFont() : null);
            AppearanceModule.updateCommonConsoleFontKeys(
                    defaultBaseline != null ? defaultBaseline.getConsoleFont() : null);
            // Reset colors
            ColorPaletteManager.updatePalette(null);
            colorSettingsPanel.setProfileOverrides(null);
            AppearanceModule.updateAllUIs();
            FlatAnimatedLafChange.hideSnapshotWithAnimation();
            snapshotShown = false;
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Error resetting to default: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
        } finally {
            if (snapshotShown) {
                FlatAnimatedLafChange.hideSnapshotWithAnimation();
            }
        }

    }

    private static String toHexString(Color color) {
        if (color.getAlpha() == 255) {
            return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
        } else {
            return String.format("#%02X%02X%02X%02X", color.getAlpha(), color.getRed(), color.getGreen(),
                    color.getBlue());
        }
    }

    private void showProfileHelp() {
        JDialog dialog = buildProfileHelpDialog();
        dialog.setVisible(true);
        // The modal dialog owns the pointer while it is open, so the main window
        // stops receiving mouse-exited and the help button's rollover (hover) state
        // stays ON — the ? glyph would remain grown until the next hover. Reset it to
        // the normal size once the dialog closes.
        helpBtn.getModel().setRollover(false);
    }

    /**
     * Builds (but does not show) the modal "About Look and Feel Profiles" dialog.
     * A custom modal dialog (a JOptionPane option dialog is fixed-size): it is
     * resizable, and the content is sized to fit so no vertical scrollbar is needed
     * at the initial size — the scrollbar remains as a fallback if the dialog is
     * shrunk or the content genuinely exceeds the screen height.
     * <p>
     * The content keeps a fixed wrap width as the dialog is resized; widening adds
     * empty space, while narrowing below the content's natural width shows a horizontal
     * scrollbar. Its minimum HEIGHT is pinned to the preferred height so a shrunk dialog
     * shows the vertical scrollbar instead of squishing the content. The scroll pane
     * carries no border (the L&F's default frame would draw a visible rectangle
     * around the content) and the root's left/right margins are identical.
     *
     * @return the packed, centered (but not yet visible) dialog
     */
    JDialog buildProfileHelpDialog() {
        JPanel help = buildProfileHelpContent();
        Dimension naturalSize = help.getPreferredSize();
        help.setPreferredSize(naturalSize);
        help.setMinimumSize(naturalSize);
        help.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        JScrollPane scroll = new JScrollPane(help,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        // The L&F's default scroll-pane border would draw a visible frame around the
        // content — the dialog IS the frame.
        scroll.setBorder(BorderFactory.createEmptyBorder());
        HelpDialog.sizeScrollToContent(scroll, help);
        Window ownerWindow = SwingUtilities.getWindowAncestor(this);
        Frame ownerFrame = (ownerWindow instanceof Frame) ? (Frame) ownerWindow : null;
        JDialog dialog = new JDialog(ownerFrame, "About Look and Feel Profiles", true);
        dialog.setResizable(true);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        // Identical left/right margins: the content sits symmetrically in the dialog.
        root.setBorder(BorderFactory.createEmptyBorder(14, 28, 12, 28));
        root.add(scroll, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        JButton ok = new JButton("OK");
        ok.addActionListener(e -> dialog.dispose());
        buttons.add(ok);
        root.add(buttons, BorderLayout.SOUTH);
        dialog.setContentPane(root);
        // ESC closes the dialog as well.
        dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "profile-help-close");
        dialog.getRootPane().getActionMap().put("profile-help-close", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                dialog.dispose();
            }
        });
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.pack();
        // Preferred size = the packed (text) size; maximum = the screen.
        HelpDialog.capToScreen(dialog);
        // The dialog can be narrowed below the content's natural width — the
        // horizontal scrollbar then scrolls the content (no clipping, no squeezed
        // re-wrap) — and shrunk in height, where the re-pinned content height brings
        // the vertical scrollbar out. The height floor stays at 200px.
        dialog.setMinimumSize(new Dimension(260, 200));
        dialog.setLocationRelativeTo(this);
        return dialog;
    }

    /**
     * Builds the content of the "About Look and Feel Profiles" dialog — the SAME
     * structured {@code HelpDialog} row family the logging profile help uses (title,
     * short plain-text action rows with the real toolbar icons, section headings —
     * no horizontal separator lines), plus a "Reading the profile list" legend
     * grouped into Color descriptions / Sign descriptions / Text types, so the
     * user knows what each colour, icon and text style means.
     *
     * @return the (detached) content panel
     */
    JPanel buildProfileHelpContent() {
        JComponent help = HelpDialog.content();
        help.add(HelpDialog.title("Look and Feel Profiles"));
        help.add(Box.createVerticalStrut(10));
        help.add(HelpDialog.paragraph(
                "Appearance profiles save and load themes, fonts and color settings."));
        help.add(Box.createVerticalStrut(12));
        help.add(HelpDialog.actionRow(newProfileBtn.getIcon(), "New Profile",
                "Creates a new profile from the application's default appearance."));
        help.add(HelpDialog.actionRow(saveAsBtn.getIcon(), "Save As",
                "Saves the current appearance to a NEW profile."));
        help.add(HelpDialog.actionRow(copyProfileBtn.getIcon(), "Copy Configuration",
                "Loads another profile into the editor as unsaved changes."));
        help.add(HelpDialog.actionRow(resetToDefaultBtn.getIcon(), "Reset to Defaults",
                "Restores the editor to the application's built-in default appearance (unsaved)."));
        help.add(HelpDialog.actionRow(renameProfileBtn.getIcon(), "Rename Profile",
                "Renames the selected profile."));
        help.add(HelpDialog.actionRow(saveProfileBtn.getIcon(), "Save Profile",
                "Saves the current appearance to the selected profile."));
        help.add(HelpDialog.actionRow(reloadProfileBtn.getIcon(), "Refresh",
                "Re-reads the profiles and the selected profile from disk."));
        help.add(HelpDialog.actionRow(deleteProfileBtn.getIcon(), "Delete Profile",
                "Permanently deletes the selected profile."));
        help.add(Box.createVerticalStrut(12));
        addProfileHelpReadingCues(help);
        // Blank line before the closing paragraph (visual separation from the legend).
        help.add(Box.createVerticalStrut(12));
        // The .properties tokens and the path are bold (NOT <code>): the monospace
        // code font renders smaller than the surrounding text, so bold keeps them
        // visually distinct at the SAME size as the normal font.
        help.add(HelpDialog.paragraph(
                "Profiles are stored as <b>.properties</b> files in <b>conf/appearance/profiles/</b>."));
        return (JPanel) help;
    }

    /**
     * Adds the "Reading the profile list" legend, grouped into three cue kinds —
     * each cue rendered with its ACTUAL visual (the real color square, the real row
     * icons, the real text style) so the legend is self-explanatory:
     * <ul>
     * <li><b>Color descriptions</b> — the applied and editor-selected color squares.</li>
     * <li><b>Sign descriptions</b> — the profile rows' own leading icons: the gray
     * circle (not assigned) and the green check-circle (assigned), the exact
     * {@code ProfileCellRenderer} glyphs.</li>
     * <li><b>Text types</b> — the bold (initially loaded) / italic ((default)) /
     * trailing-asterisk (unsaved changes) samples.</li>
     * </ul>
     */
    private void addProfileHelpReadingCues(JComponent help) {
        help.add(HelpDialog.heading("Reading the profile list"));
        // 12px gaps BETWEEN the subsections (not between the rows of a subsection)
        // keep the legend readable as three distinct blocks.
        help.add(Box.createVerticalStrut(12));

        help.add(HelpDialog.heading("Color descriptions"));
        JLabel selectedSquare = new JLabel("\u25A0");
        selectedSquare.setForeground(GuiColors.getSelected());
        help.add(HelpDialog.cueRow(selectedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the profile selected in the editor, but not currently applied."));
        JLabel appliedSquare = new JLabel("\u25A0");
        appliedSquare.setForeground(GuiColors.getApplied());
        help.add(HelpDialog.cueRow(appliedSquare, HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the profile currently applied to the application."));

        help.add(Box.createVerticalStrut(12));
        // The SAME icons the profile-list rows use (ProfileCellRenderer): the gray
        // circle = not assigned, the green check-circle = assigned.
        help.add(HelpDialog.heading("Sign descriptions"));
        help.add(HelpDialog.cueRow(new JLabel(IconFontSwing.buildIcon(FontAwesome.CIRCLE_O,
                GuiConstants.getHelpIconSize(), GuiColors.getUnsavedApplied())),
                HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the L&F appearance profile is not assigned to the application."));
        help.add(HelpDialog.cueRow(new JLabel(IconFontSwing.buildIcon(FontAwesome.CHECK_CIRCLE,
                GuiConstants.getHelpIconSize(), GuiColors.getApplied())),
                HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the L&F appearance profile is assigned to the application."));

        help.add(Box.createVerticalStrut(12));
        help.add(HelpDialog.heading("Text types"));
        // The samples are real <html> labels — the <html> prefix is what makes the
        // <b>/<i> tag render (a plain label would show the raw tags); the fixed
        // glyph column keeps every description left-aligned.
        help.add(HelpDialog.cueRow(new JLabel("<html><b>Bold</b></html>"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the initially loaded profile."));
        help.add(HelpDialog.cueRow(new JLabel("<html><i>Italic</i></html>"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; the " + DEFAULT_PROFILE_NAME_HTML + " profile."));
        help.add(HelpDialog.cueRow(new JLabel("*"), HelpDialog.CUE_GLYPH_COLUMN_WIDTH,
                "&mdash; a marker of unsaved changes."));
    }

    public void deleteProfile(String profileName) {
        if (profileName == null || profileName.trim().isEmpty()) {
            return;
        }

        int choice = DialogUtils.confirm(this,
                DialogUtils.actionIcon(FontAwesome.TRASH_O, GuiColors.getContrastRed()),
                "Confirm Deletion",
                "Are you sure you want to delete profile '" + profileName + "'?",
                JOptionPane.YES_NO_OPTION, null, null);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }

        try {
            profileRepository.deleteProfile(profileName);

            // The deleted profile's in-memory (unsaved) state is gone with the file.
            appearanceWorkspace.remove(profileName);
            dirtyProfiles.remove(profileName);

            // Maintain the startup assignment pointer: deleting the assigned
            // profile re-assigns the built-in (default) (the fallback).
            if (profileName.equals(assignedProfileName)) {
                saveStartupProfile(DEFAULT_PROFILE_NAME);
                assignedProfileName = DEFAULT_PROFILE_NAME;
            }

            String selectedBeforeDelete = (String) profileComboBox.getSelectedItem();
            isProgrammaticChange = true;
            try {
                profileComboBox.removeItem(profileName);
                if (profileName.equals(selectedBeforeDelete)) {
                    profileComboBox.setSelectedItem(DEFAULT_PROFILE_NAME);
                }
            } finally {
                isProgrammaticChange = false;
            }
            if (profileName.equals(selectedBeforeDelete)) {
                performLoadProfile(DEFAULT_PROFILE_NAME);
            }
            updateProfileButtonStates();
            JOptionPane.showMessageDialog(this, "Profile '" + profileName + "' deleted successfully.",
                    "Success", JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Error deleting profile: " + e.getMessage(), "Error",
                    JOptionPane.ERROR_MESSAGE);
            LOGGER.error("Failed to delete appearance profile '{}'", profileName, e);
        }
    }

    private Path getGuiSettingsPath() {
        String settingsDir = Props.SETTINGS_DIR.getDefaultValue();
        return PathUtils.resolvePath(settingsDir).resolve("gui-settings.json");
    }

    // ====================================================================
    // GPU Acceleration setting persistence
    // ====================================================================

    /**
     * Loads the GPU acceleration setting from gui-settings.json.
     * Reads from nested "appearance.enableGPU" or root-level "enableGPU".
     */
    private boolean loadGpuAccelerationSetting() {
        try {
            Path settingsPath = getGuiSettingsPath();
            if (Files.exists(settingsPath)) {
                try (BufferedReader reader = Files.newBufferedReader(settingsPath, StandardCharsets.UTF_8)) {
                    JsonObject settings = JsonParser.parseReader(reader).getAsJsonObject();
                    // Try nested "appearance" object first
                    if (settings.has("appearance") && settings.get("appearance").isJsonObject()) {
                        JsonObject appearanceObj = settings.getAsJsonObject("appearance");
                        if (appearanceObj.has("enableGPU")) {
                            return appearanceObj.get("enableGPU").getAsBoolean();
                        }
                    }
                    // Fallback to root level for backward compatibility
                    if (settings.has("enableGPU")) {
                        return settings.get("enableGPU").getAsBoolean();
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to load GPU acceleration setting", e);
        }
        return false; // Default: disabled
    }

    /**
     * Saves the GPU acceleration setting to gui-settings.json.
     * Stores in nested "appearance.enableGPU" for organization.
     */
    private void saveGpuAccelerationSetting(boolean enabled) {
        try {
            Path settingsPath = getGuiSettingsPath();
            JsonObject settings;
            if (Files.exists(settingsPath)) {
                try (BufferedReader reader = Files.newBufferedReader(settingsPath, StandardCharsets.UTF_8)) {
                    settings = JsonParser.parseReader(reader).getAsJsonObject();
                }
            } else {
                settings = new JsonObject();
            }

            // Ensure nested "appearance" object exists
            if (!settings.has("appearance") || !settings.get("appearance").isJsonObject()) {
                settings.add("appearance", new JsonObject());
            }
            settings.getAsJsonObject("appearance").addProperty("enableGPU", enabled);

            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            try (BufferedWriter writer = Files.newBufferedWriter(settingsPath, StandardCharsets.UTF_8)) {
                writer.write(gson.toJson(settings));
            }

            LOGGER.info("GPU acceleration setting saved: {}", enabled);
        } catch (Exception e) {
            LOGGER.error("Failed to save GPU acceleration setting", e);
            JOptionPane.showMessageDialog(this,
                    "Error saving GPU acceleration setting: " + e.getMessage(),
                    "Save Error", JOptionPane.ERROR_MESSAGE);
            // Restore checkbox state on failure
            gpuAccelerationCheckBox.setSelected(!enabled);
        }
    }

    private boolean fontsMatch(Font a, Font b) {
        if (a == b)
            return true;
        if (a == null || b == null) {
            // If one is null, consider them matching if the other is the system default
            // font
            Font nonNull = (a != null) ? a : b;
            Font systemDefault = UIManager.getFont("Label.font");
            if (systemDefault == null)
                return false;
            return nonNull.getFamily().equals(systemDefault.getFamily()) &&
                    nonNull.getSize() == systemDefault.getSize() &&
                    nonNull.getStyle() == systemDefault.getStyle();
        }
        return a.getFamily().equals(b.getFamily()) && a.getSize() == b.getSize() && a.getStyle() == b.getStyle();
    }
}