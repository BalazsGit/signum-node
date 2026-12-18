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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Headless provisioning of a {@link PostgresProfile}: database creation, role
 * creation and privilege grants against the profile's local PostgreSQL
 * instance.
 * <p>
 * This is the authoritative execution path for the wizard's Databases and
 * Users steps. Design rules mirror the MariaDB service: every input is
 * validated first with {@link PostgresSqlIdentifiers} (an
 * {@link IllegalArgumentException} is a caller bug, not a server failure);
 * every operation is idempotent (probed via {@code pg_database}/{@code
 * pg_roles}, since PostgreSQL has no {@code IF NOT EXISTS} for
 * {@code CREATE DATABASE}/{@code CREATE ROLE}); item-level failures never stop
 * the batch; profile model state is persisted <b>only after</b> a server call
 * succeeds; and passwords never reach logs, listener output or result
 * messages (error details are sanitized).
 * </p>
 * <p>
 * Connections are opened through the injectable {@link ConnectionFactory}
 * (production: {@link DriverManager}), so tests drive the exact SQL without a
 * server.
 * </p>
 * <p>
 * <b>PostgreSQL permission model:</b> database-level privileges are
 * {@code CONNECT}, {@code CREATE} and {@code TEMP}; {@code ALL} maps to
 * {@code ALL PRIVILEGES}. The {@code *} (global) grant key is mapped onto the
 * default {@code postgres} database, since PostgreSQL has no {@code *.*}
 * target.
 * </p>
 */
