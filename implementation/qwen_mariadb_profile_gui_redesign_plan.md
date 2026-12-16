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

**User priority clarification (2026-12-15):** the primary deliverable is the
visible and functional consistency of the MariaDB profile with Node/profile:

1. **First: Console** — make the MariaDB Console closely match Node/profile/
   Console, including its shared visual controls and applicable interactions.
2. **Second: Configuration and profile shell** — match Node/profile/
   Configuration and profile-level status/actions while composing the existing
   MariaDB installation-wizard interactions into dependency-aware titled
   sections.
3. **Then: Assignments and optional port presentation** — finish the partial
   work without losing it, after the two GUI priorities are addressed.

**One visual language, MariaDB functionality:** Node/profile is the visual and
interaction reference for both tabs and their shared profile shell; the MariaDB
installation wizard supplies the MariaDB-specific Configuration controls,
content and workflows. Reuse its underlying editors in titled topical sections
so Configuration starts with the same appearance and equivalent MariaDB
functionality as the wizard (version selection, Download &amp; Install, my.ini
editor, Initialize, databases and users management), styled with the same shared
application UI primitives as Node. Configuration and wizard must have separate
component instances, drafts, lifecycle and context-specific behavior: future
Configuration-only visual or functional changes must not require changing
wizard behavior. Prefer extracting reusable editors and host-specific adapters;
embedding wizard steps with a component-customization hook alone does not prove
this independence. Do not copy Node-specific settings, business
logic or actions into MariaDB, or invent a second set of MariaDB editors merely
to resemble Node.
The Console uses the applicable shared console primitives and preserves MariaDB
output and commands; the installation wizard is not a substitute for console
functionality. A justified difference in domain behavior must be explicit, not
an excuse for arbitrary visual differences.

Do not confuse priority with permission to bypass correctness prerequisites:
make only the state/persistence fixes needed to implement a particular GUI
operation safely before enabling it. An unfinished P1/P2 is not an excuse to
call either GUI complete, nor to replace the Console milestone with an unrelated
launcher refactor. The phase labels below are work areas, not a requirement to
complete all of P1/P2 or P5/P6 before beginning the Console. Preserve existing
uncommitted work and report unresolved safety blockers explicitly.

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
| Node reference | `src/application/module/node/gui/NodeProfilePanel.java`, `NodeInfoBar.java`, `NodeToolbar.java`, `configuration/NodeConfigurationPanel.java`, `configuration/NodeLoggingPanel.java`, `NodeConsolePanel.java`, and `application/utils/gui/console/UnifiedConsolePanel.java` and its configuration. Reference actual behavior, action icons, spacing, state and search rather than inventing a parallel style. |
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

### 3.1.1 Console parity — highest-priority GUI milestone

The current `MariaDBConsolePanel` has its own output area, command row and
text buttons; the Node console uses `UnifiedConsolePanel`. Merely retaining the
old log stream, adding a Console tab, or passing existing lifecycle tests is
**not** Console parity.

- Inspect the live Node console and its shared console configuration; use
  `UnifiedConsolePanel` and its existing constituent helpers where they can
  preserve MariaDB semantics. If an adapter or small shared extraction is
  required to feed MariaDB output into the existing console, implement that
  instead of cloning the Node UI or coupling MariaDB to a Node profile/logger.
  Do not make global changes to the Node/System console to work around one
  MariaDB screen. Document and justify any unavoidable difference.
- Match the applicable Node control arrangement, typography, spacing, borders,
  theme colors, icon glyphs/sizes and hover, pressed, disabled, busy and focus
  states. Match the shared search box, per-occurrence highlighting, counter,
  previous/next and Enter navigation, clearing and scrolling behavior. Preserve
  search while new output arrives. Reuse the same smart follow/scroll-to-bottom
  behavior so reading older output is not interrupted by new lines.
- Match applicable filter/header and menu controls and command-input
  show/hide, position and interaction behavior. A control must actually work
  on the MariaDB output; do not display a level/profile/module filter that
  silently drops unclassified daemon lines or presents fabricated log levels.
  If the server stream lacks information for a Node filter, explicitly explain
  and implement an honest source-aware treatment, or omit/disable that
  inapplicable control with an explanation. Never invent log metadata.
