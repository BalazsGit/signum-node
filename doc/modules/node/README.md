# Node Module — Configuration Resolution

## Overview
The Node module is the core blockchain component. It manages profiles, lifecycle, networking, block processing, and mining.

## Configuration Resolution Chain (3-layer)

Node configuration is loaded per key, the highest layer wins:

```
L0: Hardcoded defaults
        Props.java (Prop.getDefaultValue) — never materialized to disk

L1: User-editable layer (F7)
        conf/node/profiles/default.properties
        auto-created at first start, never overwritten by the classpath sync;
        an active line overrides L0 for EVERY profile

L2: Profile file (GUI-editable)
        conf/node/profiles/{profileName}.properties
        active lines override L0 and L1
```

The single loading path is `EffectiveNodeProps` (headless SSOT):

- runtime: `Signum.loadPropertiesForProfile` → `EffectiveNodeProps.loadEffective`
- GUI "Default" baselines (edit / delete / reset / clone diff):
  `EffectiveNodeProps.baselineValue`

Both template and profile files are optional — deleting any layer degrades
gracefully to the layers below (worst case: pure L0).

Logging configuration follows the same model: hardcoded logging defaults (L0,
`NodeLoggingProfile.getDefaults`) ← `conf/node/logging/default.properties`
(L1, user-editable, F7) ← the logging profile file (L2). The merge lives in
`ConfigurationUtils.loadEffectiveLoggerProfile`; the read-only "effective view"
composition is `EffectiveProfileResolver` + `LoggingProfileManager`.

### Per-Node File Log

Every running node writes its own log file via the isolated Log4j2 node
context's RollingFile appender:

```
{node.fileLog.dir}/{profileName}.log    (default: logs/node/{profileName}.log)
```

The log directory is a **relative** path (portable across disks) and lives
**outside** the configuration tree: `logs/node/` (system-level: `logs/system/`).
SSOT: `application.utils.config.LoggingPaths`.

Configurable rotation (L0/L1/L2 keys, shown in the Logging GUI):
`node.fileLog.enable`, `node.fileLog.dir`, `node.fileLog.level`,
`node.fileLog.size` (rollover size, default `10MB`), `node.fileLog.max`
(rolled files to keep, default `5`). The appender attaches on node start
and detaches on stop/dispose.

## Logging Architecture

The Node module uses the centralized logging framework (`ModuleLogger` hierarchy) for all log output:

### Active Components

| Class | Role |
|-------|------|
| `NodeLoggingProvider` | Provides node-specific logging presets to `LoggingProfileManager` |
| `NodeLoggingProfile` | Defines node module log levels, appenders, patterns |
| `ProfileLogger` | Per-profile logger instance held by each `NodeCoreContext` |

### GUI Console Integration

| Component | Subscribes To | Purpose |
|-----------|--------------|---------|
| `SystemConsoleSubscriber` | `SystemLogger` | Displays all logs from all modules/profiles |
| `ProfileConsoleSubscriber` | `ProfileLogger` | Displays logs for a specific node profile only |
| `NodeConsolePanel` | Both above | Tabbed console view in GUI |

### 3rd-Party DB Line Routing (MDC / `ThreadContext`)

The JVM-global 3rd-party DB loggers (HikariCP, jOOQ, JDBC drivers) are level-gated
under the **System** scope, but their LINES are routed to the owning node profile so
each profile's DB chatter shows on its own console:

| Component | Role |
|-----------|------|
| `ProfileLogMdc` | SSOT wrapper over the log4j2 `ThreadContext` tag (`signum.profile`) |
| `ProfileAwareThreadFactory` | Tags each of a profile's HikariCP pool worker threads with the profile at creation |
| `ThirdPartyProfileRouter` | Global-context appender: reads the tag, forwards a scope-stamped copy to the owning `ProfileLogger` |

A tagged line reaches the profile console AND the System Console (keeping the profile
tag); untagged lines and driver threads outside the pool stay in the System console.
No level policy changes (the 3rd-party levels remain under System).

### Deprecated (Legacy Bridge)

The following classes are marked `@Deprecated` and retained for backward compatibility during the SLF4J→JUL bridge migration period:

- `ProfileLogRouter` — JUL handler that routes events to profile contexts
- `ProfileThreadContext` — MDC wrapper for thread-local routing
- `ProfileLogContext` — Legacy subscriber registry per profile

New code should use `ProfileLogger` directly (constructor injection) rather than relying on MDC-based routing.

### Diagrams

- **[architecture.puml](./architecture.puml)** / **[architecture.mmd](./architecture.mmd)** — Component diagram including logging framework
