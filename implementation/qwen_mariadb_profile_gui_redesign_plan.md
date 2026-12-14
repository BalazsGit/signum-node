# Qwen implementation guide: MariaDB profile GUI and lifecycle modernization

## 1. Purpose and delivery contract

Redesign the MariaDB **profile** experience to match the existing Node/profile
experience as closely as appropriate, while retaining MariaDB-specific behavior.
Rebuild MariaDB/profile/Configuration as a set of topical, dependency-aware
sections using the MariaDB installation wizard's already implemented interactions.
Add a read-only MariaDB Assignments view comparable to SQLite's. Replace
wizard-step-named persisted MariaDB status with meaningful domain facts. Add an
optional code-controlled port-conflict presentation to the Node and MariaDB
wizards.

**Release assumption (user decision):** this is the first release. There are no
released MariaDB profiles to migrate and no backward-compatibility requirement
for the current development-only step fields. Do not implement legacy JSON
readers, migration, dual writes, compatibility adapters or a migration UI. The
preserved legacy **GUI source** in section 3.4 is a separate requirement and does
not imply compatibility with its former persistence format.

**Process decision (user decision):** only one application process may use the
same managed data directory at a time; enforce this at startup. This is separate
from external-file change detection, and does not prevent manual file editing.

This is an implementation guide, not permission to change unrelated subsystems.
Read `CLAUDE.md` and the current code before editing: the working tree already
contains substantial unfinished work. Integrate it; do not reset, discard,
overwrite or commit the user's changes. Do not touch consensus/protocol code or
`implementation/logging-implementation.pdf`. Do not create a Database/MariaDB
application logging profile: MariaDB server logging stays in the server console;
HikariCP, jOOQ and JDBC loggers are System scoped.

Implement in the phases below, each independently buildable and reviewable. The
user will later ask Copilot to independently review and test the implementation,
then perform their own manual review. For each phase provide changed paths,
behavior, tests with actual results, unresolved risks and any skipped checks.
Do not claim a live-server or visual test unless it actually occurred. Do not
commit unless the user explicitly requests it.

`implementation/qwen_mariadb_wizard_databases_users_instructions.md` is a
historical guide to the earlier wizard work, not an instruction to reimplement
it. For this redesign, current source and behavior establish the baseline and
this guide governs the requested changes. In particular, do not restore the
retired step fields or older provisioning/retry behavior from that document.

### Acceptance principles

1. Node parity means the same interaction and visual language, not copying a
   Node-only action into MariaDB. Existing server, console and database semantics
   are preserved.
2. No implicit start, install, initialization, server mutation or profile write
   merely from opening/selecting a tab, constructing a component, searching or
   changing appearance. A bounded, read-only local identity probe is permitted
   for lifecycle status as specified in section 3.1; it must not start a server.
3. Use server-observed data as authority after a successful read where
   appropriate; otherwise show saved data as such. Lifecycle identity can be
   probed automatically as specified below; reading databases, users and grants
   requires explicit refresh. Never present unknown as empty, stopped, installed
   or successful.
4. Preserve data on every error and report partial operations accurately. Never
   log, expose in tooltips, include in search results or put secrets in artifacts.
5. Accessibility, live theme/font changes, keyboard interaction, narrow layouts
   and mouse/touchpad scrolling are part of the feature, not follow-up polish.

## 2. Current code: inspect before refactoring

Paths are relative to the repository root.

| Area | Current implementation / important constraint |
|---|---|
| Node reference | `src/application/module/node/gui/NodeProfilePanel.java`, `NodeInfoBar.java`, `NodeToolbar.java`, `configuration/NodeConfigurationPanel.java`, `configuration/NodeLoggingPanel.java`, `NodeConsolePanel.java`. Reference exact behavior, action icons, spacing, state and search rather than inventing a parallel style. |
| MariaDB container | `src/application/module/database/gui/MariaDBPanel.java`: lazy profile tabs, create/delete/rename/order, placeholder replacement, discovery and dispose. Avoid regressions or starting a server during lazy load. |
| MariaDB profile | `MariaDBProfilePanel.java`: info bar + toolbar + Console/Configuration. Currently the Configuration tab directly wraps `MariaDBLegacyProfilePanel`; many host APIs delegate to it. Do not break the `DatabaseEnginePanel` contract. |
| Server lifecycle | `MariaDBServerTasks.java`, `MariaDBToolbar.java`, `MariaDBStateIcon.java`, `MariaDBInfoBar.java`, `MariaDBConsolePanel.java`, `MariaDBLogFollower.java`. Existing states include `PORT_IN_USE` and `UNVERIFIED`; instance identity matters, a port listener is not proof this profile is running. |
| SQLite assignments | `src/application/module/database/gui/SQLiteConfigurationPanel.java` and `SQLiteDatabaseAssignmentPanel.java`: engine-level Profiles/Assignments tabs, a read-only table, details, search, per-occurrence highlighting, counter and navigation. Do not assume its SQLite path matching works for MariaDB. |
| Wizard sections | `DatabaseInstallationStep.java`, `MariaDBInitializationStep.java`, `MariaDBDatabasesStep.java`, `MariaDBUsersStep.java`, `MariaDBSummaryStep.java`, `WizardContext.java`. The installation and initialization steps currently embed `MariaDBLegacyProfilePanel` in `DOWNLOAD_ONLY`/`INITIALIZE_ONLY` modes; they are not yet independently reusable wizard components. |
| MariaDB model | `src/application/module/database/profile/MariadbProfile.java` reads/writes `profile.json`, `my.ini`, download/install metadata, created databases/users and grants. `step1Completed`, `step2Completed`, `step3Completed`, `isReady` are mutable and persisted; `toJsonObject()` conditionally emits some fields based on those flags. Inventory **all** readers and writers, including `MariaDBPropertiesModel`, lifecycle tasks, wizard, service and tests. PostgreSQL has its own similarly named fields; it is not in scope. |
| Server operations | `MariadbProvisioningService.java`, `MariadbSqlIdentifiers.java`, `MariaDbConnectionReferences.java`, `node/profile/MariaDbUserReferences.java`. Existing service methods such as `listDatabases`, `listUsers`, and `testAdminAccess` call `ensureInstanceRunning`; simply calling them on tab open would start a server. They require explicit user intent or a new non-starting read path. |
| Port warnings | `node/profile/ProfileConflictDetector.java`, `node/gui/wizard/ConflictHighlighter.java`, `NodeConfigurationStep.java`, `MariaDBInfoBar.java` and `MariadbProfile.inspectInstance()`. Existing Node conflict detection covers Node resources, not cross-module socket ownership. MariaDB info bar currently compares other configured MariaDB profiles by port. Do not weaken existing start-time guards. |
| Shared UI | `SearchMatchPanel`, `SearchMatchLabel`, `RowTablePanel`, `TableUtils`, `HelpButton`, `HelpDialog`, `ConfigurationUtils`, `ProfileActionIcon`, `GuiIcons`, `GuiColors`, `GuiConstants`, `ResponsiveToolbarScrollPane`, `WizardScrollPane`, and existing value-state helpers. Reuse/extract shared behavior where it really matches. |

