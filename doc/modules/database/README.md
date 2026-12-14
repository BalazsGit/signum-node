# Database Module — Configuration Resolution

## Overview
The Database module provides abstracted data access for SQLite, MariaDB, and PostgreSQL backends.

## Configuration Resolution Chain

```
Step 1: System base defaults
       classpath:/conf/system/logging/system-default.properties

Step 2: Database profile defaults
       classpath:/conf/database/profiles/profile-default.properties

Step 3: User override (empty at init)
       conf/database/database.properties    ← runtime file, created if missing
```

## Key Files

| Resource (JAR) | Runtime Override | Purpose |
|---|---|---|
| `/conf/database/profiles/profile-default.properties` | `conf/database/database.properties` | DB backend config |

Database profiles do not have a separate application logging profile. HikariCP,
jOOQ and JDBC driver levels are configured in System logging. The MariaDB profile
console displays the server's own output; server logging is configured by MariaDB.
Legacy database logging profile files and assignments are retained but ignored.

## Database Profiles

A database profile is a folder under `./database/<Engine>/<profile>/`:

| Engine | Profile identity | `profile.json` |
|---|---|---|
| **SQLite** (file-based) | the folder itself (the per-profile convention, `./database/SQLite/<profile>/`) | **optional** — carries tuning only (`DB.SqliteJournalMode`, `DB.SqliteCacheSize`); the database URL is a **derived** value (the convention directory + the active file) and is no longer stored here — an older `profile.json` may still carry a `DB.Url`, which is ignored (see `DB_SETUP_SQLITE.md`); a folder without one is still a valid profile (the module materializes the file with its defaults on first save) |
| **MariaDB / PostgreSQL** (server-based) | the `profile.json` | **required** — it enumerates the databases created on the server (instances + credentials) |

Consequence for link resolution (node configuration UI): a SQLite database link
(`SQLite:<profile>`) materializes when the convention folder exists; a server-engine link
materializes only when the profile's `profile.json` exists and is loadable. Deleting a
profile is deleting its folder in both cases (the link then falls back to manual mode).