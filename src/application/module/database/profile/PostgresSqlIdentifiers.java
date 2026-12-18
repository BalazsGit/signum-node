package application.module.database.profile;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validation and escaping of the PostgreSQL identifiers and values the
 * provisioning surface works with (database names, role names, hosts).
 * <p>
 * These rules are the authoritative boundary for anything that ends up in a SQL
 * statement built for PostgreSQL (the {@link PostgresProvisioningService} and
 * any wizard/database step). A value that does not match the strict allow-list
 * is rejected with a user-facing {@link IllegalArgumentException} — no attempt
 * is made to "fix" it.
 * </p>
 * <p>
 * <b>Security note:</b> database and role names are double-quote-escaped by
 * {@link #quoteIdentifier}; passwords can never be passed as a JDBC parameter
 * ({@code CREATE ROLE ... WITH PASSWORD} and {@code ALTER ROLE ... PASSWORD}
 * are not parameterizable), so they go through {@link #quoteString} as well.
 * Callers must never embed these values in log or error messages raw.
 * </p>
 * <p>
 * <b>PostgreSQL specifics:</b> unquoted identifiers are case-folded to
 * lowercase, the maximum identifier length is 63 bytes
 * ({@code NAMEDATALEN - 1}), and {@code template0}/{@code template1} are
 * reserved system databases that a user database must never shadow.
 * </p>
 */
public final class PostgresSqlIdentifiers {

    /** The maximum PostgreSQL identifier length (NAMEDATALEN - 1). */
    public static final int MAX_IDENTIFIER_LENGTH = 63;

    /** The maximum length of a PostgreSQL role name. */
    public static final int MAX_ROLE_NAME_LENGTH = 63;

    /** The maximum length of a host name / literal accepted in a {@code host =} clause. */
    public static final int MAX_HOST_LENGTH = 255;

    /** Allowed database names: 1–63 letters, digits, {@code _} or {@code $}, starting with a letter or {@code _}. */
    private static final Pattern DATABASE_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_$]{0,62}$");

    /** Allowed role names: 1–63 letters, digits, {@code _}, {@code .} or {@code -}. */
    private static final Pattern ROLE_NAME = Pattern.compile("^[A-Za-z0-9_.\\-]{1,63}$");

    /** Allowed hostnames: 1–255 letters, digits, {@code _}, {@code .}, {@code %} or {@code -}. */
    private static final Pattern HOSTNAME = Pattern.compile("^[A-Za-z0-9._%\\-]{1,255}$");

    /** The system databases a user database may never shadow. */
    private static final Set<String> RESERVED_DATABASES = Set.of("template0", "template1");

    private PostgresSqlIdentifiers() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Validates a database name and returns it trimmed.
     *
     * @param raw the candidate database name
     * @return the trimmed, validated name
     * @throws IllegalArgumentException when the name is empty, longer than
     *         {@value #MAX_IDENTIFIER_LENGTH} characters, contains a character
     *         outside the allow-list, or is a reserved system database
     */
    public static String requireDatabaseName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("The database name must not be empty.");
        }
        if (RESERVED_DATABASES.contains(name.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("The database name '" + name
                    + "' is a reserved system database and cannot be created.");
        }
        if (!DATABASE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid database name '" + name + "': use "
                    + "1-" + MAX_IDENTIFIER_LENGTH + " letters, digits, '_' or '$'.");
        }
        return name;
    }

    /**
     * Validates a PostgreSQL role name and returns it trimmed.
     *
     * @param raw the candidate role name
     * @return the trimmed, validated name
     * @throws IllegalArgumentException when the name is empty, longer than
     *         {@value #MAX_ROLE_NAME_LENGTH} characters, or contains a
     *         character outside the allow-list
     */
    public static String requireUserName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("The user name must not be empty.");
        }
        if (!ROLE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid user name '" + name + "': use "
                    + "1-" + MAX_ROLE_NAME_LENGTH + " letters, digits, '_', '.' or '-'.");
        }
        return name;
    }

    /**
     * Validates a host token and returns it trimmed.
     * <p>
     * Accepted: {@code localhost}, the {@code %} wildcard, an IPv4/IPv6 numeric
     * literal, or a hostname of 1–{@value #MAX_HOST_LENGTH} allowed characters.
     * </p>
     *
     * @param raw the candidate host
     * @return the trimmed, validated host
     * @throws IllegalArgumentException when the host is empty or not in an
     *         accepted form
     */
    public static String requireHost(String raw) {
        String host = raw == null ? "" : raw.trim();
        if (host.isEmpty()) {
            throw new IllegalArgumentException("The host must not be empty.");
        }
        if (host.equalsIgnoreCase("localhost") || host.equals("%")
                || isNumericAddressLiteral(host)
                || (HOSTNAME.matcher(host).matches() && containsLetter(host))) {
            return host;
        }
        throw new IllegalArgumentException("Invalid host '" + host + "': use a hostname, an IP "
                + "address, 'localhost' or '%'.");
    }

    /** A hostname must contain at least one letter (rejects malformed IP-like junk). */
    private static boolean containsLetter(String host) {
        for (char c : host.toCharArray()) {
            if (Character.isLetter(c)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Double-quote-quotes a database (or role) identifier, doubling any
     * embedded double quote — the SQL-standard PostgreSQL identifier escape.
     *
     * @param identifier the identifier to quote (must not be null; callers
     *                   validate it first)
     * @return the quoted identifier, ready to embed in a SQL statement
     * @throws IllegalArgumentException when the identifier is null
     */
    public static String quoteIdentifier(String identifier) {
        if (identifier == null) {
            throw new IllegalArgumentException("The identifier must not be null.");
        }
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    /**
     * Single-quotes a SQL string value (passwords, and — because
     * {@code ... WITH PASSWORD} clauses cannot be parameterized — any other
     * literal), escaping embedded single quotes as PostgreSQL string literals
     * require.
     *
     * @param value the value to quote (must not be null; an empty value is
     *              legal and produces the empty literal {@code ''})
     * @return the quoted literal, ready to embed in a SQL statement
     * @throws IllegalArgumentException when the value is null
     */
    public static String quoteString(String value) {
        if (value == null) {
            throw new IllegalArgumentException("The value must not be null.");
        }
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append('\'');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\'') {
                sb.append('\'');
            }
            sb.append(c);
        }
        return sb.append('\'').toString();
    }

    /**
     * A numeric IP literal (IPv4 like {@code 127.0.0.1}, IPv6 like
     * {@code ::1}) — checked without any DNS resolution.
     */
    private static boolean isNumericAddressLiteral(String host) {
        if (host.indexOf(':') < 0) {
            String[] parts = host.split("\\.", -1);
            if (parts.length != 4) {
                return false;
            }
            for (String part : parts) {
                if (part.isEmpty() || part.length() > 3) {
                    return false;
                }
                for (char c : part.toCharArray()) {
                    if (c < '0' || c > '9') {
                        return false;
                    }
                }
                if (Integer.parseInt(part) > 255) {
                    return false;
                }
            }
            return true;
        }
        if (host.length() < 2 || host.length() > 45) {
            return false;
        }
        for (char c : host.toCharArray()) {
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex && c != ':') {
                return false;
            }
        }
        return true;
    }
}