Inspect the current tests alongside each area, especially
`MariaDBProfilePanelSectionsTest`, `MariaDBPanelLifecycleTest`,
`MariaDBToolbarStateTest`, `MariaDBServerTasksTest`, `MariaDBConsolePanelTest`,
`MariaDBInitializationPanelTest`, `MariadbProfileInstallationTest`,
`MariadbProfileSelectiveConfigTest`, `MariadbProvisioningServiceTest`,
`MariaDBDatabasesStepTest`, `MariaDBUsersStepTest`, `MariaDBSummaryStepTest`,
`MariaDBProfileWizardStepsTest`, `SetupWizardDialogLayoutTest`,
`SQLiteConfigurationPanelTest` and relevant Node configuration/conflict tests.
The current source is the authority if this inventory has changed.

## 3. Target GUI and interactions

### 3.1 Profile shell

- Preserve the outer profile tabs, onboarding, lifecycle toolbar, info/status bar
  and Console/Configuration sections. Make their layout, tab policy, responsive
  horizontal header behavior, separators, margins, scaled icon sizes and hover/
  disabled/busy states consistent with Node/profile. Provide equivalent accessible
  names, tooltips and help where applicable.
- Lifecycle action meanings remain MariaDB-specific. Derive action enablement and
  spinner from the same authoritative task state, not selected tab or a socket
  alone. `PORT_IN_USE` and `UNVERIFIED` must remain distinguishable; never enable a
  destructive stop against an unverified/different server. Marshal UI updates to
  the EDT. Dispose listeners, timers, workers and log subscriptions exactly once.
- Preserve automatic status discovery without starting a server. On profile
  activation and relevant lifecycle changes, schedule a bounded, read-only
  identity probe off the EDT, reusing the existing `inspectInstance()` contract
  where appropriate. It may make a short local JDBC/socket connection to verify
  identity, but must not call `ensureInstanceRunning`, start/stop an instance,
  alter data, fetch grants, or write profile files. Use the existing managed
  local endpoint and connection timeouts; do not extend this into scans of
  remote hosts. The UI shows checking/unknown until the result is available,
  not a fabricated stopped or running state.
- Coalesce duplicate probes and guard results with profile identity and a
  generation/version so a late probe cannot replace a newer lifecycle state,
  another profile's result or a disposed panel. Authentication, I/O, timeout
  and identity mismatch remain distinct from a confirmed stopped server; report
  safe contextual feedback without credentials. Refresh explicitly after a
  failure; never continuously reconnect on keystrokes or theme changes.
- Keep server stdout/error-log forwarding and Java-relevant lifecycle messages in
  the existing console. Do not add a logging tab or change its command semantics.
  Avoid replacing shared helpers globally merely to restyle one component.
- Retain the last requested behavior for the Summary password-eye button: no
  gray rollover background; preserve tooltip, icon, masking and click behavior.

### 3.2 Configuration sections, not a wizard

Build a single vertically scrollable Configuration surface with topical titled
panels, **not** legacy Step 1/2/3 UI or a second wizard. Each section has a clear
title, short contextual explanation and appropriate `?` help. Keep one coherent
global search/filter toolbar and avoid nested scroll panes that trap wheel or
touchpad gestures. If an inner panel must scroll, propagate wheel events to the
outer viewport when the inner viewport reaches its boundary; never prevent the
outer page from being reached.

Suggested order and minimum responsibilities:

1. **Installation / version**: selected/installed version, OS/architecture,
   path and explicit download/install/retry action and progress. Detect missing,
   incomplete or conflicting artifacts; do not overwrite an existing data
   directory or silently upgrade. An explicit action is required.
2. **Instance configuration / initialization**: `my.ini` parameters, port,
   data directory, add/remove parameter, per-row info and applicable edit/reset/
   save controls. Preserve unmanaged entries and formatting; only make a change
   when saved. Initialization is an explicit action with existing data safety
   confirmation. Reinitialization must never be implied by rendering or refresh.
3. **Admin access**: account and masked password, explicit eye toggle and explicit
   connection test. Clearly indicate whether testing may start the instance. For
   Configuration prefer a non-starting test; starting, if provided, must be a
   separate, explicit action. Do not expose secrets in status/errors/search.
