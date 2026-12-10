package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import application.utils.gui.GuiColors;

import java.awt.Color;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Headless state SSOT of the MariaDB profile Properties section
 * (redesign plan {@code mariadb_profile_panel_redesign_plan.md} §5 P5 —
 * section extraction; the D3/D4 contract surface).
 * <p>
 * Owns the property value-supplier registry (UI component &rarr; current
 * text), the applied-settings snapshot (the profile.json of the last profile
 * applied to the server), the pure profile value mapping
 * ({@link #getProfileValue}/{@link #setProfileValue}), the
 * value-state decision ({@link #valueState}: unsaved / applied / saved,
 * including the my.ini "not yet written to file" rule) and the
 * unsaved-changes contract the {@code DatabaseEnginePanel} host, the
 * {@code MariaDBProfilePanel} facade and the wizards rely on
 * ({@link #hasUnsavedChanges}/{@link #getUnsavedChangesReport}).
 * </p>
 * <p>
 * Swing-free: no component construction, no EDT requirement, no static
 * state — the {@code MariaDBLegacyProfilePanel} monolith (and later the
 * dedicated section panels / {@code MariaDBConfigurationStep}) are thin
 * Swing views over this model, so its behavior is unit-testable headless.
 * </p>
 */
public class MariaDBPropertiesModel {

    /** The fixed unsaved-changes report text of the host contract. */
    public static final String UNSAVED_CHANGES_REPORT = "MariaDB profile has unsaved configuration changes.";

    private final Map<String, Supplier<String>> valueSuppliers = new HashMap<>();
    private JsonObject appliedProfileSettings = new JsonObject();

    // ── value-supplier registry (UI bindings) ────────────────────────────────

    /**
     * The live supplier registry: property key &rarr; current UI text. The
     * returned map is the model's own live registry (mutating it updates the
     * model), so Swing views bind into it directly.
     */
    public Map<String, Supplier<String>> valueSuppliers() {
        return valueSuppliers;
    }

    /** Registers (or replaces) the value supplier of a property. */
    public void setValueSupplier(String propertyKey, Supplier<String> supplier) {
        valueSuppliers.put(propertyKey, supplier);
    }

    /** Removes the value supplier of a property (may be null when absent). */
    public Supplier<String> removeValueSupplier(String propertyKey) {
        return valueSuppliers.remove(propertyKey);
    }

    // ── applied-settings snapshot ────────────────────────────────────────────

    /** The last-applied settings snapshot (never null; empty when unset). */
    public JsonObject getAppliedProfileSettings() {
        return appliedProfileSettings;
    }

    /**
     * Replaces the applied-settings snapshot. Null is normalized to an empty
     * object (the model never holds a null snapshot).
     */
    public void setAppliedProfileSettings(JsonObject settings) {
        this.appliedProfileSettings = settings != null ? settings : new JsonObject();
    }

    // ── pure profile value mapping ───────────────────────────────────────────

    /**
     * Reads a property value from the profile: the well-known keys
     * ({@code profileName}, {@code adminUsername}, ...), the dynamic
     * {@code db_name_<dbId>} keys (resolved in {@code createdDatabases}) and
     * everything else from the free-form {@code configuration} map.
     *
     * @param profile the profile to read (null degrades to the empty value)
     * @param key the property key (null degrades to the empty value)
     * @return the stored value, or the empty string when absent
     */
    public String getProfileValue(MariadbProfile profile, String key) {
        if (profile == null || key == null)
            return "";
        if (key != null && key.startsWith("db_name_")) {
            String id = key.substring(8);
            return profile.getCreatedDatabases().stream()
                    .filter(db -> db.id.equals(id))
                    .map(db -> db.name)
                    .findFirst()
                    .orElse("");
        }
        switch (key) {
            case "profileName":
                return profile.getProfileName();
            case "installedVersion":
                return profile.getInstalledVersion();
            case "downloadedVersion":
                return profile.getDownloadedVersion();
            case "downloadedOs":
                return profile.getDownloadedOs();
            case "downloadedArch":
                return profile.getDownloadedArch();
            case "step1Completed":
                return String.valueOf(profile.isStep1Completed());
            case "step2Completed":
                return String.valueOf(profile.isStep2Completed());
            case "step3Completed":
                return String.valueOf(profile.isStep3Completed());
            case "isReady":
                return String.valueOf(profile.isReady());
            case "adminUsername":
                return profile.getAdminUsername();
            case "adminPassword":
                return profile.getAdminPassword();
            case "appUsername":
                return profile.getAppUsername();
            case "appUserPassword":
                return profile.getAppUserPassword();
            case "appUserPermissions":
                return profile.getAppUserPermissions();
            default:
                return profile.getConfiguration().getOrDefault(key, "");
        }
    }

    /**
     * Writes a property value into the profile (the inverse of
     * {@link #getProfileValue}): well-known keys to their dedicated accessors,
     * {@code db_name_<dbId>} keys into the matching created-database entry,
     * everything else into the free-form {@code configuration} map.
     *
     * @param profile the profile to write (null is a no-op)
     * @param key the property key (null is a no-op)
     * @param value the value to store
     */
    public void setProfileValue(MariadbProfile profile, String key, String value) {
        if (profile == null || key == null)
            return;
        if (key != null && key.startsWith("db_name_")) {
            String id = key.substring(8);
            profile.getCreatedDatabases().stream()
                    .filter(db -> db.id.equals(id))
                    .findFirst()
                    .ifPresent(db -> db.name = value);
            return;
        }
        switch (key) {
            case "profileName":
                profile.setProfileName(value);
                break;
            case "installedVersion":
                profile.setInstalledVersion(value);
                break;
            case "downloadedVersion":
                profile.setDownloadedVersion(value);
                break;
            case "downloadedOs":
                profile.setDownloadedOs(value);
                break;
            case "downloadedArch":
                profile.setDownloadedArch(value);
                break;
            case "step1Completed":
                profile.setStep1Completed(Boolean.parseBoolean(value));
                break;
            case "step2Completed":
                profile.setStep2Completed(Boolean.parseBoolean(value));
                break;
            case "step3Completed":
                profile.setStep3Completed(Boolean.parseBoolean(value));
                break;
            case "isReady":
                profile.setReady(Boolean.parseBoolean(value));
                break;
            case "adminUsername":
                profile.setAdminUsername(value);
                break;
            case "adminPassword":
                profile.setAdminPassword(value);
                break;
            case "appUsername":
                profile.setAppUsername(value);
                break;
            case "appUserPassword":
                profile.setAppUserPassword(value);
                break;
            case "appUserPermissions":
                profile.setAppUserPermissions(value);
                break;
            default:
                profile.getConfiguration().put(key, value);
                break;
        }
    }

    // ── applied-value resolution ─────────────────────────────────────────────

    /**
     * Resolves a property's value in the applied-settings snapshot: the
     * dynamic {@code db_name_<dbId>} keys are looked up in
     * {@code createdDatabases} (matched by {@code id}), everything else is
     * read directly.
     *
     * @param propertyKey the property key (null degrades to the empty value)
     * @return the applied value, or the empty string when absent
     */
    public String getAppliedValue(String propertyKey) {
        if (propertyKey != null && propertyKey.startsWith("db_name_")) {
            String id = propertyKey.substring(8);
            if (appliedProfileSettings.has("createdDatabases")
                    && !appliedProfileSettings.get("createdDatabases").isJsonNull()) {
                JsonArray dbs = appliedProfileSettings.getAsJsonArray("createdDatabases");
                for (JsonElement el : dbs) {
                    JsonObject obj = el.getAsJsonObject();
                    if (obj.has("id") && obj.get("id").getAsString().equals(id)) {
                        return obj.has("name") ? obj.get("name").getAsString() : "";
                    }
                }
            }
            return "";
        }
        return appliedProfileSettings.has(propertyKey)
                ? appliedProfileSettings.get(propertyKey).getAsString()
                : "";
    }
    // ── value-state decision (the 3-state color contract) ───────────────────

    /**
     * Decides a property's value state for the UI: the color to render and
     * whether the property is "modified" (the label's {@code *} marker).
     * <p>
     * State rules (the legacy panel's contract, unchanged):
     * </p>
     * <ul>
     * <li><b>unsaved</b> — the current value diverges from the saved
     *     baseline, or the property is a my.ini property not yet written to
     *     the config file;</li>
     * <li><b>applied</b> — otherwise the current value equals the applied
     *     snapshot's value;</li>
     * <li><b>saved</b> — otherwise.</li>
     * </ul>
     *
     * @param profile the profile holding the saved baseline (null-safe)
     * @param propertyKey the property key (null-safe)
     * @return the color + modified flag to apply
     */
    public ValueState valueState(MariadbProfile profile, String propertyKey) {
        String savedValue = getProfileValue(profile, propertyKey);
        String appliedValue = getAppliedValue(propertyKey);
        Supplier<String> supplier = valueSuppliers.get(propertyKey);
        String currentValue = supplier != null ? supplier.get() : "";
        if (currentValue == null) {
            currentValue = "";
        }

        boolean isMyIniProp = profile != null && profile.isMyIniProperty(propertyKey);
        boolean isSavedInFile = profile != null && profile.isKeyInConfigFile(propertyKey);
        boolean modified = (isMyIniProp && !isSavedInFile) || !currentValue.equals(savedValue);

        Color color;
        if (modified) {
            color = GuiColors.getUnsaved();
        } else if (currentValue.equals(appliedValue)) {
            color = GuiColors.getApplied();
        } else {
            color = GuiColors.getSaved();
        }
        return new ValueState(color, modified);
    }

    // ── unsaved-changes contract (DatabaseEnginePanel host) ─────────────────

    /**
     * Whether any visible property's current (supplier) value diverges from
     * the profile's saved baseline. A visible key without a supplier reads
     * as the empty value (diverged from any non-empty saved value).
     *
     * @param profile the profile to check (null-safe: no unsaved changes)
     * @return true when at least one visible property diverges
     */
    public boolean hasUnsavedChanges(MariadbProfile profile) {
        if (profile == null)
            return false;
        for (String key : profile.getVisibleProperties()) {
            String currentVal = valueSuppliers.get(key) != null ? valueSuppliers.get(key).get() : "";
            String savedVal = profile.getConfiguration().getOrDefault(key, "");
            if (!currentVal.equals(savedVal))
                return true;
        }
        return false;
    }

    /**
     * The host-contract unsaved-changes report for a profile.
     *
     * @param profile the profile to check (null-safe)
     * @return the fixed report text when {@link #hasUnsavedChanges} is true,
     *         otherwise null (no report)
     */
    public String getUnsavedChangesReport(MariadbProfile profile) {
        return hasUnsavedChanges(profile) ? UNSAVED_CHANGES_REPORT : null;
    }

    /**
     * Collects every registered value supplier's current text into a fresh
     * JSON object (null supplier values skipped) — the save/apply payload
     * builder for the profile's configuration.
     *
     * @return the collected values (never null; empty when no suppliers)
     */
    public JsonObject dataFromSuppliers() {
        JsonObject data = new JsonObject();
        for (Map.Entry<String, Supplier<String>> entry : valueSuppliers.entrySet()) {
            String val = entry.getValue().get();
            if (val != null) {
                data.addProperty(entry.getKey(), val);
            }
        }
        return data;
    }

    /**
     * A property's resolved value state: the color to render and the modified
     * flag (the label's {@code *} marker).
     */
    public static final class ValueState {
        private final Color color;
        private final boolean modified;

        public ValueState(Color color, boolean modified) {
            this.color = color;
            this.modified = modified;
        }

        /** The color the UI should render for this state. */
        public Color getColor() {
            return color;
        }

        /** Whether the property counts as modified (label marker). */
        public boolean isModified() {
            return modified;
        }
    }
}
