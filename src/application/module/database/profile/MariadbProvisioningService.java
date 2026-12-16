package application.module.database.profile;

import application.module.database.utils.DatabaseConfigurationUtils.ProgressListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Headless provisioning of a {@link MariadbProfile}: database creation, user
 * creation and privilege grants against the profile's local MariaDB instance.
 * <p>
 * This is the authoritative execution path for the wizard's Databases and
 * Users steps (and the legacy panel's step-3 behavior, which keeps working
 * through {@link MariadbProfile}). Design rules:
 * </p>
 * <ul>
 *   <li>Every input is validated first with {@link MariadbSqlIdentifiers} —
 *       a {@link IllegalArgumentException} means a caller bug / bad UI input,
 *       NOT a server failure.</li>
 *   <li>Every operation is idempotent ({@code IF NOT EXISTS} +
 *       {@code ALTER USER}), so a failed step can be retried safely.</li>
 *   <li>Item-level failures never stop the batch: each item yields its own
 *       {@link ProvisioningResult} and the loop continues.</li>
 *   <li>Profile model state (created databases / users, step-3 flag,
 *       readiness) is persisted through {@link MariadbProfile} <b>only after</b>
 *       the server call for that item succeeded.</li>
 *   <li>Passwords never reach logs, listener output or result messages —
 *       error details are sanitized before leaving this class.</li>
 * </ul>
 * <p>
 * Connections are opened through the injectable {@link ConnectionFactory}
 * (production: {@link DriverManager}), so tests drive the exact SQL without a
 * server.
 * </p>
 */
public final class MariadbProvisioningService {

    private static final Logger LOG = LoggerFactory.getLogger(MariadbProvisioningService.class);

    /** The permission token meaning all privileges on the target (the legacy {@code ALL} keyword). */
    public static final String ALL_PERMISSIONS = "ALL";