4. **Databases**: wizard-equivalent list, row state, add/rename/delete only where
   current supported semantics and safety checks permit. Display pending vs
   saved/server-observed state and partial failures. No unrequested destructive
   operations, no silent fallback to a local success.
5. **Users and permissions**: selected `username@host` is always visible with its
   own permissions. Reuse wizard add, selection, grant, save, delete,
   confirmations and reference/DEFINER safety checks. Query server grants on
   explicit refresh if reachable and authorized; preserve unknown/additional
   scopes and never replace them with guessed JSON contents. Server-success /
   JSON-failure is a partial failure and needs reconciliation.

Respect the user's existing wizard UX: per-user unsaved asterisk, separate
permissions saved/unsaved indication, informative `?` icons, add/trash icon
placement, independent permissions, search and status colors. Do not offer
username rename in the GUI just because the server may support it. Keep the
wizard's existing primary-connection behavior and password rules.

#### Availability matrix

Render section headings consistently; show the body when the prerequisites below
are known to hold. Otherwise show a short disabled/placeholder explanation and
the action needed. Do not hide existing user data merely because the server is
temporarily unavailable.

| Section/action | Required evidence | Offline / uncertain behavior |
|---|---|---|
| Installation | A valid profile target | Visible even when not installed; no download automatically. |
| Instance configuration | Verified usable installation for initialization; saved `my.ini` may be inspected independently | Show saved data read-only if verification fails; explain missing/inconsistent artifacts. |
| Initialize | Verified installation and explicitly validated writable target | Disabled while busy or identity/data-directory safety is uncertain; never reinitialize automatically. |
| Admin, Databases, Users | Known initialized instance for server actions | Show saved snapshot with source/staleness; mutations require verified identity and appropriate explicit user action. |
| Live query/save | Verified identity + required privileges + no incompatible in-flight action | Keep unsaved edits; show exact sanitized error and retry. |

Recompute when install/init/config/server state or an explicit refresh completes,
when a profile changes, and when external changes are detected as specified in
section 5.3. Revalidate/repaint on the EDT. A stale asynchronous result must
never overwrite a newer edit, another profile or a disposed panel.

### 3.3 Search, state, icons and help

- Use `SearchMatchPanel` and existing match-label/table rendering patterns. Search
  the visible, non-sensitive row labels/values: mark **each occurrence**, maintain
  accurate `current/total`, previous/next chevrons, Enter navigation with wrap and
  scroll the active match into view. Empty/no-match/filtered/collapsed sections
  have correct counters and do not leave stale highlights. Never match passwords.
- Reuse Node's standard toolbar styling, icon glyphs, gaps, cursor, tooltips,
  disabled/busy semantics and help popups. Use the existing plus, trash, refresh,
  save, reset, question and eye helpers; do not hardcode icon colors or sizes.
  Rebuild/recolor icons correctly after font or theme changes.
- Preserve `GuiColors`-based default/saved/unsaved/applied or server-state
  conventions where those states actually exist. Labels and values must agree;
  show the same dirty marker/filter behavior as the appropriate reference.
  Explain meanings in the state legend; do not call offline cached data
  server-verified. Keep identity (`username@host`) visible while editing grants.
- Provide keyboard focus, accessible name/description for icon-only actions,
  tooltips and visible feedback independent of color. No magic fixed-width content:
  exercise 400 px width, long values/errors, scaling and dark/light themes.

### 3.4 Reuse without wizard coupling or live legacy duplication

Do **not** embed the entire wizard or share/reparent a single Swing component
instance between screens: Swing components have one parent, and each editor needs
its own drafts, listeners and lifecycle. Extract focused reusable panels/models
from the wizard and/or legacy editor, then let wizard adapters and Configuration
each construct their own instance with explicit dependencies and host callbacks.
Keep `WizardContext` and Next/Finish semantics in wizard adapters, not in the
shared domain or database module. Shared code must not silently persist on
construction or on `onEnter`.

The legacy source is explicitly retained as a **backup/reference**, not a second
active writer or an unreachable copy of newly duplicated code. First identify the
smallest safe extraction of its download/initialization content, since both
wizard steps currently instantiate it. After shared components replace those
live paths, retain the legacy class in its current repository location as a
reference unless an existing, reviewable entry point still requires it; document
which callers remain. Its source may be adapted as needed to compile against
the new model: retaining it as inspiration does not require old step-based
model APIs or data compatibility. Do not delete it, duplicate a giant snapshot,
expose it as a new GUI option, or leave two active implementations silently
mutating the same profile. No blanket file rename: its public type and tests
currently have callers.

After the new paths are stable, the independent Copilot review and tests have
passed, and the user has accepted the result, propose a separate cleanup of
obsolete legacy code. First inventory remaining callers, wizard dependencies
and tests; remove only code proved unused or superseded, preserving the shared
components and behavior. Obtain approval for that cleanup; do not delete the
reference class during this implementation.

## 4. MariaDB Assignments

Recommendation: match SQLite's **engine-level** Assignments tab (beside the
MariaDB Profiles view), covering all discovered MariaDB profiles; optionally
filter to the currently selected profile without hiding other matches. Preserve
profile-tab lazy loading and tab order. An empty MariaDB engine still needs an
understandable empty state. This is an inspection view: assignments are edited
in the consuming module/profile configuration, not here.

Suggested columns: `MariaDB Profile`, `Database`, `Assigned Module Profile`;
details may include a non-secret endpoint and whether the relationship is
confirmed, inferred or ambiguous. One row per actual database/consumer pairing;
show a clear empty state or unassigned database row where appropriate. Use the
SQLite table helpers, hover, details icon, full search/highlight/navigation and
refresh conventions; no password or full credential-bearing JDBC URL in the
table, search, tooltip, help or logs.

### Relationship and truth rules

