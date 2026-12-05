package application.module.database.logging;

import application.utils.config.ModuleIds;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

@DisplayName("DatabaseLoggingProfile scope")
class DatabaseLoggingProfileTest {

    @Test
    @DisplayName("defaults define only the database profile's scoped logger")
    void defaultsAreDatabaseProfileScoped() {
        DatabaseLoggingProfile profile = new DatabaseLoggingProfile();

        assertEquals(ModuleIds.DATABASE, profile.getModuleId());
        assertEquals("INFO", profile.getDefaults().get("database.level"));
        assertFalse(profile.getDefaults().containsKey("com.zaxxer.hikari.level"));
        assertFalse(profile.getDefaults().containsKey("org.postgresql.level"));
    }
}
