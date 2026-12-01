package application.module.appearance;

import application.module.appearance.gui.AppearancePanel;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless unit tests for the appearance profile model refinement: the
 * {@code (default)} sentinel normalization, the startup-profile resolution
 * (the new {@code appearance.startupProfile} pointer with the legacy
 * {@code lastSelectedLafProfile} fallback), and the repository's reserved-name
 * guard. None of these require the EDT or a display.
 */
@DisplayName("Appearance profile model Tests")
class AppearanceProfileModelTest {

    @Nested
    @DisplayName("AppearancePanel.normalizeProfileName")
    class NormalizeProfileName {
        @Test
        @DisplayName("the legacy 'gui' sentinel maps to (default)")
        void legacyGuiMapsToDefault() {
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, AppearancePanel.normalizeProfileName("gui"));
        }

        @Test
        @DisplayName("the pre-rename 'Default' sentinel maps to (default)")
        void legacyDefaultMapsToDefault() {
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, AppearancePanel.normalizeProfileName("Default"));
        }

        @Test
        @DisplayName("null maps to (default)")
        void nullMapsToDefault() {
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, AppearancePanel.normalizeProfileName(null));
        }

        @Test
        @DisplayName("the (default) sentinel is idempotent")
        void defaultIsIdempotent() {
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME,
                    AppearancePanel.normalizeProfileName(AppearancePanel.DEFAULT_PROFILE_NAME));
        }

        @Test
        @DisplayName("a real profile name is returned as-is")
        void realNameUnchanged() {
            assertEquals("mytheme", AppearancePanel.normalizeProfileName("mytheme"));
        }
    }

    @Nested
    @DisplayName("AppearancePanel.saveAsInitialName")
    class SaveAsInitialName {
        @Test
        @DisplayName("the loaded real profile name is pre-filled")
        void realNameIsPrefilled() {
            assertEquals("appearance3", AppearancePanel.saveAsInitialName("appearance3"));
        }

        @Test
        @DisplayName("the reserved (default) baseline is NOT pre-filled (empty)")
        void defaultIsNotPrefilled() {
            assertEquals("", AppearancePanel.saveAsInitialName(AppearancePanel.DEFAULT_PROFILE_NAME));
        }

        @Test
        @DisplayName("no selection (null) yields an empty pre-fill")
        void nullYieldsEmpty() {
            assertEquals("", AppearancePanel.saveAsInitialName(null));
        }

        @Test
        @DisplayName("a blank selection yields an empty pre-fill")
        void blankYieldsEmpty() {
            assertEquals("", AppearancePanel.saveAsInitialName("   "));
        }
    }

    @Nested
    @DisplayName("AppearanceModule.resolveStartupProfileName")
    class ResolveStartupProfileName {
        @Test
        @DisplayName("the new appearance.startupProfile key wins over the legacy key")
        void newKeyWinsOverLegacy() {
            JsonObject appearance = new JsonObject();
            appearance.addProperty("startupProfile", "mytheme");
            JsonObject settings = new JsonObject();
            settings.add("appearance", appearance);
            settings.addProperty("lastSelectedLafProfile", "other"); // must be ignored
            assertEquals("mytheme", AppearanceModule.resolveStartupProfileName(settings));
        }

        @Test
        @DisplayName("falls back to the legacy lastSelectedLafProfile when the new key is absent")
        void legacyFallback() {
            JsonObject settings = new JsonObject();
            settings.addProperty("lastSelectedLafProfile", "mytheme");
            assertEquals("mytheme", AppearanceModule.resolveStartupProfileName(settings));
        }

        @Test
        @DisplayName("a legacy 'gui' value normalizes to (default)")
        void legacyGuiNormalizesToDefault() {
            JsonObject settings = new JsonObject();
            settings.addProperty("lastSelectedLafProfile", "gui");
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, AppearanceModule.resolveStartupProfileName(settings));
        }

        @Test
        @DisplayName("a legacy 'Default' value in the new key normalizes to (default)")
        void legacyDefaultNormalizesToDefault() {
            JsonObject appearance = new JsonObject();
            appearance.addProperty("startupProfile", "Default");
            JsonObject settings = new JsonObject();
            settings.add("appearance", appearance);
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME, AppearanceModule.resolveStartupProfileName(settings));
        }

        @Test
        @DisplayName("an empty settings object resolves to (default)")
        void emptyResolvesToDefault() {
            assertEquals(AppearancePanel.DEFAULT_PROFILE_NAME,
                    AppearanceModule.resolveStartupProfileName(new JsonObject()));
        }

        @Test
        @DisplayName("a blank startup value falls back to the legacy key")
        void blankNewKeyFallsBackToLegacy() {
            JsonObject appearance = new JsonObject();
            appearance.addProperty("startupProfile", "  ");
            JsonObject settings = new JsonObject();
            settings.add("appearance", appearance);
            settings.addProperty("lastSelectedLafProfile", "mytheme");
            assertEquals("mytheme", AppearanceModule.resolveStartupProfileName(settings));
        }
    }

    @Nested
    @DisplayName("AppearanceProfileRepository reserved-name guard")
    class RepositoryReservedGuard {
        @TempDir
        Path tempDir;

        private AppearanceProfileRepository repo() {
            AppearanceProfileRepository r = new AppearanceProfileRepository(tempDir.toString());
            r.ensureDirExists();
            return r;
        }

        @Test
        @DisplayName("save refuses the reserved (default) name")
        void saveReservedNameThrows() {
            assertThrows(IllegalArgumentException.class,
                    () -> repo().saveProfile(AppearancePanel.DEFAULT_PROFILE_NAME,
                            AppearanceDefaults.createDefaultProfile()));
        }

        @Test
        @DisplayName("rename refuses a reserved (default) name")
        void renameReservedNameThrows() {
            assertThrows(IllegalArgumentException.class,
                    () -> repo().renameProfile(AppearancePanel.DEFAULT_PROFILE_NAME, "x"));
        }

        @Test
        @DisplayName("delete refuses the reserved (default) name")
        void deleteReservedNameThrows() {
            assertThrows(IllegalArgumentException.class,
                    () -> repo().deleteProfile(AppearancePanel.DEFAULT_PROFILE_NAME));
        }

        @Test
        @DisplayName("a real (non-reserved) profile can still be saved")
        void realProfileCanBeSaved() {
            AppearanceProfileRepository r = repo();
            r.saveProfile("real", AppearanceDefaults.createDefaultProfile());
            assertTrue(r.getProfileDir().resolve("real.properties").toFile().exists());
        }

        @Test
        @DisplayName("discoverProfiles never yields the reserved (default) name")
        void discoverProfilesExcludesReservedName() throws Exception {
            AppearanceProfileRepository r = repo();
            Path dir = r.getProfileDir();
            Files.writeString(dir.resolve(AppearancePanel.DEFAULT_PROFILE_NAME + ".properties"), "theme.class=x\n");
            Files.writeString(dir.resolve("real.properties"), "theme.class=x\n");
            List<String> names = r.discoverProfiles();
            assertFalse(names.contains(AppearancePanel.DEFAULT_PROFILE_NAME),
                    "(default) must never be discovered");
            assertTrue(names.contains("real"), "a real profile is discovered");
        }
    }
}