1. Read the actual saved Node configuration and connection-link metadata
   separately. Node configuration is resolved through `EffectiveNodeProps` and
   `Props` defaults; server-engine links use `ProfileConfig`'s
   `databaseProfileLink` in `profiles.json`. The Node editor currently persists
   link changes immediately even while its URL/link tuple is shown as unsaved.
   Thus an on-disk link can describe an editor change while the saved effective
   URL still describes the previous connection. Do not assume the two files
   change atomically or silently infer that the link is applied or running.
   Display the persisted link and a sanitized endpoint/database derived from
   the saved effective URL, with their sources; if they disagree or consistency
   cannot be established, show an unresolved/mismatch state rather than a
   confirmed database/consumer pairing. In-memory edits not
   present on disk must not be presented as saved facts. Do not change Node
   save/apply semantics as part of this display. Today Node is the known
   consumer; do not invent entries for modules with no database mechanism.
2. A database server can host multiple schemas and users and multiple profiles
   may target the same endpoint. An identical port, database name, user name or
   `localhost` string alone is **not** a unique identity. Prefer a persisted,
   explicit profile link if the existing implementation actually provides one.
   Otherwise resolve a normalized MariaDB endpoint **and** database name against
   known profile metadata. Even a unique endpoint/database match is inferred,
   not proof of an explicit profile assignment; label it accordingly. Mark a
   row confirmed only when an authoritative explicit link is still valid and
   agrees with the saved effective endpoint and database. Confirmed means
   consistent persisted configuration, not proof of the connection actually
   used by a running Node.
   Distinguish aliases, wildcard bind, external/custom endpoints,
   IPv6, default/explicit ports, query options, URL-escaped names, case-sensitive
   schema behavior and multiple candidate profiles. Do not invent DNS equivalence
   or rely on username as a profile identifier.
3. Unsupported/ambiguous URLs and unreadable/malformed profiles are reported as
   unresolved with a useful warning, not silently counted as no assignments.
   A best-effort helper that scans only usernames is useful for deletion warnings,
   but is not a sufficient assignment resolver. An unlinked remote endpoint must
   not be assigned to an arbitrary local profile. No server login is needed to
   enumerate saved assignments.
4. Create a testable read-only resolver with injected roots/repositories and
   explicit error results. `ProfileConfig.load()` is not a read-only API: it can
   create defaults and migrate metadata. Do not call it, directly or indirectly,
   for this view without a genuinely read-only path. Reuse an existing safe reader
   if available; otherwise add a focused reader for the canonical metadata
   format, without migration or success-shaped defaults on read errors. Read
   each source once per refresh, no I/O on the EDT, no writes or creation while
   inspecting. Refresh after relevant profile/link changes and when the view is
   selected; coalesce work, preserve query/selection, and ignore results from
   stale generations/disposed views.
5. Do not turn this read-only display into authority for delete/rename safety
   until the underlying resolver is proven complete and its existing callers'
   failure handling is explicitly updated. Incomplete scans must never authorize
   a destructive operation.

## 5. Domain state and JSON persistence

### 5.1 Model: facts, observation and derived capabilities

Do not replace `step1Completed` with another misleading duplicate boolean such as
`downloaded=true` that can become inconsistent with files. Separate:

- **Persisted facts**: profile identity; installed/downloaded version and
  relevant OS/architecture/binary path when known; configuration location;
  initialization completion recorded only after a successful operation; existing
  stored database/user/grant records and other existing metadata. Reuse current
  fields where meaningful. A downloaded archive may have been deleted after a
  successful installation: archive presence is not the definition of installed.
- **Observed evidence**: actual usable binaries/config/data artifacts, runtime
  server identity and any explicit server query. Check the real layout and
  platform-specific executables. `my.ini` presence, an open port, and a
  non-empty data directory individually do not prove successful initialization.
- **Derived state/capabilities**: unknown, not installed, installed but not
  initialized, initialized/offline, running/verified, port-in-use,
  unverified/inconsistent, busy and failure as applicable. Derive eligibility
  for initialization, start, admin tests and server edits separately. A usable
  initialized server need not have an application user or database to be
  startable; do not conflate instance startability with provisioning completion.
  Preserve correct external lifecycle behavior while changing internals.

Introduce a small immutable domain snapshot and resolver only as necessary;
keep filesystem/process inspection out of Swing. State outcomes must retain
source/evidence and an explicit `UNKNOWN`/`INCONSISTENT` state. Read-only
observation must never start/stop a process or mutate JSON, `my.ini` or the
database. A successful explicit install/init updates facts **after** success;
partial failure/cancel keeps prior evidence, reports actionable recovery and
cleans up only artifacts owned by that operation.

### 5.2 Contract and example shape

Preserve the currently required generic profile data and its consumers:
credentials, `createdDatabases`, `createdUsers`, `databases`, grants, URL and
other unrelated keys may coexist in one file. Use a single clean first-release
schema; do not introduce a schema-version field solely to support a nonexistent
migration. Example (illustrative, exact fields must be justified by the model):

```json
{
  "installedVersion": "11.4.0",
  "downloadedVersion": "11.4.0",
  "binaryFolderName": "mariadb-11.4.0",
  "instanceInitialized": true
}
```

`instanceInitialized` is a durable record of a successful initialization, not
proof that files are still intact or that the server is running. Absence or a
contradiction is unknown, not automatically false. Do not persist derived
`isReady` as an independent authority. Persist no transient busy/running status.
Do not invent download booleans unless they represent an independently verifiable
fact with a defined lifecycle. Avoid storing new absolute machine-specific paths.

### 5.3 First-release cutover and persistence guarantees

