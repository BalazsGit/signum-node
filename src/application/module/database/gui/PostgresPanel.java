package application.module.database.gui;

import application.module.appearance.AppearanceModule;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.profile.PostgresState;
import application.module.node.gui.NodePlaceholderPanel;
import application.module.node.gui.wizard.PostgresProfileWizard;
import application.utils.gui.GuiFontManager;
import application.utils.gui.GuiUtils;
import application.utils.gui.ProfileActionIcon;
import application.utils.io.PathUtils;

import com.google.gson.JsonObject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * PostgreSQL profile panel — the JTabbedPane container, the 1:1 mirror of
 * {@link MariaDBPanel} adapted to the PostgreSQL engine.
 */
@SuppressWarnings("serial")
public class PostgresPanel extends JPanel implements DatabaseEnginePanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresPanel.class);

    /** The engine key for discovery / metadata. */
    public static final String ENGINE_NAME = "PostgreSQL";

    private JTabbedPane profileTabbedPane;
    private JPanel onboardingPanel;
    private final Map<String, PostgresProfilePanel> loadedProfilePanels = new LinkedHashMap<>();
    private final Map<String, Boolean> placeholderReplaced = new LinkedHashMap<>();
    private final Map<String, Integer> profileNameToTabIndex = new LinkedHashMap<>();
    private final Runnable appearanceListener = () -> GuiFontManager.applyDefaultFont(profileTabbedPane);
    private final Path profilesRoot;
    private long refreshGeneration;
    private boolean initialSelectionPending = true;
    private boolean reconcilingProfiles;
    private boolean disposed;
    private Runnable onDirtyStatusChanged;
    private GlobalSettings globalSettings = new GlobalSettings();
    private JsonObject appliedProfileSettings = new JsonObject();

    /** Creates the PostgreSQL profile container with the default profile root. */
    public PostgresPanel() {
        this(PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR).resolve(ENGINE_NAME));
    }

    /** Test-support constructor. */
    PostgresPanel(Path profilesRoot) {
        this.profilesRoot = profilesRoot;
        initialize();
    }

    private void initialize() {
        setLayout(new BorderLayout());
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
        profileTabbedPane.addChangeListener(e -> {
            if (reconcilingProfiles) { return; }
            int idx = profileTabbedPane.getSelectedIndex();
            if (idx < 0) { return; }
            String name = profileTabbedPane.getTitleAt(idx);
            if (name != null && !name.isEmpty()) {
                try { DatabaseConfigurationUtils.setSelectedProfile(name); }
                catch (Exception ex) { LOGGER.debug("Could not persist selected profile: {}", name); }
            }
            refreshProfiles();
        });
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) { refreshProfiles(); }
        });
        applyTabStripAppearance();
        attachTabContextMenu();
        add(profileTabbedPane, BorderLayout.CENTER);
        AppearanceModule.registerAppearanceListener(appearanceListener);
        refreshProfiles();
        LOGGER.info("PostgresPanel created");
    }

    /** Reconciles profile tabs with disk. */
    void refreshProfiles() {
        if (!SwingUtilities.isEventDispatchThread()) { SwingUtilities.invokeLater(this::refreshProfiles); return; }
        if (disposed) { return; }
        long generation = ++refreshGeneration;
        application.utils.gui.GuiExecutors.prepare().execute(() -> {
            try {
                Files.createDirectories(profilesRoot);
                List<String> profiles = scanProfiles();
                SwingUtilities.invokeLater(() -> {
                    if (!disposed && generation == refreshGeneration) { reconcileProfiles(profiles); }
                });
            } catch (IOException e) { LOGGER.warn("Could not refresh PostgreSQL profiles", e); }
        });
    }

    private void reconcileProfiles(List<String> discovered) {
        reconcilingProfiles = true;
        try {
            for (int i = profileTabbedPane.getTabCount() - 1; i >= 0; i--) {
                String name = profileTabbedPane.getTitleAt(i);
                if (!discovered.contains(name)) {
                    PostgresProfilePanel panel = loadedProfilePanels.remove(name);
                    if (panel != null) { panel.dispose(); }
                    placeholderReplaced.remove(name);
                    profileTabbedPane.removeTabAt(i);
                    rebuildProfileIndexMap();
                }
            }
            for (String name : discovered) {
                if (!profileNameToTabIndex.containsKey(name)) { createPlaceholderTab(name); }
            }
            if (discovered.isEmpty()) { showOnboarding(); }
            else {
                if (onboardingPanel != null) { onboardingPanel.setVisible(false); }
                if (((BorderLayout) getLayout()).getLayoutComponent(BorderLayout.CENTER) != profileTabbedPane) {
                    add(profileTabbedPane, BorderLayout.CENTER);
                }
                profileTabbedPane.setVisible(true);
                if (initialSelectionPending) {
                    initialSelectionPending = false;
                    if (!discovered.isEmpty()) { profileTabbedPane.setSelectedIndex(0); }
                }
            }
        } finally { reconcilingProfiles = false; }
        checkAndReplacePlaceholder();
        revalidate(); repaint();
    }

    private List<String> scanProfiles() throws IOException {
        List<String> names = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(profilesRoot)) {
            for (Path path : stream) {
                if (Files.isDirectory(path)) { names.add(path.getFileName().toString()); }
            }
        }
        names.sort(String::compareTo);
        return names;
    }

    private void createPlaceholderTab(String profileName) {
        if (profileNameToTabIndex.containsKey(profileName)) { return; }
        NodePlaceholderPanel placeholder = new NodePlaceholderPanel(profileName, () -> {
            SwingUtilities.invokeLater(() -> checkAndReplacePlaceholder());
        });
        placeholderReplaced.put(profileName, false);
        profileTabbedPane.addTab(profileName, placeholder);
        rebuildProfileIndexMap();
        updateTabIcon(profileName);
        LOGGER.debug("Created placeholder tab: {}", profileName);
    }

    private void checkAndReplacePlaceholder() {
        if (reconcilingProfiles || disposed) { return; }
        int selectedIndex = profileTabbedPane.getSelectedIndex();
        if (selectedIndex < 0) { return; }
        String profileName = profileTabbedPane.getTitleAt(selectedIndex);
        if (Boolean.TRUE.equals(placeholderReplaced.get(profileName))) {
            PostgresProfilePanel panel = loadedProfilePanels.get(profileName);
            if (panel != null) { application.utils.gui.GuiExecutors.prepare().execute(() -> panel.getTasks().refresh()); }
            return;
        }
        Component expectedPlaceholder = profileTabbedPane.getComponentAt(selectedIndex);
        LOGGER.info("Lazy-loading PostgreSQL profile panel: {}", profileName);
        application.utils.gui.GuiExecutors.prepare().execute(() -> {
            PostgresProfilePanel actualPanel = new PostgresProfilePanel(profileName);
            actualPanel.setTabIconRefresher(() -> updateTabIcon(profileName));
            actualPanel.getConfigurationContent().setOnDirtyStatusChanged(onDirtyStatusChanged);
            // Wire the profile toolbar's host-level actions (New / Delete) so the
            // configuration panel's toolbar drives this container's lifecycle.
            actualPanel.getConfigurationContent().setProfileHost(new DatabaseProfileHost() {
                @Override
                public void openNewProfile() {
                    PostgresPanel.this.openNewProfile();
                }

                @Override
                public void deleteProfile(String name) {
                    PostgresPanel.this.deleteProfileTabFromUi(name);
                }
            });
            SwingUtilities.invokeLater(() -> {
                if (disposed || Boolean.TRUE.equals(placeholderReplaced.get(profileName))) { actualPanel.dispose(); return; }
                Integer index = profileNameToTabIndex.get(profileName);
                if (index == null || index < 0 || index >= profileTabbedPane.getTabCount()
                        || profileTabbedPane.getComponentAt(index) != expectedPlaceholder) { actualPanel.dispose(); return; }
                loadedProfilePanels.put(profileName, actualPanel);
                Component oldComponent = profileTabbedPane.getComponentAt(index);
                if (oldComponent instanceof NodePlaceholderPanel) { ((NodePlaceholderPanel) oldComponent).markAsLoaded(); }
                profileTabbedPane.setComponentAt(index, actualPanel);
                placeholderReplaced.put(profileName, true);
                updateTabIcon(profileName);
                LOGGER.info("Profile panel loaded: {}", profileName);
            });
        });
    }

    private void updateTabIcon(String profileName) {
        Integer index = profileNameToTabIndex.get(profileName);
        if (index == null || index < 0 || index >= profileTabbedPane.getTabCount()) {
            return;
        }
        PostgresProfilePanel panel = loadedProfilePanels.get(profileName);
        PostgresState state = panel == null ? PostgresState.STOPPED : panel.getTasks().getState();
        PostgresStateIcon.Res status = PostgresStateIcon.resolve(state);
        profileTabbedPane.setIconAt(index, status.icon());
        profileTabbedPane.setToolTipTextAt(index, "Profile: " + profileName + "\nStatus: " + status.label());
    }

    private void showOnboarding() {
        profileTabbedPane.setVisible(false);
        if (onboardingPanel == null) {
            onboardingPanel = new JPanel();
            onboardingPanel.setLayout(new javax.swing.BoxLayout(onboardingPanel, javax.swing.BoxLayout.Y_AXIS));
            onboardingPanel.setOpaque(false);
            JLabel title = new JLabel("No PostgreSQL profiles yet");
            title.setFont(title.getFont().deriveFont(java.awt.Font.BOLD, 22f));
            GuiFontManager.applyDefaultFont(title);
            title.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
            JLabel text = new JLabel("Create your first profile to manage a PostgreSQL server instance.");
            GuiFontManager.applyDefaultFont(text);
            text.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
            JButton button = new JButton("Create PostgreSQL Profile");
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
        revalidate(); repaint();
    }

    private void openNewProfile() {
        java.awt.Window parent = SwingUtilities.windowForComponent(this);
        java.awt.Frame frame = (parent instanceof java.awt.Frame f) ? f : null;
        try { new PostgresProfileWizard(frame, this::addProfileTab).setVisible(true); }
        finally { refreshProfiles(); }
    }

    /** Adds a freshly created profile as a new (placeholder) tab. */
    public void addProfileTab(String profileName) {
        if (profileNameToTabIndex.containsKey(profileName)) { return; }
        if (onboardingPanel != null && onboardingPanel.isVisible()) {
            onboardingPanel.setVisible(false);
            add(profileTabbedPane, BorderLayout.CENTER);
            profileTabbedPane.setVisible(true);
        }
        createPlaceholderTab(profileName);
        Integer tabIdx = profileNameToTabIndex.get(profileName);
        if (tabIdx != null) { profileTabbedPane.setSelectedIndex(tabIdx); }
        LOGGER.info("Profile tab added: {}", profileName);
    }

    /** Removes a profile tab. */
    public void removeProfileTab(String profileName) {
        int index = profileNameToTabIndex.getOrDefault(profileName, -1);
        if (index < 0) { return; }
        PostgresProfilePanel panel = loadedProfilePanels.remove(profileName);
        if (panel != null) { panel.dispose(); }
        placeholderReplaced.remove(profileName);
        profileNameToTabIndex.remove(profileName);
        profileTabbedPane.removeTabAt(index);
        rebuildProfileIndexMap();
        // Delete the profile directory (the MariaDB counterpart does the same) so an
        // explicit delete is final — otherwise the tab would reappear on the next
        // profile rescan. (dispose() removes tabs via removeAll(), not here.)
        deleteProfileDirectory(profileName);
        if (profileTabbedPane.getTabCount() == 0) { showOnboarding(); }
        refreshProfiles();
    }

    /**
     * Deletes the profile directory (tolerating an already-deleted one).
     *
     * @param profileName the profile whose directory is deleted
     */
    private void deleteProfileDirectory(String profileName) {
        java.nio.file.Path dir = profilesRoot.resolve(profileName);
        if (!java.nio.file.Files.exists(dir)) {
            return;
        }
        try {
            DatabaseConfigurationUtils.deleteDirectoryRecursively(dir);
        } catch (Exception e) {
            LOGGER.error("Failed to delete profile directory for '{}'", profileName, e);
        }
    }

    private void rebuildProfileIndexMap() {
        profileNameToTabIndex.clear();
        for (int i = 0; i < profileTabbedPane.getTabCount(); i++) {
            profileNameToTabIndex.put(profileTabbedPane.getTitleAt(i), i);
        }
    }

    /** Gets the profile panel for a specific profile (null if not yet lazy-loaded). */
    public PostgresProfilePanel getProfilePanel(String profileName) {
        return loadedProfilePanels.get(profileName);
    }

    /** Disposes all loaded profile panels and unregisters listeners. */
    public void dispose() {
        if (disposed) { return; }
        disposed = true;
        refreshGeneration++;
        for (PostgresProfilePanel panel : loadedProfilePanels.values()) { panel.dispose(); }
        loadedProfilePanels.clear();
        placeholderReplaced.clear();
        profileNameToTabIndex.clear();
        profileTabbedPane.removeAll();
        AppearanceModule.removeAppearanceListener(appearanceListener);
        LOGGER.info("PostgresPanel disposed");
    }

    // ── Tab strip appearance + context menu ──────────────────────────────

    private void applyTabStripAppearance() {
        profileTabbedPane.putClientProperty("TabbedPane.closeIcon", new CloseGlyph());
        profileTabbedPane.putClientProperty("TabbedPane.tabCloseToolTipText", "Delete this profile");
        profileTabbedPane.putClientProperty("JTabbedPane.tabClosable", Boolean.TRUE);
        profileTabbedPane.putClientProperty("JTabbedPane.tabCloseCallback", (java.util.function.IntConsumer) index -> {
            String name = profileTabbedPane.getTitleAt(index);
            if (name != null && !name.isEmpty()) {
                deleteProfileTabFromUi(name);
            }
        });
        JPanel plusWrap = new JPanel(new BorderLayout());
        plusWrap.setOpaque(false);
        JButton plusBtn = new ProfileTabNewButton();
        plusBtn.setIcon(ProfileActionIcon.NEW_PROFILE.normal(11));
        plusBtn.setToolTipText("Create a new PostgreSQL profile");
        plusBtn.addActionListener(e -> openNewProfile());
        plusWrap.add(plusBtn, BorderLayout.WEST);
        profileTabbedPane.putClientProperty("JTabbedPane.trailingComponent", plusWrap);
    }

    private void attachTabContextMenu() {
        if (Boolean.TRUE.equals(profileTabbedPane.getClientProperty("contextMenuAttached"))) {
            return;
        }
        profileTabbedPane.putClientProperty("contextMenuAttached", true);
        profileTabbedPane.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                boolean popup = e.isPopupTrigger() || e.getButton() == java.awt.event.MouseEvent.BUTTON3;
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

    private void renameProfileTabFromUi(String name) {
        java.awt.Window parent = SwingUtilities.windowForComponent(this);
        String input = (String) javax.swing.JOptionPane.showInputDialog(parent,
                "Enter new name for profile '" + name + "':",
                "Rename Profile", javax.swing.JOptionPane.PLAIN_MESSAGE, null, null, name + "_copy");
        if (input == null) {
            return;
        }
        String newName = input.trim();
        if (newName.equals(name)) {
            return;
        }
        if (!DatabaseConfigurationUtils.isValidProfileName(newName)) {
            javax.swing.JOptionPane.showMessageDialog(parent,
                    "Invalid profile name. Use letters, digits, underscores and hyphens.",
                    "Invalid name", javax.swing.JOptionPane.ERROR_MESSAGE);
            return;
        }
        renameProfileTab(name, newName);
    }

    private void deleteProfileTabFromUi(String name) {
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        final String profileName = name.trim();
        int choice = javax.swing.JOptionPane.showConfirmDialog(this,
                "Delete profile '" + profileName + "'?",
                "Delete Profile", javax.swing.JOptionPane.YES_NO_OPTION,
                javax.swing.JOptionPane.WARNING_MESSAGE);
        if (choice != javax.swing.JOptionPane.YES_OPTION) {
            return;
        }
        removeProfileTab(profileName);
    }



    private void renameProfileTab(String oldName, String newName) {
        int index = profileNameToTabIndex.getOrDefault(oldName, -1);
        if (index < 0) {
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
        }
        profileTabbedPane.setTitleAt(index, newName);
        Integer tabIndex = profileNameToTabIndex.remove(oldName);
        if (tabIndex != null) {
            profileNameToTabIndex.put(newName, tabIndex);
        }
        PostgresProfilePanel panel = loadedProfilePanels.remove(oldName);
        if (panel != null) {
            panel.dispose();
        }
        placeholderReplaced.remove(oldName);
        placeholderReplaced.put(newName, false);
        profileTabbedPane.setComponentAt(index, new NodePlaceholderPanel(newName, () -> {
            SwingUtilities.invokeLater(this::checkAndReplacePlaceholder);
        }));
        if (index == profileTabbedPane.getSelectedIndex()) {
            checkAndReplacePlaceholder();
        }
        LOGGER.info("Profile tab renamed: {} -> {}", oldName, newName);
    }

    private static final class CloseGlyph implements javax.swing.Icon {
        private static final int SIZE = 16;
        @Override
        public int getIconWidth() { return SIZE; }
        @Override
        public int getIconHeight() { return SIZE; }
        @Override
        public void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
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

    @Override
    public String getEngineName() { return ENGINE_NAME; }

    @Override
    public Path getProfilePath(String profileName) { return profilesRoot.resolve(profileName); }

    @Override
    public String getUnsavedChangesReport() {
        StringBuilder report = new StringBuilder();
        for (Map.Entry<String, PostgresProfilePanel> entry : loadedProfilePanels.entrySet()) {
            String profileReport = entry.getValue().getConfigurationContent().getUnsavedChangesReport();
            if (profileReport != null && !profileReport.isEmpty()) {
                if (report.length() > 0) {
                    report.append("\n\n");
                }
                report.append(entry.getKey()).append(": ").append(profileReport);
            }
        }
        return report.toString();
    }

    @Override
    public boolean hasUnsavedChanges() {
        return loadedProfilePanels.values().stream()
                .anyMatch(panel -> panel.getConfigurationContent().hasUnsavedChanges());
    }

    private PostgreSQLConfigurationPanel activeConfiguration() {
        int index = profileTabbedPane.getSelectedIndex();
        if (index < 0) {
            return null;
        }
        PostgresProfilePanel panel = loadedProfilePanels.get(profileTabbedPane.getTitleAt(index));
        return panel == null ? null : panel.getConfigurationContent();
    }

    @Override
    public void updateUIFromData() {
        PostgreSQLConfigurationPanel panel = activeConfiguration();
        if (panel != null) panel.updateUIFromData();
    }

    @Override
    public void refreshUIColors() {
        for (PostgresProfilePanel panel : loadedProfilePanels.values()) {
            panel.getConfigurationContent().refreshUIColors();
        }
    }

    @Override
    public JsonObject getCurrentProfileSettings() {
        PostgreSQLConfigurationPanel panel = activeConfiguration();
        return panel == null ? appliedProfileSettings : panel.getCurrentProfileSettings();
    }

    @Override
    public void setAppliedProfileSettings(JsonObject settings) {
        this.appliedProfileSettings = settings != null ? settings : new JsonObject();
        PostgreSQLConfigurationPanel panel = activeConfiguration();
        if (panel != null) panel.setAppliedProfileSettings(appliedProfileSettings);
    }

    @Override
    public void setOnDirtyStatusChanged(Runnable listener) {
        this.onDirtyStatusChanged = listener;
        for (PostgresProfilePanel panel : loadedProfilePanels.values()) {
            panel.getConfigurationContent().setOnDirtyStatusChanged(listener);
        }
    }

    @Override
    public List<DatabaseConfigurationPanel.PropertyRow> getAllPropertyRows() {
        PostgreSQLConfigurationPanel panel = activeConfiguration();
        return panel == null ? List.of() : panel.getAllPropertyRows();
    }

    @Override
    public Map<String, JComponent> getPropertyComponents() {
        PostgreSQLConfigurationPanel panel = activeConfiguration();
        return panel == null ? Map.of() : panel.getPropertyComponents();
    }

    @Override
    public Map<String, java.util.function.Supplier<String>> getValueSuppliers() {
        PostgreSQLConfigurationPanel panel = activeConfiguration();
        return panel == null ? Map.of() : panel.getValueSuppliers();
    }

    @Override
    public Map<String, String> getHelpTexts() { return Map.of(); }

    @Override
    public Map<String, String> getDefaultValues() { return Map.of(); }

    @Override
    public void setPathLabel(JLabel label) { /* No-op. */ }

    @Override
    public void setDownloadDatabaseBtn(JButton button) { /* No-op. */ }

    @Override
    public void setDownloadStatusLabel(JLabel label) { /* No-op. */ }

    @Override
    public void setStep1StatusIcon(JLabel label) { /* No-op. */ }

    @Override
    public void setStep2StatusIcon(JLabel label) { /* No-op. */ }

    @Override
    public void setGlobalSettings(GlobalSettings globalSettings) { this.globalSettings = globalSettings; }

}