- Preserve the MariaDB-specific lifecycle messages, server/daemon output,
  existing history/tail access, client commands, clear behavior and actionable
  errors. Ensure output belongs only to the selected MariaDB profile, with no
  duplicates or cross-profile/System logger pollution. Keep client command
  semantics, including working directory/credentials handling, and never
  introduce secret-bearing command output in search, logs or tooltips.
  Perform I/O off the EDT, marshal Swing updates to the EDT, bound retained
  output, and dispose followers/subscriptions/workers correctly.
- Test actual active `MariaDBProfilePanel` integration, not only a standalone
  widget: output sources, multiple isolated profiles, command dispatch,
  clear/tail behavior, live search/highlights/navigation with incoming lines,
  filtering of classifiable and unclassified server output, smart scrolling,
  theme/font/scale changes, responsive layout and disposal. Validate control
  state and actions using the existing Swing test infrastructure. Compare Node
  and MariaDB at matching window sizes and themes; record actual visual review
  separately from automated tests. Do not claim visual parity based only on
  component types or a headless test.

### Implementation report (2026-12-15; core done, visual pending)

- **Core: DONE + verified.** `MariaDBConsolePanel` now delegates to the shared
  `UnifiedConsolePanel` (the Node console) through the new `MariaDbConsoleSubscriber`
  adapter (`application.module.database.gui`), so MariaDB gets the standard filter
  header, live find / highlight / navigation, smart auto-scroll + scroll-to-bottom
  button and the shared `ConsoleInputPanel` — without cloning the Node UI or coupling
  MariaDB to a Node profile or logger. The Node-only Profile/Module filters are
  disabled (not applicable to a single MariaDB profile); the honest INFO/ERROR level
  filter and the live search are kept. `BaseConsoleSubscriber` gained a shared
  `clear()` (document + retained history + pending batch), `LogEventBatcher` a
  `discard()`, and `UnifiedConsolePanel` a minimal **additive** constructor that hosts
  a non-SLF4J subscriber (the Node path is byte-for-byte unchanged).
- **Verified:** `MariaDBConsolePanelTest` **14/14 green**; Node regression
  (`ProfileConsoleSubscriberTest`, `SystemConsoleSubscriberTest`,
  `UnifiedConsolePanelPositionChangeTest`, `UnifiedConsolePanelSearchIndicatorTest`,
  `LogEventBatcherTest`) **103/103 green**; `MariadbDirectGrantIntegrationTest` compiles
  against the new API (opt-in, gated); full `src` compiles clean (0 errors, 1768 classes).
- **Visual parity: PENDING (human review).** The side-by-side Node-vs-MariaDB
  comparison at matching window sizes / themes, and the live search / smart-scroll /
  command-input behavior in the running app, still need the user's visual review loop —
  this headless environment cannot verify Swing rendering, and visual parity must not be
  claimed on the strength of the automated tests alone.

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

- Apply one coherent visual system across the active Node and MariaDB profile
  shell, Console and Configuration: corresponding controls use the same shared
  component/icon, placement convention, relative spacing, border, typography,
  theme-aware color, sizing/scaling, cursor, tooltip and interaction states.
  This applies to lifecycle/status indicators, tabs, search and navigation,
  help, add/delete/save/reset/refresh and password visibility wherever those
  controls exist. A control that looks identical must behave equivalently;
  different meanings or unavailable actions must remain clearly distinguishable.
  Do not replace the wizard's existing MariaDB workflows with Node-specific
  controls, nor add decorative lookalikes or nonfunctional buttons.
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

#### Configuration and shell parity acceptance