1. Inventory all readers and writers of `step1Completed`, `step2Completed`,
   `step3Completed` and `isReady`, including runtime, GUI property model,
   provisioning service, wizard and tests. Replace them together with the new
   facts/capabilities and remove the retired JSON fields, setters/getters and
   step-based dependencies from the active model. No legacy profile conversion
   or compatibility logic is required. Scope this to MariaDB; PostgreSQL is
   unaffected.
2. Update test fixtures to the new schema, using isolated temporary files. Test
   actual creation, install, initialization, save/reload and partial failures.
   Do not add tests or production branches just to support the retired schema.
3. This release decision does **not** authorize deletion or automatic overwrite
   of existing files on the developer's machine. Do not rewrite profile data on
   read, discovery or tab activation. Respect existing create/overwrite
   confirmations and fail explicitly on unexpected existing paths; leave their
   contents alone. Do not modify real developer profiles as part of tests.
4. For current-format files, preserve unrelated fields that share the JSON
   document, current credentials and filesystem permissions. Surface malformed,
   unreadable or inconsistent current data; never silently replace it with an
   empty success-shaped profile. A read-modify-write must not overwrite
   concurrent application changes.

#### Process ownership and coordinated write protocol

The managed `profile.json` has multiple current writers: `MariadbProfile` and
the generic `ServerDatabaseProfileWizard` are known examples. Inventory all
others, including create/rename/delete paths, before cutover. Introduce one
small profile-metadata repository/write coordinator shared by every
**application-managed MariaDB** read-modify-write path. Preserve the generic
wizard's PostgreSQL behavior and public contract.

**Startup ownership:** use one process-lifetime OS-backed ownership lock per
shared managed root rather than a cross-process lock for each profile write.
Determine the actual shared roots from the current `PathUtils` layout and
supported configuration, including a custom configuration root where it may be
shared independently. Resolve existing paths and aliases to the same identity;
if a supported entry point can share any managed root, it must acquire that
root's lock too, in a deterministic order. Two distinct non-overlapping roots
remain independent. Do not claim protection for arbitrary external database
paths or tools that do not participate. If canonical identity, lock support or
exclusive ownership cannot be established, fail explicitly without accessing
shared state; never rely solely on a PID or delete a seemingly stale lock file.
Use stable non-secret lock files, release handles on normal exit and failed
startup; process termination must allow the OS to release ownership.

Inventory GUI, headless, `profile` CLI and other supported launch paths before
implementing. Split subprocess identification from main-process initialization:
JCEF renderer/utility/GPU subprocesses must take their documented fast path and
must not acquire the application lock. For the main process acquire ownership
before any access that can mutate a shared root, including `ProfileCli`
dispatch, logging setup/migration and JCEF browser initialization.
`JcefProcessBootstrap.bootstrap()` currently runs `CefGuard.evaluate()`, which
may write browser settings and the guard marker; invoking that full browser path
before ownership is therefore unsafe. Restructure the order without delaying the
JCEF subprocess path. Preserve `--help` and other genuinely non-mutating early
exits without starting the kernel. The current restart spawns the replacement
before the old process exits: implement a bounded, explicit restart handoff in
which the replacement waits for ownership after the old owner finishes, rather than immediately
failing as a duplicate or accessing the data concurrently. Normal duplicate
launches fail promptly with an actionable GUI/headless message and nonzero
status. Keep spawn failure visible and do not release ownership while the old
process can still mutate shared data. Test restart timeout/failure explicitly.

1. Serialize in-process metadata mutations per canonical profile identity
   across all writer instances, including rename/delete as appropriate. Do not
   add separate cross-process per-profile locks: startup ownership already
   excludes cooperating application processes from the same managed roots.
   Never hold a metadata lock on the EDT during I/O.
2. Under the in-process coordinator, re-read and parse the current file, validate
   schema and expected revision/snapshot, merge only intended changes, and
   reject stale or incompatible writes with a visible reload/retry choice.
   Recheck after a user confirmation if another action could have changed the
   file. Never write a stale full-object snapshot over unrelated fields.
3. Prepare the replacement in the same directory with restrictive permissions/
   ACLs **before writing any secret-bearing bytes**, preserve required target
   attributes, flush as supported and perform an atomic replacement. If atomic
   replacement or necessary protection cannot be guaranteed by the filesystem/
   provider, fail closed with the original intact and an actionable message; do
   not silently fall back to a non-atomic replacement.
   Clean only the operation's own temporary file. Publish the new in-memory
   state only after the commit is known to have succeeded.
4. Ownership excludes only participating application processes, not external
   editors or non-cooperating programs. An external writer can still modify a
   file between revision check and replacement: a hash/timestamp check cannot
   close that race. Detect an already changed source before saving, preserve the
   draft and offer an explicit conflict resolution. Tell users not to write
   the same file concurrently during save; do not promise lossless protection
   against non-cooperating writers.
5. Keep locks around short metadata transactions, not long network calls or
   confirmation dialogs. Revalidate the snapshot before a subsequent metadata
   commit. Server DDL and JSON updates cannot share a file transaction: use
   section 5.5's explicit partial-success and reconciliation rules.

Test generic-wizard vs profile in-process updates, stale drafts and
rename/delete coordination; verify neither in-process writer's update is lost.
Separately test two real application processes using isolated temporary roots:
same root rejects the second without mutation; independent roots work; aliases,
custom config roots and supported CLI entry points cannot bypass ownership;
normal exit, crash and failed startup release it; JCEF subprocess handling and
restart handoff remain functional. Verify a rejected duplicate cannot run the
browser-process `CefGuard` or change browser settings/marker, while JCEF
subprocesses still reach their fast path. Do not touch the user's live instance.
Test unsupported atomic replacement, unwritable locations, restrictive temp
permissions, cleanup and original/replacement complete JSON after interruption.
Inject external edits before save and at the read/commit boundary; test detected
conflicts and explicitly document the unavoidable latter race, without asserting
that ownership controls an arbitrary external editor.

