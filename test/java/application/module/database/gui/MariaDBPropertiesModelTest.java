package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * P5 unit tests for the {@link MariaDBPropertiesModel} — the headless
 * Properties-section SSOT extracted from the legacy monolith (plan
 * {@code mariadb_profile_panel_redesign_plan.md} §5 P5). The model is
 * Swing-free, so its contract (supplier registry, applied snapshot, profile
 * value mapping, value-state decision, unsaved-changes host contract) is
 * pinned headless with a mocked {@link MariadbProfile}.
 */
@DisplayName("MariaDBPropertiesModel (P5 Properties SSOT)")
class MariaDBPropertiesModelTest {

    // ── unsaved-changes host contract ────────────────────────────────────────

    @Test
    @DisplayName("hasUnsavedChanges: diverged supplier vs saved baseline")
    void hasUnsavedChangesDiverged() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        MariadbProfile profile = profileWithConfig("port", "3306", Set.of("port"));
        model.valueSuppliers().put("port", () -> "3307");

        assertTrue(model.hasUnsavedChanges(profile));
        assertEquals(MariaDBPropertiesModel.UNSAVED_CHANGES_REPORT, model.getUnsavedChangesReport(profile));
    }

    @Test
    @DisplayName("hasUnsavedChanges: matching supplier carries no unsaved change")
    void hasUnsavedChangesMatching() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        MariadbProfile profile = profileWithConfig("port", "3306", Set.of("port"));
        model.valueSuppliers().put("port", () -> "3306");

        assertFalse(model.hasUnsavedChanges(profile));
        assertNull(model.getUnsavedChangesReport(profile));
    }

    @Test
    @DisplayName("hasUnsavedChanges: a visible key without a supplier reads empty (diverged)")
    void hasUnsavedChangesMissingSupplier() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        MariadbProfile profile = profileWithConfig("port", "3306", Set.of("port"));

        assertTrue(model.hasUnsavedChanges(profile));
    }

    @Test
    @DisplayName("hasUnsavedChanges: a null profile never reports changes")
    void hasUnsavedChangesNullProfile() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        model.valueSuppliers().put("port", () -> "3307");

        assertFalse(model.hasUnsavedChanges(null));
        assertNull(model.getUnsavedChangesReport(null));
    }

    // ── supplier registry ────────────────────────────────────────────────────

    @Test
    @DisplayName("the valueSuppliers() accessor returns the model's live registry")
    void valueSuppliersLiveRegistry() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        Map<String, java.util.function.Supplier<String>> view = model.valueSuppliers();

        assertSame(model.valueSuppliers(), view, "the accessor is a live view, not a copy");
        model.setValueSupplier("port", () -> "3306");
        assertEquals("3306", view.get("port").get());
        assertEquals("3306", model.removeValueSupplier("port").get());
        assertNull(model.removeValueSupplier("port"), "removing an absent key yields null");
    }

    // ── applied-settings snapshot ────────────────────────────────────────────

    @Test
    @DisplayName("setAppliedProfileSettings: null is normalized to an empty object")
    void appliedSettingsNullSafe() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        model.setAppliedProfileSettings(null);

        assertNotNull(model.getAppliedProfileSettings());
        assertEquals("", model.getAppliedValue("port"), "an absent applied key resolves to empty");
    }

    @Test
    @DisplayName("getAppliedValue: direct key and db_name_<id> via createdDatabases")
    void appliedValueResolution() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        JsonObject applied = new JsonObject();
        applied.addProperty("port", "3307");
        JsonArray dbs = new JsonArray();
        JsonObject db = new JsonObject();
        db.addProperty("id", "d1");
        db.addProperty("name", "signum");
        dbs.add(db);
        applied.add("createdDatabases", dbs);
        model.setAppliedProfileSettings(applied);

        assertEquals("3307", model.getAppliedValue("port"));
        assertEquals("signum", model.getAppliedValue("db_name_d1"), "db_name_<id> is resolved by db id");
        assertEquals("", model.getAppliedValue("db_name_missing"), "an unknown db id resolves to empty");
        assertEquals("", model.getAppliedValue(null), "null keys resolve to empty");
    }

    // ── pure profile value mapping ───────────────────────────────────────────

    @Test
    @DisplayName("getProfileValue: well-known key, default config key, db_name_<id> and null safety")
    void getProfileValueMapping() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        MariadbProfile profile = profileWithConfig("port", "3306", Set.of("port"));
        when(profile.getProfileName()).thenReturn("p1");
        when(profile.getAdminUsername()).thenReturn("root");
        List<MariadbProfile.DatabaseInfo> created = new ArrayList<>();
        created.add(new MariadbProfile.DatabaseInfo("d1", "signum", "signumnode", "ALL"));
        when(profile.getCreatedDatabases()).thenReturn(created);

        assertEquals("p1", model.getProfileValue(profile, "profileName"));
        assertEquals("root", model.getProfileValue(profile, "adminUsername"));
        assertEquals("3306", model.getProfileValue(profile, "port"), "default keys read the configuration map");
        assertEquals("signum", model.getProfileValue(profile, "db_name_d1"));
        assertEquals("", model.getProfileValue(null, "port"), "null profile degrades to empty");
        assertEquals("", model.getProfileValue(profile, null), "null key degrades to empty");
        assertEquals("", model.getProfileValue(profile, "no_such_key"), "absent keys read empty");
    }

    @Test
    @DisplayName("setProfileValue: well-known key, db_name_<id> and default config key")
    void setProfileValueMapping() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        MariadbProfile profile = mock(MariadbProfile.class);
        Map<String, String> config = new HashMap<>();
        when(profile.getConfiguration()).thenReturn(config);
        List<MariadbProfile.DatabaseInfo> created = new ArrayList<>();
        created.add(new MariadbProfile.DatabaseInfo("d1", "old", "u", "ALL"));
        when(profile.getCreatedDatabases()).thenReturn(created);

        model.setProfileValue(profile, "adminUsername", "newadmin");
        org.mockito.Mockito.verify(profile).setAdminUsername("newadmin");
        model.setProfileValue(profile, "max_connections", "500");
        assertEquals("500", config.get("max_connections"), "default keys write the configuration map");
        model.setProfileValue(profile, "db_name_d1", "renamed");
        assertEquals("renamed", created.get(0).name, "db_name_<id> updates the created-database entry");
        model.setProfileValue(null, "port", "3306");
        model.setProfileValue(profile, null, "x");
    }

    // ── dataFromSuppliers (the save/apply payload builder) ───────────────────

    @Test
    @DisplayName("dataFromSuppliers: collects non-null supplier values into a fresh object")
    void dataFromSuppliersCollects() {
        MariaDBPropertiesModel model = new MariaDBPropertiesModel();
        model.valueSuppliers().put("port", () -> "3306");
        model.valueSuppliers().put("name", () -> null);

        JsonObject data = model.dataFromSuppliers();
        assertEquals("3306", data.get("port").getAsString());
        assertFalse(data.has("name"), "a supplier yielding null is skipped");
        data.addProperty("port", "9999");
        assertEquals("3306", model.valueSuppliers().get("port").get(), "the result is a fresh object");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static MariadbProfile profileWithConfig(String key, String value, Set<String> visible) {
        MariadbProfile profile = mock(MariadbProfile.class);
        Map<String, String> config = new HashMap<>();
        config.put(key, value);
        when(profile.getConfiguration()).thenReturn(config);
        when(profile.getVisibleProperties()).thenReturn(visible);
        return profile;
    }
}