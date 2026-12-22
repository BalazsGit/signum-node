# Signum Node — Module Documentation

This directory contains high-level architecture and operational documentation for each module in the Signum Node project.

## Structure

```
doc/modules/
├── README.md                  ← You are here
├── node/                      ← Node module docs
│   ├── README.md
│   ├── architecture.puml      ← PlantUML component diagram
│   ├── architecture.mmd       ← Mermaid component diagram
│   └── config-resolution.puml ← Config resolution chain
├── database/                  ← Database module docs
│   ├── README.md
│   └── architecture.puml
└── system/                    ← System/console module docs
    ├── README.md
    └── console-logging.puml
```

## Diagram Formats

| Format | Extension | Viewer |
|--------|-----------|--------|
| PlantUML | `.puml` | VS Code extension, IntelliJ plugin |
| Mermaid | `.mmd` | GitHub, VS Code, web browsers |

Both formats are maintained in parallel for maximum compatibility.

## Conventions

- **Current state only**: Diagrams reflect the actual running code, not planned features.
- **One file per concept**: Each diagram covers a single architectural concern.
- **README per module**: Textual summary alongside diagrams for quick reference.

## Cross-Cutting Concerns

### Logging Architecture

The Signum Node uses a centralized, subscriber-based logging framework that replaces legacy MDC-based routing. See the detailed implementation plan:

- **[LOGGER_ARCHITECTURE_PLAN.md](./LOGGER_ARCHITECTURE_PLAN.md)** — Full architecture, implementation phases, migration status

**Key Components:**

| Component | Purpose | Status |
|-----------|---------|--------|
| `ModuleLogger` (interface) | General logger API used by all modules | Active |
| `LoggerImpl` (abstract) | Common subscriber management + dispatch | Active |
| `SystemLogger` (singleton) | Global/system-level logging | Active |
| `ProfileLogger` (per-profile) | Per-profile isolated logging | Active |
| `ProfileLogMdc` | SSOT wrapper over the log4j2 `ThreadContext` profile tag | Active |
| `ProfileAwareThreadFactory` | Tags a profile's HikariCP pool threads with the profile | Active |
| `ThirdPartyProfileRouter` | Routes tagged 3rd-party DB lines to the owning profile | Active |
| `ProfileLogRouter` | Legacy JUL→SLF4J bridge handler | @Deprecated |
| `ProfileThreadContext` | Legacy MDC wrapper for routing | @Deprecated |
| `ProfileLogContext` | Legacy subscriber registry | @Deprecated |

**Migration Status:** Phase 1–4 Complete. Legacy classes marked `@Deprecated` with migration guidance. Full MDC bridge removal planned as Phase 4.5.

### Boot Ordering (DB before Node)

A node opens its JDBC connection during initialization, so its application-managed database
(MariaDB / PostgreSQL) must be up first. This is enforced at two levels:

1. **Boot-order gate** — `NodeModule.start()` (multi-node path) triggers the database auto-start
   (`DatabaseStartup.startAutoStartedDatabases()`, idempotent) and blocks — bounded at 120 s — on
   the auto-start routine finishing (`DatabaseStartup.awaitAutoStartedDatabasesReady`) before it
   starts any autostart node. The ServiceLoader list orders `DatabaseModule` before `NodeModule`
   as defense-in-depth.
2. **Per-node check** — `Signum.doInitialize()` (Step 2.75) verifies, right before the JDBC
   connection, that the node's linked server database is running
   (`DatabaseStartup.isDatabaseReachable(link)`). If it is not, the node fails fast with an
   actionable `NodeStartupException` naming the link (SQLite / no linked DB is a no-op).

The node module stays free of database-profile knowledge: it only reads its node profile's
`databaseProfileLink` string and calls the `DatabaseStartup` facade. All "how does a database
start / is it up" logic lives in the database module (`DatabaseAutoLifecycle`).