#### External changes and draft refresh

- Enumerate the actual locally edited inputs for each section, including
  `profile.json` and managed configuration such as `my.ini`, and the sources
  behind Assignments. Treat server-observed databases/users/grants separately:
  re-read them only on explicit refresh or a completed relevant action.
- Off the EDT, read fresh local state when a profile/configuration view is
  opened or reactivated, on explicit Reload, and before saving. Coalesce
  overlapping checks and discard stale results; do not create missing files
  during inspection. Read-only refresh must not use a constructor that creates
  or changes the profile. A filesystem watcher is optional, not the sole
  correctness mechanism; no polling or watcher framework is required.
- If clean, update the affected view and capability state from fresh validated
  data. If dirty, keep the exact draft and its baseline, visibly flag the
  changed source, and offer Cancel, Reload and discard, or Reload and reapply
  the draft. Confirm each destructive choice; never silently merge or discard.
  For reapply, retain the edited values in memory, load and validate the fresh
  source, then explicitly reapply only the user's edited fields as an unsaved
  draft against the new baseline. If the read or validation fails, retain the
  original draft and baseline unchanged and report the error. Warn that edited
  fields may replace external changes on a later save; the user reviews and
  explicitly saves them. Do not
  expose passwords in the prompt or store the draft in a separate file. Recheck
  the source after the decision and repeat conflict handling if it changed;
  validate prerequisites and server state again before any server operation.
  Before saving, compare the baseline against the current source and refuse a
  detected conflicting save until the user resolves it. A detailed comparison
  view is optional; do not require a generic diff or automatic merge framework.
- Missing, malformed, unreadable or replaced files are distinct from an empty
  valid configuration. Preserve drafts and last known data with a clear stale/
  error indicator; offer retry and do not rewrite or recreate files on refresh.
  Maintain profile isolation, search and selection where practical. Surface
  errors without exposing credentials.
- Test external edits, deletion, malformed/unreadable data and replacement on
  activation and explicit reload, both clean and dirty; verify save conflict,
  discard, cancel, explicit reapply with overlapping and non-overlapping edits,
  a second external change during the choice, password masking, asynchronous
  result ordering, unchanged server-refresh behavior and no writes during
  inspection.

### 5.4 Recovery of unknown or inconsistent current state

An `UNKNOWN` or `INCONSISTENT` state must have a usable, non-destructive
**Review and repair** path, not merely a disabled panel:

1. Show a concise sanitized explanation, evidence source and the affected
   capability. Keep existing configuration and cached databases/users visible
   as unverified, without treating them as server truth. Provide **Retry
   inspection**, including a bounded read-only local identity check, and a way
   to review the saved version, selected config and data-directory paths.
2. Distinguish an actually incomplete installation/initialization from missing
   or contradictory evidence. For an incomplete new profile, offer the normal
   explicit install/initialize action only after the usual data-directory and
   identity safety checks. Never suggest reinitializing an existing or
   ambiguous data directory as automatic repair.
3. For an initialized profile that cannot currently be verified, preserve its
   recorded facts and all metadata. Allow a user to resolve prerequisites, then
   retry; for example, the user may bring the correct instance online separately
   and request a read-only
   authenticated identity check. Never start, adopt, stop or modify an
   unverified/different server as a side effect of recovery.
4. Once sufficient authoritative evidence is available, refresh the derived
   state without changing saved metadata merely because inspection succeeded.
   If a correction to persisted data is needed, show the proposed change and
   require an explicit save. Do not turn a user assertion alone into verified
   server identity. If verification is impossible, retain the original state,
   explain the limitation and provide documented backup/support guidance.
5. Restrict only operations that require unresolved evidence. Do not block
   unrelated safe inspection. Before a server mutation that requires a matching
   JSON update, ensure the metadata is writable and its schema is supported;
   this preflight is not a transaction and section 5.5's partial-failure path
   remains mandatory.

Test successful reconciliation with a verified fake server, offline retry,
wrong instance/credentials, genuinely uninitialized profiles, ambiguous
artifacts, explicit confirmation/cancellation, read-only/corrupt
metadata, and recovery after correcting the underlying issue. Assert no
initialize, start, stop, server mutation or profile write happens on inspection.

### 5.5 Database/server synchronization and rollback boundaries

SQL DDL, server grants and JSON file writes are not one atomic transaction. Use
existing `ProvisioningResult` / `serverMayHaveChanged` semantics. If the server
operation succeeds but local persistence fails, report precisely which side may
have changed, preserve the draft, offer an explicit server re-read/reconcile,
and do not claim a full rollback. Avoid retries that can rotate a password or
repeat a destructive command without checking. Preserve server-only privileges,
additional scopes, database identity and `user@host` distinctions.

## 6. Optional port-conflict visualization

### 6.1 Scope and switch

Provide a single clearly named **code-level** feature flag, default enabled,
with an injectable override for tests. This is presentation only: no new user
configuration key/UI toggle and no modification of port reservation, validation
or start-time enforcement. When disabled, the relevant wizard fields, tooltip,
fonts, validation and interactions behave exactly as before.

Apply to Node wizard API/P2P/WebSocket port inputs (respect whether each listener
is enabled) and MariaDB wizard instance port editor. The MariaDB initialization
editor is currently embedded from legacy code; wire the shared extracted
component so both wizard and Configuration can use the same domain result,
without introducing a new independent conflict detector.

### 6.2 Semantics: configured vs actually occupied

