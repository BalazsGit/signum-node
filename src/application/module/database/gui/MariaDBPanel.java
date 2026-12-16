package application.module.database.gui;

import application.module.appearance.AppearanceModule;
import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import application.module.database.gui.DatabaseConfigurationPanel.PropertyRow;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.NodePlaceholderPanel;
import application.module.node.Signum;
import application.utils.config.ModuleIds;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiFontManager;
import application.utils.gui.GuiUtils;
import application.module.node.gui.wizard.MariaDBProfileWizard;
import application.utils.gui.ProfileActionIcon;
import application.utils.gui.TabUtils;
import application.utils.io.PathUtils;
import com.google.gson.JsonObject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.HierarchyEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * MariaDB profile panel — the JTabbedPane container of the new MariaDB
 * architecture (redesign plan §3.2), the 1:1 mirror of the node's
 * {@code NodePanel} adapted to the database module.
 * <p>
 * Each MariaDB profile gets a lightweight {@link NodePlaceholderPanel} tab;
 * the heavy {@link MariaDBProfilePanel} (info bar + toolbar +
 * Console / Configuration / Logging tabs) is lazy-loaded on first tab
 * selection, built on a background thread.
 * </p>
 * <ul>
 *   <li><b>onboarding</b> — shown while zero profiles exist; the first
 *       profile hides it,</li>
 *   <li><b>trailing "+"</b> — the new-profile button pinned to the end of the
 *       tab row (FlatLaf {@code trailingComponent}), the browser-tab pattern,</li>
 *   <li><b>close "X"</b> — native per-tab close (routes to the delete flow),</li>
 *   <li><b>context menu</b> — Rename… / Delete… on the tab strip,</li>
 *   <li><b>drag &amp; drop reorder</b> — persisted to the
 *       {@code settings.json} tab-order SSOT
 *       ({@link DatabaseConfigurationUtils#getTabOrder()}/{@code setTabOrder}),</li>
 *   <li><b>boot tab</b> — the last applied profile
 *       ({@code "Engine:Profile"} metadata SSOT), else the last selected
 *       profile (D7), else the first tab.</li>
 * </ul>
 * <p>
 * Implements {@link DatabaseEnginePanel} (D4): the delegation calls route to
 * the active profile panel (the selected tab's content), exactly as the
 * retired {@code MariaDBConfigurationPanel} host did.
 * </p>
 */
@SuppressWarnings("serial")
public class MariaDBPanel extends JPanel implements DatabaseEnginePanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(MariaDBPanel.class);

    /** The engine key for discovery / metadata (SSOT: the folder name under {@code database/}). */
    public static final String ENGINE_NAME = "MariaDB";

    private JTabbedPane profileTabbedPane;
    /** Shown instead of the (empty) tabbed pane when no profiles exist yet (onboarding). */
    private JPanel onboardingPanel;

    /**
     * The new-profile "+" button at the end of the profile tab row — the row's
     * permanent trailing element (the same pattern the node's profile strip
     * and the browser tab strip use). Clicking it offers the creation dialog.
     */
    private final JButton newProfileButton = buildNewProfileButton();

    /** Maps profile name -> actual MariaDBProfilePanel (after lazy-load). */
    private final Map<String, MariaDBProfilePanel> loadedProfilePanels = new LinkedHashMap<>();
    /** Tracks which placeholders have been replaced. */
    private final Map<String, Boolean> placeholderReplaced = new LinkedHashMap<>();
    /** Reverse lookup: profile name -> tab index for O(1) access by name. */
    private final Map<String, Integer> profileNameToTabIndex = new LinkedHashMap<>();

    /**
     * Appearance listener (kept as a field so {@link #dispose()} can unregister
     * it — AppearanceModule listeners are identity-based).
     */
    private final Runnable appearanceListener = () -> GuiFontManager.applyDefaultFont(profileTabbedPane);

    /** Profile root for discovery / creation (SSOT: {@code database/MariaDB}). */
    private final Path profilesRoot;
    private long refreshGeneration;
    private boolean initialSelectionPending = true;
    private boolean reconcilingProfiles;
    private boolean disposed;

    // ── DatabaseEnginePanel state (the retired host's contract) ─────────────
    private Runnable onDirtyStatusChanged;
    private GlobalSettings globalSettings = new GlobalSettings();
    private String loadedProfileName;
    private String runningProfileName;
    private String activeProfileName;
    private JsonObject appliedProfileSettings = new JsonObject();

    /**
     * Creates the MariaDB profile container with the default profile root
     * ({@code database/MariaDB} under the configuration folder).
     */
    public MariaDBPanel() {
        this(PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR).resolve(ENGINE_NAME));
    }

    /**
     * Test-support constructor: the profile discovery/creation root is
     * injectable so the container can be exercised against a temporary
     * directory.
     *
     * @param profilesRoot the directory whose subdirectories are the profiles
     */
    MariaDBPanel(Path profilesRoot) {
        this.profilesRoot = profilesRoot;
        initialize();
    }

    private void initialize() {
        setLayout(new BorderLayout());
        // No top inset: the profile tab strip sits flush against the top edge, exactly like
        // the Node panel. Left/bottom/right padding stays for the tab content.
        setBorder(BorderFactory.createEmptyBorder(0, 5, 5, 5));

        this.profileTabbedPane = new JTabbedPane(SwingConstants.TOP) {
            @Override
            public void setSelectedIndex(int index) {
                super.setSelectedIndex(index);
                checkAndReplacePlaceholder();
            }
        };
        GuiUtils.applyDefaultTabLayoutPolicy(profileTabbedPane);
        GuiFontManager.applyDefaultFont(profileTabbedPane);
        // Persist the selected profile (D7) on every tab switch.
        profileTabbedPane.addChangeListener(e -> {
            if (reconcilingProfiles) {
                return;
            }
            int idx = profileTabbedPane.getSelectedIndex();
            if (idx < 0) {
                return; // the pane is transiently empty (the last tab is being removed)
            }
            String name = profileTabbedPane.getTitleAt(idx);
            if (name != null && !name.isEmpty()) {
                try {
                    DatabaseConfigurationUtils.setSelectedProfile(name);
                } catch (Exception ex) {
                    LOGGER.debug("Could not persist selected profile '{}': {}", name, ex.getMessage());
                }
            }
            refreshProfiles();
        });
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                refreshProfiles();
            }
        });
        applyProfileTabStripAppearance();
        add(profileTabbedPane, BorderLayout.CENTER);
        attachTabContextMenu();
        attachTabDragAndDrop();

        AppearanceModule.registerAppearanceListener(appearanceListener);

        refreshProfiles();

        LOGGER.info("MariaDBPanel created, starting async profile loading");
    }

    // ====================================================================
    // Async profile discovery + lazy loading (NodePanel pattern)
    // ====================================================================

    /** Reconciles profile tabs with disk without replacing unchanged panels. */
    void refreshProfiles() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::refreshProfiles);
            return;
        }
        if (disposed) {
            return;
        }
        long generation = ++refreshGeneration;
        application.utils.gui.GuiExecutors.prepare().execute(() -> {
            try {
                Files.createDirectories(profilesRoot);
                List<String> profiles = scanProfiles();
                SwingUtilities.invokeLater(() -> {
                    if (!disposed && generation == refreshGeneration) {
                        reconcileProfiles(profiles);
                    }
                });
            } catch (IOException e) {
                LOGGER.warn("Could not refresh MariaDB profiles in {}", profilesRoot, e);
            }
        });
    }

    private void reconcileProfiles(List<String> discovered) {
        reconcilingProfiles = true;
        try {
            for (int i = profileTabbedPane.getTabCount() - 1; i >= 0; i--) {
                String name = profileTabbedPane.getTitleAt(i);
                if (!discovered.contains(name)) {
                    MariaDBProfilePanel panel = loadedProfilePanels.remove(name);
                    if (panel != null) {
                        panel.dispose();
                    }
                    placeholderReplaced.remove(name);
                    profileTabbedPane.removeTabAt(i);
                    rebuildProfileIndexMap();
                }
            }
            for (String name : discovered) {
                if (!profileNameToTabIndex.containsKey(name)) {
                    createPlaceholderTab(name);
                }
            }
            if (discovered.isEmpty()) {
                showOnboarding();
            } else {
                if (onboardingPanel != null) {
                    onboardingPanel.setVisible(false);
                }
                if (((BorderLayout) getLayout()).getLayoutComponent(BorderLayout.CENTER) != profileTabbedPane) {
                    add(profileTabbedPane, BorderLayout.CENTER);
                }
                profileTabbedPane.setVisible(true);
                if (initialSelectionPending) {
                    applyTabOrder(discovered);
                    selectBootTab(discovered);
                }
            }
            initialSelectionPending = false;
        } finally {
            reconcilingProfiles = false;
        }
        checkAndReplacePlaceholder();
        revalidate();
        repaint();
    }

    /** The discovered profile names (sorted subdirectory names of the profile root). */
    private List<String> discoverProfiles() {
        try {
            return scanProfiles();
        } catch (IOException e) {
            LOGGER.warn("Could not discover profiles in {}", profilesRoot, e);
            return List.of();
        }
    }

    private List<String> scanProfiles() throws IOException {
        List<String> names = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(profilesRoot)) {
            for (Path path : stream) {
                if (Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class).isDirectory()) {
                    names.add(path.getFileName().toString());
                }
            }
        }
        names.sort(String::compareTo);
        return names;
    }

    /**
     * Creates a lightweight placeholder tab for a profile. Skipped when the
     * profile is already visible (a concurrent {@link #addProfileTab} call
     * may have added it before the async loader reached this point — the
     * two orderings must both yield exactly one tab).
     */
    private void createPlaceholderTab(String profileName) {
        if (profileNameToTabIndex.containsKey(profileName)) {
            return; // already visible (added concurrently)
        }

        NodePlaceholderPanel placeholder = new NodePlaceholderPanel(profileName, () -> {
            SwingUtilities.invokeLater(() -> checkAndReplacePlaceholder());
        });

        placeholderReplaced.put(profileName, false);
        profileTabbedPane.addTab(profileName, placeholder);
        rebuildProfileIndexMap();
        updateTabIcon(profileName);

        LOGGER.debug("Created placeholder tab for profile: {}", profileName);
    }

    /**
     * Checks if the currently selected tab is a placeholder and replaces it
     * with the actual {@link MariaDBProfilePanel} (lazy-loading on a
     * background thread; the swap happens on the EDT — NodePanel pattern).
     */
    private void checkAndReplacePlaceholder() {
        if (reconcilingProfiles || disposed) {
            return;
        }
        int selectedIndex = profileTabbedPane.getSelectedIndex();
        if (selectedIndex < 0) {
            return;
        }

        String profileName = profileTabbedPane.getTitleAt(selectedIndex);
        if (Boolean.TRUE.equals(placeholderReplaced.get(profileName))) {
            MariaDBProfilePanel panel = loadedProfilePanels.get(profileName);
            if (panel != null) {
                application.utils.gui.GuiExecutors.prepare().execute(() -> panel.getTasks().refresh());
            }
            return;
        }
        Component expectedPlaceholder = profileTabbedPane.getComponentAt(selectedIndex);

        LOGGER.info("Lazy-loading MariaDB profile panel for: {}", profileName);

        application.utils.gui.GuiExecutors.prepare().execute(() -> {
            // Build the heavy panel on a BACKGROUND thread; only the swap runs on the EDT.
            MariaDBProfilePanel actualPanel = new MariaDBProfilePanel(profileName);
            // Keep this profile's tab icon in sync with the server state
            // (SSOT: MariaDBStateIcon via MariaDBServerTasks) — the NodePanel pattern.
            actualPanel.setTabIconRefresher(() -> updateTabIcon(profileName));
            // Wire the container's dirty-status channel into the profile (D4).
            if (onDirtyStatusChanged != null) {
                actualPanel.setOnDirtyStatusChanged(onDirtyStatusChanged);
            }

            SwingUtilities.invokeLater(() -> {
                if (disposed || Boolean.TRUE.equals(placeholderReplaced.get(profileName))) {
                    actualPanel.dispose();
                    return; // Already loaded in the meantime
                }
                Integer index = profileNameToTabIndex.get(profileName);
                if (index == null || index < 0 || index >= profileTabbedPane.getTabCount()
                        || profileTabbedPane.getComponentAt(index) != expectedPlaceholder) {
                    actualPanel.dispose();
                    return; // Tab was removed in the meantime
                }
                if (globalSettings != null) {
                    actualPanel.setGlobalSettings(globalSettings);
                }
                loadedProfilePanels.put(profileName, actualPanel);
                actualPanel.getTabs().addChangeListener(e -> refreshProfiles());

                Component oldComponent = profileTabbedPane.getComponentAt(index);
                if (oldComponent instanceof NodePlaceholderPanel) {
                    ((NodePlaceholderPanel) oldComponent).markAsLoaded();
                }

                profileTabbedPane.setComponentAt(index, actualPanel);
                placeholderReplaced.put(profileName, true);
                updateTabIcon(profileName);

                LOGGER.info("Profile panel loaded for: {}", profileName);
            });
        });
    }

    /**
     * Updates the tab icon and tooltip from the profile's server state
     * (SSOT: {@link MariaDBStateIcon}). An unloaded profile shows the resting
     * (STOPPED) state — the database server never auto-starts on boot.
     */
    private void updateTabIcon(String profileName) {
        Integer tabIndex = profileNameToTabIndex.get(profileName);
        if (tabIndex == null || tabIndex < 0 || tabIndex >= profileTabbedPane.getTabCount()) {
            return;
        }

        MariaDBProfilePanel panel = loadedProfilePanels.get(profileName);
        MariaDBServerTasks.State state = (panel != null) ? panel.getTasks().getState()
                : MariaDBServerTasks.State.STOPPED;
        MariaDBStateIcon.Res res = MariaDBStateIcon.resolve(state);

        profileTabbedPane.setTitleAt(tabIndex, profileName);
        profileTabbedPane.setIconAt(tabIndex, res.icon());
        profileTabbedPane.setToolTipTextAt(tabIndex,
                "Profile: " + profileName + "\nStatus: " + res.label());
    }

    // ====================================================================
    // Tab order management (D7 — settings.json SSOT)
    // ====================================================================

    /**
     * Applies the tab order to the profile tabbed pane.
     * <p>
     * Priority: user-defined order from {@code settings.json} (D7) &gt;
     * filesystem discovery order. The resulting order is persisted back so the
     * preferred order survives restarts.
     * </p>
     *
     * @param discovered the discovered profile names (filesystem order, the fallback)
     */
    private void applyTabOrder(List<String> discovered) {
        List<String> desiredOrder = new ArrayList<>();

        List<String> userOrder = DatabaseConfigurationUtils.getTabOrder();
        if (userOrder != null && !userOrder.isEmpty()) {
            for (String name : userOrder) {
                if (placeholderReplaced.containsKey(name)) {
                    desiredOrder.add(name);
                }
            }
            for (String name : discovered) {
                if (!desiredOrder.contains(name)) {
                    desiredOrder.add(name);
                }
            }
        } else {
            desiredOrder.addAll(discovered);
        }

        if (desiredOrder.isEmpty()) {
            return;
        }

        LOGGER.info("Applying tab order: {}", desiredOrder);

        try {
            DatabaseConfigurationUtils.setTabOrder(desiredOrder);
        } catch (Exception e) {
            LOGGER.debug("Could not persist tab order {}: {}", desiredOrder, e.getMessage());
        }

        rearrangeTabs(desiredOrder);
    }

    /**
     * Rearranges the tabs to match the desired order (minimal churn — only the
     * tabs whose position actually changes are moved, via {@link TabUtils#moveTo}).
     *
     * @param desiredOrder ordered list of profile names
     */
    private void rearrangeTabs(List<String> desiredOrder) {
        int tabCount = profileTabbedPane.getTabCount();
        if (tabCount == 0) {
            return;
        }

        List<String> currentProfiles = new ArrayList<>();
        for (int i = 0; i < tabCount; i++) {
            currentProfiles.add(profileTabbedPane.getTitleAt(i));
        }

        List<String> orderedProfiles = new ArrayList<>();
        for (String name : desiredOrder) {
            if (currentProfiles.contains(name) && !orderedProfiles.contains(name)) {
                orderedProfiles.add(name);
            }
        }
        for (String name : currentProfiles) {
            if (!orderedProfiles.contains(name)) {
                orderedProfiles.add(name);
            }
        }

        if (currentProfiles.equals(orderedProfiles)) {
            LOGGER.debug("Profile tabs already in desired order {}", orderedProfiles);
            return;
        }

        for (int target = 0; target < orderedProfiles.size(); target++) {
            String name = orderedProfiles.get(target);
            int current = -1;
            for (int i = 0; i < profileTabbedPane.getTabCount(); i++) {
                if (name.equals(profileTabbedPane.getTitleAt(i))) {
                    current = i;
                    break;
                }
            }
            if (current >= 0 && current != target) {
                TabUtils.moveTo(profileTabbedPane, current, target);
            }
        }

        rebuildProfileIndexMap();
        LOGGER.debug("Tab order rearranged. New mapping: {}", profileNameToTabIndex);
    }

    /**
     * Selects the boot tab: the last applied profile (the
     * {@code "Engine:Profile"} metadata SSOT, the same source
     * {@link DatabaseConfigurationPanel} reads at startup), else the last
     * selected profile (D7), else the first tab.
     *
     * @param discovered the discovered profile names
     */
    private void selectBootTab(List<String> discovered) {
        if (discovered.isEmpty()) {
            return;
        }

        String target = null;

        // 1. The last applied profile (metadata SSOT: "Engine:ProfileName").
        try {
            String applied = ConfigurationUtils.loadAppliedProfile(
                    ConfigurationUtils.getProfileMetadataPath(Signum.CONF_FOLDER, ModuleIds.DATABASE));
            if (applied != null && applied.startsWith(ENGINE_NAME + ":")) {
                String name = applied.substring((ENGINE_NAME + ":").length());
                if (discovered.contains(name)) {
                    target = name;
                }
            }
        } catch (Exception e) {
            LOGGER.debug("No applied-profile metadata for the boot tab: {}", e.getMessage());
        }

        // 2. The last selected profile (D7).
        if (target == null) {
            String selected = DatabaseConfigurationUtils.getSelectedProfile();
            if (selected != null && discovered.contains(selected)) {
                target = selected;
            }
        }

        // 3. The first tab.
        if (target == null) {
            target = profileTabbedPane.getTabCount() > 0
                    ? profileTabbedPane.getTitleAt(0)
                    : discovered.get(0);
        }

        Integer idx = profileNameToTabIndex.get(target);
        if (idx != null && idx >= 0) {
            profileTabbedPane.setSelectedIndex(idx);
        }
    }

    /**
     * Shows the onboarding empty-state panel instead of the (empty) tabbed
     * pane. Called from the async loader when zero profiles are discovered.
     */
    private void showOnboarding() {
        profileTabbedPane.setVisible(false);
        if (onboardingPanel == null) {
            onboardingPanel = new JPanel();
            onboardingPanel.setLayout(new javax.swing.BoxLayout(onboardingPanel, javax.swing.BoxLayout.Y_AXIS));
            onboardingPanel.setOpaque(false);

            JLabel title = new JLabel("No MariaDB profiles yet");
            title.setFont(title.getFont().deriveFont(java.awt.Font.BOLD, 22f));
            GuiFontManager.applyDefaultFont(title);
            title.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);

            JLabel text = new JLabel(
                    "Create your first profile to manage a MariaDB server instance.");
            GuiFontManager.applyDefaultFont(text);
            text.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);

            JButton button = new JButton("Create MariaDB Profile");
            button.setFocusable(false);
            button.addActionListener(e -> openNewProfile());
            GuiFontManager.applyDefaultFont(button);
            button.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);

            onboardingPanel.add(javax.swing.Box.createVerticalGlue());
            onboardingPanel.add(title);
            onboardingPanel.add(javax.swing.Box.createVerticalStrut(14));
            onboardingPanel.add(text);
            onboardingPanel.add(javax.swing.Box.createVerticalStrut(28));
            onboardingPanel.add(button);
            onboardingPanel.add(javax.swing.Box.createVerticalGlue());
        }
        onboardingPanel.setVisible(true);
        add(onboardingPanel, BorderLayout.CENTER);
        revalidate();
        repaint();
    }

    // ====================================================================
    // Public tab API (add / remove / rename — NodePanel pattern)
    // ====================================================================

    /**
     * Adds a freshly created profile as a new (placeholder) tab, restores the
     * tabbed pane from onboarding when needed, appends the profile to the
     * persisted tab order and selects the new tab.
     *
     * @param profileName the created profile name (its directory already exists)
     */
    public void addProfileTab(String profileName) {
        if (profileNameToTabIndex.containsKey(profileName)) {
            return; // already visible
        }
        if (onboardingPanel != null && onboardingPanel.isVisible()) {
            onboardingPanel.setVisible(false);
            add(profileTabbedPane, BorderLayout.CENTER);
            profileTabbedPane.setVisible(true);
        }
        createPlaceholderTab(profileName);
        List<String> order = DatabaseConfigurationUtils.getTabOrder();
        order = order == null ? new ArrayList<>() : new ArrayList<>(order);
        if (!order.contains(profileName)) {
            order.add(profileName);
            try {
                DatabaseConfigurationUtils.setTabOrder(order);
            } catch (Exception e) {
                LOGGER.debug("Could not persist tab order after adding '{}': {}", profileName, e.getMessage());
            }
        }
        Integer tabIdx = profileNameToTabIndex.get(profileName);
        if (tabIdx != null) {
            profileTabbedPane.setSelectedIndex(tabIdx);
        }
        LOGGER.info("Profile tab added: {}", profileName);
    }

    /**
     * Removes a profile tab: disposes its loaded panel (if any), removes the
     * tab, deletes the profile directory (tolerating an already-deleted one),
     * persists the order removal and falls back to the onboarding panel when
     * no tabs remain.
     *
     * @param profileName the profile to remove
     */
    public void removeProfileTab(String profileName) {
        int index = profileNameToTabIndex.getOrDefault(profileName, -1);
        if (index < 0) {
            LOGGER.warn("removeProfileTab: no tab for profile '{}'", profileName);
            return;
        }

        MariaDBProfilePanel panel = loadedProfilePanels.remove(profileName);
        if (panel != null) {
            panel.dispose();
        }
        placeholderReplaced.remove(profileName);
        profileNameToTabIndex.remove(profileName);
        profileTabbedPane.removeTabAt(index);
        rebuildProfileIndexMap();

        deleteProfileDirectory(profileName);

        List<String> order = DatabaseConfigurationUtils.getTabOrder();
        if (order != null && order.remove(profileName)) {
            try {
                DatabaseConfigurationUtils.setTabOrder(order);
            } catch (Exception e) {
                LOGGER.debug("Could not persist tab order after removing '{}': {}", profileName, e.getMessage());
            }
        }

        LOGGER.info("Profile removed: {}", profileName);

        if (profileTabbedPane.getTabCount() == 0) {
            showOnboarding();
        }
        refreshProfiles();
    }

    /**
     * Renames a profile tab: moves the profile directory, re-titles the tab,
     * re-keys the bookkeeping and puts a fresh placeholder back (the loaded
     * panel's state is keyed by the old name — the tab lazy-loads a fresh
     * {@link MariaDBProfilePanel} under the new name).
     *
     * @param oldName the current profile name
     * @param newName the new profile name
     */
    public void renameProfileTab(String oldName, String newName) {
        int index = profileNameToTabIndex.getOrDefault(oldName, -1);
        if (index < 0) {
            LOGGER.warn("renameProfileTab: no tab for profile '{}'", oldName);
            return;
        }

        Path from = profilesRoot.resolve(oldName);
        Path to = profilesRoot.resolve(newName);
        if (Files.isDirectory(from) && !Files.exists(to)) {
            try {
                Files.move(from, to);
            } catch (Exception e) {
                LOGGER.error("Failed to move profile directory '{}' -> '{}'", from, to, e);
                return;
            }
        } else if (!Files.isDirectory(to)) {
            LOGGER.warn("renameProfileTab: neither '{}' nor '{}' is a directory", from, to);
            return;
        }

        profileTabbedPane.setTitleAt(index, newName);
        Integer tabIndex = profileNameToTabIndex.remove(oldName);
        if (tabIndex != null) {
            profileNameToTabIndex.put(newName, tabIndex);
        }

        // The loaded panel's internal state is keyed by the OLD name — dispose it
        // and reset the placeholder so the tab lazy-loads a fresh panel.
        MariaDBProfilePanel panel = loadedProfilePanels.remove(oldName);
        if (panel != null) {
            panel.dispose();
        }
        placeholderReplaced.remove(oldName);
        placeholderReplaced.put(newName, false);
        profileTabbedPane.setComponentAt(index, new NodePlaceholderPanel(newName, () -> {
            SwingUtilities.invokeLater(this::checkAndReplacePlaceholder);
        }));
        updateTabIcon(newName);
        if (index == profileTabbedPane.getSelectedIndex()) {
            checkAndReplacePlaceholder();
        }

        LOGGER.info("Profile tab renamed and rebuilt: {} -> {}", oldName, newName);
    }

    /**
     * Deletes the profile directory (tolerating an already-deleted one — the
     * in-panel Delete flow may have removed it first).
     *
     * @param profileName the profile whose directory is deleted
     */
    private void deleteProfileDirectory(String profileName) {
        Path dir = profilesRoot.resolve(profileName);
        if (!Files.exists(dir)) {
            LOGGER.debug("Profile directory already gone for '{}': {}", profileName, dir);
            return;
        }
        try {
            DatabaseConfigurationUtils.deleteDirectoryRecursively(dir);
        } catch (Exception e) {
            LOGGER.error("Failed to delete profile directory for '{}'", profileName, e);
        }
    }

    /**
     * The new-profile creation flow (the trailing "+" and the onboarding CTA):
     * opens the guided {@link MariaDBProfileWizard} (redesign plan P4 — name,
     * installation, connection, summary). Refresh after every close, including
     * cancellation, because installation can already have created a profile.
     */
    private void openNewProfile() {
        java.awt.Window parent = SwingUtilities.windowForComponent(this);
        java.awt.Frame frame = (parent instanceof java.awt.Frame f) ? f : null;
        try {
            new MariaDBProfileWizard(frame, this::addProfileTab).setVisible(true);
        } finally {
            refreshProfiles();
        }
    }

    /**
     * Rename flow: asks for the new name, validates it (same rules as the
     * creation flow) and delegates to {@link #renameProfileTab(String, String)}.
     */
    private void renameProfileTabFromUi(String name) {
        java.awt.Window parent = SwingUtilities.windowForComponent(this);
        List<String> taken = discoverProfiles();
        String input = (String) javax.swing.JOptionPane.showInputDialog(parent,
                "Enter new name for profile '" + name + "':",
                "Rename Profile", javax.swing.JOptionPane.PLAIN_MESSAGE, null, null, name + "_copy");
        if (input == null) {
            return; // cancelled
        }
        String newName = input.trim();
        if (newName.equals(name)) {
            return;
        }
        if (!DatabaseConfigurationUtils.isValidProfileName(newName)) {
            javax.swing.JOptionPane.showMessageDialog(parent,
                    "Invalid profile name. Use only letters, digits, underscores and hyphens "
                            + "(starting with a letter or underscore).",
                    "Invalid name", javax.swing.JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (taken.contains(newName)) {
            javax.swing.JOptionPane.showMessageDialog(parent,
                    "A profile named '" + newName + "' already exists.",
                    "Name taken", javax.swing.JOptionPane.ERROR_MESSAGE);
            return;
        }
        renameProfileTab(name, newName);
    }

    /**
     * Delete flow for the tab's close "X" and the context menu's "Delete…":
     * confirms (with a running-server warning), stops the server (if any),
     * deletes the profile directory on a background thread, then removes the
     * tab on the EDT.
     */
    private void deleteProfileTabFromUi(String name) {
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        final String profileName = name.trim();
        java.awt.Window parent = SwingUtilities.windowForComponent(this);

        MariaDBProfilePanel panel = loadedProfilePanels.get(profileName);
        boolean serverRunning = panel != null
                && panel.getTasks().getState() != MariaDBServerTasks.State.STOPPED;

        String message = serverRunning
                ? "The MariaDB server for '" + profileName + "' is currently running.\n\nDelete this profile anyway?"
                : "Delete profile '" + profileName + "'?";
        int choice = javax.swing.JOptionPane.showConfirmDialog(this, message,
                "Delete Profile", javax.swing.JOptionPane.YES_NO_OPTION,
                javax.swing.JOptionPane.WARNING_MESSAGE);
        if (choice != javax.swing.JOptionPane.YES_OPTION) {
            return; // cancelled
        }

        application.utils.gui.GuiExecutors.prepare().execute(() -> {
            // Stop the server (if running) before deleting the data.
            if (serverRunning) {
                try {
                    panel.getTasks().stop();
                } catch (Exception e) {
                    LOGGER.warn("Could not stop the server of '{}' before deletion: {}",
                            profileName, e.getMessage());
                }
            }
            SwingUtilities.invokeLater(() -> {
                removeProfileTab(profileName);
                javax.swing.JOptionPane.showMessageDialog(parent,
                        "Profile '" + profileName + "' deleted successfully.",
                        "Success", javax.swing.JOptionPane.INFORMATION_MESSAGE);
            });
        });
    }

    // ── Tab context menu (rename / delete) ──────────────────────────────

    /**
     * Attaches a right-click context menu (Rename… / Delete…) to the profile
     * tab strip. Attached once (guarded); the target tab is resolved from the
     * mouse position.
     */
    private void attachTabContextMenu() {
        if (Boolean.TRUE.equals(profileTabbedPane.getClientProperty("contextMenuAttached"))) {
            return;
        }
        profileTabbedPane.putClientProperty("contextMenuAttached", true);
        profileTabbedPane.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                // NOTE: in this JDK/FlatLaf build e.isPopupTrigger() is *not* set for
                // right-clicks, so we also accept a raw right-button click (BUTTON3).
                boolean popup = e.isPopupTrigger()
                        || e.getButton() == java.awt.event.MouseEvent.BUTTON3;
                if (popup) {
                    int idx = profileTabbedPane.indexAtLocation(e.getX(), e.getY());
                    if (idx >= 0 && idx < profileTabbedPane.getTabCount()) {
                        showTabContextMenu(idx, e);
                    }
                }
            }
        });
    }

    private void showTabContextMenu(int tabIndex, java.awt.event.MouseEvent e) {
        String name = profileTabbedPane.getTitleAt(tabIndex);
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();

        javax.swing.JMenuItem rename = new javax.swing.JMenuItem("Rename…");
        rename.addActionListener(ev -> renameProfileTabFromUi(name));
        menu.add(rename);

        menu.addSeparator();

        javax.swing.JMenuItem delete = new javax.swing.JMenuItem("Delete…");
        delete.addActionListener(ev -> deleteProfileTabFromUi(name));
        menu.add(delete);

        menu.show(profileTabbedPane, e.getX(), e.getY());
    }

    // ── Tab drag & drop (user reorder — D7) ───────────────────────────────

    /**
     * Attaches mouse-drag reordering to the profile tab strip (D7).
     * <p>
     * Press a profile tab, drag it over another position and release: the tab
     * takes over that position (via {@link TabUtils#moveTo}), the new order is
     * persisted to the {@code settings.json} tab-order SSOT, and the moved tab
     * stays selected. Press/release without movement is left untouched, so
     * normal click-to-select (and the right-click context menu) keep working.
     * </p>
     */
    private void attachTabDragAndDrop() {
        if (Boolean.TRUE.equals(profileTabbedPane.getClientProperty("dragDnDAttached"))) {
            return;
        }
        profileTabbedPane.putClientProperty("dragDnDAttached", true);

        int[] dragFrom = {-1};

        profileTabbedPane.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) {
                    dragFrom[0] = -1;
                    return;
                }
                int idx = profileTabbedPane.indexAtLocation(e.getX(), e.getY());
                dragFrom[0] = (idx >= 0) ? idx : -1;
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                int from = dragFrom[0];
                dragFrom[0] = -1;
                // Drop target from the RELEASE location (mouseDragged is not delivered in
                // this JDK/FlatLaf build, so it cannot be used to track the drag).
                int to = (from < 0) ? -1 : profileTabbedPane.indexAtLocation(e.getX(), e.getY());
                if (from < 0 || from == to || to < 0) {
                    return; // plain click (or no valid target) — the pane selects normally
                }
                String movedName = profileTabbedPane.getTitleAt(from);
                TabUtils.moveTo(profileTabbedPane, from, to);
                int movedIndex = to;
                rebuildProfileIndexMap(); // re-sync the name -> index map after the move
                persistTabOrder(); // SSOT: settings.json (D7)
                int count = profileTabbedPane.getTabCount();
                if (movedIndex >= 0 && movedIndex < count) {
                    profileTabbedPane.setSelectedIndex(movedIndex);
                }
                LOGGER.info("Profile tab moved: '{}' from index {} to {}", movedName, from, to);
            }
        });
    }

    /**
     * Persists the current tab order to the {@code settings.json} SSOT (D7).
     */
    private void persistTabOrder() {
        List<String> order = new ArrayList<>();
        for (int i = 0; i < profileTabbedPane.getTabCount(); i++) {
            order.add(profileTabbedPane.getTitleAt(i));
        }
        try {
            DatabaseConfigurationUtils.setTabOrder(order);
        } catch (Exception e) {
            LOGGER.error("Failed to persist tab order {}", order, e);
        }
    }

    /**
     * Rebuilds the profile name → tab index map from the current tabs.
     */
    private void rebuildProfileIndexMap() {
        profileNameToTabIndex.clear();
        for (int i = 0; i < profileTabbedPane.getTabCount(); i++) {
            profileNameToTabIndex.put(profileTabbedPane.getTitleAt(i), i);
        }
    }

    // ====================================================================
    // Public accessors
    // ====================================================================

    /**
     * Gets the {@link MariaDBProfilePanel} for a specific profile (null if not
     * yet lazy-loaded).
     *
     * @param profileName the profile name
     * @return the loaded profile panel (possibly null)
     */
    public MariaDBProfilePanel getProfilePanel(String profileName) {
        return loadedProfilePanels.get(profileName);
    }

    /**
     * Gets all currently loaded profile panels (a defensive copy).
     */
    public Map<String, MariaDBProfilePanel> getAllLoadedPanels() {
        return new LinkedHashMap<>(loadedProfilePanels);
    }

    /**
     * Gets the profile tabbed pane.
     */
    public JTabbedPane getProfileTabbedPane() {
        return profileTabbedPane;
    }

    /**
     * Gets the active profile panel (the currently selected tab's content;
     * null while the selected tab is still a placeholder).
     */
    private MariaDBProfilePanel getActiveProfilePanel() {
        int selectedIndex = profileTabbedPane.getSelectedIndex();
        if (selectedIndex < 0) {
            return null;
        }
        Component comp = profileTabbedPane.getComponentAt(selectedIndex);
        return comp instanceof MariaDBProfilePanel ? (MariaDBProfilePanel) comp : null;
    }

    /**
     * The active profile name (the selected tab's title; null while none).
     */
    private String getActiveTabTitle() {
        int selectedIndex = profileTabbedPane.getSelectedIndex();
        return selectedIndex < 0 ? null : profileTabbedPane.getTitleAt(selectedIndex);
    }

    /**
     * The last selected profile name (the retired host's contract).
     *
     * @return the active profile name (possibly null)
     */
    public String getActiveProfileName() {
        return activeProfileName != null ? activeProfileName : getActiveTabTitle();
    }

    /**
     * Records the active profile name (the retired host's contract).
     *
     * @param name the active profile name
     */
    public void setActiveProfileName(String name) {
        this.activeProfileName = name;
    }

    /**
     * The loaded profile name (the retired host's contract).
     *
     * @return the loaded profile name, falling back to the active tab title
     */
    public String getLoadedProfileName() {
        return loadedProfileName != null ? loadedProfileName : getActiveTabTitle();
    }

    /**
     * The running profile name (the retired host's contract).
     *
     * @return the running profile name (possibly null)
     */
    public String getRunningProfileName() {
        return runningProfileName;
    }

    /**
     * Cleanup when the panel is closed: unregisters the appearance listener
     * and disposes every loaded profile panel. Does not stop any server — the
     * server lifecycle is owned by each profile's {@link MariaDBServerTasks}.
     * <p>
     * Idempotent: safe to call multiple times.
     * </p>
     */
    public void dispose() {
        disposed = true;
        AppearanceModule.removeAppearanceListener(appearanceListener);
        for (MariaDBProfilePanel panel : loadedProfilePanels.values()) {
            panel.dispose();
        }
        LOGGER.info("MariaDBPanel disposed: appearance listener unregistered, {} profile panel(s) disposed",
                loadedProfilePanels.size());
    }

    // ====================================================================
    // DatabaseEnginePanel Interface Implementation (D4)
    // Delegates to the active profile panel where applicable
    // ====================================================================

    @Override
    public String getEngineName() {
        return DatabaseEngine.MARIADB.getDisplayName();
    }

    @Override
    public Path getProfilePath(String profileName) {
        return profilesRoot.resolve(profileName);
    }

    @Override
    public String getUnsavedChangesReport() {
        StringBuilder report = new StringBuilder();
        for (Map.Entry<String, MariaDBProfilePanel> entry : loadedProfilePanels.entrySet()) {
            String profileName = entry.getKey();
            String profileReport = entry.getValue().getUnsavedChangesReport();
            if (profileReport != null && !profileReport.isEmpty()) {
                if (report.length() > 0) {
                    report.append("\n\n");
                }
                report.append("Profile: ").append(profileName).append("\n").append(profileReport);
            }
        }
        return report.toString();
    }

    @Override
    public boolean hasUnsavedChanges() {
        for (MariaDBProfilePanel panel : loadedProfilePanels.values()) {
            if (panel.hasUnsavedChanges()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void updateUIFromData() {
        MariaDBProfilePanel activePanel = getActiveProfilePanel();
        if (activePanel != null) {
            activePanel.updateUIFromData();
        }
    }

    @Override
    public void refreshUIColors() {
        for (MariaDBProfilePanel panel : loadedProfilePanels.values()) {
            panel.refreshUIColors();
        }
    }

    @Override
    public JsonObject getCurrentProfileSettings() {
        MariaDBProfilePanel activePanel = getActiveProfilePanel();
        if (activePanel != null) {
            return activePanel.getCurrentProfileSettings();
        }
        return appliedProfileSettings;
    }

    @Override
    public void setAppliedProfileSettings(JsonObject settings) {
        this.appliedProfileSettings = settings;
    }

    @Override
    public void setOnDirtyStatusChanged(Runnable listener) {
        this.onDirtyStatusChanged = listener;
        for (MariaDBProfilePanel panel : loadedProfilePanels.values()) {
            panel.setOnDirtyStatusChanged(listener);
        }
    }

    @Override
    public List<PropertyRow> getAllPropertyRows() {
        MariaDBProfilePanel activePanel = getActiveProfilePanel();
        return activePanel != null ? activePanel.getAllPropertyRows() : new ArrayList<>();
    }

    @Override
    public Map<String, JComponent> getPropertyComponents() {
        MariaDBProfilePanel activePanel = getActiveProfilePanel();
        return activePanel != null ? activePanel.getPropertyComponents() : new HashMap<>();
    }

    @Override
    public Map<String, Supplier<String>> getValueSuppliers() {
        MariaDBProfilePanel activePanel = getActiveProfilePanel();
        return activePanel != null ? activePanel.getValueSuppliers() : new HashMap<>();
    }

    @Override
    public Map<String, String> getHelpTexts() {
        MariaDBProfilePanel activePanel = getActiveProfilePanel();
        return activePanel != null ? activePanel.getHelpTexts() : new HashMap<>();
    }

    @Override
    public Map<String, String> getDefaultValues() {
        MariaDBProfilePanel activePanel = getActiveProfilePanel();
        return activePanel != null ? activePanel.getDefaultValues() : new HashMap<>();
    }

    @Override
    public void setPathLabel(JLabel label) {
        // No-op: each profile panel manages its own labels
    }

    @Override
    public void setDownloadDatabaseBtn(JButton button) {
        // No-op: each profile panel manages its own buttons
    }

    @Override
    public void setDownloadStatusLabel(JLabel label) {
        // No-op: each profile panel manages its own labels
    }

    @Override
    public void setStep1StatusIcon(JLabel label) {
        // No-op: each profile panel manages its own status icons
    }

    @Override
    public void setStep2StatusIcon(JLabel label) {
        // No-op: each profile panel manages its own status icons
    }

    @Override
    public void setGlobalSettings(GlobalSettings globalSettings) {
        this.globalSettings = globalSettings;
        for (MariaDBProfilePanel panel : loadedProfilePanels.values()) {
            panel.setGlobalSettings(globalSettings);
        }
    }

    // ------------------------------------------------------------------
    // Icons + the trailing new-profile button (new-browsertab pattern)
    // ------------------------------------------------------------------

    /**
     * Applies the new-browsertab pattern to the profile tab strip: a native
     * per-tab close "X" and the new-profile "+" pinned to the end of the row
     * as the trailing component. The tab sizing follows the app-wide
     * convention (preferred width, {@code SCROLL} overflow) rather than a
     * fixed width, so the profile tabs match the other JTabbedPanes.
     */
    private void applyProfileTabStripAppearance() {
        // Native per-tab close "X" (FlatLaf): clicking the "X" asks to delete
        // the profile (confirm dialog) — mirroring the browser tab strip's close button.
        profileTabbedPane.putClientProperty("TabbedPane.closeIcon", new CloseGlyph());
        profileTabbedPane.putClientProperty("TabbedPane.tabCloseToolTipText", "Delete this profile");
        profileTabbedPane.putClientProperty("JTabbedPane.tabClosable", Boolean.TRUE);
        profileTabbedPane.putClientProperty("JTabbedPane.tabCloseCallback", (java.util.function.IntConsumer) index -> {
            String name = profileTabbedPane.getTitleAt(index);
            if (name != null && !name.isEmpty()) {
                deleteProfileTabFromUi(name);
            }
        });
        // The new-profile "+" pinned to the left end of the trailing band, right
        // after the last tab (WEST, not CENTER: CENTER would stretch the button
        // across the whole trailing band).
        JPanel plusWrap = new JPanel(new BorderLayout());
        plusWrap.setOpaque(false);
        plusWrap.add(newProfileButton, BorderLayout.WEST);
        profileTabbedPane.putClientProperty("JTabbedPane.trailingComponent", plusWrap);
    }

    /**
     * Builds the trailing new-profile "+" button (the tab row's permanent
     * trailing element). Clicking it opens the creation dialog.
     */
    private JButton buildNewProfileButton() {
        JButton button = new NewProfileButton();
        // Static glyph — no grow-on-hover (the surrounding profile tabs don't
        // grow, so neither does the "+"). The rounded hover highlight
        // (NewProfileButton#paintComponent) still marks it as a clickable control.
        button.setIcon(ProfileActionIcon.NEW_PROFILE.normal(11));
        button.setToolTipText("Create a new MariaDB profile");
        button.addActionListener(e -> openNewProfile());
        return button;
    }

    /**
     * The trailing new-profile "+" button: the app's plus glyph drawn as a flat
     * button that paints a rounded hover highlight on rollover — the same
     * selection behaviour the browser tab strip's new-tab "+" and close "X"
     * icons get — so it reads as a clickable control.
     */
    private static final class NewProfileButton extends JButton {

        NewProfileButton() {
            setContentAreaFilled(false);
            setFocusPainted(false);
            setBorderPainted(false);
            setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
            setRolloverEnabled(true);
        }

        @Override
        protected void paintComponent(java.awt.Graphics g) {
            if (getModel().isRollover()) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                        java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                java.awt.Color c = javax.swing.UIManager.getColor("TabbedPane.hoverBackground");
                g2.setColor(c != null ? c : new java.awt.Color(0x80, 0x80, 0x80, 48));
                g2.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 10, 10);
                g2.dispose();
            }
            super.paintComponent(g);
        }
    }

    /** The profile tab's close "X" glyph (theme-aware color), the same size as the new-profile "+". */
    private static final class CloseGlyph implements Icon {

        private static final int SIZE = 16;

        @Override
        public int getIconWidth() {
            return SIZE;
        }

        @Override
        public int getIconHeight() {
            return SIZE;
        }

        @Override
        public void paintIcon(Component c, java.awt.Graphics g, int x, int y) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                    java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            java.awt.Color color = javax.swing.UIManager.getColor("controlText");
            g2.setColor(color != null ? color : new java.awt.Color(0x6B, 0x6D, 0x72));
            g2.setStroke(new java.awt.BasicStroke(1.4f));
            int cx = x + SIZE / 2;
            int cy = y + SIZE / 2;
            g2.drawLine(cx - 4, cy - 4, cx + 4, cy + 4);
            g2.drawLine(cx - 4, cy + 4, cx + 4, cy - 4);
            g2.dispose();
        }
    }
}