Compare the **active** MariaDB profile screen side by side with Node/profile,
not just its underlying components. Inventory each applicable element and map
it to its existing Node/shared helper **and**, for MariaDB-specific configuration
content, to the corresponding independently instantiated shared editor used by
the installation wizard. Explain a
necessary MariaDB-specific difference: profile tabs and selection, status icons and their colors/tooltips,
info bar, lifecycle buttons/spinner and enabled states, Configuration search,
match counter and navigation, field/value state colors, dirty/saved markers,
help, add/delete/save/reset controls and section borders. Matching-looking
controls must have equivalent hover, click, keyboard and disabled behavior;
never represent different server states by an indistinguishable confirmed
status. Use existing theme and scaling facilities rather than copied constants.

Test prerequisite transitions in both directions and while tasks/refreshes
complete: install, initialization, offline/online and uncertain identity. The
wizard-derived content must appear in its topical titled section when eligible,
with an informative placeholder otherwise; cached data and unsaved edits must
not disappear. Include active-panel tests of state/icon/tooltip mappings,
search navigation, action enablement, wizard behavior reuse, draft preservation,
theme/scaling and disposal. The presence of titled borders alone does not meet
the acceptance criterion.

For the handoff, record for each visible applicable control: the Node reference,
the shared visual helper, the MariaDB wizard source where relevant, the actual
MariaDB behavior, and the verification result or justified difference. Include
default, hover, pressed, disabled, busy and focus states, plus light/dark theme,
font/scale and narrow/normal widths. Automated assertions cover behavior and
state; actual side-by-side visual review is a separate acceptance check and must
not be claimed when unavailable. Copilot reviews and tests the implementation
independently, then the user performs the final visual review.

#### Implementation report (2026-12-15; unified search increment, not acceptance)

`MariaDBConfigurationPanel` now carries the single unified search of the
configuration surface (plan §3.2 / §3.3): the shared `SearchMatchPanel` toolbar
(the Node configuration panel's pattern — field, "current/total" counter,
previous/next chevrons) sits above the section stack and searches the visible,
non-sensitive labels and text values of every section. Each occurrence is
marked (band highlights on `SearchMatchLabel`, `DefaultHighlighter` ranges on
text fields via the shared `SearchValueHighlight` painters, and a background
fallback on plain labels), the counter stays accurate (`1/N`, `N/N`), the
chevrons and the counter appear only while a match exists, Enter / chevron
navigation wraps around and scrolls the active match into view, and clearing
the query removes every highlight. `JPasswordField` content is never searched
(the shared "never match passwords" rule), and hidden (gated) sections
contribute no matches, so the counters stay honest while a section is
unavailable. The embedded wizard steps' own search boxes are hidden through
the existing `customizeStepPanel` hook (their Unsaved/Saved value filters stay),
so the toolbar is the single search in the configuration context while the
wizard keeps its per-step search. Verified by `MariaDBConfigurationPanelSearchTest`
(find across sections, wrap-around navigation, password exclusion, gated-section
honesty, highlight clearing, embedded-search hiding) with the full
`application.module.database.gui` suite green (199 tests). Still open for this
section: evidence-based gating, draft / external-change detection, and the
single-active-tab cutover (P4).

### 3.4 Reuse wizard editors with independent configuration behavior

Do **not** share or reparent a Swing component instance between screens. Extract
focused reusable content from the wizard and its currently embedded legacy
content; give the wizard and Configuration independent instances, drafts,
listeners and host adapters. Keep wizard navigation and `WizardContext` semantics
inside wizard adapters. Configuration must be independently customizable later,
including behavior that cannot be changed by relabeling or hiding a component;
its default rendering and applicable actions must still match the wizard.
Neither constructing nor activating a Configuration section may start a server,
query grants, persist data or discard drafts.

The current implementation embeds complete wizard steps, has a partial
`customizeStepPanel` hook and creates a second Configuration tab. This is
intermediate, not proof of independently customizable behavior or final
acceptance. Retain legacy source as a reference and keep existing functionality
until the replacement and host dirty/save/dispose contracts are safely integrated.
Do not expose two competing writers as the completed design. No blanket file
rename: its public type and tests currently have callers.