public final class PostgresProvisioningService {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresProvisioningService.class);

    /** The permission token meaning all privileges on the target (the {@code ALL} keyword). */
    public static final String ALL_PERMISSIONS = "ALL";

    /** The granular database-level privileges a grant may list (PostgreSQL-specific). */
    public static final List<String> GRANULAR_PERMISSIONS = List.of("CONNECT", "CREATE", "TEMPORARY");

    /** The grant key that addresses the global (all-database) target. */
    public static final String GLOBAL_GRANT = "*";

    /** The default database the {@code *} (global) grant is mapped onto. */
    private static final String DEFAULT_DATABASE = "postgres";

    /** The replacement shown where a secret would otherwise leak. */
    private static final String SECRET_MASK = "*****";

    /** The maximum length of a user-facing error detail (keeps the UI compact). */
    private static final int MAX_ERROR_LENGTH = 200;

    private final PostgresProfile profile;
    private final ConnectionFactory connections;
    private final java.util.function.BiConsumer<PostgresProfile, Set<String>> committed;
    private final boolean attachOnly;

    /**
     * @param profile     the profile to provision (must not be null)
     * @param connections the connection factory (must not be null)
     * @throws IllegalArgumentException when a dependency is null
     */
    public PostgresProvisioningService(PostgresProfile profile, ConnectionFactory connections) {
        this(profile, connections, (saved, keys) -> { });
    }

    PostgresProvisioningService(PostgresProfile profile, ConnectionFactory connections,
            java.util.function.BiConsumer<PostgresProfile, Set<String>> committed) {
        this(profile, connections, committed, false);
    }

    PostgresProvisioningService(PostgresProfile profile, ConnectionFactory connections,
            java.util.function.BiConsumer<PostgresProfile, Set<String>> committed, boolean attachOnly) {
        if (profile == null) {
            throw new IllegalArgumentException("The profile must not be null.");
        }
        if (connections == null) {
            throw new IllegalArgumentException("The connection factory must not be null.");
        }
        this.profile = profile;
        this.connections = connections;
        this.committed = committed;
        this.attachOnly = attachOnly;
    }

    /**
     * The production wiring: the profile's admin credentials and
     * {@link DriverManager} for connections.
     *
     * @param profile the profile to provision (must not be null)
     */
    public static PostgresProvisioningService production(PostgresProfile profile) {
        return new PostgresProvisioningService(profile, DriverManager::getConnection);
    }

    /** Uses only the already-running instance belonging to the attached profile. */
    public static PostgresProvisioningService forAttachedProfile(PostgresProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("The profile must not be null.");
        }
        profile.enableMetadataConflictChecks();
        return new PostgresProvisioningService(profile, DriverManager::getConnection, (saved, keys) -> { }, true);
    }

    /** The profile being provisioned (steps read its port, version and created items). */
    public PostgresProfile getProfile() {
        return profile;
    }

    /**
     * Maps a permission token to the SQL privilege list of a GRANT statement.
     * <p>
     * The token is the GUI keyword form: {@code ALL} (or {@code ALL PRIVILEGES})
     * maps to {@code ALL PRIVILEGES}; any other comma-separated list is
     * trimmed, upper-cased and re-joined ({@code connect, create} →
     * {@code CONNECT, CREATE}); a blank token maps to {@code USAGE} (no
     * privileges).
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
                .map(token -> token.toUpperCase(Locale.ROOT))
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
     * The immutable outcome of one provisioning item (a database, a role, a
     * grant). Error messages are sanitized: they never contain passwords or
     * other secrets.
     *
     * @param name   the item the result refers to; shown verbatim in the GUI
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
     * Opens a PostgreSQL connection. Production binding:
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

    /** A direct database privilege, including its grantor and grant option. */
    public record DirectGrant(long grantor, String privilege, boolean grantable) { }

    /** Server-side identity and direct grants for one profile-managed database. */
    public record DatabaseGrantState(String id, String name, long oid, long owner, long role,
            Set<DirectGrant> grants) {
        public DatabaseGrantState {
            grants = Set.copyOf(grants);
        }

        /** Owner privileges, other grantors and grant options are not editable here. */
        public boolean editable() {
            return owner != role && grants.stream().allMatch(grant -> grant.grantor() == owner
                    && !grant.grantable() && GRANULAR_PERMISSIONS.contains(grant.privilege()));
        }

        public Set<String> permissions() {
            return grants.stream().map(DirectGrant::privilege).collect(Collectors.toUnmodifiableSet());
        }
    }

    /** Live ACL baseline, bound to the profile's role and database identities. */
    public record GrantSnapshot(String username, String userId, List<DatabaseGrantState> databases) {
        public GrantSnapshot {
            databases = List.copyOf(databases);
        }
    }

    /**
     * Reads direct grants from the verified running profile instance.
     * Profile metadata is not evidence of the server's ACL.
     */
    public GrantSnapshot loadDirectGrants(String username) throws SQLException {
        PostgresSqlIdentifiers.requireUserName(username);
        profile.enableMetadataConflictChecks();
        PostgresProfile.UserInfo user = managedUser(username);
        try (Connection connection = openVerifiedAdmin()) {
            requireSuperuser(connection);
            return readGrantSnapshot(connection, user);
        } catch (SQLException ex) {
            throw new SQLException(userFacing(ex, profile.getAdminPassword()), ex.getSQLState(), ex.getErrorCode());
        }
    }

    /**
     * Applies changes only if the live ACL and identities still match the baseline.
     * Database and role catalog locks are held until commit or rollback.
     */
    public ProvisioningResult updateDirectGrants(GrantSnapshot baseline, Map<String, String> desired) {
        if (baseline == null || desired == null) {
            throw new IllegalArgumentException("The permission baseline and desired grants are required.");
        }
        PostgresProfile.UserInfo user = managedUser(baseline.username());
        if (!java.util.Objects.equals(user.id, baseline.userId())) {
            throw new IllegalArgumentException("The managed account identity changed. Reopen the wizard.");
        }
        Map<String, Set<String>> requested = new java.util.LinkedHashMap<>();
        for (DatabaseGrantState state : baseline.databases()) {
            if (requested.put(state.name(), state.permissions()) != null) {
                throw new IllegalArgumentException("Duplicate database in the permission baseline.");
            }
        }
        if (!requested.keySet().containsAll(desired.keySet())) {
            throw new IllegalArgumentException("Only profile-managed databases can be edited.");
        }
        desired.forEach((name, permissions) -> requested.put(name, parseDirectPermissions(permissions)));
        List<PostgresProfile.UserGrant> metadata = replaceManagedGrants(user, baseline, requested);
        profile.enableMetadataConflictChecks();

        boolean commitAttempted = false;
        try (Connection connection = openVerifiedAdmin()) {
            connection.setAutoCommit(false);
            try {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SET LOCAL lock_timeout = '2s'");
                    statement.execute("LOCK TABLE pg_catalog.pg_authid IN SHARE MODE NOWAIT");
                    statement.execute("LOCK TABLE pg_catalog.pg_database IN SHARE ROW EXCLUSIVE MODE NOWAIT");
                }
                requireSuperuser(connection);
                GrantSnapshot current = readGrantSnapshot(connection, user);
                if (!baseline.equals(current)) {
                    throw new SQLException("The role, database or direct privileges changed. Reload permissions.");
                }
                for (DatabaseGrantState state : current.databases()) {
                    Set<String> target = requested.get(state.name());
                    if (!state.permissions().equals(target)) {
                        if (!state.editable()) {
                            throw new SQLException("Permissions for " + state.name()
                                    + " include ownership, another grantor or a grant option and cannot be edited.");
                        }
                        changeDirectGrants(connection, baseline.username(), state, target);
                    }
                }
                GrantSnapshot after = readGrantSnapshot(connection, user);
                for (int i = 0; i < current.databases().size(); i++) {
                    DatabaseGrantState before = current.databases().get(i);
                    Set<String> target = requested.get(before.name());
                    Set<DirectGrant> expected = before.permissions().equals(target) ? before.grants()
                            : target.stream().map(permission -> new DirectGrant(before.owner(), permission, false))
                                    .collect(Collectors.toUnmodifiableSet());
                    DatabaseGrantState expectedState = new DatabaseGrantState(before.id(), before.name(),
                            before.oid(), before.owner(), before.role(), expected);
                    if (i >= after.databases().size() || !expectedState.equals(after.databases().get(i))) {
                        throw new SQLException("The server did not apply the requested direct privileges.");
                    }
                }
                if (after.databases().size() != current.databases().size()) {
                    throw new SQLException("The profile database identities changed.");
                }
                profile.verifyMetadataUnchanged();
                commitAttempted = true;
                connection.commit();
            } catch (SQLException | IOException | RuntimeException ex) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    ex.addSuppressed(rollbackError);
                }
                throw ex;
            }
        } catch (SQLException | IOException | RuntimeException ex) {
            LOG.warn("Could not update direct PostgreSQL grants for '{}' in profile '{}': {}",
                    baseline.username(), profile.getProfileName(), userFacing(ex, profile.getAdminPassword()));
            String prefix = commitAttempted
                    ? "The server may have changed; check the server and reopen the wizard. "
                    : "No permission changes were committed. ";
            return new ProvisioningResult(baseline.username(), Status.FAILED,
                    prefix + userFacing(ex, profile.getAdminPassword()), commitAttempted);
        }

        try {
            persistCreatedUser(user.username, user.host, user.password, metadata);
            return new ProvisioningResult(baseline.username(), Status.EXISTED, null, false);
        } catch (IOException | RuntimeException ex) {
            LOG.warn("Could not save PostgreSQL grant metadata for '{}' in profile '{}': {}",
                    baseline.username(), profile.getProfileName(), userFacing(ex, profile.getAdminPassword()));
            return new ProvisioningResult(baseline.username(), Status.FAILED,
                    "The server permissions changed, but profile metadata could not be saved. "
                            + "Check the server and profile, then reopen the wizard.", true);
        }
    }

    private PostgresProfile.UserInfo managedUser(String username) {
        List<PostgresProfile.UserInfo> matches = profile.getCreatedUsers().stream()
                .filter(user -> username.equals(user.username)).toList();
        if (matches.size() != 1 || matches.get(0).id == null || matches.get(0).id.isBlank()) {
            throw new IllegalArgumentException("The account is not uniquely managed by this profile.");
        }
        return matches.get(0);
    }

    private void requireSuperuser(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(
                        "SELECT rolsuper FROM pg_catalog.pg_roles WHERE rolname = current_user")) {
            if (!result.next() || !result.getBoolean(1)) {
                throw new SQLException("A PostgreSQL superuser is required to safely edit direct permissions.");
            }
        }
    }

    private GrantSnapshot readGrantSnapshot(Connection connection, PostgresProfile.UserInfo user)
            throws SQLException {
        List<DatabaseGrantState> states = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        Set<String> ids = new LinkedHashSet<>();
        for (PostgresProfile.DatabaseInfo database : profile.getCreatedDatabases()) {
            if (database.id == null || database.id.isBlank() || !ids.add(database.id)
                    || database.name == null || !names.add(database.name)) {
                throw new SQLException("The profile contains an invalid or duplicate database identity.");
            }
            PostgresSqlIdentifiers.requireDatabaseName(database.name);
            states.add(readDatabaseGrants(connection, user.username, database));
        }
        return new GrantSnapshot(user.username, user.id, states);
    }

    private DatabaseGrantState readDatabaseGrants(Connection connection, String username,
            PostgresProfile.DatabaseInfo database) throws SQLException {
        String sql = "SELECT d.oid::bigint, d.datdba::bigint, r.oid::bigint, "
                + "a.grantor::bigint, a.privilege_type, a.is_grantable "
                + "FROM pg_catalog.pg_database d CROSS JOIN pg_catalog.pg_roles r "
                + "LEFT JOIN LATERAL pg_catalog.aclexplode(COALESCE(d.datacl, "
                + "pg_catalog.acldefault('d', d.datdba))) a ON a.grantee = r.oid "
                + "WHERE d.datname = ? AND r.rolname = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, database.name);
            statement.setString(2, username);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new SQLException("A profile-managed database or role no longer exists. Reopen the wizard.");
                }
                long oid = result.getLong(1);
                long owner = result.getLong(2);
                long role = result.getLong(3);
                Set<DirectGrant> grants = new LinkedHashSet<>();
                do {
                    long grantor = result.getLong(4);
                    if (!result.wasNull()) {
                        grants.add(new DirectGrant(grantor, result.getString(5), result.getBoolean(6)));
                    }
                } while (result.next());
                return new DatabaseGrantState(database.id, database.name, oid, owner, role, grants);
            }
        }
    }

    private static Set<String> parseDirectPermissions(String value) {
        if (value == null) throw new IllegalArgumentException("The permission value must not be null.");
        if (value.isBlank()) return Set.of();
        if ("ALL".equalsIgnoreCase(value) || "ALL PRIVILEGES".equalsIgnoreCase(value)) {
            return Set.copyOf(GRANULAR_PERMISSIONS);
        }
        Set<String> result = new LinkedHashSet<>();
        for (String part : value.split(",", -1)) {
            String permission = part.trim().toUpperCase(Locale.ROOT);
            if (!GRANULAR_PERMISSIONS.contains(permission) || !result.add(permission)) {
                throw new IllegalArgumentException("Invalid direct database permission: " + part);
            }
        }
        return Set.copyOf(result);
    }

    private static void changeDirectGrants(Connection connection, String username, DatabaseGrantState state,
            Set<String> target) throws SQLException {
        Set<String> removed = new LinkedHashSet<>(state.permissions());
        removed.removeAll(target);
        Set<String> added = new LinkedHashSet<>(target);
        added.removeAll(state.permissions());
        String database = PostgresSqlIdentifiers.quoteIdentifier(state.name());
        String role = PostgresSqlIdentifiers.quoteIdentifier(username);
        try (Statement statement = connection.createStatement()) {
            if (!removed.isEmpty()) {
                statement.execute("REVOKE " + String.join(", ", removed) + " ON DATABASE " + database
                        + " FROM " + role + " RESTRICT");
            }
            if (!added.isEmpty()) {
                statement.execute("GRANT " + String.join(", ", added) + " ON DATABASE " + database
                        + " TO " + role);
            }
        }
    }

    private List<PostgresProfile.UserGrant> replaceManagedGrants(PostgresProfile.UserInfo user,
            GrantSnapshot baseline, Map<String, Set<String>> requested) {
        List<PostgresProfile.UserGrant> grants = new ArrayList<>();
        for (PostgresProfile.UserGrant grant : user.grants) {
            grants.add(new PostgresProfile.UserGrant(grant.databaseId, grant.permissions));
        }
        for (DatabaseGrantState state : baseline.databases()) {
            Set<String> target = requested.get(state.name());
            if (state.permissions().equals(target)) continue;
            List<PostgresProfile.UserGrant> matches = grants.stream()
                    .filter(grant -> grantTarget(grant.databaseId).equals(state.name())).toList();
            if (matches.size() > 1) {
                throw new IllegalStateException("Duplicate profile grant records require manual review.");
            }
            if (target.isEmpty()) {
                grants.removeAll(matches);
            } else {
                String value = GRANULAR_PERMISSIONS.stream().filter(target::contains).collect(Collectors.joining(", "));
                if (matches.isEmpty()) grants.add(new PostgresProfile.UserGrant(state.id(), value));
                else matches.get(0).permissions = value;
            }
        }
        return grants;
    }

    // ------------------------------------------------------------------
    // Admin access
    // ------------------------------------------------------------------

    /**
     * Stores the admin credentials the provisioning operations use (the
     * wizard's "Admin access" section) and returns them validated.
     *
     * @param username the admin role name (e.g. {@code postgres})
     * @param password the admin password (null is rejected; empty is legal
     *                 for a fresh instance)
     * @throws IllegalArgumentException when a value fails
     *         {@link PostgresSqlIdentifiers} validation
     */
    public void setAdminCredentials(String username, String password) {
        String user = PostgresSqlIdentifiers.requireUserName(username);
        if (password == null) {
            throw new IllegalArgumentException("The admin password must not be null.");
        }
        profile.setAdminUsername(user);
        profile.setAdminPassword(password);
    }

    /**
     * Tests the stored admin credentials by opening a connection. A successful
     * test persists those credentials in the profile metadata (the verified
     * pair).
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
            ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                if (!conn.isValid(5)) {
                    throw new SQLException("The admin connection is not valid.");
                }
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
     * Attach-session server-state gate: verifies the local PostgreSQL instance
     * is reachable <b>without starting it</b>. In an attach session the wizard
     * must never auto-install or auto-start the server — an unreachable
     * instance is an explicit error so the user starts the server in the
     * Database module instead. This is a pure read: it never calls
     * {@code ensureInstanceRunning}.
     *
     * @param listener progress callback (may be null)
     * @return {@code EXISTED} when the instance is running, {@code FAILED}
     *         with a sanitized reason otherwise; {@code serverMayHaveChanged}
     *         is always {@code false} (the gate never touches the server)
     */
    public ProvisioningResult requireInstanceRunning(ProgressListener listener) {
        String name = profile.getProfileName();
        boolean running;
        try {
            running = profile.isInstanceRunning();
        } catch (Exception ex) {
            return new ProvisioningResult(name, Status.FAILED, userFacing(ex), false);
        }
        if (running) {
            if (listener != null) {
                listener.onProgress("PostgreSQL is running.", 100);
            }
            return new ProvisioningResult(name, Status.EXISTED, null);
        }
        String reason = "The PostgreSQL instance is not running. Start it in the Database module — "
                + "the attach wizard never installs or starts it.";
        return new ProvisioningResult(name, Status.FAILED, reason, false);
    }

    // ------------------------------------------------------------------
    // Listing
    // ------------------------------------------------------------------

    /**
     * The non-system database names that exist on the server
     * ({@code template0} and {@code template1} are excluded).
     *
     * @param listener progress callback (may be null)
     * @return the existing database names
     * @throws Exception when the instance cannot be ensured running or the
     *                   server cannot be queried
     */
    public Set<String> listDatabases(ProgressListener listener) throws Exception {
        ensureInstanceRunning(listener);
        try (Connection conn = openAdmin();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT datname FROM pg_database WHERE NOT datistemplate");) {
            Set<String> names = new LinkedHashSet<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    names.add(rs.getString(1));
                }
            }
            return names;
        }
    }

    /**
     * The role names that exist on the server.
     *
     * @param listener progress callback (may be null)
     * @return the existing role names
     * @throws Exception when the instance cannot be ensured running or the
     *                   server cannot be queried
     */
    public Set<String> listUsers(ProgressListener listener) throws Exception {
        ensureInstanceRunning(listener);
        try (Connection conn = openAdmin();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT rolname FROM pg_roles WHERE rolname <> 'pg_read_all_all'");) {
            Set<String> roles = new LinkedHashSet<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    roles.add(rs.getString(1));
                }
            }
            return roles;
        }
    }

    // ------------------------------------------------------------------
    // Databases
    // ------------------------------------------------------------------

    /**
     * Creates the named database (idempotent). PostgreSQL has no
     * {@code CREATE DATABASE IF NOT EXISTS}, so the server is probed first via
     * {@code pg_database}; an existing database is a no-op. The profile model
     * records the database only after the server call succeeded.
     *
     * @param name     the database name (validated)
     * @param listener progress callback (may be null)
     * @return {@code CREATED} when this call created it, {@code EXISTED} when
     *         it was already there, {@code FAILED} with a sanitized reason on
     *         server failure
     * @throws IllegalArgumentException when the name fails validation
     */
    public ProvisioningResult createDatabase(String name, ProgressListener listener) {
        String db = PostgresSqlIdentifiers.requireDatabaseName(name);
        progress(listener, "Creating database '" + db + "' ...", 30);
        try {
            ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                if (databaseExists(conn, db)) {
                    persistCreatedDatabase(db);
                    progress(listener, "Database '" + db + "' already exists.", 100);
                    return new ProvisioningResult(db, Status.EXISTED, null);
                }
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("CREATE DATABASE " + PostgresSqlIdentifiers.quoteIdentifier(db));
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
     * Creates a batch of databases, continuing past individual failures.
     *
     * @param names    the database names to create (validated per item)
     * @param listener progress callback (may be null)
     * @return one outcome per input name (same order)
     * @throws IllegalArgumentException when any name fails validation
     */
    public List<ProvisioningResult> createDatabases(List<String> names, ProgressListener listener) {
        List<ProvisioningResult> results = new ArrayList<>();
        for (String name : names) {
            results.add(createDatabase(name, listener));
        }
        return List.copyOf(results);
    }

    // ------------------------------------------------------------------
    // Roles and grants
    // ------------------------------------------------------------------

    /**
     * Creates (idempotently) the role with the given password. PostgreSQL has
     * no {@code CREATE ROLE IF NOT EXISTS}, so the role is probed via
     * {@code pg_roles} first: a new role uses {@code CREATE ROLE ... WITH
     * LOGIN PASSWORD}, an existing one uses {@code ALTER ROLE ... WITH
     * PASSWORD}. The password is SQL-quoted with
     * {@link PostgresSqlIdentifiers#quoteString} (it cannot be a JDBC
     * parameter).
     * <p>
     * The {@code host} is validated for consistency with the MariaDB surface,
     * but PostgreSQL roles are host-agnostic: host-based access control lives
     * in {@code pg_hba.conf}, not in the role definition.
     * </p>
     *
     * @param username role name (validated)
     * @param host     host part (validated; informational for PostgreSQL)
     * @param password the account password (null is rejected; empty is legal)
     * @param listener progress callback (may be null)
     * @return the outcome for {@code user@host}
     * @throws IllegalArgumentException when a value fails validation
     */
    public ProvisioningResult createUser(String username, String host, String password,
            ProgressListener listener) {
        String user = PostgresSqlIdentifiers.requireUserName(username);
        String h = PostgresSqlIdentifiers.requireHost(host);
        if (password == null) {
            throw new IllegalArgumentException("The user password must not be null.");
        }
        String account = user + "@" + h;
        String quotedUser = PostgresSqlIdentifiers.quoteIdentifier(user);
        String quotedPassword = PostgresSqlIdentifiers.quoteString(password);
        progress(listener, "Creating user '" + account + "' ...", 30);
        try {
            ensureInstanceRunning(listener);
            try (Connection conn = openAdmin()) {
                boolean existed = userExists(conn, user);
                if (attachOnly && existed && profile.getCreatedUsers().stream()
                        .noneMatch(existing -> existing.username.equals(user))) {
                    throw new SQLException("The role already exists on the server but is not managed by this profile; "
                            + "its password was not changed.");
                }
                try (Statement stmt = conn.createStatement()) {
                    if (existed) {
                        stmt.execute("ALTER ROLE " + quotedUser + " WITH LOGIN PASSWORD " + quotedPassword);
                    } else {
                        stmt.execute("CREATE ROLE " + quotedUser + " WITH LOGIN PASSWORD " + quotedPassword);
                    }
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
     * Grants the given database-level privileges to the role on one database,
     * or on the default {@code postgres} database for the global grant.
     * <p>
     * The privilege list must be in SQL form (e.g. {@code CONNECT, CREATE},
     * {@code ALL PRIVILEGES}); {@link #permissionsToSql} converts the GUI's
     * token form. The database is {@link #GLOBAL_GRANT} ({@code *}) for the
     * default-database target, otherwise a validated database name.
     * </p>
     *
     * @param user           role name (validated)
     * @param host           host part (validated)
     * @param database       the database name, or {@code *} for the default grant
     * @param sqlPermissions the SQL privilege list (validated against
     *                       {@link #GRANULAR_PERMISSIONS} / {@code ALL PRIVILEGES})
     * @param listener       progress callback (may be null)
     * @return the outcome for the grant
     * @throws IllegalArgumentException when a value fails validation
     */
    public ProvisioningResult grant(String user, String host, String database,
            String sqlPermissions, ProgressListener listener) {
        String u = PostgresSqlIdentifiers.requireUserName(user);
        String h = PostgresSqlIdentifiers.requireHost(host);
        String targetDb = validateGrant(database, sqlPermissions);
        String privileges = sqlPermissions.trim();
        String account = u + "@" + h;
        String target = PostgresSqlIdentifiers.quoteIdentifier(targetDb);
        progress(listener, "Granting " + privileges + " on DATABASE " + target + " to '" + account + "' ...", 50);
        try {
            ensureInstanceRunning(listener);
            try (Connection conn = openAdmin(); Statement stmt = conn.createStatement()) {
                stmt.execute("GRANT " + privileges + " ON DATABASE " + target + " TO "
                        + PostgresSqlIdentifiers.quoteIdentifier(u));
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

    private static String validateGrant(String database, String sqlPermissions) {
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
        if (GLOBAL_GRANT.equals(database)) {
            return DEFAULT_DATABASE;
        }
        return PostgresSqlIdentifiers.requireDatabaseName(database);
    }

    /** The GUI label of a grant target ({@code *} renders as {@code global}). */
    private static String grantTargetLabel(String database) {
        return GLOBAL_GRANT.equals(database) ? "global" : database;
    }

    /**
     * Creates a role with all of its requested grants, then persists the role
     * (with its successful grants) in the profile model — one model write per
     * role, after the server calls succeeded.
     * <p>
     * Partial failure: the role and the successful grants are kept (persisted),
     * and the returned result is {@code FAILED} naming the failed grants, so
     * the GUI can retry just the role (the re-run is idempotent).
     * </p>
     *
     * @param username role name (validated)
     * @param host     host part (validated)
     * @param password the account password (null is rejected; empty is legal)
     * @param grants   databaseName → permission token (the GUI's token form,
     *                 e.g. {@code ALL}; the {@code *} key is the default grant);
     *                 blank tokens are skipped
     * @param listener progress callback (may be null)
     * @return the outcome for {@code user@host} (never throws for server
     *         failures)
     * @throws IllegalArgumentException when a value fails validation
     */
    public ProvisioningResult provisionUser(String username, String host, String password,
            Map<String, String> grants, ProgressListener listener) {
        String user = PostgresSqlIdentifiers.requireUserName(username);
        String h = PostgresSqlIdentifiers.requireHost(host);
        if (password == null) {
            throw new IllegalArgumentException("The user password must not be null.");
        }
        if (grants == null) {
            throw new IllegalArgumentException("The grant map must not be null.");
        }
        for (Map.Entry<String, String> entry : grants.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            String token = entry.getValue() == null ? "" : entry.getValue().trim();
            if (!key.isEmpty() && !token.isEmpty()) {
                validateGrant(key, permissionsToSql(token));
            }
        }
        ProvisioningResult created = createUser(username, host, password, listener);
        if (created.isFailure()) {
            return created;
        }
        List<String> failures = new ArrayList<>();
        List<PostgresProfile.UserGrant> successful = new ArrayList<>();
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
                successful.add(new PostgresProfile.UserGrant(
                        GLOBAL_GRANT.equals(key) ? "global" : key, token));
            }
        }
        try {
            persistCreatedUser(user, h, password, mergeExistingGrants(user, successful));
        } catch (IOException ex) {
            String detail = "The server role or grants may have changed, but the profile metadata could not be saved. "
                    + "Check the server and profile before reopening the wizard and retrying.";
            if (!failures.isEmpty()) {
                detail += " Failed grants: " + String.join("; ", failures);
            }
            LOG.warn("Could not save user '{}' in profile '{}': {}",
                    user + "@" + h, profile.getProfileName(), userFacing(ex, password, profile.getAdminPassword()));
            return new ProvisioningResult(user + "@" + h, Status.FAILED, detail, true);
        }
        if (failures.isEmpty()) {
            return created;
        }
        String detail = "Some grants failed — " + String.join("; ", failures);
        LOG.warn("Partial provisioning for user '{}' in profile '{}': {}",
                user + "@" + h, profile.getProfileName(), detail);
        return new ProvisioningResult(user + "@" + h, Status.FAILED, detail);
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private List<PostgresProfile.UserGrant> mergeExistingGrants(String user,
            List<PostgresProfile.UserGrant> successful) {
        List<PostgresProfile.UserGrant> merged = new ArrayList<>();
        for (PostgresProfile.UserInfo existing : profile.getCreatedUsers()) {
            if (existing.username.equals(user)) {
                for (PostgresProfile.UserGrant grant : existing.grants) {
                    merged.add(new PostgresProfile.UserGrant(grant.databaseId, grant.permissions));
                }
                break;
            }
        }
        for (PostgresProfile.UserGrant grant : successful) {
            PostgresProfile.UserGrant previous = merged.stream()
                    .filter(item -> grantTarget(item.databaseId).equals(grantTarget(grant.databaseId)))
                    .findFirst().orElse(null);
            if (previous == null) {
                merged.add(grant);
            } else {
                previous.permissions = unionPermissions(previous.permissions, grant.permissions);
            }
        }
        return merged;
    }

    private String grantTarget(String key) {
        if ("global".equals(key) || GLOBAL_GRANT.equals(key)) {
            return DEFAULT_DATABASE;
        }
        return profile.getCreatedDatabases().stream()
                .filter(database -> database.id.equals(key))
                .map(database -> database.name)
                .findFirst().orElse(key);
    }

    private static String unionPermissions(String first, String second) {
        Set<String> tokens = new LinkedHashSet<>();
        for (String value : new String[] { first, second }) {
            if (value != null) {
                for (String token : value.split(",")) {
                    String normalized = token.trim().toUpperCase(Locale.ROOT);
                    if (normalized.equals("ALL") || normalized.equals("ALL PRIVILEGES")) {
                        return "ALL";
                    }
                    if (!normalized.isEmpty()) {
                        tokens.add(normalized);
                    }
                }
            }
        }
        return String.join(", ", tokens);
    }

    /** Opens a connection with the profile's admin credentials (the SSOT URL). */
    private Connection openAdmin() throws SQLException {
        if (attachOnly) {
            try {
                profile.verifyMetadataUnchanged();
            } catch (java.io.IOException ex) {
                throw new SQLException("The PostgreSQL profile changed or could not be read. Reopen the wizard and retry.", ex);
            }
        }
        String password = profile.getAdminPassword();
        Connection connection = connections.open(
                "jdbc:postgresql://127.0.0.1:" + profile.getPort() + "/postgres",
                profile.getAdminUsername(),
                password == null ? "" : password);
        if (!attachOnly) {
            return connection;
        }
        return verifyAdminInstance(connection);
    }

    private Connection openVerifiedAdmin() throws SQLException {
        try {
            profile.verifyMetadataUnchanged();
        } catch (IOException ex) {
            throw new SQLException("The PostgreSQL profile changed or could not be read. Reopen the wizard and retry.", ex);
        }
        Connection connection = openAdmin();
        return attachOnly ? connection : verifyAdminInstance(connection);
    }

    private Connection verifyAdminInstance(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SHOW data_directory")) {
            if (!result.next()) {
                throw new SQLException("The PostgreSQL instance did not report its data directory.");
            }
            java.nio.file.Path actual = java.nio.file.Path.of(result.getString(1)).toRealPath();
            java.nio.file.Path expected = profile.getDataPath().toRealPath();
            if (!actual.equals(expected)) {
                throw new SQLException("The PostgreSQL server does not belong to the selected profile.");
            }
            return connection;
        } catch (java.io.IOException | RuntimeException | SQLException ex) {
            try {
                connection.close();
            } catch (SQLException closeError) {
                ex.addSuppressed(closeError);
            }
            throw new SQLException("Could not verify the selected PostgreSQL instance.", ex);
        }
    }

    private void ensureInstanceRunning(ProgressListener listener) throws Exception {
        if (!attachOnly) {
            profile.ensureInstanceRunning(listener);
        }
    }

    /** Whether the database already exists (exact name match). */
    private static boolean databaseExists(Connection conn, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM pg_database WHERE datname = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Whether the role already exists (exact name match). */
    private static boolean userExists(Connection conn, String user) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM pg_roles WHERE rolname = ?")) {
            ps.setString(1, user);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Records a successfully created database (model + profile.json). */
    private void persistCreatedDatabase(String name) {
        try {
            profile.addCreatedDatabase(name, "", "");
            committed.accept(profile, Set.of("createdDatabases"));
        } catch (IOException e) {
            LOG.error("The database was created on the server but could not be saved to profile '{}'",
                    profile.getProfileName(), e);
            throw new IllegalStateException("The database was created on the server but could not be "
                    + "saved to the profile metadata.", e);
        }
        LOG.info("Database '{}' recorded in profile '{}'.", name, profile.getProfileName());
    }

    /** Records a successfully created role with its grants (model + profile.json). */
    private void persistCreatedUser(String user, String host, String password,
            List<PostgresProfile.UserGrant> grants) throws IOException {
        profile.addCreatedUser(user, password, host, grants);
        committed.accept(profile, Set.of("createdUsers"));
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