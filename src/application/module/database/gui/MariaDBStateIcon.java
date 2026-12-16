package application.module.database.gui;

import application.utils.gui.GuiIcons;

import javax.swing.Icon;

/**
 * Single source of truth (SSOT) for MariaDB instance state icons and labels
 * across every UI surface (the info bar state chip, the toolbar spinner
 * tooltips and the P3 container tab icons) — the MariaDB counterpart of the
 * node's {@code NodeStateIcon}.
 * <p>
 * All surfaces must resolve a {@link MariaDBServerTasks.State} through
 * {@link #resolve(MariaDBServerTasks.State)} so the icon and label are always
 * identical for the same state — a single place to change the mapping when a
 * new state or surface is introduced.
 * </p>
 */
public final class MariaDBStateIcon {

    private MariaDBStateIcon() {
        // Prevent instantiation
    }

    /** A resolved state: the {@link Icon} to render plus a human-readable label (for tooltips). */
    public record Res(Icon icon, String label) {
    }

    /**
     * Resolves a MariaDB instance state to a single status icon + label.
     *
     * @param state the instance state to resolve (never null)
     * @return the resolved icon + label (never null)
     */
    public static Res resolve(MariaDBServerTasks.State state) {
        int size = GuiIcons.sizeSmall();
        return switch (state) {
            case RUNNING -> new Res(GuiIcons.running(size), "Running");
            case STARTING -> new Res(GuiIcons.stopping(size), "Starting…");
            case STOPPING -> new Res(GuiIcons.stopping(size), "Stopping…");
            case RESTARTING -> new Res(GuiIcons.stopping(size), "Restarting…");
            case FAILED -> new Res(GuiIcons.error(size), "Failed");
            case PORT_IN_USE -> new Res(GuiIcons.portInUse(size), "Port in use");
            case UNVERIFIED -> new Res(GuiIcons.unverified(size), "Unverified");
            case READY -> new Res(GuiIcons.ready(size), "Ready");
            case STOPPED -> new Res(GuiIcons.stopped(size), "Stopped");
        };
    }
}