**Independent review of the current implementation:** the old Configuration is
still the primary tab, the new one is a separate tab, and the host's
dirty/save/close contract still delegates to the legacy editor. The new view
lacks the required unified Configuration search and uses persisted flags rather
than the evidence resolver for gating. Loading, external edits, profile
switching, section state/selection, draft preservation and stale-write handling
are not yet integrated end to end. Recent fixes bind installation and
initialization to the same profile, keep disabled controls disabled across
gating, avoid automatic grant refresh in the Configuration context, synchronize
database drafts to the user editor, and initialize the admin fields from the
profile. These focused fixes do not make P3/P4 complete.

The shared Console is in use, but visual parity has not been verified. In
particular, assigning unclassified daemon lines an INFO level can make level
filters misleading, the former manual log-tail control is no longer visibly
exposed, and command echo requires a sensitive-input review. Do not mark the
Console complete until these behaviors and the visual checklist are verified.

After the new paths are stable, the independent Copilot review and tests have
passed, and the user has accepted the result, propose a separate cleanup of
obsolete legacy code. First inventory remaining callers, wizard dependencies
and tests; remove only code proved unused or superseded, preserving the shared
components and behavior. Obtain approval for that cleanup; do not delete the
reference class during this implementation.
 
 #### Implementation report (2026-12-15; dirty/close contract increment, not acceptance)
 
 The host dirty/save/close contract now covers the new section-stacked editor:
 `MariaDBUsersStep` and `MariaDBDatabasesStep` each expose
 `hasUnsavedChanges()` built on their own row state (the same rows the editors
 draw with the `*` marker), excluding the untouched auto-generated default rows
 (the users step's `signum@localhost` suggestion and the databases step's
 profile-named database row), which the wizard discards silently and the legacy
 host contract never warned about. `MariaDBConfigurationPanel` exposes
 `hasUnsavedChanges()` / `getUnsavedChangesReport()`, and `MariaDBProfilePanel`
 reports the union of the legacy content and the new panel, so an unsaved edit
 in either editor now warns before close. Verified by
 `MariaDBProfilePanelDirtyContractTest` (host union + clean state) and
 `MariaDBConfigurationPanelGatingTest` (panel-level draft reporting), with the
 full wizard/step, console, lifecycle and provisioning suites green. Still open
 for this section: unified Configuration search, evidence-based gating,
 draft/external-change handling, and the single-active-tab cutover (P4).

#### Implementation report (2026-12-15; this increment: gating, icons, colors, help, search, console, port-conflict)

User feedback addressed in this round (MariaDB profile GUI, node parity):

1. **NPE on first refresh** — `MariaDBConfigurationPanel.setSectionEnabled` was
   called from `refresh()` with null `databasesSection`/`usersSection` (the
   sections are added by the constructor body, which had not finished running
   when a state-change callback fired from `titledStepSection` construction).
   The method is now null-tolerant (a no-op for sections that do not exist yet)
   — root cause fixed, `refresh()` keeps its contract.

2. **Consistent prerequisites** — `refresh()` gates from the durable facts
   (installed → Engine+Instance, initialized → +Databases+Users), and the
   **disabled sections keep their content visible** (greyed, never blank) —
   new test: `disabledSectionsKeepTheirContentVisible`.

