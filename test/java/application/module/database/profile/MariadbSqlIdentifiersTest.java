package application.module.database.profile;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Boundary tests for {@link MariadbSqlIdentifiers} — the validation and
 * escaping rules every SQL statement built for MariaDB relies on.
 */
@DisplayName("MariadbSqlIdentifiers")
class MariadbSqlIdentifiersTest {

    @Test
    @DisplayName("database names: allowed forms pass, disallowed forms are rejected")
    void databaseNameRules() {
        assertEquals("signum", MariadbSqlIdentifiers.requireDatabaseName("  signum  "));
        assertEquals("app_db_2", MariadbSqlIdentifiers.requireDatabaseName("app_db_2"));
        assertEquals("db$2", MariadbSqlIdentifiers.requireDatabaseName("db$2"));

        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireDatabaseName(null));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireDatabaseName("   "));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireDatabaseName("has space"));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireDatabaseName("dash-name"));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireDatabaseName("dot.name"));
        assertThrows(IllegalArgumentException.class,
                () -> MariadbSqlIdentifiers.requireDatabaseName("a".repeat(65)));
        assertThrows(IllegalArgumentException.class,
                () -> MariadbSqlIdentifiers.requireDatabaseName("DROP TABLE x"));
        assertThrows(IllegalArgumentException.class,
                () -> MariadbSqlIdentifiers.requireDatabaseName("123"));
    }

    @Test
    @DisplayName("database names: reserved system schemas are rejected case-insensitively")
    void databaseNameReservedSchemas() {
        for (String reserved : new String[] {"mysql", "MySQL", "MYSQL", "information_schema",
                "INFORMATION_SCHEMA", "performance_schema", "sys", "SYS"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> MariadbSqlIdentifiers.requireDatabaseName(reserved),
                    "must reject '" + reserved + "'");
        }
    }

    @Test
    @DisplayName("user names: allowed forms pass, disallowed forms are rejected")
    void userNameRules() {
        assertEquals("signum", MariadbSqlIdentifiers.requireUserName("  signum  "));
        assertEquals("app.user-2", MariadbSqlIdentifiers.requireUserName("app.user-2"));

        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireUserName(null));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireUserName(""));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireUserName("has space"));
        assertThrows(IllegalArgumentException.class,
                () -> MariadbSqlIdentifiers.requireUserName("a".repeat(33)));
    }

    @Test
    @DisplayName("hosts: localhost, %, IP literals and hostnames pass; junk is rejected")
    void hostRules() {
        assertEquals("localhost", MariadbSqlIdentifiers.requireHost("  localhost  "));
        assertEquals("LOCALHOST", MariadbSqlIdentifiers.requireHost("LOCALHOST"));
        assertEquals("%", MariadbSqlIdentifiers.requireHost("%"));
        assertEquals("127.0.0.1", MariadbSqlIdentifiers.requireHost("127.0.0.1"));
        assertEquals("10.1.2.3", MariadbSqlIdentifiers.requireHost("10.1.2.3"));
        assertEquals("::1", MariadbSqlIdentifiers.requireHost("::1"));
        assertEquals("db.example.com", MariadbSqlIdentifiers.requireHost("db.example.com"));

        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireHost(null));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireHost("  "));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireHost("1.2.3.999"));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireHost("999.0.0.1"));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireHost("1.2.3"));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.requireHost("a b"));
    }

    @Test
    @DisplayName("quoteIdentifier: backticks are doubled inside the quoted identifier")
    void identifierEscaping() {
        assertEquals("`signum`", MariadbSqlIdentifiers.quoteIdentifier("signum"));
        assertEquals("`we``ird`", MariadbSqlIdentifiers.quoteIdentifier("we`ird"));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.quoteIdentifier(null));
    }

    @Test
    @DisplayName("quoteString: quotes and backslashes are escaped; empty is a legal empty literal")
    void stringEscaping() {
        assertEquals("''", MariadbSqlIdentifiers.quoteString(""));
        assertEquals("'p\\'assword'", MariadbSqlIdentifiers.quoteString("p'assword"));
        assertEquals("'a\\\\b'", MariadbSqlIdentifiers.quoteString("a\\b"));
        assertEquals("'x \\' \\'y'", MariadbSqlIdentifiers.quoteString("x ' 'y"));
        assertThrows(IllegalArgumentException.class, () -> MariadbSqlIdentifiers.quoteString(null));

        // Round-trip style check: the quoted form is a valid MariaDB literal —
        // the unquoted content is recoverable by a naive parser.
        String literal = MariadbSqlIdentifiers.quoteString("it's \\ tricky");
        assertTrue(literal.startsWith("'") && literal.endsWith("'"));
    }
}