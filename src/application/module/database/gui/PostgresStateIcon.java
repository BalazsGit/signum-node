package application.module.database.gui;

import application.module.database.profile.PostgresState;
import application.utils.gui.GuiIcons;

import javax.swing.Icon;

/**
 * Single source of truth (SSOT) for PostgreSQL instance state icons and labels
 * across every UI surface (the info-bar state chip, the toolbar tooltips and
 * the container tab icons) — the PostgreSQL counterpart of
 * {@link MariaDBStateIcon}.
 * <p>
 * All PG surfaces must resolve a {@link PostgresState} through
 * {@link #resolve(PostgresState)} so the icon and label are always identical
 * for the same state — a single place to change the mapping when a new state
 * or surface is introduced. The mapping is engine-specific (a separate type
 * from {@link MariaDBStateIcon}) and <b>stateless</b> (no instance state), so
 * it gives the two engines an identical look without any shared mutable state
 * that could leak between the MariaDB and PostgreSQL GUIs.
 * </p>
 */
public final class PostgresStateIcon {

    private PostgresStateIcon() {
        // Prevent instantiation (stateless SSOT — only {@link #resolve(PostgresState)}).
    }

    /** A resolved state: the {@link Icon} to render plus a human-readable label (for tooltips). */
    public record Res(Icon icon, String label) {
    }

    /**
     * Resolves a PostgreSQL instance state to a single status icon + label.
     *
     * @param state the instance state to resolve (never null)
     * @return the resolved icon + label (never null)
     * @throws NullPointerException if {@code state} is null
     */
    public static Res resolve(PostgresState state) {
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