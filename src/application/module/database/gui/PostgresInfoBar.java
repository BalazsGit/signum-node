package application.module.database.gui;

import application.module.appearance.AppearanceModule;
import application.module.database.profile.PostgresProfile;
import application.module.database.profile.PostgresState;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.utils.gui.GuiColors;
import application.utils.gui.GuiConstants;
import application.utils.gui.GuiFontManager;
import application.utils.gui.GuiIcons;

import jiconfont.icons.font_awesome.FontAwesome;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Information bar displayed at the top of a PostgreSQL profile panel — the
 * PostgreSQL counterpart of {@link MariaDBInfoBar}.
 * <p>
 * Shows the per-profile identity chips in a horizontal strip:
 * <ul>
 *   <li><b>Profile</b> — the profile name</li>
 *   <li><b>Status icon</b> — the instance lifecycle state via the
 *       {@link PostgresStateIcon} SSOT (next to the profile name)</li>
 *   <li><b>Host</b> — the bind address (default {@code 127.0.0.1})</li>
 *   <li><b>Port</b> — the instance port (red conflict chip when another
 *       PostgreSQL profile is configured with the same port)</li>
 *   <li><b>Version</b> — the installed (or downloaded) PostgreSQL version</li>
 *   <li><b>State</b> — the instance lifecycle state via the
 *       {@link PostgresStateIcon} SSOT</li>
 * </ul>
 * </p>
 * <p>
 * Push architecture: the state chip is updated via
 * {@link #updateState(PostgresState)} — the owning panel subscribes to the
 * profile's {@link PostgresServerTasks} and forwards each transition; the bar
 * never polls. It is engine-specific (a {@link PostgresProfile} +
 * {@link PostgresState} + {@link PostgresStateIcon}) so it is fully isolated
 * from the MariaDB info bar (no shared mutable state).
 * </p>
 */
@SuppressWarnings("serial")
public class PostgresInfoBar extends JPanel {

    private static final Logger LOGGER = LoggerFactory.getLogger(PostgresInfoBar.class);

    /** Spacing between info chips (same rhythm as the node info bar). */
    private static final int CHIP_GAP = 8;

    private final PostgresProfile profile;
    private JLabel profileNameLabel;
    private JLabel statusIconLabel;
    private JLabel hostLabel;
    private JLabel portLabel;
    private JLabel versionLabel;
    private JLabel stateLabel;

    /** Registry of all live info bars (for cross-profile port-conflict refresh). */
    private static final Set<PostgresInfoBar> LIVE_BARS = ConcurrentHashMap.newKeySet();

    /**
     * @param profile the PostgreSQL profile to display information for (never null)
     * @throws IllegalArgumentException if {@code profile} is null
     */
    public PostgresInfoBar(PostgresProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("profile must not be null");
        }
        this.profile = profile;
        initialize();
    }

    private void initialize() {
        setLayout(new FlowLayout(FlowLayout.LEFT, CHIP_GAP, 0));
        setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
        setOpaque(true);

        profileNameLabel = createInfoChip("Profile", "--",
                GuiIcons.build(FontAwesome.DATABASE, GuiIcons.sizeSmall(), GuiColors.getButtonIcon()));

        statusIconLabel = new JLabel();
        statusIconLabel.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        GuiFontManager.applyDefaultFont(statusIconLabel);

        hostLabel = createInfoChip("Host", "127.0.0.1",
                GuiIcons.build(FontAwesome.GLOBE, GuiIcons.sizeSmall(), GuiColors.getButtonIcon()));
        portLabel = createInfoChip("Port", "--",
                GuiIcons.build(FontAwesome.LINK, GuiIcons.sizeSmall(), GuiColors.getButtonIcon()));
        versionLabel = createInfoChip("Version", "--",
                GuiIcons.database(GuiIcons.sizeSmall()));
        stateLabel = createInfoChip("State", "--", null);

        add(profileNameLabel);
        add(statusIconLabel);
        add(createChipSeparator());
        add(hostLabel);
        add(createChipSeparator());
        add(portLabel);
        add(createChipSeparator());
        add(versionLabel);
        add(createChipSeparator());
        add(stateLabel);

        AppearanceModule.registerAppearanceListener(() ->
                SwingUtilities.invokeLater(this::refreshStyles));

        LIVE_BARS.add(this);
        refreshData();
        LOGGER.debug("Created PostgresInfoBar for profile: {}", profile.getProfileName());
    }

    private JLabel createInfoChip(String key, String value, Icon icon) {
        JLabel label = new JLabel(buildHtmlText(key, value));
        label.setIcon(icon);
        GuiFontManager.applyDefaultFont(label);
        label.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        return label;
    }

    private JSeparator createChipSeparator() {
        JSeparator separator = new JSeparator(SwingConstants.VERTICAL);
        separator.setPreferredSize(GuiConstants.VERTICAL_SEPARATOR_SIZE);
        return separator;
    }

    private String buildHtmlText(String key, String value) {
        return "<html><b>" + escapeHtml(key) + ":</b> " + escapeHtml(value) + "</html>";
    }
    /** Re-reads the identity chips (name, host, port, version) and re-evaluates the port conflict. */
    public void refreshData() {
        SwingUtilities.invokeLater(() -> {
            String port = profile.getPort();

            updateLabel(profileNameLabel, "Profile", profile.getProfileName(),
                    FontAwesome.DATABASE, null);
            updateLabel(hostLabel, "Host", "127.0.0.1",
                    FontAwesome.GLOBE, null);

            List<String> conflicts = computePortConflicts(port);
            String conflictTooltip = conflicts.isEmpty() ? null
                    : "Konfliktus: a port (\"" + port + "\") a(z) '"
                        + String.join("' és '", conflicts)
                        + "' profiléval ütközik.\n\nOldal: írd át a portot egyik profilon — a konfliktusos indítást a rendszer elutasítja.";
            updateLabel(portLabel, "Port", port, FontAwesome.LINK, conflictTooltip);

            updateLabel(versionLabel, "Version", versionDisplay(),
                    FontAwesome.DATABASE, null);

            revalidate();
            repaint();
        });
    }

    /** The installed version, falling back to the downloaded one, else {@code --}. */
    private String versionDisplay() {
        String installed = profile.getInstalledVersion();
        if (installed != null && !installed.isBlank()) {
            return installed;
        }
        String downloaded = profile.getDownloadedVersion();
        if (downloaded != null && !downloaded.isBlank()) {
            return downloaded;
        }
        return "--";
    }

    /**
     * Push entry point: renders the given instance state into the State chip
     * (via the {@link PostgresStateIcon} SSOT) and re-evaluates the conflict overlay.
     *
     * @param state the current instance state (never null)
     */
    public void updateState(PostgresState state) {
        if (state == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            PostgresStateIcon.Res res = PostgresStateIcon.resolve(state);
            stateLabel.setText(buildHtmlText("State", res.label()));
            stateLabel.setIcon(res.icon());
            stateLabel.setToolTipText(switch (state) {
                case PORT_IN_USE -> "The port is occupied by a different PostgreSQL data directory.";
                case UNVERIFIED -> "Cannot verify the server identity. Check the port and administrator credentials.";
                default -> res.label();
            });
            statusIconLabel.setIcon(res.icon());
            statusIconLabel.setToolTipText(res.label());
            refreshData();
        });
    }

    /**
     * The names of the OTHER PostgreSQL profiles configured with the same port as
     * this one (the "two profiles on the same port" conflict).
     */
    private List<String> computePortConflicts(String ownPort) {
        List<String> conflicts = new ArrayList<>();
        String ownName = profile.getProfileName();
        for (String name : DatabaseConfigurationUtils.getProfileNames("PostgresInfoBar", "PostgreSQL")) {
            if (name.equals(ownName)) {
                continue;
            }
            try {
                PostgresProfile other = new PostgresProfile(name);
                if (ownPort.equals(other.getPort())) {
                    conflicts.add(name);
                }
            } catch (Exception e) {
                LOGGER.debug("Skipping profile '{}' in conflict scan: {}", name, e.getMessage());
            }
        }
        return conflicts;
    }

    /**
     * Updates a chip label. When {@code conflictText} is supplied the chip is
     * flagged as a conflict (re-tinted with the conflict color + red value + tooltip).
     */
    private void updateLabel(JLabel label, String key, String value, FontAwesome glyph, String conflictText) {
        if (conflictText != null) {
            label.setIcon(GuiIcons.build(glyph, GuiIcons.sizeSmall(), GuiColors.getContrastRed()));
            label.setText(buildConflictText(key, value));
            label.setToolTipText(conflictText);
        } else {
            label.setIcon(GuiIcons.build(glyph, GuiIcons.sizeSmall(), GuiColors.getButtonIcon()));
            label.setText(buildHtmlText(key, value));
            label.setToolTipText(null);
        }
    }

    /** Builds red, highlighted conflict text for a chip value. */
    private String buildConflictText(String key, String value) {
        String red = Integer.toHexString(GuiColors.getContrastRed().getRGB() & 0xFFFFFF);
        return "<html><b>" + escapeHtml(key) + ":</b> "
                + String.format("<font color=#%s><b>%s !</b></font></html>", red, escapeHtml(value));
    }

    private String escapeHtml(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", new String(new char[]{'&', 'a', 'm', 'p', ';'}))
                   .replace("<", new String(new char[]{'&', 'l', 't', ';'}))
                   .replace(">", new String(new char[]{'&', 'g', 't', ';'}))
                   .replace("\"", new String(new char[]{'&', 'q', 'u', 'o', 't', ';'}));
    }

    private void refreshStyles() {
        for (Component component : getComponents()) {
            if (component instanceof JLabel label) {
                GuiFontManager.applyDefaultFont(label);
            } else if (component instanceof JSeparator separator) {
                separator.setForeground(GuiColors.getSeparator());
            }
        }
        revalidate();
        repaint();
    }

    /**
     * Removes this info bar from the live registry — called by the owning panel
     * when it is disposed (prevents a leak, node parity).
     */
    public void dispose() {
        LIVE_BARS.remove(this);
    }

    /**
     * Re-evaluates the cross-profile port conflict on <b>every</b> live info bar.
     * Thread-safe: each bar dispatches to the EDT.
     */
    public static void refreshAllConflicts() {
        for (PostgresInfoBar bar : LIVE_BARS) {
            bar.refreshData();
        }
    }

    /** The number of currently live bars (for tests and diagnostics). */
    static int liveBarCount() {
        return LIVE_BARS.size();
    }

    public PostgresProfile getProfile() {
        return profile;
    }

    /** The State chip label (for tests; reflects the last pushed state). */
    JLabel getStateLabel() {
        return stateLabel;
    }

    /** The Port chip label (for tests; reflects the conflict overlay). */
    JLabel getPortLabel() {
        return portLabel;
    }
}

