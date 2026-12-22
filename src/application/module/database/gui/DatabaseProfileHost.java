package application.module.database.gui;

/**
 * The host-level profile lifecycle a database configuration panel can drive
 * from its profile toolbar (the New / Delete actions).
 * <p>
 * The owning engine panel (the per-profile tab container — {@link MariaDBPanel}
 * / {@link PostgresPanel}) implements this so a configuration panel's toolbar
 * can create a new profile or delete the current one without reaching across to
 * the container directly. The configuration panel is handed a host reference
 * once the container has built it (the {@code setProfileHost} hook).
 * </p>
 */
public interface DatabaseProfileHost {

    /**
     * Opens the engine's new-profile wizard. A freshly created profile becomes
     * the selected tab once the wizard finishes.
     */
    void openNewProfile();

    /**
     * Deletes the given profile. The host is responsible for the full, safe
     * chain: a confirmation, stopping the instance if it is running, removing
     * the profile directory from disk and closing its tab.
     *
     * @param profileName the profile to delete
     */
    void deleteProfile(String profileName);
}
