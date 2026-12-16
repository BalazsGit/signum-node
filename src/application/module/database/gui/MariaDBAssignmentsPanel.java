package application.module.database.gui;

import application.module.database.profile.MariaDbAssignmentResolver;
import application.utils.gui.ConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.ResponsiveToolbarScrollPane;
import application.utils.gui.SearchMatchPanel;
import application.utils.gui.TableUtils;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/**
 * Read-only MariaDB database-profile assignments view (redesign plan §4): a
 * resolver-driven table of each discovered MariaDB profile, the database a node
 * points at, its endpoint, the assigned node profile and the resolver status.
 *
 * <p>Read-only by contract: it inspects node profiles and MariaDB profiles on
 * disk (via {@link MariaDbAssignmentReader}) and renders the
 * {@link MariaDbAssignmentResolver} result. It never edits node configuration or
 * assignments. Reuses the shared assignment table look
 * ({@link TableUtils#configureReadOnlyAssignmentTable}) and the
 * {@link SearchMatchPanel} search field.
 *
 * @see MariaDbAssignmentReader
 * @see MariaDbAssignmentResolver
 */
final class MariaDBAssignmentsPanel extends JPanel {

    private static final Logger logger = LoggerFactory.getLogger(MariaDBAssignmentsPanel.class);

    private static final String COL_PROFILE = "MariaDB Profile";
    private static final String COL_DATABASE = "Database";
    private static final String COL_ENDPOINT = "Host:Port";
    private static final String COL_NODE = "Assigned Module Profile";
    private static final String COL_STATUS = "Status";

    private static final String UNASSIGNED = "(unassigned)";
    private static final String NONE = "(none)";

    private final String confRoot;
    private DefaultTableModel model;
    private JTable table;
    private SearchMatchPanel searchMatchPanel;
    private final JLabel refreshStatus = new JLabel();
    private final List<Row> allRows = new ArrayList<>();
    private long refreshGeneration;

    /** An immutable display row (a presentation value, never a source of truth). */
    record Row(String profile, String database, String endpoint, String moduleProfile, String status) {
    }

    /**
     * @param confRoot the {@code conf/} directory the node profiles live under (non-null)
     */
    MariaDBAssignmentsPanel(String confRoot) {
        super(new BorderLayout(0, ConfigurationUtils.PROPERTY_ROW_GAP));
        this.confRoot = confRoot;
        IconFontSwing.register(FontAwesome.getIconFont());
        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

        add(buildSearchRow(), BorderLayout.NORTH);
        add(buildTable(), BorderLayout.CENTER);
        add(buildActions(), BorderLayout.SOUTH);

        searchMatchPanel.setSearchTextListener(text -> applySearch(text));
        refresh();
    }

    private JComponent buildSearchRow() {
        searchMatchPanel = new SearchMatchPanel("Search profiles");
        JPanel strip = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        strip.setOpaque(false);
        strip.add(searchMatchPanel);
        JScrollPane scroll = new ResponsiveToolbarScrollPane(strip, new Insets(0, 10, 0, 5), false);
        scroll.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.add(scroll, BorderLayout.CENTER);
        return row;
    }

    private JComponent buildTable() {
        model = new DefaultTableModel(
                new Object[]{COL_PROFILE, COL_DATABASE, COL_ENDPOINT, COL_NODE, COL_STATUS}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(model);
        TableUtils.configureReadOnlyAssignmentTable(table);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createTitledBorder("MariaDB database profile assignments"));
        return scroll;
    }

    private JComponent buildActions() {
        JButton refresh = new JButton();
        refresh.setToolTipText("Reload node profiles and MariaDB assignments from disk");
        refresh.addActionListener(e -> refresh());
        ConfigurationUtils.styleProfileIconButton(
                refresh, FontAwesome.REFRESH, GuiColors.getButtonIcon(), GuiConstants.getHelpIconSize());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.setOpaque(false);
        actions.add(refreshStatus);
        actions.add(refresh);
        return actions;
    }

