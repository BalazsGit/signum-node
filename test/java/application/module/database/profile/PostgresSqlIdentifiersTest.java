package application.module.database.profile;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Validation and escaping rules for {@link PostgresSqlIdentifiers}: the
 * allow-lists, the reserved databases, and the double/single-quote escaping
 * (PostgreSQL identifier and string literals).
 */
@DisplayName("PostgresSqlIdentifiers")
class PostgresSqlIdentifiersTest {

    @Test
    @DisplayName("requireDatabaseName: accepts valid names and trims whitespace")
    void validDatabaseNames() {
        assertEquals("signum", PostgresSqlIdentifiers.requireDatabaseName("  signum  "));
        assertEquals("signum_db2", PostgresSqlIdentifiers.requireDatabaseName("signum_db2"));
        assertEquals("_hidden", PostgresSqlIdentifiers.requireDatabaseName("_hidden"));
        assertEquals("node$1", PostgresSqlIdentifiers.requireDatabaseName("node$1"));
    }

    @Test
    @DisplayName("requireDatabaseName: rejects empty, invalid, and reserved names")
    void invalidDatabaseNames() {
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireDatabaseName(""));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireDatabaseName("   "));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireDatabaseName("drop table x"));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireDatabaseName("1abc"));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireDatabaseName("template1"));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireDatabaseName("a".repeat(64)));
    }

    @Test
    @DisplayName("requireUserName: accepts valid role names and rejects invalid ones")
    void userNames() {
        assertEquals("signumnode", PostgresSqlIdentifiers.requireUserName("signumnode"));
        assertEquals("node-app", PostgresSqlIdentifiers.requireUserName("node-app"));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireUserName(""));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireUserName("user name"));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.requireUserName("a".repeat(64)));
    }

    @Test
    @DisplayName("requireHost: accepts localhost, %, IPs and hostnames; rejects junk")
    void hosts() {
        assertEquals("localhost", PostgresSqlIdentifiers.requireHost("localhost"));
        assertEquals("%", PostgresSqlIdentifiers.requireHost("%"));
        assertEquals("127.0.0.1", PostgresSqlIdentifiers.requireHost("127.0.0.1"));
        assertEquals("::1", PostgresSqlIdentifiers.requireHost("::1"));
        assertEquals("db.local", PostgresSqlIdentifiers.requireHost("db.local"));
        assertThrows(IllegalArgumentException.class, () -> PostgresSqlIdentifiers.requireHost(""));
        assertThrows(IllegalArgumentException.class, () -> PostgresSqlIdentifiers.requireHost("1.2.3.999"));
    }

    @Test
    @DisplayName("quoteIdentifier: double-quotes and doubles embedded quotes")
    void quoteIdentifierEscapes() {
        assertEquals("\"signum\"", PostgresSqlIdentifiers.quoteIdentifier("signum"));
        assertEquals("\"has\"\"quote\"", PostgresSqlIdentifiers.quoteIdentifier("has\"quote"));
        assertThrows(IllegalArgumentException.class,
                () -> PostgresSqlIdentifiers.quoteIdentifier(null));
    }

    @Test
    @DisplayName("quoteString: single-quotes and doubles embedded quotes")
    void quoteStringEscapes() {
        assertEquals("'secret'", PostgresSqlIdentifiers.quoteString("secret"));
        assertEquals("'it''s'", PostgresSqlIdentifiers.quoteString("it's"));
        assertEquals("''", PostgresSqlIdentifiers.quoteString(""));
        assertThrows(IllegalArgumentException.class, () -> PostgresSqlIdentifiers.quoteString(null));
    }
}