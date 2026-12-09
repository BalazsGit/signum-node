package application.module.logging.gui;

import application.api.ModuleContext;
import application.module.logging.LoggingAssignmentStore;
import application.module.logging.LoggingProfileRepository;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.TableUtils;
import application.utils.logging.ModuleLoggingProvider;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The "Assignments" sub-tab of a module tab in the Logging module.
 * <p>
 * Shows, in one place, the logging profiles associated with the node profiles for this
 * module (plan §2.5). Each row is a node profile (e.g. "mainnet"); the "Logging profile"
 * column prints the module's effective assignment as read-only text (for
 * simplicity: no in-table editor — assignments are created/changed from the
 * node Logging tab, the wizard or the CLI, and removed via "Delete selected").
 * The built-in (default) sentinel renders italic (the appearance / combo
 * convention, SSOT: AppearanceDefaults.DEFAULT_PROFILE_NAME) and the table is
 * a bordered grid (the same flags as the database assignments table) so the
 * associated row values stay unambiguous. Changes are persisted via the
 * headless {@link LoggingAssignmentStore} (SSOT: conf/node/profiles.json)
 * and require a node restart to take effect (plan §4.5/2).
 * </p>
 * <p>
 * The table is kept up to date by a push: the panel subscribes to the
 * {@link LoggingAssignmentStore#fireProfileChanged() profile-change notification}, so a
 * newly created node profile (or any assignment / rename / delete) appears without a
 * manual re-scan. The automatic refresh never clobbers pending (unsaved) row edits —
 * the Refresh button remains the explicit unconditional re-scan.
 * </p>
 *
 * @see LoggingPanel
 * @see ModuleLoggingProfilePanel
 * @see LoggingAssignmentStore
 */
public class AssignmentPanel extends JPanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(AssignmentPanel.class);
    private static final String DEFAULT = LoggingProfileRepository.RESERVED_PROFILE_NAME;
    private static final String COL_NODE_PROFILE = "Node profile";
    private static final String COL_LOGGING_PROFILE = "Logging profile";

    private final ModuleContext context;
    private final String moduleId;
    /**
     * The configuration root the panel is bound to (null = the standard runtime
     * root). The panel never holds a long-lived {@link LoggingAssignmentStore}
     * instance: its {@code ProfileConfig} cache would go stale after a write by
     * another instance (the node Logging tab, the CLI, the creation-time seed)
     * and the table would keep showing outdated assignments. A fresh store is
     * created per operation (the same per-call convention the rest of the app
     * uses, e.g. the node Logging tab).
     */
    private final String confRoot;
    private final JTable table;
    private final DefaultTableModel model;
    private final List<String> options = new ArrayList<>();
    /**
     * The "last persisted" reference of every row (node profile → the logging
     * profile value as loaded from / saved to the store). A row whose cell
     * differs from this baseline is UNSAVED and is shown with a trailing
     * {@code " *"} star on the "Node profile" cell (the node configuration
     * convention) — see {@link #isRowUnsaved(int)}.
     */
    private final Map<String, String> baselineValues = new LinkedHashMap<>();

    /**
     * The push listener that re-scans the table when a node profile or an
     * assignment changes (creation via the "+" tab / wizard / CLI, an
     * assignment write, a rename or a delete — see
     * {@link LoggingAssignmentStore#fireProfileChanged()}). The refresh is
     * dispatched to the EDT and skipped while the table holds unsaved
     * changes (the manual Refresh button stays the explicit re-scan).
     */
    private final Runnable changeListener = () ->
            SwingUtilities.invokeLater(() -> refreshIfSafe());

    /**
     * Creates a module-scoped assignments panel (standard runtime conf root).
     *
     * @param context  the host module context (used for the restart request); may be null
     * @param provider the module's logging provider (module id); must not be null
     * @throws IllegalArgumentException if {@code provider} is null
     */
    public AssignmentPanel(ModuleContext context, ModuleLoggingProvider provider) {
        this(context, provider, null);
    }

    /**
     * Creates a module-scoped assignments panel bound to a specific configuration
     * root (test hook; {@code null} = the standard runtime root).
     *
     * @param context  the host module context (used for the restart request); may be null
     * @param provider the module's logging provider (module id); must not be null
     * @param confRoot the base configuration root, or null for the standard root
     * @throws IllegalArgumentException if {@code provider} is null
     */
    AssignmentPanel(ModuleContext context, ModuleLoggingProvider provider, String confRoot) {
        // Defensive icon-font registration (the app registers it at startup in
        // AppearanceModule#init; this covers standalone/test construction).
        IconFontSwing.register(FontAwesome.getIconFont());
        super(new BorderLayout(8, 8));
        if (provider == null) {
            throw new IllegalArgumentException("provider must not be null");
        }
        this.context = context;
        this.moduleId = provider.getModuleId();
        this.confRoot = confRoot;
        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

        collectOptions();

        // The assignment value is read-only text (for simplicity): no cell is
        // editable and no editor is registered — assignments are created/changed
        // outside this table (node Logging tab / wizard / CLI) and removed via
        // the "Delete selected" button.
        model = new DefaultTableModel(new Object[]{COL_NODE_PROFILE, COL_LOGGING_PROFILE}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(model);
        // Rows with a pending (unsaved) change are marked with the unsaved star
        // on the "Node profile" cell (the row's identity — the same SIGN the
        // node configuration panel uses; the text itself keeps the reference
        // assignments look with no state coloring). The star is DISPLAY-ONLY
        // (applied by the renderer): the model values stay clean, because the
        // CRUD actions read them back by name.
        table.getColumn(COL_NODE_PROFILE).setCellRenderer(new NodeProfileCellRenderer());
        // The assignment column paints the (default) sentinel italic (SSOT).
        table.getColumn(COL_LOGGING_PROFILE).setCellRenderer(new AssignmentValueCellRenderer());
        // Shared read-only assignments template (the same baseline the
        // database/SQLite assignments table uses): row height, both grid
        // directions, hover band, no persistent cell selection. Called AFTER
        // the column renderers are set (the hover wrap wraps them).
        TableUtils.configureReadOnlyAssignmentTable(table);
        // A model change (a delete reset) makes the row unsaved — repaint it
        // with the new marker state.
        model.addTableModelListener(e -> table.repaint());

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createTitledBorder(
                "Logging profile assignments"));

        JButton deleteBtn = new JButton("Delete selected");
        deleteBtn.setToolTipText("Remove the logging-profile association of the selected node profile");
        deleteBtn.addActionListener(e -> deleteSelected());
        JButton refreshBtn = new JButton("Refresh");
        refreshBtn.setToolTipText("Re-scan the node profiles and their logging assignments on disk");
        refreshBtn.addActionListener(e -> refresh());
        JButton applyBtn = new JButton("Apply (restart node)");
        applyBtn.setToolTipText("Persist all associations; a node restart is required for them to take effect");
        applyBtn.addActionListener(e -> applyAssignments());

        // Icon toolbar (same look as the node configuration panel).
        float iconSize = GuiConstants.getHelpIconSize();
        Color iconColor = GuiColors.getButtonIcon();
        deleteBtn.setIcon(IconFontSwing.buildIcon(FontAwesome.TRASH_O, iconSize, iconColor));
        refreshBtn.setIcon(IconFontSwing.buildIcon(FontAwesome.REFRESH, iconSize, iconColor));
        applyBtn.setIcon(IconFontSwing.buildIcon(FontAwesome.CHECK_SQUARE_O, iconSize, GuiColors.getApplied()));
        ConfigurationUtils.fixComponentSize(deleteBtn);
        ConfigurationUtils.fixComponentSize(refreshBtn);
        ConfigurationUtils.fixComponentSize(applyBtn);
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        toolbar.setOpaque(false);
        toolbar.add(deleteBtn);
        toolbar.add(refreshBtn);
        toolbar.add(applyBtn);

        add(scroll, BorderLayout.CENTER);
        add(toolbar, BorderLayout.SOUTH);

        refresh();
        // Push: a new node profile (or any assignment change) must appear in
        // this table without a manual re-scan (subscribe once per panel).
        LoggingAssignmentStore.addProfileChangeListener(changeListener);
    }

    /**
     * Re-scans the node profiles and their assignments on disk — but only when
     * no row holds an unsaved change, so an automatic (push) refresh never
     * clobbers a pending edit. The manual Refresh button performs the
     * unconditional {@link #refresh()} instead.
     * <p>
     * Must be called on the EDT.
     * </p>
     */
    public void refreshIfSafe() {
        if (hasUnsavedRows()) {
            LOGGER.debug("Skipping automatic assignments refresh - the table has unsaved changes");
            return;
        }
        refresh();
    }

    /**
     * Whether any row's logging-profile cell differs from the persisted baseline
     * (a pending, unsaved edit).
     *
     * @return true when at least one row is unsaved
     */
    boolean hasUnsavedRows() {
        for (int row = 0; row < model.getRowCount(); row++) {
            if (isRowUnsaved(row)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Unsubscribes from the profile-change push notification. Called when the
     * module tab is removed or the Logging module shuts down.
     */
    public void dispose() {
        LoggingAssignmentStore.removeProfileChangeListener(changeListener);
    }

    /**
     * The table model (test hook for reading rows back).
     *
     * @return the table model (never null)
     */
    DefaultTableModel model() {
        return model;
    }

    /** A fresh store bound to this panel's configuration root (see the field's javadoc). */
    private LoggingAssignmentStore store() {
        return confRoot != null ? new LoggingAssignmentStore(confRoot) : new LoggingAssignmentStore();
    }

    /**
     * Builds the select-menu options in display order: the "(default)" sentinel, then the
     * module's on-disk logging profiles (deduplicated, first occurrence wins).
     */
    private void collectOptions() {
        Set<String> known = new LinkedHashSet<>();
        known.add(DEFAULT);
        try {
            known.addAll(new LoggingProfileRepository().listProfiles(moduleId));
        } catch (Exception e) {
            LOGGER.warn("Failed to list on-disk logging profiles for module '{}': {}",
                    moduleId, e.getMessage());
        }
        options.addAll(known);
    }

    private void refresh() {
        model.setRowCount(0);
        List<String> profiles;
        try {
            profiles = store().listNodeProfiles();
        } catch (Exception e) {
            LOGGER.warn("Failed to list node profiles: {}", e.getMessage());
            profiles = List.of();
        }
        for (String profile : profiles) {
            Map<String, String> assignment;
            try {
                assignment = store().getAssignment(profile);
            } catch (Exception e) {
                assignment = Map.of();
            }
            String loggingProfile = assignment.get(moduleId);
            model.addRow(new Object[]{profile, loggingProfile != null ? loggingProfile : DEFAULT});
        }
        snapshotBaseline();
    }

    /**
     * Whether the row's logging-profile cell differs from what is persisted in
     * the store — i.e. the row has a pending (unsaved) change.
     */
    private boolean isRowUnsaved(int row) {
        if (row < 0 || row >= model.getRowCount()) {
            return false;
        }
        String profile = (String) model.getValueAt(row, 0);
        Object current = model.getValueAt(row, 1);
        String baseline = baselineValues.get(profile);
        return !String.valueOf(current).equals(baseline == null ? "" : baseline);
    }

    /** Re-baselines every row from the model (called after load/save). */
    private void snapshotBaseline() {
        baselineValues.clear();
        for (int row = 0; row < model.getRowCount(); row++) {
            baselineValues.put((String) model.getValueAt(row, 0), String.valueOf(model.getValueAt(row, 1)));
        }
    }

    /** Re-reads the persisted baseline of every row from the store (defensive; never throws). */
    private void reloadBaselineFromStore() {
        for (int row = 0; row < model.getRowCount(); row++) {
            String profile = (String) model.getValueAt(row, 0);
            try {
                String value = store().getAssignment(profile).get(moduleId);
                baselineValues.put(profile, value != null ? value : DEFAULT);
            } catch (Exception e) {
                baselineValues.put(profile, DEFAULT);
            }
        }
    }

    /**
     * Removes the association of the selected row for this module immediately (persisted
     * via the store) and resets the cell to "(default)".
     */
    private void deleteSelected() {
        int row = table.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "Select a node profile row first.",
                    "Delete Assignment", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String profile = (String) model.getValueAt(row, 0);
        try {
            store().setAssignmentForModule(profile, moduleId, null);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this,
                    "Failed to delete the assignment for '" + profile + "': " + e.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        model.setValueAt(DEFAULT, row, 1);
        baselineValues.put(profile, DEFAULT); // just persisted — the row is not unsaved anymore
        LOGGER.info("Deleted logging assignment for node profile '{}' (module '{}')", profile, moduleId);
    }

    private void applyAssignments() {
        for (int row = 0; row < model.getRowCount(); row++) {
            String profile = (String) model.getValueAt(row, 0);
            String loggingProfile = (String) model.getValueAt(row, 1);
            String value = (loggingProfile == null || DEFAULT.equals(loggingProfile)) ? null : loggingProfile;
            try {
                store().setAssignmentForModule(profile, moduleId, value);
            } catch (Exception e) {
                JOptionPane.showMessageDialog(this,
                        "Failed to save assignment for '" + profile + "': " + e.getMessage(),
                        "Error", JOptionPane.ERROR_MESSAGE);
                // The rows before this one may already be persisted — re-read
                // the baseline from the store so the stars match reality.
                reloadBaselineFromStore();
                return;
            }
        }
        snapshotBaseline(); // everything persisted — no row is unsaved anymore
        int result = JOptionPane.showConfirmDialog(this,
                "Assignments saved.\n\nA node restart is required for the changes to take effect.\nRestart now?",
                "Apply Assignments", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (result == JOptionPane.YES_OPTION && context != null) {
            context.requestRestart();
        }
    }

    /**
     * The reference (database/SQLite assignments tab) cell look, applied by
     * both column renderers: the plain {@code Table.foreground} text (NO state
     * coloring) or the table's selection pair, and non-opaque UNLESS selected,
     * so the band (hover or click selection) is painted by the renderer's own
     * background. That is what makes both assignments tabs render identically
     * in every hover/selection state — the standard LAF paint path (this
     * panel) and the custom one (the reference panel) both hand the cell to
     * the component, and JDK 25's {@code BasicTableUI.paintCell} paints no
     * selection background of its own (verified: it only delegates to
     * {@code CellRendererPane.paintComponent}); the band must therefore come
     * from an opaque renderer, exactly as
     * {@code SQLiteDatabaseAssignmentPanel.ProfileCellRenderer} does it.
     *
     * @param t          the table (the source of the fg/bg pair)
     * @param isSelected whether the cell is selected
     * @param cell       the renderer component to configure
     */
    private static void applyReferenceCellLook(JTable t, boolean isSelected, JComponent cell) {
        if (isSelected) {
            cell.setForeground(t.getSelectionForeground());
            cell.setBackground(t.getSelectionBackground());
        } else {
            cell.setForeground(t.getForeground());
            cell.setBackground(t.getBackground());
        }
        cell.setOpaque(isSelected);
    }

    /**
     * The "Node profile" column renderer: the reference (database/SQLite
     * assignments) look — no state coloring on the text (the plain table
     * foreground), and the only state cue is the trailing {@code " *"} star on
     * unsaved rows (a text SIGN, not a color).
     */
    private class NodeProfileCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value,
                boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
            boolean unsaved = !isSelected && isRowUnsaved(row);
            String text = value == null ? "" : value.toString();
            setText(unsaved ? text + " *" : text);
            applyReferenceCellLook(t, isSelected, this);
            return this;
        }
    }

    /**
     * The "Logging profile" column renderer: the reference look (the plain
     * table foreground — no state coloring — and the band via the renderer's
     * own background); the built-in {@code (default)} sentinel reads italic
     * (the appearance / combo convention), straight from the SSOT name; every
     * other value stays plain.
     */
    private class AssignmentValueCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value,
                boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
            String text = value == null ? "" : value.toString();
            setFont(text.equals(DEFAULT)
                    ? getFont().deriveFont(Font.ITALIC)
                    : getFont().deriveFont(Font.PLAIN));
            applyReferenceCellLook(t, isSelected, this);
            return this;
        }
    }
}