    /** Re-reads node profiles + MariaDB profiles from disk and refreshes the table. */
    void refresh() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::refresh);
            return;
        }
        long generation = ++refreshGeneration;
        refreshStatus.setText("Refreshing...");
        new SwingWorker<List<Row>, Void>() {
            @Override
            protected List<Row> doInBackground() throws Exception {
                return readRows();
            }

            @Override
            protected void done() {
                if (generation != refreshGeneration) {
                    return;
                }
                try {
                    List<Row> rows = get();
                    allRows.clear();
                    allRows.addAll(rows);
                    refreshStatus.setText("");
                    applySearch(searchMatchPanel.getSearchText());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    refreshStatus.setText("Refresh interrupted; displayed results may be stale.");
                } catch (ExecutionException e) {
                    logger.warn("Could not refresh MariaDB assignments ({})",
                            e.getCause().getClass().getSimpleName());
                    refreshStatus.setText("Refresh failed; displayed results may be stale.");
                }
            }
        }.execute();
    }

    private List<Row> readRows() throws java.io.IOException {
        List<MariaDbAssignmentResolver.NodeLink> links = MariaDbAssignmentReader.readNodeLinks(confRoot);
        List<MariaDbAssignmentResolver.ProfileRef> catalog = MariaDbAssignmentReader.readProfiles();
        return rowsFor(links, catalog);
    }

    static List<Row> rowsFor(List<MariaDbAssignmentResolver.NodeLink> links,
            List<MariaDbAssignmentResolver.ProfileRef> catalog) {
        Map<String, List<MariaDbAssignmentResolver.Resolution>> byProfile =
                new MariaDbAssignmentResolver(links, catalog).byProfile();
        List<Row> rows = new ArrayList<>();
        for (MariaDbAssignmentResolver.ProfileRef profile : catalog) {
            String endpoint = endpoint(profile);
            List<MariaDbAssignmentResolver.Resolution> assigned =
                    byProfile.getOrDefault(profile.profileName(), List.of());
            if (assigned.isEmpty()) {
                rows.add(new Row(profile.profileName(), UNASSIGNED, endpoint, NONE, "unassigned"));
            } else {
                for (MariaDbAssignmentResolver.Resolution r : assigned) {
                    rows.add(new Row(profile.profileName(), databaseOf(r), endpoint,
                            "Node/" + r.nodeProfile(), r.status().name().toLowerCase(Locale.ROOT)));
                }
            }
        }
        for (MariaDbAssignmentResolver.Resolution unresolved : byProfile.getOrDefault(null, List.of())) {
            String profile = unresolved.linkedProfile() == null ? "(unresolved)" : unresolved.linkedProfile();
            rows.add(new Row(profile, databaseOf(unresolved), "", "Node/" + unresolved.nodeProfile(),
                    unresolved.status().name().toLowerCase(Locale.ROOT)));
        }
        return rows;
    }

    private void applySearch(String text) {
        String query = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        boolean active = !query.isEmpty();
        model.setRowCount(0);
        int matches = 0;
        for (Row row : allRows) {
            if (!active || matches(row, query)) {
                model.addRow(new Object[]{row.profile(), row.database(), row.endpoint(), row.moduleProfile(), row.status()});
                if (active) matches++;
            }
        }
        searchMatchPanel.setMatchIndicatorText(active ? String.valueOf(matches) : "");
        table.repaint();
    }

    private static boolean matches(Row row, String lowerQuery) {
        return row.profile().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || row.database().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || row.moduleProfile().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || row.endpoint().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || row.status().toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private static String endpoint(MariaDbAssignmentResolver.ProfileRef profile) {
        String host = profile.host() == null ? "localhost" : profile.host();
        return host + ":" + profile.port();
    }

    private static String databaseOf(MariaDbAssignmentResolver.Resolution r) {
        String db = MariaDbAssignmentResolver.databaseFromUrl(r.dbUrl());
        return db == null ? "" : db;
    }
}