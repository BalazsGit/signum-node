# PostgreSQL Full Implementation Plan

> **Status:** Draft — 2026-12-16
> **Scope:** Full PostgreSQL implementation (provisioning service, installation wizard, GUI, profile, download infrastructure) following the MariaDB pattern.
> **Predecessor:** `mariadb_configuration_wizard_followup_plan.md` (the MariaDB wizard pattern).

---

## Table of Contents

1. [Executive Summary](#1-executive-summary)
2. [Current State Analysis](#2-current-state-analysis)
3. [Platform-Dependent Database Release Download](#3-platform-dependent-database-release-download)
4. [PostgreSQL vs MariaDB — Functional Differences](#4-postgresql-vs-mariadb--functional-differences)
5. [PostgreSQL Full Implementation](#5-postgresql-full-implementation)
6. [Node/Profile/Configuration Menu Adaptation](#6-nodeprofileconfiguration-menu-adaptation)
7. [Testing, Error Handling, Exception Handling](#7-testing-error-handling-exception-handling)
8. [Implementation Phases](#8-implementation-phases)
9. [File Structure](#9-file-structure)
10. [Open Questions](#10-open-questions)
11. [Appendix A: SQL Cheat Sheet](#appendix-a-sql-cheat-sheet)
12. [Appendix B: Configuration File Reference](#appendix-b-configuration-file-reference)

---

## 1. Executive Summary

### Goal

Implement the **full PostgreSQL functionality** in the Signum Node, following the **MariaDB implementation pattern** as the template. Where the two databases share use cases (database creation, user creation, privilege management), apply the **analogous functionality**. Where they differ (extensions, configuration files, initialization commands), adapt to **PostgreSQL's properties and needs**.

### Scope

| Component | MariaDB (existing) | PostgreSQL (to implement) |
|---|---|---|
| Provisioning service | `MariadbProvisioningService` (1550 L) | `PostgresProvisioningService` (new) |
| Installation wizard | `MariaDBProfileWizard` + 6 steps | `PostgreSQLProfileWizard` + N steps (new) |
| Attach wizard | `MariaDBProfileAttachWizard` | `PostgreSQLProfileAttachWizard` (new) |
| GUI configuration panel | `MariaDBConfigurationPanel` | `PostgreSQLConfigurationPanel` (exists, 1660 L, needs adaptation) |
| Profile class | `MariadbProfile` | `PostgresProfile` (exists, 630 L, needs extension) |
| API models | `MariaDbApiModels` | `PostgresApiModels` (exists, 228 L, needs extension) |
| Download infrastructure | `DatabaseConfigurationUtils` | Shared (already generic) |
| Configuration file | `database/settings.json` (real URLs) | `database/settings.json` (placeholder URLs → real URLs) |
| Database steps | `MariaDBDatabasesStep`, `MariaDBUsersStep` | `PostgresDatabasesStep`, `PostgresUsersStep` (new) |
| Initialization step | `MariaDBInitializationStep` | `PostgresInitializationStep` (new) |
| Summary step | `MariaDBSummaryStep` | `PostgresSummaryStep` (new) |
| Name step | `MariaDBProfileNameStep` | `PostgresProfileNameStep` (new) |
| Profile choice step | `MariaDBProfileChoiceStep` | `PostgresProfileChoiceStep` (new) |

### Key Design Decisions

1. **Platform-conditional code** (NOT per-platform builds) — a single codebase with OS/arch detection at runtime.
2. **Configuration-driven download URLs** — `database/settings.json` is the single source of truth for download URLs (user-editable).
3. **Shared infrastructure** — `DatabaseConfigurationUtils` (download, extract, execute) is already engine-agnostic and will be reused.
4. **Analogous wizard structure** — the PostgreSQL wizard follows the same step chain as the MariaDB wizard, adapted for PostgreSQL's initialization and provisioning model.

---

## 2. Current State Analysis

### 2.1 MariaDB (Full Implementation)

| Layer | Files |
|---|---|
| API models | `MariaDbApiModels.java`, `PostgresApiModels.java` |
| GUI | `MariaDBConfigurationPanel`, `MariaDBProfilePanel`, `MariaDBConsolePanel`, `MariaDBInfoBar`, `MariaDBToolbar`, `MariaDBStateIcon`, `MariaDBLogMonitor`, `MariaDBLogFollower`, `MariaDBLegacyProfilePanel`, `PostgreSQLConfigurationPanel` (1660 L, hardcoded URL) |
| Profile | `MariadbProfile`, `MariadbProvisioningService` (1550 L), `MariaDbStateResolver`, `MariaDbAssignmentResolver`, `MariaDbConnectionReferences`, `MariaDbUserReferences`, `MariaDbArtifactInspector`, `MariaDbArtifactEvidence`, `MariaDbFactsReadException`, `MariaDbInstanceFacts`, `MariadbSqlIdentifiers`, `PostgresProfile` (630 L, basic) |
| Utils | `DatabaseConfigurationUtils` (1061 L — download, extract, execute, OS detection) |
| Wizard | `MariaDBProfileWizard` (183 L), `MariaDBProfileWizardController` (275 L), `MariaDBProfileAttachWizard`, `MariaDbProfileChoiceDialog` |
| Wizard steps | `MariaDBProfileNameStep`, `MariaDBInitializationStep` (250 L), `MariaDBDatabasesStep`, `MariaDBUsersStep`, `MariaDBProfileChoiceStep`, `MariaDBSummaryStep`, `DatabaseInstallationStep` (451 L) |

### 2.2 PostgreSQL (Partial)

**Existing:** `PostgresApiModels` (228 L), `PostgresProfile` (630 L), `PostgreSQLConfigurationPanel` (1660 L, hardcoded URL).

**Missing (22 classes):** `PostgresProvisioningService`, `PostgreSQLProfileWizard`, `PostgreSQLProfileWizardController`, `PostgreSQLProfileAttachWizard`, `PostgresProfileChoiceDialog`, `PostgresDatabasesStep`, `PostgresUsersStep`, `PostgresProfileNameStep`, `PostgresInitializationStep`, `PostgresProfileChoiceStep`, `PostgresSummaryStep`, `PostgresStateResolver`, `PostgresAssignmentResolver`, `PostgresConnectionReferences`, `PostgresUserReferences`, `PostgresArtifactInspector`, `PostgresArtifactEvidence`, `PostgresFactsReadException`, `PostgresInstanceFacts`, `PostgresSqlIdentifiers`, `PostgresProfilePanel`, plus GUI: `PostgresStateIcon`, `PostgresToolbar`, `PostgresInfoBar`, `PostgresConsolePanel`, `PostgresLogMonitor`, `PostgresLogFollower`.

### 2.3 Configuration File Issue

`database/settings.json` — PostgreSQL URLs are placeholders. `PostgreSQLConfigurationPanel` has a hardcoded GitHub URL at line 1604.

---

## 3. Platform-Dependent Database Release Download

### 3.1 Goal

Download and use the correct MariaDB/PostgreSQL release based on OS (Windows, Linux, macOS) and architecture (x64/amd64, ARM64/aarch64).

### 3.2 Configuration File Design

**`database/settings.json`** is the **single source of truth** for download URLs. User-editable so that if the database download page changes structure, the user can update the URLs without a code change.

**Proposed enhanced PostgreSQL section:**

```json
{
  "postgresql": {
    "versionInfoUrl": "https://api.postgresql.org/download/releases/linux.json",
    "downloadBaseUrl": "https://github.com/zonkyio/embedded-postgres-binaries/releases/download/",
    "versionPattern": "v{version}",
    "filePattern": "embedded-postgres-binaries-{os}-{arch}-{version}.zip",
    "supportedOs": ["windows", "linux", "macos"],
    "supportedArch": ["amd64", "arm64"],
    "defaultDatabaseName": "signum",
    "defaultAdminUsername": "postgres",
    "defaultAdminPassword": "",
    "defaultAppUsername": "signumnode",
    "defaultAppUserPassword": "signum_pwd"
  }
}
```

**New fields:** `versionPattern`, `filePattern`, `supportedOs`, `supportedArch`.

### 3.3 Platform Detection (Existing)

`DatabaseConfigurationUtils` already has `getOsName()` and `getOsArch()`.

**Mapping for PostgreSQL (zonkyio embedded-postgres-binaries):**

| `getOsName()` | `getOsArch()` | zonkyio OS | zonkyio Arch |
|---|---|---|---|
| `windows` | `x64` | `windows` | `amd64` |
| `linux` | `x64` | `linux` | `amd64` |
| `linux` | `arm64` | `linux` | `arm64` |
| `macos` | `x64` | `linux` (Rosetta) | `amd64` |
| `macos` | `arm64` | `linux` (Rosetta) | `arm64` |

> **Note:** zonkyio does NOT provide native macOS builds. Document this limitation clearly.

### 3.4 Design Decision: Platform-Conditional Code vs Per-Platform Builds

| Criterion | Platform-Conditional Code | Per-Platform Builds |
|---|---|---|
| Code complexity | Single codebase, runtime detection | Multiple codebases |
| Maintenance | One path | Multiple paths |
| Release | Single universal JAR | Multiple JARs |
| User experience | Auto platform detection | User selects JAR |
| Testing | One suite | Multiple suites |
| Configuration | One JSON file | Multiple config files |

**Recommendation: Platform-Conditional Code (Single Codebase)**

**Rationale:**
1. The project already uses platform-conditional code (`DatabaseConfigurationUtils`).
2. Download URLs are in a single JSON file — no per-platform config needed.
3. The Java JAR is already universal (JDK handles native libraries).
4. Per-platform builds would increase maintenance burden without benefit.
5. Only two platform-specific points: URL construction + initialization command.

### 3.5 New Classes

**`DatabaseReleaseConfig`** (record in `application.module.database.utils`):
- Fields: `versionInfoUrl`, `downloadBaseUrl`, `versionPattern`, `filePattern`, `supportedOs`, `supportedArch`, + defaults.
- Methods: `load(DatabaseEngine)`, `resolveDownloadUrl(config, version, os, arch)`.

**`DatabaseConfigException`** (extends `Exception`):
- Thrown when config is invalid or OS/arch is unsupported.

### 3.6 URL Resolution Logic

```
MariaDB:  URL from REST API response (DownloadEntry.file field)
PostgreSQL: downloadBaseUrl + versionPattern(version) + "/" + filePattern(os, arch, version)
           e.g. https://github.com/zonkyio/embedded-postgres-binaries/releases/download/v17.6.0/
                embedded-postgres-binaries-linux-amd64-17.6.0.zip
```

---

## 4. PostgreSQL vs MariaDB — Functional Differences

### 4.1 Initialization

| Aspect | MariaDB | PostgreSQL |
|---|---|---|
| **Command** | `mysqld --initialize-insecure` | `initdb -D <datadir> --auth-local=trust --auth-host=trust` |
| **Data directory** | `datadir` (config in `my.ini`) | `PGDATA` (env var or `-D` flag) |
| **Authentication** | Empty password (insecure init) | `trust` (local) |
| **Config file** | `my.ini` / `my.cnf` | `postgresql.conf` + `pg_hba.conf` |
| **Port** | 3306 | 5432 |
| **Binary location** | `bin/` | `bin/` |

### 4.2 Database Creation

| Aspect | MariaDB | PostgreSQL |
|---|---|---|
| **SQL** | `CREATE DATABASE <name>` | `CREATE DATABASE <name> OWNER=<user> ENCODING 'UTF8'` |
| **Owner** | N/A | `OWNER=<user>` |
| **Encoding** | `CHARACTER SET utf8mb4` | `ENCODING 'UTF8'` |
| **Template** | N/A | `TEMPLATE template1` |

### 4.3 User Creation

| Aspect | MariaDB | PostgreSQL |
|---|---|---|
| **SQL** | `CREATE USER '<u>'@'<h>' IDENTIFIED BY '<p>'` | `CREATE USER <u> WITH PASSWORD '<p>'` |
| **Host** | `'@<host>'` (part of username) | N/A (in `pg_hba.conf`) |
| **Superuser** | `GRANT ALL ON *.* TO ...` | `CREATE USER <u> WITH SUPERUSER` |
| **Createdb** | `GRANT CREATE ON *.* TO ...` | `CREATE USER <u> WITH CREATEDB` |

### 4.4 Privilege Management

| Aspect | MariaDB | PostgreSQL |
|---|---|---|
| **Database grant** | `GRANT ALL ON <db>.* TO '<u>'@'<h>'` | `GRANT ALL PRIVILEGES ON DATABASE <db> TO <u>` |
| **Schema grant** | N/A | `GRANT USAGE ON SCHEMA public TO <u>` |
| **Table grant** | N/A | `GRANT ALL ON ALL TABLES IN SCHEMA public TO <u>` |
| **Default privileges** | N/A | `ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON TABLES TO <u>` |
| **Access control** | user@host model | `pg_hba.conf` |

### 4.5 Extensions (PostgreSQL-only)

| Operation | SQL |
|---|---|
| Create | `CREATE EXTENSION IF NOT EXISTS <name>` |
| List installed | `SELECT * FROM pg_extension` |
| List available | `SELECT * FROM pg_available_extensions` |
| Drop | `DROP EXTENSION <name>` |

> **Note:** Extensions are PostgreSQL-specific. The wizard should NOT include an extension step. Extensions are managed through the GUI configuration panel.

### 4.6 Process Management

| Operation | MariaDB | PostgreSQL |
|---|---|---|
| Start | `mysqld --defaults-file=my.ini` | `pg_ctl -D <datadir> start` |
| Stop | `mysqladmin shutdown` | `pg_ctl -D <datadir> stop` |
| Status | `mysqladmin status` | `pg_ctl -D <datadir> status` |
| PID file | `datadir/<host>.pid` | `datadir/postmaster.pid` |

### 4.7 Summary

| Feature | Analogous | Different |
|---|---|---|
| Download & extract | ✅ | ⚠️ (different URL patterns) |
| Initialize | ✅ (same concept) | ❌ (different command) |
| Start/Stop | ✅ (same concept) | ❌ (different commands) |
| Create database | ✅ | ⚠️ (different SQL) |
| Create user | ✅ | ⚠️ (different SQL) |
| Grant privileges | ✅ | ⚠️ (different SQL, pg_hba.conf) |
| Extensions | ❌ (N/A) | ✅ (PostgreSQL-only) |
| Config files | ❌ (N/A) | ✅ (postgresql.conf + pg_hba.conf) |

---

## 5. PostgreSQL Full Implementation

### 5.1 `PostgresProvisioningService` (New, ~800-1000 L)

**Analogous to:** `MariadbProvisioningService` (1550 L)

**Key methods:**

| Method | MariaDB SQL | PostgreSQL SQL |
|---|---|---|
| `createDatabase(name)` | `CREATE DATABASE <name>` | `CREATE DATABASE <name> OWNER=<user> ENCODING 'UTF8'` |
| `createUser(user, pass, flags)` | `CREATE USER '<u>'@'<h>' IDENTIFIED BY '<p>'` | `CREATE USER <u> WITH PASSWORD '<p>' [SUPERUSER] [CREATEDB]` |
| `grant(user, db, perms)` | `GRANT ALL ON <db>.* TO '<u>'@'<h>'` | `GRANT ALL PRIVILEGES ON DATABASE <db> TO <u>` + schema grants |
| `listDatabases()` | `SHOW DATABASES` | `SELECT datname FROM pg_database WHERE datistemplate = FALSE` |
| `listUsers()` | `SELECT User FROM mysql.user` | `SELECT rolname FROM pg_roles WHERE rolname NOT LIKE 'pg\_%'` |
| `testAdminAccess()` | JDBC connect | JDBC connect |
| `requireInstanceRunning()` | Check port/pid | Check `postmaster.pid` |

**Inner types:** `Status` enum (CREATED, ALREADY_EXISTS, CHANGED, SKIPPED, FAILED), `ProvisioningResult` record, `ConnectionFactory` interface.

### 5.2 `PostgresSqlIdentifiers` (New, ~50 L)

**Analogous to:** `MariadbSqlIdentifiers` — but uses **double-quotes** (PostgreSQL) instead of backticks (MariaDB).

```java
public static String quote(String identifier) {
    return "\"" + identifier.replace("\"", "\"\"") + "\"";
}
```

### 5.3 `PostgresStateResolver` (New, ~100 L)

**Analogous to:** `MariaDbStateResolver`

**States:** `NOT_INSTALLED`, `INSTALLED_NOT_INITIALIZED`, `INITIALIZED_STOPPED`, `RUNNING`, `BROKEN`

**Detection logic:**
1. `bin/` missing → `NOT_INSTALLED`
2. `data/` missing → `INSTALLED_NOT_INITIALIZED`
3. `data/postmaster.pid` exists + process alive → `RUNNING`
4. `data/` is valid PGDATA → `INITIALIZED_STOPPED`
5. Otherwise → `BROKEN`

### 5.4 `PostgresConnectionReferences` (New, ~50 L)

**Analogous to:** `MariaDbConnectionReferences`

```java
public static String jdbcUrl(String host, int port, String database) {
    return "jdbc:postgresql://" + host + ":" + port + "/" + database;
}
```

### 5.5 `PostgresInstanceFacts` (New, ~30 L)

```java
public record PostgresInstanceFacts(
    String version, Path dataDir, Path binDir,
    int port, boolean running, long pid, long startTime
) { }
```

### 5.6 `PostgreSQLProfileWizard` (New, ~150 L)

**Analogous to:** `MariaDBProfileWizard` (183 L)

**Step chain:**
1. `PostgresProfileNameStep`
2. `PostgresInitializationStep`
3. `PostgresDatabasesStep`
4. `PostgresUsersStep`
5. `PostgresSummaryStep`

### 5.7 `PostgresInitializationStep` (New, ~300 L)

**Analogous to:** `MariaDBInitializationStep` (250 L)

**Flow:**
1. Resolve download URL from config
2. Download ZIP
3. Extract to `database/PostgreSQL/<profile>/`
4. Run `initdb -D <datadir> --auth-local=trust --auth-host=trust`
5. Configure `postgresql.conf` (port, listen_addresses)
6. Configure `pg_hba.conf` (local trust, host md5)
7. Start instance (`pg_ctl -D <datadir> start`)
8. Verify connection
9. Create default database and user

### 5.8 `PostgresDatabasesStep` (New, ~500 L)

**Analogous to:** `MariaDBDatabasesStep`

**Differences:**
- Create: `CREATE DATABASE <name> OWNER=<adminUser> ENCODING 'UTF8'`
- No rename (PostgreSQL has no `RENAME DATABASE`)
- List: `SELECT datname FROM pg_database WHERE datistemplate = FALSE`
- Same draft/pending/save/discard/cancel pattern as MariaDB

### 5.9 `PostgresUsersStep` (New, ~600 L)

**Analogous to:** `MariaDBUsersStep`

**Differences:**
- Create: `CREATE USER <u> WITH PASSWORD '<p>' [SUPERUSER] [CREATEDB] [CREATEROLE]`
- No host (PostgreSQL uses `pg_hba.conf`)
- Grant: `GRANT ALL PRIVILEGES ON DATABASE <db> TO <u>` + schema grants
- Default privileges: `ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON TABLES TO <u>`
- Same draft/pending/save/discard/cancel pattern as MariaDB

### 5.10 `PostgresSummaryStep` (New, ~150 L)

**Analogous to:** `MariaDBSummaryStep`

**Difference:** Shows PostgreSQL connection string: `jdbc:postgresql://localhost:5432/signum`

### 5.11 `PostgresProfileNameStep` (New, ~100 L)

**Analogous to:** `MariaDBProfileNameStep` — engine-agnostic.

### 5.12 `PostgresProfileChoiceStep` (New, ~100 L)

**Analogous to:** `MariaDBProfileChoiceStep`

**Choices:**
- "Install & manage a local PostgreSQL (recommended)"
- "Connect to an existing PostgreSQL server"

### 5.13 `PostgreSQLProfileAttachWizard` (New, ~150 L)

**Analogous to:** `MariaDBProfileAttachWizard`

**Step chain:** Choice → Databases → Users → Summary.

### 5.14 `PostgresProfile` (Extend Existing)

**Add:**
- `provisioning()` → `PostgresProvisioningService`
- `addHbaRule(type, db, user, address, method)`
- `listExtensions()` → `List<ExtensionInfo>`
- `createExtension(name)`
- `dropExtension(name)`

### 5.15 `PostgreSQLConfigurationPanel` (Adapt Existing, 1660 L)

**Changes:**
1. Remove hardcoded URL (line 1604) → use `DatabaseReleaseConfig`
2. Add version selector (major.minor.patch)
3. Add download progress
4. Add `pg_hba.conf` management
5. Add extension management
6. Add state icon, toolbar, info bar
7. Add console panel, log monitor, log follower

### 5.16 `PostgresApiModels` (Extend Existing, 228 L)

**Add:** `ProvisioningResult` record, `UserGrant` record.

---

## 6. Node/Profile/Configuration Menu Adaptation

### 6.1 Current State

`DatabaseConfigurationPanel` already has engine selection (MARIADB, POSTGRESQL, SQLITE) and the `+` button. The `NodeConfigurationPanel` has the `onCreateDbProfileClick` handler.

### 6.2 Adaptations Needed

1. **`+` button for PostgreSQL** → launch `PostgreSQLProfileWizard` (analogous to MariaDB).
2. **`+` button for existing server** → launch `PostgreSQLProfileAttachWizard`.
3. **Engine-specific panels** → `PostgreSQLConfigurationPanel` (adapted).
4. **Profile panel** → `PostgresProfilePanel` (new).
5. **State icon** → `PostgresStateIcon` (new).
6. **Toolbar** → `PostgresToolbar` (new).
7. **Info bar** → `PostgresInfoBar` (new).

### 6.3 `NodeConfigurationPanel` Change

```java
private void onCreateDbProfileClick() {
    DatabaseEngine engine = getSelectedEngine();
    try {
        switch (engine) {
            case MARIADB -> {
                String name = MariaDBProfileWizard.show(this, suggestedName);
                if (name != null) refreshProfiles();
            }
            case POSTGRESQL -> {
                String name = PostgreSQLProfileWizard.show(this, suggestedName);
                if (name != null) refreshProfiles();
            }
            case SQLITE -> { /* existing */ }
        }
    } finally {
        jdbc.refreshProfiles();
    }
}
```

---

## 7. Testing, Error Handling, Exception Handling

### 7.1 Testing Strategy

| Test Type | Tools | Examples |
|---|---|---|
| Unit tests | JUnit 5 + Mockito | `PostgresProvisioningServiceTest`, `PostgresSqlIdentifiersTest` |
| Integration tests | JUnit 5 + Testcontainers (PostgreSQL) | `PostgresProvisioningServiceIntegrationTest` |
| GUI tests | JUnit 5 + Headless | `PostgreSQLProfileWizardTest`, `PostgresDatabasesStepTest` |
| E2E tests | JUnit 5 + Testcontainers | `PostgreSQLWizardE2ETest` |
| Download tests | JUnit 5 + WireMock | `DatabaseReleaseConfigTest` |

### 7.2 New Test Classes

```
test/java/application/module/database/
├── profile/
│   ├── PostgresProvisioningServiceTest.java
│   ├── PostgresSqlIdentifiersTest.java
│   ├── PostgresStateResolverTest.java
│   ├── PostgresConnectionReferencesTest.java
│   └── PostgresInstanceFactsTest.java
└── utils/
    └── DatabaseReleaseConfigTest.java

test/java/application/module/node/gui/wizard/
├── PostgreSQLProfileWizardTest.java
├── PostgreSQLProfileAttachWizardTest.java
└── steps/
    ├── PostgresProfileNameStepTest.java
    ├── PostgresInitializationStepTest.java
    ├── PostgresDatabasesStepTest.java
    ├── PostgresUsersStepTest.java
    ├── PostgresSummaryStepTest.java
    └── PostgresProfileChoiceStepTest.java
```

### 7.3 Exception Hierarchy

```
Exception
 ├─ IOException              (I/O: download, extract, execute)
 ├─ SQLException             (DB: connection, query, permission)
 ├─ IllegalArgumentException (input: null, blank, out-of-range)
 ├─ IllegalStateException    (lifecycle: not initialized, already closed)
 └─ DatabaseConfigException  (config: invalid, unsupported OS)
```

**New exception:** `DatabaseConfigException` (in `application.module.database.utils`).

### 7.4 GUI Error Handling (EDT Safety)

```java
nextButton.addActionListener(e -> {
    try {
        String name = createAction.create(navigation.getContext());
        dispose();
        if (onFinished != null) onFinished.accept(name);
    } catch (DatabaseConfigException ex) {
        LOGGER.error("Wizard failed: config error", ex);
        JOptionPane.showMessageDialog(this, "Configuration error:\n" + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
    } catch (IOException ex) {
        LOGGER.error("Wizard failed: I/O error", ex);
        JOptionPane.showMessageDialog(this, "Failed to download/install:\n" + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
    } catch (SQLException ex) {
        LOGGER.error("Wizard failed: DB error", ex);
        JOptionPane.showMessageDialog(this, "Database error:\n" + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
    } catch (Exception ex) {
        LOGGER.error("Wizard failed: unexpected", ex);
        JOptionPane.showMessageDialog(this, "Unexpected error:\n" + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
    }
});
```

### 7.5 Logging

```java
LOGGER.error("Failed to create PostgreSQL database '{}': {}", dbName, ex.getMessage(), ex);
LOGGER.info("PostgreSQL instance started: version={}, port={}, pid={}", version, port, pid);
LOGGER.warn("PostgreSQL download interrupted: {} bytes downloaded", downloadedBytes);
```

---

## 8. Implementation Phases

### Phase 1: Configuration Infrastructure (1-2 days)

| # | Task | Files |
|---|---|---|
| 1.1 | Create `DatabaseReleaseConfig` record | `utils/DatabaseReleaseConfig.java` |
| 1.2 | Create `DatabaseConfigException` | `utils/DatabaseConfigException.java` |
| 1.3 | Implement `load(DatabaseEngine)` | `DatabaseReleaseConfig.java` |
| 1.4 | Implement `resolveDownloadUrl()` | `DatabaseReleaseConfig.java` |
| 1.5 | Update `database/settings.json` (PostgreSQL URLs) | `database/settings.json` |
| 1.6 | Create `DatabaseReleaseConfigTest` | `test/.../utils/DatabaseReleaseConfigTest.java` |

**Acceptance:** Config loads correctly, URL resolves for all supported OS/arch, unsupported throws exception.

### Phase 2: PostgreSQL Provisioning Service (3-5 days)

| # | Task |
|---|---|
| 2.1 | Create `PostgresProvisioningService` |
| 2.2 | Create `PostgresSqlIdentifiers` |
| 2.3 | Create `PostgresStateResolver` |
| 2.4 | Create `PostgresAssignmentResolver` |
| 2.5 | Create `PostgresConnectionReferences` |
| 2.6 | Create `PostgresUserReferences` |
| 2.7 | Create `PostgresArtifactInspector` |
| 2.8 | Create `PostgresArtifactEvidence` |
| 2.9 | Create `PostgresFactsReadException` |
| 2.10 | Create `PostgresInstanceFacts` |
| 2.11 | Implement `createDatabase()`, `createUser()`, `grant()` |
| 2.12 | Implement `listDatabases()`, `listUsers()`, `testAdminAccess()`, `requireInstanceRunning()` |
| 2.13 | Create unit tests (4 test classes) |

**Acceptance:** All provisioning methods work against a real PostgreSQL (Testcontainers).

### Phase 3: PostgreSQL Wizard Steps (5-7 days)

| # | Task |
|---|---|
| 3.1 | Create `PostgresProfileNameStep` |
| 3.2 | Create `PostgresInitializationStep` |
| 3.3 | Create `PostgresDatabasesStep` |
| 3.4 | Create `PostgresUsersStep` |
| 3.5 | Create `PostgresSummaryStep` |
| 3.6 | Create `PostgresProfileChoiceStep` |
| 3.7 | Create `PostgreSQLProfileWizard` + Controller |
| 3.8 | Create `PostgreSQLProfileAttachWizard` + Controller |
| 3.9 | Create `PostgresProfileChoiceDialog` |
| 3.10 | Create step tests (6 test classes) + wizard tests (2) |

**Acceptance:** Full wizard flow works, confirmExit guard works, all tests pass.

### Phase 4: PostgreSQL GUI Adaptation (3-5 days)

| # | Task |
|---|---|
| 4.1 | Adapt `PostgreSQLConfigurationPanel` (remove hardcoded URL, add config-driven) |
| 4.2 | Add version selector, download progress, init progress |
| 4.3 | Add `pg_hba.conf` management |
| 4.4 | Add extension management |
| 4.5 | Create `PostgresProfilePanel`, `PostgresStateIcon`, `PostgresToolbar`, `PostgresInfoBar` |
| 4.6 | Create `PostgresConsolePanel`, `PostgresLogMonitor`, `PostgresLogFollower` |

**Acceptance:** GUI is visually consistent with MariaDB experience.

### Phase 5: Node/Profile/Configuration Menu (1-2 days)

| # | Task |
|---|---|
| 5.1 | Adapt `DatabaseConfigurationPanel` (PostgreSQL wizard launch) |
| 5.2 | Adapt `NodeConfigurationPanel` (PostgreSQL wizard launch) |
| 5.3 | Add PostgreSQL to engine selection, profile list |

**Acceptance:** `+` button launches PostgreSQL wizard, engine selection shows PostgreSQL.

### Phase 6: Testing and E2E Verification (2-3 days)

| # | Task |
|---|---|
| 6.1 | Run all unit tests |
| 6.2 | Run all integration tests (Testcontainers PostgreSQL) |
| 6.3 | Run all GUI tests |
| 6.4 | Manual E2E verification (live PostgreSQL) |
| 6.5 | Visual/theme review |
| 6.6 | Help text audit |

**Acceptance:** All tests pass, full wizard flow works end-to-end, GUI consistent.

### Total Estimated Time: **15-24 days**

---

## 9. File Structure

### New Files (~30 files)

```
src/application/module/database/
├── utils/
│   ├── DatabaseReleaseConfig.java         (new, ~150 L)
│   └── DatabaseConfigException.java       (new, ~30 L)
├── profile/
│   ├── PostgresProvisioningService.java   (new, ~800-1000 L)
│   ├── PostgresSqlIdentifiers.java        (new, ~50 L)
│   ├── PostgresStateResolver.java         (new, ~100 L)
│   ├── PostgresAssignmentResolver.java    (new, ~100 L)
│   ├── PostgresConnectionReferences.java  (new, ~50 L)
│   ├── PostgresUserReferences.java        (new, ~50 L)
│   ├── PostgresArtifactInspector.java     (new, ~100 L)
│   ├── PostgresArtifactEvidence.java      (new, ~50 L)
│   ├── PostgresFactsReadException.java    (new, ~30 L)
│   └── PostgresInstanceFacts.java         (new, ~30 L)
└── gui/
    ├── PostgresProfilePanel.java          (new, ~400 L)
    ├── PostgresStateIcon.java             (new, ~50 L)
    ├── PostgresToolbar.java               (new, ~100 L)
    ├── PostgresInfoBar.java               (new, ~80 L)
    ├── PostgresConsolePanel.java          (new, ~200 L)
    ├── PostgresLogMonitor.java            (new, ~100 L)
    └── PostgresLogFollower.java           (new, ~100 L)

src/application/module/node/gui/wizard/
├── PostgreSQLProfileWizard.java           (new, ~150 L)
├── PostgreSQLProfileWizardController.java (new, ~100 L)
├── PostgreSQLProfileAttachWizard.java     (new, ~150 L)
├── PostgreSQLProfileAttachWizardController.java (new, ~100 L)
├── PostgresProfileChoiceDialog.java       (new, ~150 L)
└── steps/
    ├── PostgresProfileNameStep.java       (new, ~100 L)
    ├── PostgresInitializationStep.java    (new, ~300 L)
    ├── PostgresDatabasesStep.java         (new, ~500 L)
    ├── PostgresUsersStep.java             (new, ~600 L)
    ├── PostgresSummaryStep.java           (new, ~150 L)
    └── PostgresProfileChoiceStep.java     (new, ~100 L)
```

### New Test Files (~15 files)

```
test/java/application/module/database/
├── utils/DatabaseReleaseConfigTest.java
├── profile/PostgresProvisioningServiceTest.java
├── profile/PostgresSqlIdentifiersTest.java
├── profile/PostgresStateResolverTest.java
├── profile/PostgresConnectionReferencesTest.java
└── profile/PostgresInstanceFactsTest.java

test/java/application/module/node/gui/wizard/
├── PostgreSQLProfileWizardTest.java
├── PostgreSQLProfileAttachWizardTest.java
└── steps/Postgres*StepTest.java (6 files)
```

### Modified Files (4 files)

```
src/application/module/database/gui/PostgreSQLConfigurationPanel.java  (adapt)
src/application/module/database/gui/DatabaseConfigurationPanel.java    (adapt)
src/application/module/node/gui/NodeConfigurationPanel.java            (adapt)
database/settings.json                                                 (update URLs)
```

---

## 10. Open Questions

1. **macOS support:** zonkyio has no native macOS builds. Options: (a) document limitation, (b) find alternative source, (c) require manual install.

2. **Android support:** Out of scope for now? Or add to `supportedOs` with a separate binary source?

3. **Extensions in wizard:** Keep extensions out of the wizard (GUI-only management)?

4. **`pg_hba.conf` auto-management:** Should the wizard auto-add rules for created users?

5. **Default PostgreSQL version:** 17.x (latest stable as of 2026-12)?

6. **Binary source:** Continue with zonkyio (GitHub) or switch to official PostgreSQL (postgresql.org)?
   - Pro zonkyio: simplified binary, no installer.
   - Pro official: full installer, native macOS.

7. **Upgrade support:** Fresh install only, or support upgrading existing instances?

8. **Multi-node clustering:** Out of scope for now?

---

## Appendix A: SQL Cheat Sheet

| Operation | MariaDB | PostgreSQL |
|---|---|---|
| Create DB | `CREATE DATABASE <name>` | `CREATE DATABASE <name> OWNER=<u> ENCODING 'UTF8'` |
| Drop DB | `DROP DATABASE <name>` | `DROP DATABASE <name>` |
| List DBs | `SHOW DATABASES` | `SELECT datname FROM pg_database WHERE datistemplate = FALSE` |
| Create user | `CREATE USER '<u>'@'<h>' IDENTIFIED BY '<p>'` | `CREATE USER <u> WITH PASSWORD '<p>'` |
| Drop user | `DROP USER '<u>'@'<h>'` | `DROP USER <u>` |
| List users | `SELECT User FROM mysql.user` | `SELECT rolname FROM pg_roles WHERE rolname NOT LIKE 'pg\_%'` |
| Grant | `GRANT ALL ON <db>.* TO '<u>'@'<h>'` | `GRANT ALL PRIVILEGES ON DATABASE <db> TO <u>` |
| Revoke | `REVOKE ALL ON <db>.* FROM '<u>'@'<h>'` | `REVOKE ALL PRIVILEGES ON DATABASE <db> FROM <u>` |
| Start | `mysqld --defaults-file=my.ini` | `pg_ctl -D <datadir> start` |
| Stop | `mysqladmin shutdown` | `pg_ctl -D <datadir> stop` |
| Status | `mysqladmin status` | `pg_ctl -D <datadir> status` |
| Version | `SELECT VERSION()` | `SELECT version()` |
| Extensions | N/A | `SELECT * FROM pg_extension` |
| Create extension | N/A | `CREATE EXTENSION IF NOT EXISTS <name>` |

---

## Appendix B: Configuration File Reference

**`database/settings.json`** — complete schema for the `postgresql` section:

| Field | Type | Purpose | Example |
|---|---|---|---|
| `versionInfoUrl` | string | REST API for version listing (may be empty) | `https://api.postgresql.org/...` |
| `downloadBaseUrl` | string | Base URL for download file | `https://github.com/zonkyio/.../releases/download/` |
| `versionPattern` | string | URL pattern for version tag | `v{version}` |
| `filePattern` | string | File name pattern | `embedded-postgres-binaries-{os}-{arch}-{version}.zip` |
| `supportedOs` | string[] | Supported OS values | `["windows", "linux", "macos"]` |
| `supportedArch` | string[] | Supported arch values | `["amd64", "arm64"]` |
| `defaultDatabaseName` | string | Default DB name | `signum` |
| `defaultAdminUsername` | string | Default admin user | `postgres` |
| `defaultAdminPassword` | string | Default admin password | (empty) |
| `defaultAppUsername` | string | Default app user | `signumnode` |
| `defaultAppUserPassword` | string | Default app user password | `signum_pwd` |

---

*End of document.*