- Show **strikethrough on the port number** for a verified current conflicting
  listener/claim, with a tooltip listing known `Module/Profile`, listener type
  and verified state. Preserve the editable text, caret, selection, validation
  colors, current font attributes and accessibility. For typed text the chosen
  Swing implementation must actually render strikethrough in the editable
  component; setting an HTML label or renderer alone is insufficient. Tooltip
  must remain available without blocking editing. Restore normal typography and
  existing validation tooltip on resolution or when feature is disabled.
- A stopped profile that merely *configures* the same port is a potential
  conflict, not a currently occupied port: report it separately as configured,
  without claiming that it is listening. Similarly, an occupied OS port with no
  verified owner must say `unknown external process`, not attribute it to a
  specific profile. No credentials in tooltips.
- Reuse Node's `ProfileConflictDetector`/`ConflictHighlighter` ownership results
  where applicable and MariaDB instance identity checks; extend/extract a shared
  read-only presentation-level resolver for cross-module comparisons only as
  needed. Do not equate every matching integer: distinguish TCP/UDP, listener
  enablement, local vs remote endpoint, wildcard vs specific bind, IPv4/IPv6 and
  unknown bind semantics. A Node's outgoing JDBC port is not a listening Node
  port. Exclude the current exact profile/field while still detecting a conflict
  between two enabled listeners **within the same draft**. No network DNS
  lookups to assert ownership; if certainty is unavailable, state uncertainty.
- A best-effort local probe, if needed, runs off the EDT and never starts/stops a
  service or kills a process. Do not bind a socket and treat success as a lasting
  reservation: it is a time-of-check snapshot and may conflict with the live
  service. Never claim an external process belongs to a Signum profile based
  solely on its port.
- Refresh on field edits (debounced), relevant profile/lifecycle/enablement
  changes and step activation. Preserve the newest query/profile only, cancel or
  ignore stale results and unregister listeners/timers on dispose. Invalid,
  blank, incomplete and out-of-range ports retain existing validation; no
  exceptions, lookups or bogus conflict tooltip.

## 7. Engineering and safety requirements

- **Layer boundaries and single responsibility:** Swing panels render state,
  collect user intent and dispatch actions; they do not contain SQL/JDBC,
  filesystem read-modify-write, domain-state decisions or process-management
  business logic. Keep those responsibilities in the existing appropriate
  services/repositories or focused extracted collaborators. Domain-state
  resolution does not depend on Swing or `WizardContext`.
- **Dependency inversion without overengineering:** prefer existing interfaces,
  utilities and composition. Use constructor injection at genuine boundaries;
  extract an interface when it separates independently replaceable behavior or
  enables a real test seam, not for every class. No speculative framework,
  service locator, unnecessary factory, deep inheritance or parallel source
  of truth. Keep related changes cohesive and avoid unrelated refactors.
- Constructor inject shared services, root paths, clock/executor/probe as needed
  for deterministic tests; use existing interfaces and helpers. No new stateful
  static profile references. Keep profile identity and drafts isolated.
- Heavy filesystem, JDBC, network, install and server tasks run off the EDT.
  All Swing mutations happen on the EDT. Each profile serializes conflicting
  mutations across wizard, toolbar and Configuration; busy state is visible
  and duplicate clicks cannot initiate duplicate operations. Recheck
  prerequisites at action time, not just when enabling a button.
- Explicitly manage appearance listeners and lifecycle subscriptions; changing
  theme must not leak callbacks or rebuild away unsaved edits. Close JDBC
  resources, stop timers and detach listeners/workers when a panel is replaced.
- Never log passwords, credential-bearing JDBC URLs, raw sensitive SQL, JSON
  contents or untrusted exception messages containing secrets. Sanitize errors
  while retaining a useful context/error category. Existing on-disk credential
  storage is unchanged; do not broaden access or introduce plaintext backups.
- No silent broad catches, success-shaped fallbacks, hidden validation failures
  or destructive automatic cleanup. For partial listings, distinguish empty
  from failed/incomplete and surface retry information.
- Keep external/remote connection profiles distinct from locally managed
  installations: never offer local install, initialization, process start/stop
  or local data-directory repair against an external server profile.
- Dirty drafts belong to one profile and section. Refresh, lifecycle changes,
  profile/tab switching and theme changes must not silently overwrite them;
  preserve the draft or use the existing save/discard/cancel confirmation
  convention. Show external changes as a conflict rather than silently merging
  incompatible edits, and preserve search/focus/selection where practical.
- Update relevant `doc/modules/database/README.md` and other directly affected
  active docs. Keep existing logging policy. Update tests for intended behavior,
  not merely to make failures disappear. Do not include generated runtime
  profiles, database files, secrets or test output in the change.

## 8. Phased implementation and verification

### P0 — Inventory and baseline (no production behavior change)

Map every current MariaDB action, GUI row, lifecycle transition, JSON reader/
writer and wizard dependency to its destination. Inventory supported application
entry points, managed roots, JCEF subprocess handling and restart ownership
handoff before implementing the startup guard in section 5.3. Record actual Node visual
reference and SQLite assignment behavior, with screenshots only when safe and
requested. Inspect current worktree without copying private runtime data. Run
the smallest relevant baseline tests; record existing failures/flakiness. Identify
any ambiguous mapping that blocks safe implementation and request a decision.

### P1 — Read-only domain facts

Implement/test the non-mutating domain snapshot and evidence resolver. Initially
keep the current runtime behavior while developing the new model; do not build
a compatibility layer. Test missing/mismatched binaries, archive absent but
install present, missing config/data, incomplete current installation,
identity-unverified, runtime busy, malformed JSON and independent profiles.
Never start a daemon during read-only inspection.

### P2 — Ownership, first-release schema and caller cutover