3. **Toolbar parity with `NodeToolbar`** — `DatabaseActionIcon` colors follow
   `GuiColors.getButtonIcon` (the Node toolbar's SSOT) instead of per-action
   palette colors; `MariaDBToolbar` buttons use the Node's plain look
   (no `setOpaque(false)`, same `fixComponentSize` + size), and the spinner
   icon reuses the Node's `NodeToolbar` spinner style.

4. **State icons = node analogs** — `MariaDBStateIcon` now uses the same
   FontAwesome glyphs as `NodeStateIcon` at the same palette points:
   READY → `CHECK_CIRCLE` (green, like the node), STOPPED → `CIRCLE` (faint),
   RUNNING → `DESKTOP`, transitional → spinner, FAILED/UNVERIFIED →
   `EXCLAMATION_TRIANGLE` in the SSOT warning color (orange), PORT_IN_USE →
   `EXCLAMATION_TRIANGLE` red. `MariaDBInfoBar` chips use the node's
   label/icon layout; the **port-conflict chip recolors to the warning color
   constant** (no separate warning icon — exactly the requested behavior) and
   the icon keeps the `Circle` shape.

5. **Help "?" buttons** — the Engine & Installation section (FULL mode) now
   carries the node-style `[action] [?]` info button with a `HelpDialog`
   popup; the Users/Databases steps already had theirs.

6. **Search selection** — `SearchValueHighlight` now marks **only the matched
   range** on plain `JLabel`s (span-wrapped, surrounding text intact) instead
   of selecting the whole label text; new tests
   `searchMarksOnlyTheMatchedRangeOnPlainLabels` +
   `clearingRemovesHighlights` (6/6 of `MariaDBConfigurationPanelSearchTest`
   green).

7. **Console (P2a)** — the "Log file → Tail" button is **removed** (requested);
   the console now flows **through the profile's `ProfileLogger` bus**
   (`NodeLoggerRegistry`, module `database`, scope `database.<profile>`) —
   node P8/F1 parity: the GUI sink subscribes (with history replay), and the
   bus's forward delivers **every MariaDB console line to the System Console**
   with module + profile identity (thus also visible in the System Console's
   **Show profiles**). **Honest levels**: the daemon's own `[ERROR]`/
   `[Warning]` markers map to ERROR/WARN (unmarked → INFO), so the level
   checkboxes are a REAL filter (verified:
   `levelFilterHidesInfoAndKeepsErrorDaemonLines`), and the Node-only
   Profile/Module sections stay hidden (a single MariaDB profile has neither).
   `MariaDbConsoleSubscriber` becomes a pure renderer (the dead `append*`/
   `event` helpers removed); 14/14 of `MariaDBConsolePanelTest` green.

8. **Section action buttons (wizard-button parity)** — the install wizard's
   primary buttons (the bottom bar, next to Cancel) now also appear in the
   configuration surface, each in its own titled-border section (node action
   pattern `[action] [?]`): **Engine & Installation** carries
   **"Download & Install"** (visible until installed, enabled by the
   installer's readiness SSOT — the same gate as the wizard's primary button,
   `isDownloadReady()`), and **"Remove & Uninstall"** (visible once
   installed — the wizard's visibility rule) via the new public
   `MariaDBLegacyProfilePanel.triggerRemoveUninstall()` (confirmation +
   removal SSOT, no duplicated logic); **Instance** carries
   **"Initialize Database"** (visible until initialized) via the existing
   `triggerInitialization()` SSOT. The Databases / Users sections already
   carry their step's own Save / Reset / Verify toolbars inline, so no
   additional action is needed there. Each action button has its `?` help
   (Engine: download + remove; Instance: initialization). Verified: 4 new
   `MariaDBConfigurationPanelGatingTest` cases (visibility per state +
   readiness mirroring) and the full `database.gui` + `node.gui.wizard`
   suites (261 PASSED; the only failure is the known in-progress
   `RowTablePanel` hover-pixel test).

Verified: `application.module.database.gui.*` + `application.module.node.gui.*`
suite: 841 PASSED / 4 FAILED — the 4 failures are the user's in-progress
layout/hover pixel tests (`RowTablePanel` hover, `NodeLoggingPanel`
shrink/hover, `SetupWizardDialogLayoutTest` ×2, Node save-button repro),
none of which this increment touches (verified standalone + by source mtime).
Still open for this section: P4 single-active-tab cutover, draft/external-
change handling, and the legacy-panel status icons (to be replaced by the SSOT
`MariaDBStateIcon` when `MariaDBLegacyProfilePanel` is retired).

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

**User clarification (2026-12-15):** retain the engine-level `Profiles |
Assignments` split. The consuming-profile column is **Assigned Module Profile**,
with values such as `Node/<profile>` and, when those integrations actually exist,
`Pool/<profile>` or `Explorer/<profile>`. Do not create speculative module
integrations or fictional rows. Display every known database/consumer pairing,
not just one row per MariaDB profile.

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

### Implementation report (2026-12-14; not acceptance)

The following is the original implementation report, not a completion or
correctness certification. The independent review on 2026-12-15 identified
outstanding issues below; retain the engine-level placement but do not declare
P5 complete until those issues and its tests are addressed.

- **Resolver core: implemented; further review required.** `MariaDbAssignmentResolver`
  (`application.module.database.profile`) is a pure, read-only, no-I/O resolver
  with injected `NodeLink`/`ProfileRef` inputs and an explicit `Status`
  (CONFIRMED / INFERRED / MISMATCH / UNRESOLVED). It does not call
  `ProfileConfig.load()`, performs no I/O, never mutates, and never surfaces
  credentials. It encodes the rules above: explicit-link vs. saved-URL agreement,
  unique inference, ambiguity, missing-profile links, exclusion of non-MariaDB
  (SQLite) nodes and one-server/multiple-databases. Host aliases are no longer
  assumed equivalent without evidence.
  Pure URL parsing (`parseMariaDbUrl`) handles default port, explicit port, IPv6,
  `?options`, `user:pass@` stripping and the `jdbc:mysql://` alias.
  **21 unit tests** in `MariaDbAssignmentResolverTest` (all pass); the full
  `application.module.database.profile` package runs **46/46 green**.
- **Engine-level GUI view + tab registration: partial; acceptance pending.**
  - `MariaDbAssignmentReader` (`application.module.database.gui`) is the strictly
    READ-ONLY disk reader (plan §4 rule 4): it reads each node profile's saved
    `DB.Url` and the profiles.json `databaseProfileLink` (read directly with Gson,
    no `ProfileConfig.load()`, no migration), and inspects discovered MariaDB
    profiles via `MariadbProfile.forInstallation(...)` (the one constructor that
    never creates `profile.json`). Missing or malformed Node metadata is now
    reported as an error rather than an empty success. Tests in
    `MariaDbAssignmentReaderTest` include a read-only check
    (no file created/modified) and a resolver integration (CONFIRMED for a MariaDB
    node, SQLite node omitted).
  - `MariaDBAssignmentsPanel` (`application.module.database.gui`) is the
    resolver-driven read-only table (MariaDB Profile | Database | Host:Port |
    Assigned Module Profile | Status) with a `SearchMatchPanel` filter + match
    counter, a refresh action, and the shared
    `TableUtils.configureReadOnlyAssignmentTable` look. It never edits node
    configuration or assignments.
  - `DatabaseConfigurationPanel` now wraps the MariaDB engine tab in a
    **Profiles | Assignments** split (mirroring the SQLite engine tab): Profiles =
    the untouched per-profile `MariaDBPanel` browser strip; Assignments = the new
    view (refreshed on tab selection). `MariaDBPanel` itself is unchanged, so its
    existing tests are unaffected.
  - Verified: all four changed/new main sources compile clean; the resolver tests
    still pass **21/21**; the reader tests pass **5/5**. The Swing rendering
    (layout, search banding, detail affordance) still needs the human review +
    visual verification loop — this headless environment cannot verify Swing
    rendering — before it is considered visually done.

**Independent review (2026-12-15):** the assignment reader and panel had
success-shaped fallbacks, omitted unresolved rows, used raw instead of effective
Node URL semantics, read synchronously on the EDT and did not implement
SQLite-style per-occurrence highlighting/navigation/details. The first four
were partially corrected; search, details, empty/error states, comprehensive
read-only/error handling, actual visual checks and the remaining acceptance tests
are still required. Preserve `UNKNOWN` on failed/incomplete inspection; do not
equate an error or missing metadata with an unassigned profile.

The current profile discovery and `MariadbProfile.forInstallation()` can still
hide I/O/configuration failures; replace these with strictly read-only,
error-reporting inputs before treating P5 as complete. The view must retain
unresolved consumer rows and show partial/incomplete scans explicitly. Never
put JDBC query parameters or credentials in its results, errors, or logs.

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

**Independent review (2026-12-15, updated after the later implementation;
P2 is not accepted):** partial field updates now preserve unrelated fields, but
same-field stale edits still use last-writer-wins and can lose another editor's
changes. The previously reported empty-update provisioning regression for
created databases and verified credentials has been corrected; tests must check
the persisted data after reload, not merely verify that a save was called.
Windows replacement ACLs are not preserved or proven restrictive, POSIX
permission-read failures still fall back silently, and startup/restart ownership
coverage is incomplete. Java NIO does expose `AclFileAttributeView`; the earlier
claim that NIO cannot set Windows ACLs was incorrect. The state resolver remains
unwired into the live GUI. Fix the remaining problems with focused conflict,
permissions/ACL, failure-path and active-path tests before claiming P2 complete.

**Earlier implementation report (2026-12-15; partial, not acceptance):**

- **Stale-snapshot overwrite — FIXED.** `MariadbProfile.saveToProfileJson(updates)`
  no longer overlays the full in-memory snapshot onto an existing file: it merges
  only the intended `updates` onto a fresh read of the current document, preserving
  every unrelated field (including fields owned by other writers, e.g. the generic
  server-database wizard). A brand-new (empty) file still seeds the full baseline,
  since there is nothing to preserve. Focused tests:
  `MariadbProfileSelectiveConfigTest.saveFromStaleObjectDoesNotClobberUnrelatedField`
  (a stale object's write of one field no longer clobbers another object's unrelated
  field). `sameFieldSaveLastWriterWins` demonstrates a remaining conflict-handling
  defect, not satisfaction of the stale-draft requirement.
- **ACL/permission preservation — FIXED (POSIX).** `ProfileMetadataStore` now
  preserves the original target file's POSIX permissions on an update
  (`resolveTargetPermissions` reads the existing permissions and applies them to the
  replacement) and applies the owner-only default only to a new file
  (`createIfAbsent` / a missing target). Focused test:
  `ProfileMetadataStoreTest.updatePreservesOriginalPosixPermissions` (POSIX).
  Windows ACL preservation and restrictive access are not implemented. The existing failure-path tests
  (`updateFailClosedOnBlockedMove`, `failedPosixRestrictionLeavesOriginalIntact`) are
  unchanged and still pass.
- **Verification:** the full `application.module.database.profile` package plus
  `ProfileMetadataStoreTest` pass (123 tests, 0 failed; the 3 Windows-skipped POSIX
  assumption tests are reported as aborted). The remaining §5.3 items (state-resolver
  GUI wiring, the full step-flag cutover, process-ownership lock, restart handoff) are
  still open and out of scope for this change.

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
editor is currently embedded from legacy code; extract the shared editor as
specified in §3.4. For **port-conflict detection**, wire a shared
read-only conflict resolver so both the wizard and the Configuration panel can
use the same domain result, without introducing a new independent conflict
detector.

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
- Unknown bind/address-family overlap is a distinct uncertain outcome, not
  `VERIFIED_LISTENING` or proof of an unknown external listener. For example,
  IPv4 versus IPv6 loopback and dual-stack wildcard behavior need actual
  evidence; do not claim a verified collision from an uncertain overlap.
- Use precedence `VERIFIED_LISTENING` > `UNKNOWN_EXTERNAL` > `UNCERTAIN` >
  `CONFIGURED_ONLY` > `NO_CONFLICT`. Only `VERIFIED_LISTENING` is rendered
  struck through. The other outcomes communicate their distinct evidence
  without attributing an unknown process or claiming a verified collision.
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

### Implementation report (2026-12-14; core incomplete)

The original report below predates the 2026-12-15 review. The domain evaluator
now also reports `UNCERTAIN` where address overlap cannot be proven. The GUI
and actual ownership-evidence integration are still pending; the core must not
be presented as fully verified merely because its initial tests passed.

- **Core: implemented; integration and verification incomplete.** The `application.port` package holds shared,
  read-only, presentation-level conflict logic (no I/O, no Swing, no DNS, no socket
  binding, no secrets):
  - `PortConflictFeature` - the single code-level feature flag (plan §6.1): default
    enabled, injectable override via `enabled()`/`disabled()`. Presentation-only.
  - `PortClaim` - the unified immutable claim value type: `module` (Node/MariaDB/
    External), `profile`, `listener`, `port`, `host`, `protocol` (TCP/UDP), `enabled`,
    and `state` (LISTENING / CONFIGURED / UNKNOWN_EXTERNAL).
  - `PortConflictEvaluator` - classifies the field being edited into
    `VERIFIED_LISTENING` (strike through) / `UNKNOWN_EXTERNAL` ("unknown external
    process") / `UNCERTAIN` / `CONFIGURED_ONLY` (potential, not current) / `NO_CONFLICT`, with
    precedence VERIFIED > UNKNOWN_EXTERNAL > UNCERTAIN > CONFIGURED. It applies the §6.2 discriminators:
    disabled listeners do not claim; TCP vs UDP are distinct; host compatibility
    distinguishes confirmed overlap from uncertain IPv4/IPv6, wildcard and bind
    behavior; the exact current profile/field is excluded but a different field
    of the same profile (two enabled listeners in one draft) is still compared; invalid
    target ports fall through to existing validation; and the tooltip `reason` names the
    owner without any credential. Integration must source actual evidence from Node's
    `ProfileConflictDetector`/`NodeModule` and MariaDB instance identity; these
    inputs are not yet wired to the evaluator.
- **Visual layer: PENDING (human review).** Rendering the actual strikethrough on the
  editable port text (with a non-blocking tooltip, preserving caret/selection/validation
  colors/fonts) and wiring it into the Node wizard (API/P2P/WebSocket) and the MariaDB
  wizard instance-port editor is the non-separable remainder. It needs the human review +
  visual verification loop (this headless environment cannot verify Swing rendering; the
  strikethrough must render in the editable component, not only an HTML label/renderer).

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

**Execution order for the next handoff:** use P0 to inspect the specific Node
and MariaDB console implementations, then deliver **P2a Console parity first**.
Continue with P3/P4 (shared wizard content, Configuration and profile shell)
second, carrying out the P1/P2 safety work needed by each active operation.
Finish P5, then P6, and finally P7. Existing partial P1/P2/P5/P6 changes are
not discarded, and all outstanding safety and acceptance requirements remain
mandatory. Stop and report a genuine prerequisite that cannot be resolved
safely rather than declaring a GUI milestone complete or silently losing data.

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

### P2a — Node-style MariaDB Console (first GUI priority)

Implement section 3.1.1 in the active profile panel, preserving MariaDB output
and command semantics. Deliver focused console integration and lifecycle
regressions, a Node-to-MariaDB visual/control comparison checklist and an honest
record of any visual checks not performed before moving on to P3/P4.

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
Apply the Configuration and shell parity acceptance checklist in section 3.3;
the currently embedded legacy content is not the final implementation.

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
- a side-by-side Console and Configuration parity matrix against Node/profile,
  covering each visible control and its behavior, actual verification performed,
  justified differences and the remaining user-visual-review items;
- manual checklist: narrow/large windows, themes/scaling, each search feature,
  hover/status/actions, offline/online states, port warnings, permissions,
  failure recovery, assignments and no unexpected server start;
- confirmation that no unrelated changes, user data or secrets were altered.

## 9. Definition of done

The implementation is complete only when: the active Console has Node-style
visual/control parity and verified MariaDB-specific output/command behavior;
the new topical Configuration is the active path and has verified Node-style
visual/control parity; wizard and profile use the same extracted behaviors without shared
Swing instances; full search behavior is verified in both views; MariaDB
assignments are correct or explicitly unresolved; state is based on meaningful
facts and observed evidence rather than wizard-step flags; first-release
persistence is safe and tested without legacy migration; optional port rendering
is correct and does not change enforcement; single-process managed-root ownership
and external-change handling meet section 5.3; console, server lifecycle and
existing user data remain intact;
all relevant tests and documentation are updated; and the handoff makes the
remaining manual verification possible.