    /** The granular privileges a grant may list (the legacy panel's allow-list, as the wizard's SSOT). */
    public static final List<String> GRANULAR_PERMISSIONS =
            List.of("SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "DROP", "ALTER", "GRANT OPTION");

    /** The grant key that addresses the global (all-database) target. */
    public static final String GLOBAL_GRANT = "*";

    /** The system schemas excluded from {@link #listDatabases}. */
    private static final Set<String> SYSTEM_SCHEMAS =
            Set.of("mysql", "information_schema", "performance_schema", "sys");

    /** The replacement shown where a secret would otherwise leak. */
    private static final String SECRET_MASK = "*****";

    /** The maximum length of a user-facing error detail (keeps the UI compact). */
    private static final int MAX_ERROR_LENGTH = 200;

    private final MariadbProfile profile;
    private final ConnectionFactory connections;
    private final java.util.function.BiConsumer<MariadbProfile, Set<String>> committed;

    /**
     * @param profile     the profile to provision (must not be null)
     * @param connections the connection factory (must not be null)
     * @throws IllegalArgumentException when a dependency is null
     */
    public MariadbProvisioningService(MariadbProfile profile, ConnectionFactory connections) {
        this(profile, connections, (saved, keys) -> { });
    }

    MariadbProvisioningService(MariadbProfile profile, ConnectionFactory connections,
            java.util.function.BiConsumer<MariadbProfile, Set<String>> committed) {
        if (profile == null) {
            throw new IllegalArgumentException("The profile must not be null.");
        }
        if (connections == null) {
            throw new IllegalArgumentException("The connection factory must not be null.");
        }
        this.profile = profile;
        this.connections = connections;
        this.committed = committed;
    }

    /**
     * The production wiring: the profile's admin credentials and
     * {@link DriverManager} for connections.
     *
     * @param profile the profile to provision (must not be null)
     */
    public static MariadbProvisioningService production(MariadbProfile profile) {
        return new MariadbProvisioningService(profile, DriverManager::getConnection);
    }

    /** Creates a service that reports fields actually committed by this editor. */
    public static MariadbProvisioningService production(MariadbProfile profile,
            java.util.function.BiConsumer<MariadbProfile, Set<String>> committed) {
        return new MariadbProvisioningService(profile, DriverManager::getConnection,
                java.util.Objects.requireNonNull(committed, "committed"));
    }

    /** The profile being provisioned (steps read its port, version and created items). */
    public MariadbProfile getProfile() {
        return profile;
    }

    /**
     * Maps a permission token to the SQL privilege list of a GRANT statement.
     * <p>
     * The token is the legacy keyword form: {@code ALL} (or
     * {@code ALL PRIVILEGES}) maps to {@code ALL PRIVILEGES}; any other
     * comma-separated list is trimmed, upper-cased and re-joined
     * ({@code select, insert} → {@code SELECT, INSERT}); a blank token maps
     * to {@code USAGE} (no privileges). This is the SSOT — the legacy
     * {@code MariadbProfile.mapPermissionsToSql} delegates to it.
     * </p>
     *
     * @param permissions the permission token (null/blank: no privileges)
     * @return the SQL privilege list for a GRANT statement
     */
    public static String permissionsToSql(String permissions) {
        if (permissions == null || permissions.trim().isEmpty()) {
            return "USAGE";
        }
        String trimmed = permissions.trim();
        if (trimmed.equalsIgnoreCase(ALL_PERMISSIONS)
                || trimmed.equalsIgnoreCase(ALL_PERMISSIONS + " PRIVILEGES")) {
            return "ALL PRIVILEGES";
        }
        return Arrays.stream(trimmed.split(","))
                .map(String::trim)
                .filter(t -> !t.isEmpty())
                .map(String::toUpperCase)
                .collect(Collectors.joining(", "));
    }

    // ------------------------------------------------------------------
    // Nested types
    // ------------------------------------------------------------------

    /** The outcome class of a provisioning item. */
    public enum Status {
        /** The item was created on the server by this call. */
        CREATED,
        /** The item already existed on the server (idempotent no-op). */
        EXISTED,
        /** The server call failed; see the result's error message. */
        FAILED
    }

    /**
     * The immutable outcome of one provisioning item (a database, a user, a
     * grant). Error messages are sanitized: they never contain passwords or
     * other secrets.
     *
     * @param name   the item the result refers to (database name,
     *               {@code user@host}, ...); shown verbatim in the GUI
     * @param status the outcome
     * @param error  a user-facing reason for a {@link Status#FAILED} outcome
     *               (null for success)
     */
    public record ProvisioningResult(String name, Status status, String error, boolean serverMayHaveChanged) {

        /** Constructs an outcome conservatively when the server state is unknown. */
        public ProvisioningResult(String name, Status status, String error) {
            this(name, status, error, status == Status.FAILED);
        }

        /** @return {@code true} for a {@link Status#FAILED} outcome */
        public boolean isFailure() {
            return status == Status.FAILED;
        }
    }

    /**
     * Opens a MariaDB connection. Production binding:
     * {@link DriverManager#getConnection(String, String, String)} — tests
     * substitute a fake that captures the SQL.
     */
    @FunctionalInterface
    public interface ConnectionFactory {

        /**
         * @param url      the JDBC URL to connect to
         * @param user     the user name
         * @param password the password (empty string: none)
         * @return the open connection (the caller closes it)
         * @throws SQLException when the connection cannot be established
         */
        Connection open(String url, String user, String password) throws SQLException;
    }

    // ------------------------------------------------------------------
    // Admin access
    // ------------------------------------------------------------------

    /**
     * Stores the admin credentials the provisioning operations use (the
     * wizard's "Admin access" section) and returns them validated.
     *
     * @param username the admin user name (e.g. {@code root})
     * @param password the admin password (null is rejected; empty is legal
     *                 for a fresh instance)
     * @throws IllegalArgumentException when a value fails
     *         {@link MariadbSqlIdentifiers} validation
     */
    public void setAdminCredentials(String username, String password) {
        String user = MariadbSqlIdentifiers.requireUserName(username);
        if (password == null) {
            throw new IllegalArgumentException("The admin password must not be null.");
        }
        profile.setAdminUsername(user);
        profile.setAdminPassword(password);
    }

    /**
     * Changes the saved administrator account on the running instance.
     * A failure after a server statement is attempted requires manual verification:
     * MariaDB account DDL and the profile metadata write are not transactional.
     */
    public ProvisioningResult changeAdminCredentials(String newUsername, String newPassword) {
        String oldUser = MariadbSqlIdentifiers.requireUserName(profile.getAdminUsername());
        String newUser = MariadbSqlIdentifiers.requireUserName(newUsername);
        if (newPassword == null) {
            throw new IllegalArgumentException("The new admin password must not be null.");
        }
        String oldPassword = profile.getAdminPassword();
        if (oldPassword == null) {
            throw new IllegalStateException("The saved admin password is unavailable.");
        }
        try {
            profile.verifyMetadataBaseline(Set.of("adminUsername", "adminPassword"));
            if (profile.inspectInstance() != MariadbProfile.InstanceStatus.RUNNING) {
                return new ProvisioningResult(newUser, Status.FAILED,
                        "Start the profile's MariaDB server and verify the saved admin access first.", false);
            }
        } catch (IOException e) {
            LOG.warn("Cannot verify admin change prerequisites for profile '{}': {}",
                    profile.getProfileName(), e.getClass().getSimpleName());
            return new ProvisioningResult(newUser, Status.FAILED,
                    "Cannot verify the profile or its saved credentials. Reopen the profile and check access.", false);
        }

        boolean attempted = false;
        try (Connection conn = openAdmin()) {
            setSafeSqlMode(conn);
            try (Statement stmt = conn.createStatement()) {
                String host = MariadbSqlIdentifiers.quoteString("localhost");
                String oldAccount = MariadbSqlIdentifiers.quoteString(oldUser) + "@" + host;
                String newAccount = MariadbSqlIdentifiers.quoteString(newUser) + "@" + host;
                if (!oldUser.equals(newUser)) {
                    attempted = true;
                    stmt.execute("RENAME USER " + oldAccount + " TO " + newAccount);
                }
                attempted = true;
                stmt.execute("ALTER USER " + newAccount + " IDENTIFIED BY "
                        + MariadbSqlIdentifiers.quoteString(newPassword));
            }
        } catch (SQLException e) {
            LOG.warn("Admin credential change failed for profile '{}' (server change attempted: {}).",
                    profile.getProfileName(), attempted);
            String message = attempted
                    ? "The server may have changed the admin account. Verify the username and password before retrying."
                    : "Could not connect or configure a safe SQL session. The admin account was not changed.";
            return new ProvisioningResult(newUser, Status.FAILED, message, attempted);
        }
        try {
            profile.saveToProfileJson(Map.of("adminUsername", newUser, "adminPassword", newPassword));
        } catch (IOException e) {
            LOG.warn("Admin credentials changed on the server but could not be saved for profile '{}'.",
                    profile.getProfileName());
            return new ProvisioningResult(newUser, Status.FAILED,
                    "The server credentials changed, but the profile could not be saved. "
                    + "Reopen the profile and test access using the new credentials.", true);
        }
        profile.setAdminUsername(newUser);
        profile.setAdminPassword(newPassword);
        return new ProvisioningResult(newUser, Status.EXISTED, null, false);
    }

    /**
     * Tests the profile's admin access: ensures the instance is running, then
     * opens a connection with the stored admin credentials. A successful test
     * persists those credentials in the profile metadata (the verified pair).
     *
     * @param listener progress callback (may be null)
     * @return {@code FAILED} with a sanitized reason when the instance is not
     *         running or the credentials are rejected; never throws for those
     *         conditions
     */
    public ProvisioningResult testAdminAccess(ProgressListener listener) {
        String user = profile.getAdminUsername();
        String password = profile.getAdminPassword();
        if (password == null) {
            password = "";
        }
        progress(listener, "Testing admin access as '" + user + "' ...", 20);
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                if (!conn.isValid(5)) throw new SQLException("The admin connection is not valid.");
            }
            persistProfile(Map.of("adminUsername", user, "adminPassword", password));
            progress(listener, "Admin access verified.", 100);
            return new ProvisioningResult(user, Status.EXISTED, null);
        } catch (Exception ex) {
            String detail = userFacing(ex, password);
            LOG.warn("Admin access test failed for profile '{}' (user '{}'): {}",
                    profile.getProfileName(), user, detail);
            return new ProvisioningResult(user, Status.FAILED, detail);
        }
    }

    /**
     * Attach-session server-state gate (follow-up plan §2.3): verifies the
     * local MariaDB instance is {@link MariadbProfile.InstanceStatus#RUNNING}
     * <b>without starting it</b>. In an attach session the wizard must never
     * auto-install or auto-start the server — a stopped, port-conflicted or
     * unverifiable instance is an explicit error so the user starts the server
     * in the Database module instead. This is a pure read: unlike
     * {@link #testAdminAccess} it never calls {@code ensureInstanceRunning}.
     *
     * @param listener progress callback (may be null)
     * @return {@code EXISTED} when the instance is running, {@code FAILED}
     *         with a sanitized reason otherwise; {@code serverMayHaveChanged}
     *         is always {@code false} (the gate never touches the server)
     */
    public ProvisioningResult requireInstanceRunning(ProgressListener listener) {
        String name = profile.getProfileName();
        MariadbProfile.InstanceStatus status;
        try {
            status = profile.inspectInstance();
        } catch (Exception ex) {
            return new ProvisioningResult(name, Status.FAILED, userFacing(ex), false);
        }
        if (status == MariadbProfile.InstanceStatus.RUNNING) {
            if (listener != null) {
                listener.onProgress("MariaDB is running.", 100);
            }
            return new ProvisioningResult(name, Status.EXISTED, null);
        }
        String reason;
        switch (status) {
            case STOPPED:
                reason = "The MariaDB instance is not running. Start it in the Database module — "
                        + "the attach wizard never installs or starts it.";
                break;
            case PORT_IN_USE:
                reason = "Port " + profile.getPort()
                        + " is used by a different MariaDB data directory.";
                break;
            case UNVERIFIED:
            default:
                reason = "Cannot verify the MariaDB instance on port " + profile.getPort()
                        + ". Check the profile configuration and administrator credentials.";
        }
        return new ProvisioningResult(name, Status.FAILED, reason, false);
    }

    // ------------------------------------------------------------------
    // Listing
    // ------------------------------------------------------------------

    /**
     * The non-system schema names that exist on the server
     * ({@code mysql}, {@code information_schema}, {@code performance_schema}
     * and {@code sys} are excluded).
     *
     * @param listener progress callback (may be null)
     * @return the existing database names
     * @throws Exception when the instance cannot be ensured running or the
     *                   server cannot be queried
     */
    public Set<String> listDatabases(ProgressListener listener) throws Exception {
        profile.ensureInstanceRunning(listener);
        try (Connection conn = openAdmin();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SHOW DATABASES")) {
            Set<String> names = new LinkedHashSet<>();
            while (rs.next()) {
                String schema = rs.getString(1);
                if (!SYSTEM_SCHEMAS.contains(schema.toLowerCase(Locale.ROOT))) {
                    names.add(schema);
                }
            }
            return names;
        }
    }

    /**
     * The {@code user@host} pairs that exist on the server.
     *
     * @param listener progress callback (may be null)
     * @return the existing user accounts, formatted {@code user@host}
     * @throws Exception when the instance cannot be ensured running or the
     *                   server cannot be queried
     */
    public Set<String> listUsers(ProgressListener listener) throws Exception {
        profile.ensureInstanceRunning(listener);
        try (Connection conn = openAdmin();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT User, Host FROM mysql.user")) {
            Set<String> accounts = new LinkedHashSet<>();
            while (rs.next()) {
                accounts.add(rs.getString(1) + "@" + rs.getString(2));
            }
            return accounts;
        }
    }

    // ------------------------------------------------------------------
    // Databases
    // ------------------------------------------------------------------

    /**
     * Creates the named database (idempotent): {@code CREATE DATABASE IF NOT
     * EXISTS}. The profile model records the database (step-3 completed,
     * readiness refreshed) only after the server call succeeded.
     *
     * @param name     the database name (validated)
     * @param listener progress callback (may be null)
     * @return {@code CREATED} when this call created it, {@code EXISTED} when
     *         it was already there, {@code FAILED} with a sanitized reason on
     *         server failure
     * @throws IllegalArgumentException when the name fails validation
     */
    public ProvisioningResult createDatabase(String name, ProgressListener listener) {
        String db = MariadbSqlIdentifiers.requireDatabaseName(name);
        progress(listener, "Creating database '" + db + "' ...", 30);
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                if (databaseExists(conn, db)) {
                    persistCreatedDatabase(db);
                    progress(listener, "Database '" + db + "' already exists.", 100);
                    return new ProvisioningResult(db, Status.EXISTED, null);
                }
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("CREATE DATABASE IF NOT EXISTS "
                            + MariadbSqlIdentifiers.quoteIdentifier(db));
                }
                persistCreatedDatabase(db);
                progress(listener, "Database '" + db + "' created.", 100);
                return new ProvisioningResult(db, Status.CREATED, null);
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            LOG.warn("Failed to create database '{}' for profile '{}': {}",
                    db, profile.getProfileName(), userFacing(ex));
            return new ProvisioningResult(db, Status.FAILED, userFacing(ex));
        }
    }

    /**
     * Renames a database. MariaDB has no {@code RENAME DATABASE}, so the new
     * schema is created, every table is moved with one atomic
     * {@code RENAME TABLE} statement and the (then empty) old schema is
     * dropped. A schema with views, routines, triggers or events is refused
     * (they would be lost). When the old schema does not exist the new one is
     * simply created. Server-side privileges granted on the old name are not
     * carried over; users are granted in the Users step.
     *
     * @param oldName  the current (saved) database name
     * @param newName  the new database name
     * @param listener progress callback (may be null)
     * @return {@code CREATED} when renamed (or created), {@code EXISTED} when
     *         the names are equal, {@code FAILED} with a sanitized reason
     * @throws IllegalArgumentException when a name fails validation
     */
    public ProvisioningResult renameDatabase(String oldName, String newName, ProgressListener listener) {
        String from = MariadbSqlIdentifiers.requireDatabaseName(oldName);
        String to = MariadbSqlIdentifiers.requireDatabaseName(newName);
        if (from.equals(to)) {
            return new ProvisioningResult(to, Status.EXISTED, null);
        }
        progress(listener, "Renaming database '" + from + "' to '" + to + "' ...", 30);
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                if (!databaseExists(conn, from)) {
                    return createDatabase(to, listener);
                }
                if (databaseExists(conn, to)) {
                    return new ProvisioningResult(to, Status.FAILED, "Database '" + to + "' already exists.");
                }
                if (hasUnmovableObjects(conn, from)) {
                    return new ProvisioningResult(to, Status.FAILED, "Database '" + from
                            + "' contains views, routines, triggers or events and cannot be renamed.");
                }
                List<String> tables = listTables(conn, from);
                String quotedFrom = MariadbSqlIdentifiers.quoteIdentifier(from);
                String quotedTo = MariadbSqlIdentifiers.quoteIdentifier(to);
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("CREATE DATABASE " + quotedTo);
                    try {
                        if (!tables.isEmpty()) {
                            stmt.execute("RENAME TABLE " + tables.stream()
                                    .map(t -> quotedFrom + "." + MariadbSqlIdentifiers.quoteIdentifier(t)
                                            + " TO " + quotedTo + "." + MariadbSqlIdentifiers.quoteIdentifier(t))
                                    .collect(Collectors.joining(", ")));
                        }
                    } catch (SQLException ex) {
                        stmt.execute("DROP DATABASE IF EXISTS " + quotedTo);
                        throw ex;
                    }
                    stmt.execute("DROP DATABASE " + quotedFrom);
                }
                persistRenamedDatabase(from, to);
                progress(listener, "Database '" + from + "' renamed to '" + to + "'.", 100);
                return new ProvisioningResult(to, Status.CREATED, null);
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            LOG.warn("Failed to rename database '{}' to '{}' for profile '{}': {}",
                    from, to, profile.getProfileName(), userFacing(ex));
            return new ProvisioningResult(to, Status.FAILED, userFacing(ex));
        }
    }

    private static boolean hasUnmovableObjects(Connection conn, String schema) throws SQLException {
        String sql = "SELECT (SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA = ?)"
                + " + (SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA = ?)"
                + " + (SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA = ?)"
                + " + (SELECT COUNT(*) FROM information_schema.EVENTS WHERE EVENT_SCHEMA = ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 1; i <= 4; i++) {
                ps.setString(i, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getLong(1) > 0;
            }
        }
    }

    private static List<String> listTables(Connection conn, String schema) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE'")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    tables.add(rs.getString(1));
                }
            }
        }
        return tables;
    }

    /** Records the rename in the profile (keeps the database id, so user grants stay linked). */
    private void persistRenamedDatabase(String from, String to) {
        MariadbProfile.DatabaseInfo existing = profile.getCreatedDatabases().stream()
                .filter(db -> from.equalsIgnoreCase(db.name))
                .findFirst().orElse(null);
        if (existing == null) {
            profile.addCreatedDatabase(to, "", "");
            persistProfile(Map.of("createdDatabases", profile.getCreatedDatabases()));
        } else {
            try {
                profile.updateDatabase(existing.id, from, to, existing.user, existing.permissions);
                committed.accept(profile, Set.of("createdDatabases"));
            } catch (IOException e) {
                throw new IllegalStateException("Could not save the profile metadata.", e);
            }
        }
    }

    /**
     * Creates every named database, continuing after individual failures so
     * the GUI can report partial success.
     *
     * @param names    the database names (all validated; an invalid name
     *                 throws before anything is created)
     * @param listener progress callback (may be null)
     * @return one result per name, in input order (never null / empty)
     * @throws IllegalArgumentException when any name fails validation
     */
    public List<ProvisioningResult> createDatabases(List<String> names, ProgressListener listener) {
        List<ProvisioningResult> results = new ArrayList<>();
        if (names == null) {
            throw new IllegalArgumentException("The database list must not be null.");
        }
        for (String name : names) {
            results.add(createDatabase(name, listener));
        }
        return List.copyOf(results);
    }

    // ------------------------------------------------------------------
    // Users and grants
    // ------------------------------------------------------------------

    /**
     * Creates (idempotently) the {@code user@host} account with the given
     * password: {@code CREATE USER IF NOT EXISTS ... IDENTIFIED BY} +
     * {@code ALTER USER ... IDENTIFIED BY} — the same semantics as the legacy
     * {@code setupDatabase}. The password is SQL-quoted with
     * {@link MariadbSqlIdentifiers#quoteString} (it cannot be a JDBC
     * parameter).
     *
     * @param username user name (validated)
     * @param host     host part (validated)
     * @param password the account password (null is rejected; empty is legal)
     * @param listener progress callback (may be null)
     * @return the outcome for {@code user@host}
     * @throws IllegalArgumentException when a value fails validation
     */
    public ProvisioningResult createUser(String username, String host, String password,
            ProgressListener listener) {
        String user = MariadbSqlIdentifiers.requireUserName(username);
        String h = MariadbSqlIdentifiers.requireHost(host);
        if (password == null) {
            throw new IllegalArgumentException("The user password must not be null.");
        }
        String account = user + "@" + h;
        String quotedUser = MariadbSqlIdentifiers.quoteString(user);
        String quotedHost = MariadbSqlIdentifiers.quoteString(h);
        String quotedPassword = MariadbSqlIdentifiers.quoteString(password);
        progress(listener, "Creating user '" + account + "' ...", 30);
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                boolean existed = userExists(conn, user, h);
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("CREATE USER IF NOT EXISTS " + quotedUser + "@" + quotedHost
                            + " IDENTIFIED BY " + quotedPassword);
                    stmt.execute("ALTER USER " + quotedUser + "@" + quotedHost
                            + " IDENTIFIED BY " + quotedPassword);
                }
                progress(listener, "User '" + account + "' " + (existed ? "already exists." : "created."), 100);
                return new ProvisioningResult(account, existed ? Status.EXISTED : Status.CREATED, null);
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            String detail = userFacing(ex, password);
            LOG.warn("Failed to create user '{}' for profile '{}': {}",
                    account, profile.getProfileName(), detail);
            return new ProvisioningResult(account, Status.FAILED, detail);
        }
    }

    /**
     * Grants the given privileges to {@code user@host} on one database, or
     * globally.
     * <p>
     * The privilege list must be in SQL form (e.g. {@code SELECT, INSERT},
     * {@code ALL PRIVILEGES}); {@link #permissionsToSql} converts the GUI's
     * token form. The database is {@link #GLOBAL_GRANT} ({@code *}) for the
     * global {@code *.*} target, otherwise a validated database name.
     * </p>
     *
     * @param user           user name (validated)
     * @param host           host part (validated)
     * @param database       the database name, or {@code *} for the global grant
     * @param sqlPermissions the SQL privilege list (validated against
     *                       {@link #GRANULAR_PERMISSIONS} / {@code ALL PRIVILEGES})
     * @param listener       progress callback (may be null)
     * @return the outcome for the grant
     * @throws IllegalArgumentException when a value fails validation
     */
    public ProvisioningResult grant(String user, String host, String database,
            String sqlPermissions, ProgressListener listener) {
        String u = MariadbSqlIdentifiers.requireUserName(user);
        String h = MariadbSqlIdentifiers.requireHost(host);
        if (sqlPermissions == null || sqlPermissions.trim().isEmpty()) {
            throw new IllegalArgumentException("The permission list must not be empty.");
        }
        String privileges = sqlPermissions.trim();
        if (!privileges.equalsIgnoreCase(ALL_PERMISSIONS + " PRIVILEGES")) {
            for (String token : privileges.split(",")) {
                String t = token.trim().toUpperCase(Locale.ROOT);
                if (!GRANULAR_PERMISSIONS.contains(t)) {
                    throw new IllegalArgumentException("Unknown privilege '" + token.trim() + "'.");
                }
            }
        }
        String target;
        if (GLOBAL_GRANT.equals(database)) {
            target = "*.*";
        } else {
            target = MariadbSqlIdentifiers.quoteIdentifier(
                    MariadbSqlIdentifiers.requireDatabaseName(database)) + ".*";
        }
        String account = u + "@" + h;
        progress(listener, "Granting " + privileges + " on " + target + " to '" + account + "' ...", 50);
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin(); Statement stmt = conn.createStatement()) {
                stmt.execute("GRANT " + privileges + " ON " + target + " TO "
                        + MariadbSqlIdentifiers.quoteString(u) + "@"
                        + MariadbSqlIdentifiers.quoteString(h));
            }
            progress(listener, "Grant applied.", 100);
            return new ProvisioningResult(account + " on " + grantTargetLabel(database),
                    Status.CREATED, null);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            String detail = userFacing(ex, profile.getAdminPassword());
            LOG.warn("Failed to grant {} on {} to '{}' for profile '{}': {}",
                    privileges, target, account, profile.getProfileName(), detail);
            return new ProvisioningResult(account + " on " + grantTargetLabel(database),
                    Status.FAILED, detail);
        }
    }

    /** The GUI label of a grant target ({@code *} renders as {@code global}). */
    private static String grantTargetLabel(String database) {
        return GLOBAL_GRANT.equals(database) ? "global" : database;
    }

    /**
     * Creates a user with all of its requested grants, then persists the user
     * (with its successful grants) in the profile model — one model write per
     * user, after the server calls succeeded.
     * <p>
     * Partial failure: the user and the successful grants are kept (persisted),
     * and the returned result is {@code FAILED} naming the failed grants, so
     * the GUI can retry just the user (the re-run is idempotent).
     * </p>
     *
     * @param username user name (validated)
     * @param host     host part (validated)
     * @param password the account password (null is rejected; empty is legal)
     * @param grants   databaseName → permission token (the GUI's token form,
     *                 e.g. {@code ALL}; the {@code *} key is the global grant);
     *                 blank tokens are skipped
     * @param listener progress callback (may be null)
     * @return the outcome for {@code user@host} (never throws for server
     *         failures)
     * @throws IllegalArgumentException when a value fails validation
     */
    public ProvisioningResult provisionUser(String username, String host, String password,
            Map<String, String> grants, ProgressListener listener) {
        return provisionUser(username, host, password, true, grants, listener);
    }

    /**
     * The full provisioning of one user, with explicit control over the
     * password update (D8: when the user already exists and the GUI left the
     * password field blank, the stored password must be kept — only the
     * grants are applied).
     *
     * @param username     user name (validated)
     * @param host         host part (validated)
     * @param password     the account password (null is rejected; empty is
     *                     legal for a fresh account)
     * @param touchPassword {@code true}: always create/alter the password
     *                      (new or existing user); {@code false}: keep the
     *                      stored password when the user already exists
     * @param grants       databaseName → permission token (the GUI's token
     *                     form; the {@code *} key is the global grant)
     * @param listener     progress callback (may be null)
     * @return the outcome for {@code user@host}
     * @throws IllegalArgumentException when a value fails validation
     */
    public ProvisioningResult provisionUser(String username, String host, String password,
            boolean touchPassword, Map<String, String> grants, ProgressListener listener) {
        String user = MariadbSqlIdentifiers.requireUserName(username);
        String h = MariadbSqlIdentifiers.requireHost(host);
        if (password == null) {
            throw new IllegalArgumentException("The user password must not be null.");
        }
        if (grants == null) {
            throw new IllegalArgumentException("The grant map must not be null.");
        }
        if (!touchPassword) {
            return synchronizeUser(user, h, password, grants, listener);
        }
        ProvisioningResult created;
        created = createUser(username, host, password, listener);
        if (created.isFailure()) {
            return created;
        }
        List<String> failures = new ArrayList<>();
        List<MariadbProfile.UserGrant> successful = new ArrayList<>();
        for (Map.Entry<String, String> entry : grants.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            String token = entry.getValue() == null ? "" : entry.getValue().trim();
            if (key.isEmpty() || token.isEmpty()) {
                continue;
            }
            String target = GLOBAL_GRANT.equals(key) ? GLOBAL_GRANT : key;
            ProvisioningResult granted = grant(user, h, target, permissionsToSql(token), listener);
            if (granted.isFailure()) {
                failures.add(target + ": " + granted.error());
            } else {
                successful.add(new MariadbProfile.UserGrant(
                        GLOBAL_GRANT.equals(key) ? "global" : key, token));
            }
        }
        persistCreatedUser(user, h, password, successful);
        if (failures.isEmpty()) {
            return created;
        }
        String detail = "Some grants failed — " + String.join("; ", failures);
        LOG.warn("Partial provisioning for user '{}' in profile '{}': {}",
                user + "@" + h, profile.getProfileName(), detail);
        return new ProvisioningResult(user + "@" + h, Status.FAILED, detail);
    }

    private String profileGrantTarget(MariadbProfile.UserGrant grant) {
        if ("global".equalsIgnoreCase(grant.databaseId)) {
            return GLOBAL_GRANT;
        }
        return profile.getCreatedDatabases().stream()
                .filter(database -> grant.databaseId.equals(database.id))
                .map(database -> database.name)
                .findFirst().orElse(grant.databaseId);
    }

    private record DirectGrant(Set<String> privileges, boolean grantOption, boolean all) {
    }

    private record RequestedGrant(Set<String> privileges, boolean grantOption, boolean all) {
        boolean matches(DirectGrant actual) {
            return grantOption == actual.grantOption()
                    && (all ? actual.all() : privileges.equals(actual.privileges()));
        }
    }

    private static RequestedGrant requestedGrant(String token, boolean validate) {
        String sql = permissionsToSql(token);
        if ("USAGE".equals(sql)) {
            return new RequestedGrant(Set.of(), false, false);
        }
        if ("ALL PRIVILEGES".equals(sql)) {
            return new RequestedGrant(Set.of(), false, true);
        }
        Set<String> privileges = new LinkedHashSet<>();
        boolean grantOption = false;
        for (String part : sql.split(",")) {
            String privilege = part.trim();
            if (!privilege.matches("[A-Z_ ]+")
                    || (validate && !GRANULAR_PERMISSIONS.contains(privilege))) {
                throw new IllegalArgumentException("Unsupported privilege: " + privilege);
            }
            if ("GRANT OPTION".equals(privilege)) {
                grantOption = true;
            } else {
                privileges.add(privilege);
            }
        }
        return new RequestedGrant(Set.copyOf(privileges), grantOption, false);
    }

    private static String grantScope(String target) {
        if (GLOBAL_GRANT.equals(target)) {
            return "*.*";
        }
        String database = MariadbSqlIdentifiers.requireDatabaseName(target);
        return MariadbSqlIdentifiers.quoteIdentifier(database.replace("_", "\\_")) + ".*";
    }

    private static String grantAccount(String user, String host) {
        return MariadbSqlIdentifiers.quoteString(user) + "@" + MariadbSqlIdentifiers.quoteString(host);
    }

    private static DirectGrant readDirectGrant(Connection conn, String user, String host, String target,
            boolean caseInsensitive)
            throws SQLException {
        String query = GLOBAL_GRANT.equals(target)
                ? "SELECT PRIVILEGE_TYPE, IS_GRANTABLE FROM information_schema.USER_PRIVILEGES "
                        + "WHERE BINARY GRANTEE = BINARY ?"
                : "SELECT PRIVILEGE_TYPE, IS_GRANTABLE FROM information_schema.SCHEMA_PRIVILEGES "
                        + "WHERE BINARY GRANTEE = BINARY ? AND "
                        + (caseInsensitive ? "BINARY LOWER(TABLE_SCHEMA) = BINARY LOWER(?)"
                                : "BINARY TABLE_SCHEMA = BINARY ?");
        Set<String> privileges = new LinkedHashSet<>();
        boolean grantOption = false;
        try (PreparedStatement ps = conn.prepareStatement(query)) {
            ps.setString(1, grantAccount(user, host));
            if (!GLOBAL_GRANT.equals(target)) {
                ps.setString(2, target.replace("_", "\\_"));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String privilege = rs.getString(1).toUpperCase(Locale.ROOT);
                    if (!"USAGE".equals(privilege)) privileges.add(privilege);
                    grantOption |= "YES".equalsIgnoreCase(rs.getString(2));
                }
            }
        }
        boolean all = false;
        try (Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SHOW GRANTS FOR " + grantAccount(user, host))) {
            String prefix = "GRANT ALL PRIVILEGES ON " + grantScope(target) + " TO ";
            while (rs.next()) {
                if (rs.getString(1).regionMatches(caseInsensitive, 0, prefix, 0, prefix.length())) all = true;
            }
        }
        return new DirectGrant(Set.copyOf(privileges), grantOption, all);
    }

    private static void setSafeSqlMode(Connection conn) throws SQLException {
        String mode = readSqlMode(conn);
        Set<String> modes = new LinkedHashSet<>(Arrays.asList((mode == null ? "" : mode).split(",")));
        modes.removeIf(value -> value.isBlank() || "NO_BACKSLASH_ESCAPES".equalsIgnoreCase(value));
        modes.add("NO_AUTO_CREATE_USER");
        try (PreparedStatement ps = conn.prepareStatement("SET SESSION sql_mode = ?")) {
            ps.setString(1, String.join(",", modes));
            ps.execute();
        }
        Set<String> actual = Arrays.stream(readSqlMode(conn).split(","))
                .map(value -> value.trim().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        if (!actual.contains("NO_AUTO_CREATE_USER") || actual.contains("NO_BACKSLASH_ESCAPES")) {
            throw new SQLException("The server did not enable the required safe session SQL mode.");
        }
    }

    private static String readSqlMode(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery("SELECT @@SESSION.sql_mode")) {
            if (!rs.next()) throw new SQLException("Cannot read the session SQL mode.");
            String mode = rs.getString(1);
            return mode == null ? "" : mode;
        }
    }

    private static void applyDirectGrant(Connection conn, String user, String host, String target,
            DirectGrant actual, RequestedGrant desired) throws SQLException {
        String scope = grantScope(target);
        String account = grantAccount(user, host);
        Set<String> removed = new LinkedHashSet<>(actual.privileges());
        if (desired.all()) removed.clear();
        else removed.removeAll(desired.privileges());
        for (String privilege : removed) {
            if (!privilege.matches("[A-Z_ ]+")) {
                throw new SQLException("Unsupported server privilege in " + target + ": " + privilege);
            }
        }
        try (Statement stmt = conn.createStatement()) {
            if (actual.grantOption() && !desired.grantOption()) {
                stmt.execute("REVOKE GRANT OPTION ON " + scope + " FROM " + account);
            }
            if (!removed.isEmpty()) {
                stmt.execute("REVOKE " + String.join(", ", removed) + " ON " + scope + " FROM " + account);
            }
            if (desired.all() && !actual.all()) {
                stmt.execute("GRANT ALL PRIVILEGES ON " + scope + " TO " + account);
            } else if (!desired.all()) {
                Set<String> added = new LinkedHashSet<>(desired.privileges());
                added.removeAll(actual.privileges());
                if (!added.isEmpty()) {
                    stmt.execute("GRANT " + String.join(", ", added) + " ON " + scope + " TO " + account);
                }
            }
            if (!actual.grantOption() && desired.grantOption()) {
                stmt.execute("GRANT GRANT OPTION ON " + scope + " TO " + account);
            }
        }
    }

    private ProvisioningResult synchronizeUser(String user, String host, String password,
            Map<String, String> grants, ProgressListener listener) {
        String account = user + "@" + host;
        Map<String, String> desiredTokens = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : grants.entrySet()) {
            String target = GLOBAL_GRANT.equals(entry.getKey()) ? GLOBAL_GRANT
                    : MariadbSqlIdentifiers.requireDatabaseName(entry.getKey());
            requestedGrant(entry.getValue(), true);
            desiredTokens.put(target, entry.getValue());
        }
        MariadbProfile.UserInfo saved = profile.getCreatedUsers().stream()
                .filter(info -> user.equals(info.username) && host.equalsIgnoreCase(info.host))
                .findFirst().orElse(null);
        Map<String, MariadbProfile.UserGrant> baseline = new LinkedHashMap<>();
        if (saved != null) {
            for (MariadbProfile.UserGrant grant : saved.grants) {
                baseline.put(profileGrantTarget(grant), grant);
            }
        }
        boolean changed = false;
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                setSafeSqlMode(conn);
                boolean caseInsensitive = databaseNamesCaseInsensitive(conn);
                if (caseInsensitive) {
                    desiredTokens = normalizeGrantTargets(desiredTokens);
                    baseline = normalizeGrantTargets(baseline);
                }
                Set<String> targets = new LinkedHashSet<>(baseline.keySet());
                targets.addAll(desiredTokens.keySet());
                targets.add(GLOBAL_GRANT);
                String actualHost = findAccountHost(conn, user, host);
                boolean exists = actualHost != null;
                if (exists && saved == null) {
                    return new ProvisioningResult(account, Status.FAILED,
                            "The account already exists but is not recorded in this profile. No changes were made.",
                            false);
                }
                if (!exists && saved != null) {
                    return new ProvisioningResult(account, Status.FAILED,
                            "The account recorded in the profile no longer exists on the server. No changes were made.",
                            false);
                }
                if (!exists) {
                    changed = true;
                    try (Statement stmt = conn.createStatement()) {
                        stmt.execute("CREATE USER " + grantAccount(user, host)
                                + " IDENTIFIED BY " + MariadbSqlIdentifiers.quoteString(password));
                    }
                    persistCreatedUser(user, host, password, List.of());
                    actualHost = host;
                }
                String savedPassword = saved == null || saved.password == null ? password : saved.password;
                Map<String, DirectGrant> current = new LinkedHashMap<>();
                for (String target : targets) {
                    grantScope(target);
                    DirectGrant actual = readDirectGrant(conn, user, actualHost, target, caseInsensitive);
                    MariadbProfile.UserGrant previous = baseline.get(target);
                    if (!requestedGrant(previous == null ? null : previous.permissions, false).matches(actual)) {
                        return new ProvisioningResult(account, Status.FAILED,
                                "Direct privileges on " + target + " differ from the profile. "
                                        + "Inspect the server before making changes.", changed);
                    }
                    current.put(target, actual);
                }
                for (String target : targets) {
                    RequestedGrant requested = requestedGrant(desiredTokens.get(target), true);
                    DirectGrant before = readDirectGrant(conn, user, actualHost, target, caseInsensitive);
                    if (!before.equals(current.get(target))) {
                        return new ProvisioningResult(account, Status.FAILED,
                                "Direct privileges on " + target + " changed during the operation. "
                                        + "Inspect the server before retrying.", changed);
                    }
                    if (!requested.matches(before)) {
                        changed = true;
                        progress(listener, "Updating direct privileges on " + target + " ...", 50);
                        applyDirectGrant(conn, user, actualHost, target, before, requested);
                        DirectGrant after = readDirectGrant(conn, user, actualHost, target, caseInsensitive);
                        if (!requested.matches(after)) {
                            return new ProvisioningResult(account, Status.FAILED,
                                    "Could not verify direct privileges on " + target
                                            + ". The server may have been partially changed.", true);
                        }
                    }
                    MariadbProfile.UserGrant old = baseline.get(target);
                    String token = desiredTokens.get(target);
                    if ((old == null && token != null) || (old != null && !java.util.Objects.equals(old.permissions, token))) {
                        if (token == null) baseline.remove(target);
                        else baseline.put(target, new MariadbProfile.UserGrant(old == null
                                ? (GLOBAL_GRANT.equals(target) ? "global" : target) : old.databaseId, token));
                        persistCreatedUser(user, host, savedPassword, new ArrayList<>(baseline.values()));
                    }
                }

                return new ProvisioningResult(account, exists ? Status.EXISTED : Status.CREATED, null);
            }
        } catch (Exception ex) {
            String detail = userFacing(ex, password, profile.getAdminPassword());
            LOG.warn("Failed to synchronize direct grants for '{}' in profile '{}': {}",
                    account, profile.getProfileName(), detail);
            return new ProvisioningResult(account, Status.FAILED,
                    (changed ? "The server may have been partially changed. " : "") + detail, changed);
        }
    }

    /** A comparison of profile-recorded direct grants with the server, not effective access. */
    public record DirectGrantInspection(List<String> differences, List<String> additionalScopes,
            Map<String, String> serverGrants, List<String> unsupportedScopes) {
        public DirectGrantInspection {
            differences = List.copyOf(differences);
            additionalScopes = List.copyOf(additionalScopes);
            serverGrants = Map.copyOf(serverGrants);
            unsupportedScopes = List.copyOf(unsupportedScopes);
        }

        public DirectGrantInspection(List<String> differences, List<String> additionalScopes) {
            this(differences, additionalScopes, Map.of(), List.of());
        }
    }

    /**
     * Inspects direct global and database grants without modifying the server.
     * Roles, table grants and grants belonging to other host patterns can affect access.
     */
    public DirectGrantInspection inspectDirectGrants(String username, String host, Map<String, String> recorded,
            List<String> databases, ProgressListener listener) throws SQLException {
        String user = MariadbSqlIdentifiers.requireUserName(username);
        String requestedHost = MariadbSqlIdentifiers.requireHost(host);
        if (recorded == null || databases == null) {
            throw new IllegalArgumentException("The recorded grants and databases must not be null.");
        }
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                boolean insensitive = databaseNamesCaseInsensitive(conn);
                String actualHost = findAccountHost(conn, user, requestedHost);
                if (actualHost == null) throw new SQLException("The account no longer exists on the server.");
                Map<String, String> expected = insensitive ? normalizeGrantTargets(recorded) : new LinkedHashMap<>(recorded);
                Set<String> targets = new LinkedHashSet<>(expected.keySet());
                for (String database : databases) {
                    String target = MariadbSqlIdentifiers.requireDatabaseName(database);
                    targets.add(insensitive ? target.toLowerCase(Locale.ROOT) : target);
                }
                targets.add(GLOBAL_GRANT);
                List<String> differences = new ArrayList<>();
                Map<String, String> serverGrants = new LinkedHashMap<>();
                List<String> unsupported = new ArrayList<>();
                Set<String> knownScopes = new LinkedHashSet<>();
                for (String target : targets) {
                    if (!GLOBAL_GRANT.equals(target)) {
                        grantScope(target);
                        knownScopes.add(target.replace("_", "\\_"));
                    }
                    DirectGrant actual = readDirectGrant(conn, user, actualHost, target, insensitive);
                    String serverToken = directGrantToken(actual);
                    if (serverToken == null) unsupported.add(target);
                    else if (!serverToken.isEmpty()) serverGrants.put(target, serverToken);
                    String token = expected.get(target);
                    if (!requestedGrant(token, false).matches(actual)) {
                        String description = actual.privileges().isEmpty() ? "none"
                                : String.join(", ", new java.util.TreeSet<>(actual.privileges()));
                        if (actual.grantOption()) description += " + GRANT OPTION";
                        differences.add(target + ": profile=" + (token == null ? "none" : token)
                                + "; server=" + description);
                    }
                }
                List<String> extra = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT DISTINCT TABLE_SCHEMA FROM information_schema.SCHEMA_PRIVILEGES "
                                + "WHERE BINARY GRANTEE = BINARY ?")) {
                    ps.setString(1, grantAccount(user, actualHost));
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String scope = rs.getString(1);
                            String comparable = insensitive ? scope.toLowerCase(Locale.ROOT) : scope;
                            if (!knownScopes.contains(comparable)) extra.add(scope);
                        }
                    }
                }
                return new DirectGrantInspection(differences, extra, serverGrants, unsupported);
            }
        } catch (Exception ex) {
            String detail = userFacing(ex, profile.getAdminPassword());
            LOG.warn("Cannot inspect direct grants for '{}' in profile '{}': {}",
                    user + "@" + requestedHost, profile.getProfileName(), detail);
            throw new SQLException("Cannot inspect direct grants: " + detail);
        }
    }

    private static String directGrantToken(DirectGrant grant) {
        if (grant.all()) return grant.grantOption() ? null : ALL_PERMISSIONS;
        if (!GRANULAR_PERMISSIONS.containsAll(grant.privileges())) return null;
        List<String> ordered = new ArrayList<>();
        for (String privilege : GRANULAR_PERMISSIONS) {
            if (grant.privileges().contains(privilege)
                    || ("GRANT OPTION".equals(privilege) && grant.grantOption())) ordered.add(privilege);
        }
        return String.join(", ", ordered);
    }

    /**
     * Reads managed direct grants and records their server values in the profile.
     * Unknown wildcard scopes or unrepresentable grants are never rewritten.
     */
    public DirectGrantInspection refreshProfileDirectGrants(String username, String host,
            List<String> databases, ProgressListener listener) throws SQLException {
        MariadbSqlIdentifiers.requireUserName(username);
        MariadbSqlIdentifiers.requireHost(host);
        MariadbProfile.UserInfo saved = profile.getCreatedUsers().stream()
                .filter(info -> username.equals(info.username) && host.equalsIgnoreCase(info.host))
                .findFirst().orElseThrow(() -> new SQLException("The account is not recorded in the profile."));
        Map<String, String> recorded = new LinkedHashMap<>();
        Map<String, String> ids = new LinkedHashMap<>();
        for (MariadbProfile.UserGrant grant : saved.grants) {
            String target = profileGrantTarget(grant);
            recorded.put(target, grant.permissions);
            if (ids.putIfAbsent(target.toLowerCase(Locale.ROOT), grant.databaseId) != null) {
                throw new SQLException("Duplicate recorded grant scope: " + target);
            }
        }
        List<String> scopes = new ArrayList<>(databases);
        DirectGrantInspection inspection = inspectDirectGrants(username, host, recorded, scopes, listener);
        if (!inspection.additionalScopes().isEmpty()) {
            for (String scope : inspection.additionalScopes()) {
                String literal = literalGrantScope(scope);
                if (literal == null) {
                    throw new SQLException("Cannot synchronize wildcard or unsupported grant scope: " + scope);
                }
                scopes.add(literal);
            }
            inspection = inspectDirectGrants(username, host, recorded, scopes, listener);
        }
        if (!inspection.unsupportedScopes().isEmpty() || !inspection.additionalScopes().isEmpty()) {
            throw new SQLException("Cannot synchronize unsupported privileges or grant scopes: "
                    + String.join(", ", inspection.unsupportedScopes()) + " "
                    + String.join(", ", inspection.additionalScopes()));
        }
        if (!inspection.differences().isEmpty()) {
            List<MariadbProfile.UserGrant> grants = new ArrayList<>();
            for (Map.Entry<String, String> entry : inspection.serverGrants().entrySet()) {
                String target = entry.getKey();
                String id = ids.getOrDefault(target.toLowerCase(Locale.ROOT),
                        GLOBAL_GRANT.equals(target) ? "global" : target);
                grants.add(new MariadbProfile.UserGrant(id, entry.getValue()));
            }
            try {
                profile.updateUserGrants(saved.username, saved.host, grants);
                committed.accept(profile, Set.of("createdUsers"));
            } catch (IOException ex) {
                throw new SQLException("Could not save server privileges to the profile.", ex);
            }
        }
        return inspection;
    }

    private static String literalGrantScope(String scope) {
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < scope.length(); i++) {
            char character = scope.charAt(i);
            if (character == '\\') {
                if (++i >= scope.length() || scope.charAt(i) != '_') return null;
                name.append('_');
            } else if (character == '_' || character == '%') {
                return null;
            } else {
                name.append(character);
            }
        }
        try {
            return MariadbSqlIdentifiers.requireDatabaseName(name.toString());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean databaseNamesCaseInsensitive(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SELECT @@lower_case_table_names")) {
            if (!rs.next()) throw new SQLException("Cannot read database name case sensitivity.");
            return rs.getInt(1) != 0;
        }
    }

    private static <T> Map<String, T> normalizeGrantTargets(Map<String, T> source) {
        Map<String, T> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, T> entry : source.entrySet()) {
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            if (normalized.containsKey(key)) {
                throw new IllegalArgumentException("Duplicate database grant scope: " + key);
            }
            normalized.put(key, entry.getValue());
        }
        return normalized;
    }

    private static String findAccountHost(Connection conn, String user, String host) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT Host FROM mysql.user WHERE BINARY User = BINARY ? AND Host = ?")) {
            ps.setString(1, user);
            ps.setString(2, host);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /** Visible server objects whose DEFINER is the selected account. */
    public record DefinerInspection(List<String> objects, List<String> failures) {
        public DefinerInspection {
            objects = List.copyOf(objects);
            failures = List.copyOf(failures);
        }
    }

    /**
     * Inspects only metadata visible to the administrator; an empty result does
     * not establish that no hidden objects exist.
     */
    public DefinerInspection inspectDefiners(String username, String host, ProgressListener listener) {
        String user = MariadbSqlIdentifiers.requireUserName(username);
        String accountHost = MariadbSqlIdentifiers.requireHost(host);
        List<String> objects = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                inspectDefinerKind(conn, user, accountHost, "ROUTINES",
                        "ROUTINE_SCHEMA", "ROUTINE_NAME", objects, failures);
                inspectDefinerKind(conn, user, accountHost, "VIEWS",
                        "TABLE_SCHEMA", "TABLE_NAME", objects, failures);
                inspectDefinerKind(conn, user, accountHost, "TRIGGERS",
                        "TRIGGER_SCHEMA", "TRIGGER_NAME", objects, failures);
                inspectDefinerKind(conn, user, accountHost, "EVENTS",
                        "EVENT_SCHEMA", "EVENT_NAME", objects, failures);
            }
        } catch (Exception ex) {
            LOG.warn("Cannot inspect DEFINER objects in profile '{}': {}",
                    profile.getProfileName(), userFacing(ex, profile.getAdminPassword()));
            failures.add("Could not connect to inspect DEFINER objects.");
        }
        return new DefinerInspection(objects, failures);
    }

    private void inspectDefinerKind(Connection conn, String user, String host, String kind,
            String schemaColumn, String nameColumn, List<String> objects, List<String> failures) {
        String sql = "SELECT " + schemaColumn + ", " + nameColumn + " FROM information_schema." + kind
                + " WHERE BINARY SUBSTRING_INDEX(DEFINER, '@', 1) = BINARY ?"
                + " AND LOWER(SUBSTRING_INDEX(DEFINER, '@', -1)) = LOWER(?) LIMIT 101";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setQueryTimeout(10);
            ps.setString(1, user);
            ps.setString(2, host);
            try (ResultSet rs = ps.executeQuery()) {
                int count = 0;
                while (rs.next()) {
                    if (++count > 100) {
                        failures.add(kind + " results were truncated.");
                        break;
                    }
                    objects.add(kind + ": " + rs.getString(1) + "." + rs.getString(2));
                }
            }
        } catch (SQLException ex) {
            LOG.warn("Cannot inspect {} DEFINER objects in profile '{}': {}",
                    kind, profile.getProfileName(), userFacing(ex, profile.getAdminPassword()));
            failures.add("Could not inspect " + kind + ".");
        }
    }

    /**
     * Deletes one profile-recorded account and its direct server grants. Recovery
     * mode never issues DROP USER: it only removes metadata if the account is absent.
     */
    public ProvisioningResult deleteUser(String username, String host, boolean recoveryOnly,
            ProgressListener listener) {
        String user = MariadbSqlIdentifiers.requireUserName(username);
        String requestedHost = MariadbSqlIdentifiers.requireHost(host);
        String account = user + "@" + requestedHost;
        List<MariadbProfile.UserInfo> matches = profile.getCreatedUsers().stream()
                .filter(info -> user.equals(info.username) && requestedHost.equalsIgnoreCase(info.host))
                .toList();
        MariadbProfile.UserInfo saved = matches.size() == 1 ? matches.get(0) : null;
        if (saved == null || saved.id == null || saved.id.isBlank()
                || profile.getCreatedUsers().stream().filter(info -> saved.id.equals(info.id)).count() != 1) {
            return new ProvisioningResult(account, Status.FAILED,
                    "The account is not uniquely recorded in the profile. Inspect it manually.", false);
        }
        if (user.equalsIgnoreCase(profile.getAdminUsername())) {
            return new ProvisioningResult(account, Status.FAILED,
                    "The configured administrator account cannot be deleted here.", false);
        }
        boolean dropAttempted = false;
        boolean metadataRemovalAttempted = false;
        boolean metadataRemoved = false;
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                setSafeSqlMode(conn);
                String actualHost = findAccountHost(conn, user, requestedHost);
                if (actualHost != null) {
                    if (recoveryOnly) {
                        return new ProvisioningResult(account, Status.FAILED,
                                "The account still exists. Inspect it manually before attempting another deletion.",
                                false);
                    }
                    try (Statement stmt = conn.createStatement();
                            ResultSet rs = stmt.executeQuery("SELECT CURRENT_USER()")) {
                        if (!rs.next()) {
                            throw new SQLException("Cannot identify the active administrator account.");
                        }
                        String current = rs.getString(1);
                        if (current == null) throw new SQLException("Cannot identify the active administrator account.");
                        int separator = current.lastIndexOf('@');
                        if (separator < 0) throw new SQLException("Cannot identify the active administrator account.");
                        if (user.equals(current.substring(0, separator))
                                && actualHost.equalsIgnoreCase(current.substring(separator + 1))) {
                            return new ProvisioningResult(account, Status.FAILED,
                                    "The active administrator account cannot be deleted.", false);
                        }
                    }
                    progress(listener, "Deleting account " + account + " ...", 40);
                    try (Statement stmt = conn.createStatement()) {
                        dropAttempted = true;
                        stmt.execute("DROP USER " + grantAccount(user, actualHost));
                    }
                    if (findAccountHost(conn, user, actualHost) != null) {
                        throw new SQLException("The account still exists after deletion.");
                    }
                }
                metadataRemovalAttempted = true;
                profile.removeUser(saved.id);
                committed.accept(profile, Set.of("createdUsers"));
                metadataRemoved = true;
            }
            return new ProvisioningResult(account, Status.EXISTED, null, false);
        } catch (Exception ex) {
            String detail = userFacing(ex, profile.getAdminPassword(), saved.password);
            if (metadataRemoved) {
                LOG.warn("Account '{}' was deleted, but closing its connection failed: {}", account, detail);
                return new ProvisioningResult(account, Status.EXISTED, null, false);
            }
            LOG.warn("Cannot delete account '{}' in profile '{}': {}", account, profile.getProfileName(), detail);
            boolean needsVerification = dropAttempted || metadataRemovalAttempted;
            return new ProvisioningResult(account, Status.FAILED,
                    (needsVerification ? "The server may have changed; verify before retrying. " : "") + detail,
                    needsVerification);
        }
    }

    /**
     * Runs {@code FLUSH PRIVILEGES} so the applied grants take effect for new
     * connections.
     *
     * @param listener progress callback (may be null)
     * @return {@code true} when the flush succeeded
     */
    public boolean flushPrivileges(ProgressListener listener) {
        try {
            profile.ensureInstanceRunning(listener);
            try (Connection conn = openAdmin(); Statement stmt = conn.createStatement()) {
                stmt.execute("FLUSH PRIVILEGES");
            }
            return true;
        } catch (Exception ex) {
            LOG.warn("FLUSH PRIVILEGES failed for profile '{}': {}",
                    profile.getProfileName(), userFacing(ex));
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    /** Opens a connection with the profile's admin credentials (the SSOT URL). */
    private Connection openAdmin() throws SQLException {
        String password = profile.getAdminPassword();
        return connections.open(
                "jdbc:mariadb://127.0.0.1:" + profile.getPort() + "/mysql",
                profile.getAdminUsername(),
                password == null ? "" : password);
    }

    /** Whether the schema already exists (exact, case-insensitive name match). */
    private static boolean databaseExists(Connection conn, String name) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SHOW DATABASES")) {
            while (rs.next()) {
                if (name.equalsIgnoreCase(rs.getString(1))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether the {@code user@host} account already exists. */
    private static boolean userExists(Connection conn, String user, String host) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM mysql.user WHERE User = ? AND Host = ?")) {
            ps.setString(1, user);
            ps.setString(2, host);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Records a successfully created database (model + profile.json; the record itself is the durable step-3 fact). */
    private void persistCreatedDatabase(String name) {
        profile.addCreatedDatabase(name, "", "");
        persistProfile(Map.of("createdDatabases", profile.getCreatedDatabases()));
        LOG.info("Database '{}' recorded in profile '{}'.", name, profile.getProfileName());
    }

    /** Records a successfully created user with its grants (model + profile.json; the record itself is the durable step-3 fact). */
    private void persistCreatedUser(String user, String host, String password,
            List<MariadbProfile.UserGrant> grants) {
        try {
            profile.addCreatedUser(user, password, host, grants);
            committed.accept(profile, Set.of("createdUsers"));
        } catch (IOException e) {
            LOG.error("The user was created on the server but could not be saved to profile '{}'",
                    profile.getProfileName(), e);
            throw new IllegalStateException("The user was created on the server but could not be "
                    + "saved to the profile metadata.", e);
        }
        LOG.info("User '{}'@'{}' recorded in profile '{}'.", user, host, profile.getProfileName());
    }

    /** Writes the fields changed by this operation without replacing unrelated metadata. */
    private void persistProfile(Map<String, Object> updates) {
        try {
            profile.saveToProfileJson(updates);
            committed.accept(profile, updates.keySet());
        } catch (IOException e) {
            LOG.error("Could not persist the profile metadata for '{}'", profile.getProfileName(), e);
            throw new IllegalStateException("Could not save the profile metadata.", e);
        }
    }

    /**
     * A user-facing error detail for a failed operation: the exception's own
     * message (driver messages often carry the SQL), with every secret
     * replaced and the length clamped.
     */
    private static String userFacing(Exception ex, String... secrets) {
        String message = sanitize(ex.getMessage(), secrets);
        if (message == null || message.isBlank()) {
            return "The operation failed.";
        }
        if (message.length() > MAX_ERROR_LENGTH) {
            message = message.substring(0, MAX_ERROR_LENGTH) + "…";
        }
        return message;
    }

    /** Replaces every secret occurrence (a driver error may echo the SQL). */
    private static String sanitize(String message, String... secrets) {
        if (message == null) {
            return null;
        }
        String out = message;
        for (String secret : secrets) {
            if (secret != null && !secret.isEmpty()) {
                out = out.replace(secret, SECRET_MASK);
            }
        }
        return out;
    }

    /** Null-safe progress reporting (listeners are optional). */
    private static void progress(ProgressListener listener, String message, int percent) {
        if (listener != null) {
            listener.onProgress(message, percent);
        }
    }
}