Implement and test process ownership and restart handoff before relying on
single-process metadata coordination. Then implement the first-release schema
and switch all active consumers together.
Remove retired step fields from production state and update existing test
fixtures. Test current-format creation, install, initialization, incomplete
state, conflicting facts, read-only files, atomic move unavailable/failure
(fail closed), in-process concurrent writers, stale edits, restart/reload and
credential/unrelated-field preservation. Test the recovery workflow in section
5.4, external changes and process-ownership cases in section 5.3, and verify no
ordinary read rewrites a profile file. Verify wizard install/init/provision and
lifecycle still work. Do not add old-format migration tests.

### P3 — Extract shared topical components

Extract installer/initializer and database/user/permission editors into
independently instantiated components; adapt existing wizard and legacy entry
points safely. Preserve all wizard functionality, identity, draft handling and
server actions. Test two simultaneous profiles and two instances of shared
components, cancellation and repeated opening. Avoid an intermediate state
that re-parents wizard components or introduces two competing writers.

### P4 — New Configuration and Node-style profile shell

Compose topical sections, availability matrix, shared state indicators, search,
help, icons, responsive layout, scrolling and lifecycle callbacks. Preserve the
legacy source as section 3.4 specifies. Test each prerequisite transition and
reversal, no auto-start/mutation, asynchronous read-only identity probes and
stale probe suppression, cached vs live state, dirty save/reset/profile switch,
external file changes, reload/conflict handling without draft loss,
server-success/local-failure, stale worker results, selected-user grants,
deletion guards, listener disposal, theme/font updates and 400 px layout.
Run Console/lifecycle tests to prove no regression in log forwarding or status.

### P5 — Assignments

Implement a read-only relationship resolver and engine-level tab. Test one
server/multiple DBs, multiple Node profiles/users, unassigned DB, explicit vs
inferred link, remote/custom URL, IPv6/default port/URL options, duplicate
endpoint/profile candidates, unreadable JSON/profile, unsupported URL, offline
server, refresh/removal, no secrets and no auto-start/write. Test table hover,
details and true per-occurrence search/count/navigation, including no matches
and live refresh with active search. Cover immediately persisted link versus
unsaved URL, matching/mismatching/missing links, metadata read failures and a
missing metadata file; assert refresh does not create, migrate or rewrite it.

### P6 — Port presentation

Implement the feature flag and shared, read-only conflict view; keep all existing
guards. Test enabled/disabled, currently running vs merely configured, external
unknown owner, two Node ports in one draft, cross Node/MariaDB collisions,
disabled listeners, wildcard/specific binds, IPv4/IPv6 uncertainty, other host,
same profile exclusion, invalid input, theme/font changes, editable caret/selection,
tooltip sanitization, stale async results and disposal. A rendering test must
verify that the actual editable port text is struck through, not merely assert a
model flag; verify the normal style returns when cleared.

### P7 — End-to-end evidence and handoff

Run focused tests for every touched class together, then related wizard,
configuration, assignments, console and lifecycle regression suites. At minimum
include existing test classes listed in section 2 plus new focused tests; add the
Node conflict and SQLite assignment tests relevant to the actual changes. Example
Windows command (adapt selectors to actual existing class names):

```powershell
.\gradlew.bat test --tests 'application.module.database.gui.MariaDBProfilePanelSectionsTest' --tests 'application.module.database.gui.MariaDBServerTasksTest' --tests 'application.module.database.gui.MariaDBToolbarStateTest' --tests 'application.module.database.gui.MariaDBConsolePanelTest' --tests 'application.module.database.profile.MariadbProfileSelectiveConfigTest' --tests 'application.module.database.profile.MariadbProfileInstallationTest' --tests 'application.module.database.profile.MariadbProvisioningServiceTest' --tests 'application.module.node.gui.wizard.MariaDBProfileWizardStepsTest' --tests 'application.module.node.gui.wizard.SetupWizardDialogLayoutTest' --tests 'application.module.node.gui.wizard.steps.MariaDBDatabasesStepTest' --tests 'application.module.node.gui.wizard.steps.MariaDBUsersStepTest' --tests 'application.module.node.gui.wizard.steps.MariaDBSummaryStepTest' --console plain
git --no-pager diff --check
```

Run new resolver/persistence/assignment/port tests explicitly as well. If a
headless environment prevents Swing rendering tests, report exactly what was
skipped and run available nonvisual tests; do not mark visual behavior verified.
When a test uses a real port, bind only an ephemeral loopback test socket and
close it in `finally`/try-with-resources. A live MariaDB integration test must
be opt-in, use an explicitly designated disposable instance and test schema,
never a user's profile/server; document exact prerequisites and cleanup. Do not
install/start/stop a real server without explicit authorization.

Handoff must include:

- a mapping of the active entry points, domain state and first-release JSON
  fields, confirming that retired step fields have no active consumers;
- changed files and public contracts; remaining legacy references and why;
- managed-root ownership coverage and limitations, restart/CLI behavior, and
  external-edit detection and its unavoidable concurrent-write limitation;
- test command/results, skipped checks and all known errors/risks;
- manual checklist: narrow/large windows, themes/scaling, each search feature,
  hover/status/actions, offline/online states, port warnings, permissions,
  failure recovery, assignments and no unexpected server start;
- confirmation that no unrelated changes, user data or secrets were altered.

## 9. Definition of done

The implementation is complete only when: the new topical Configuration is the
active path; wizard and profile use the same extracted behaviors without shared
Swing instances; Node-style UI and full search behavior are verified; MariaDB
assignments are correct or explicitly unresolved; state is based on meaningful
facts and observed evidence rather than wizard-step flags; first-release
persistence is safe and tested without legacy migration; optional port rendering
is correct and does not change enforcement; single-process managed-root ownership
and external-change handling meet section 5.3; console, server lifecycle and
existing user data remain intact;
all relevant tests and documentation are updated; and the handoff makes the
remaining manual verification possible.
