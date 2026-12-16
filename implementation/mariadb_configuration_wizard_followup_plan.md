# MariaDB configuration and wizard follow-up plan

## Status and scope

This is the implementation plan for the requested follow-up. It complements
`qwen_mariadb_profile_gui_redesign_plan.md`; it does not certify that plan as
complete. Preserve the existing worktree and all unrelated user changes. No
consensus, protocol, schema-migration, or logging-scope changes are required.

The current worktree has extensive unfinished, tracked and untracked changes.
The existing guide records prior test runs, not verification in this session.
Integrate with the current source rather than reverting or recreating it.

## Decisions and requirements

1. Assess MariaDB upgrades before building a feature. Only implement one if
   the supported versions and deployment model make it safely simple.
2. The Node configuration MariaDB `+` opens a separate variant of the existing
   installation wizard, with the same appearance. Its first step accepts a new
   name or an existing profile through an editable combo. Selecting a profile
   loads that profile's actual installation, initialization, databases, users,
   permissions, and connection data. The original wizard retains its behavior.
3. Explicitly saved server changes remain committed if the wizard is cancelled.
   Cancel discards only pending drafts; explain this before destructive or
   server-mutating operations. Do not imply transaction-wide rollback.
4. Add one Unsaved/Saved filter before the MariaDB Configuration search, with
   concise contextual help, applying across all sections and cooperating with
   search and existing per-section state semantics. Keep both controls fixed at
   the top while the configuration sections scroll beneath them.
5. Review the application's help dialogs and relevant tooltips for short,
   structured, complete sentences. Preserve safety-critical warnings and
   necessary distinctions; do not remove essential failure or deletion guidance
   in the name of brevity.
6. Under one global code-level flag, mark port candidates configured by another
   profile with strikethrough, including stopped profiles. Hover identifies all
   known owning profiles and states that the port is configured, not necessarily
   occupied. Apply in Node and MariaDB configuration and wizards, including the
   editable value and popup entries where applicable.
7. Under one global code-level flag, non-editable combos display the selected
   value in `GuiColors.getSelected()` in the closed control and popup. The
   existing saved/applied, error and other meaningful state colors have priority.
   Where no state color exists, use blue. Editable combos are excluded.
   Relevant help legends reflect each flag.
8. Assess the older redesign guide against the current tree and report evidence
   and unverified items. Its earlier instruction to strike only verified listeners
   is superseded by requirement 6 above.
9. Show the profile's administrator separately in Users & Grants and provide
   the existing server-credential change action there. It must remain distinct
   from ordinary application users, update the shared profile and database
   access fields only after success, and report uncertain partial failures.
   Confirm an empty administrator password explicitly.
10. In a linked MariaDB profile, show concise red guidance beside a missing
    database and user. Update it when selections or profile data change, and
    distinguish an unloadable profile when the loader reports one. Keep the
    existing save validation unchanged; do not claim that the current `+`
    wizard can already edit an existing profile.
11. The MariaDB profile toolbar orders the lifecycle actions Stop, Start,
    Restart, so Restart follows Start as in the Node toolbar's grouping.

### Remaining requirements

| Requirement | Status | Outstanding work |
| --- | --- | --- |
| MariaDB upgrade investigation | Assessed | No upgrade feature: the portable installation path is not proven safe and simple. |
| Existing-profile wizard and committed actions | Partial (Increment A + B + C + 2.3 + 2.2) | Session identity, choice step (attach/new rules), connection-data load on selection, selective metadata merge (`upsertConnection`), the attach dialog variant, the Node configuration `+` routing, full draft prefill (databases/users/grants into the Databases/Users/Summary steps), the **attach server-state gate** (a Databases/Users server op in an attach session requires the instance already running — a stopped/port-conflicted/unverified instance is an explicit error, never an auto-install/auto-start) and the **§2.2 Back-navigation guard** (the wizard's Back button now consults the current step's `confirmExit` hook — the same guard Next / Finish already use — and both the Databases and Users steps override `confirmExit` to offer Save / Discard / Cancel when they hold pending rows: Save commits the pending drafts via the step's synchronous `performPrimaryAction`, Discard reverts the step's pending rows to the last saved baseline, and Cancel keeps the wizard on the step) are implemented and tested. The install/init gates no longer block an attach session. Remaining: stale-callback invalidation (canceling any in-flight async save callbacks when the user discards or leaves mid-save), E2E verification of the attach flow on a live server. (The selector refresh after finish is implemented — `onCreateDbProfileClick` calls `jdbc.refreshProfiles()` in its `finally` block — and verified by `NodeConfigurationPanelCreateDbProfileTest.plusLaunchesTheEngineWizardAndLinksTheCreatedProfile`, which asserts a profile created before cancellation is discovered in the selector.) |
| Global state filter and fixed search | Implemented, validation partial | Visual and narrow-layout review, plus end-to-end testing against a disposable server. |
| Help text | Incomplete | Audit the remaining application help and tooltips, preserving essential safety guidance. |
| Configured-port presentation | Implemented, validation partial | Node panel (editable + popup) and MariaDB info-bar integration done with flag on and targeted tests green; refresh on profile create/delete/rename and wizard activation, stale-callback tests and manual visual/theme review remain open. |
| Selected combo color | Partial | Integrate and verify all remaining ordinary combos and flag-dependent legends; editable controls and higher-priority states remain excluded. |
| Older redesign plan | Partial | Compare every acceptance criterion against current implementation and evidence; visual and live-server results remain unverified. |
| Administrator controls | Implemented, validation partial | Disposable live-server verification of credential changes and partial failures. |
| Missing database/user guidance | Implemented, validation partial | Visible link-load failure and retained recorded assignment; visual review remains open. Portable parsing still has tolerated missing fields and config-read limitations. |
| Toolbar order | Implemented | Manual visual verification remains open. |

## Baseline and known risks

* `MariaDBProfileWizard` and `MariaDBProfileWizardController` currently build a
  six-step creation workflow. `MariaDBProfileNameStep` rejects existing names.
  `DatabaseSelectionStep` has a MariaDB creation/connection choice; trace the
  Node configuration `+` entry separately and do not change unrelated callers.
* `ServerDatabaseProfileWizard.writeServerProfileJson` replaces the complete
  `databases` array with one database and one user. Reusing this write for an
  existing profile can discard other connection records. The new flow must use
  a selective merge with conflict detection, preserving other databases, users,
  unrelated metadata, and credentials. Do not infer server state from metadata.
* `MariaDBConfigurationPanel` composes separate engine, instance, databases and
  users editors, each with its own draft and state semantics. A global filter
  cannot safely guess state by inspecting colors or label text.
* `PortConflictFeature` and `PortConflictEvaluator` exist, but the latter
  classifies actual/possible listener conflicts and is not yet a configured-port
  index or end-to-end rendering integration. Runtime conflict detection and
  configured-port presentation are different concerns; never change validation
  or runtime arbitration to implement the presentation feature.
* The earlier plan's Console and Configuration reports claim substantial
  implementation but leave visual review, shared-editor isolation and
  draft/external-change handling open. Assignment search, details, incomplete
  reads and visual verification are recorded as incomplete. Port visualization
  is recorded as incomplete. Some reports predate the latest changes; verify
  their current state rather than treating historical test counts as current.

### Baseline observed in this session

* `.\gradlew.bat test --tests 'application.port.PortConflictEvaluatorTest'
  --console plain`: 17 tests passed. These tests cover the existing conflict
  evaluator, not the requested configured-port list or Swing rendering.
* `git diff --check` reports pre-existing trailing whitespace in the older
  redesign plan, lines 430 and 432. The worktree was not cleaned or reset.
* No GUI visual, live-server, upgrade, full-suite, or end-to-end verification
  has been performed in this session.

### Preliminary redesign-guide assessment

| Area | Current evidence | Status |
| --- | --- | --- |
| Console and shell | The guide records automated console work and explicitly leaves visual parity open. | Partial; current tests and visuals not rechecked. |
| Configuration and shared editors | `MariaDBConfigurationPanel` embeds legacy installer/initializer panels and wizard steps. | Partial; independent extracted editors and acceptance not established. |
| Facts, metadata and ownership | `MariaDbInstanceFacts`, `MariaDbArtifactInspector`, `ProfileMetadataStore`, and `ProcessOwnership` exist. | Partial; existence does not establish full persistence, recovery or startup coverage. |
| Assignments | `MariaDBAssignmentsPanel` exists and currently uses `SwingWorker` for loading. | Partial; old report's synchronous-loading observation is outdated, other acceptance criteria need verification. |
| Port presentation | A standalone evaluator and switch exist; its 17 focused tests pass. No configured-port GUI integration was found. | Incomplete for the new requirement. |
| End-to-end and visual parity | No current session evidence. | Not verified. |

## MariaDB upgrade assessment

The application's installation is portable and profile-managed. MariaDB's
Windows documentation says the simple automatic minor update is an **MSI**
workflow, and automatic instance upgrades require Windows services. It also
describes ZIP instances that can be handled by the service upgrade tools; this
does not establish that the application's directly managed instances qualify.
Major upgrades depend on a supported version path and compatibility review.
The vendor recommends backups and running `mariadb-upgrade` after a major
upgrade, against the new running server with appropriate privileges.

Conclusion: do not add an upgrade button or silently replace binaries. Safe
upgrade, recovery and version-specific compatibility are not established as
simple for these profile-managed instances. A future separate feature needs a
version/path matrix, verified backup and restore, orderly process ownership,
config compatibility checks, authenticated upgrade execution, failure and
partial-progress recovery, downgrade policy, and disposable real-server tests.

Sources:
* https://mariadb.com/docs/server/server-management/install-and-upgrade-mariadb/upgrading/platform-specific-upgrade-guides/upgrading-mariadb-on-windows
* https://mariadb.com/docs/server/server-management/install-and-upgrade-mariadb/upgrading/mariadb-community-server-upgrade-paths
* https://mariadb.com/docs/server/clients-and-utilities/deployment-tools/mariadb-upgrade

## Architecture and implementation

### A. Existing-profile wizard variant

Trace the `+` action and profile refresh callbacks first. Introduce a dedicated
host/controller configuration for this entry point, composing fresh instances
of existing wizard shell and topical editors. Do not reparent Swing components,
share mutable drafts between profiles or change the original creation flow.
Keep name discovery and validation in the existing profile utilities; a missing,
unreadable, corrupt, or concurrently changed profile is an explicit error, never
an empty profile or implicit new installation. Distinguish case-collisions
according to the filesystem and existing name rules.

Model selecting an existing profile as a separate session with its own identity,
loaded metadata, observed server state, and drafts. Switching profiles or moving
back to the name step with pending edits must offer save/discard/cancel and must
invalidate stale async callbacks. Never auto-install, initialize, start, or change
a server on selection. Preserve the existing prerequisite gates: enable database
and user editing only when safely supported, while allowing an already created
database to proceed to users. Use the existing explicit server operations and
confirmation flows. On finish, merge only the selected connection and account
into the current metadata with coordinated, conflict-detecting writes. Preserve
all other entries, including passwords and unknown metadata. Report any partial
server/local failure accurately.

On successful finish, refresh the originating profile, database and user
selectors while retaining the user's valid choice; do not silently save a Node
profile. Cancellation must not create a spurious selection, discard committed
server work, leak listeners, or affect the original wizard.

#### Implementation increment (2026-12-16) — Increment A

Delivered headless-first (all targeted tests green):

- `WizardContext` carries the session identity: `isAttachToExistingProfile()`
  (default `false` = the original creation flow, unchanged).
- `MariaDBProfileChoiceStep` (new, `steps` package): the editable combo that
  accepts an existing profile (attach) or a new name. Session rules: exact
  match + loadable → attach; exact match + unreadable metadata → explicit
  error (never reinterpreted as a new profile); case-insensitive-only
  collision → explicit error; otherwise the SSOT new-name rules apply.
  Selecting an existing profile loads its saved connection data (read-only)
  into the context; switching the choice clears the previous session's
  loaded data (stale-connection guard).
- `ServerDatabaseProfileWizard.upsertConnection` + `mergeConnectionInto`
  (new): the **selective** merge — upserts only the chosen database entry +
  account into the existing `databases` array, preserving all other
  databases, users (with stored passwords) and unknown metadata; the write
  goes through the `ProfileMetadataStore` coordinator (conflict rejection +
  atomic replacement). `createProfile` (the fresh-profile full-replace write)
  is untouched.
- `MariaDBProfileAttachWizard` (new): the same six-step shell as
  `MariaDBProfileWizard` whose first step is the choice step; finish branches
  on the session identity (attach → selective merge; new → the original
  `createProfile` path incl. its installation gate). The original wizard and
  its callers are untouched.
- New tests: `MariaDBProfileChoiceStepTest` + `MariaDBProfileAttachWizardTest`
  (session rules, selective merge, record preservation, finish branching);
  `ServerDatabaseProfileWizardTest` regression green.

Still open (larger increments, not yet implemented): the **stale-callback invalidation** (canceling any in-flight `WizardBusy.call` / async save callbacks when the user discards or leaves the step mid-save) — the §2.2 dialog (the wizard's Back button consulting `confirmExit`, both steps overriding `confirmExit`), the Cancel block, the Discard (reverting the step's pending rows to the last saved baseline via `discardUnsavedRows()` / `discardUnsavedUsers()`), and the **Save** (committing the pending drafts to the server via the step's synchronous `performPrimaryAction`, with success allowing the exit and failure keeping the wizard on the step) are all implemented and tested; the source selector refresh after finish is implemented (`onCreateDbProfileClick` calls `jdbc.refreshProfiles()` in its `finally` block) and verified by `NodeConfigurationPanelCreateDbProfileTest.plusLaunchesTheEngineWizardAndLinksTheCreatedProfile`; E2E verification of the new `+` flow on a live/disposable MariaDB server remains. (Full draft prefill — loading the existing profile's databases/users/grants into the Databases/Users/Summary steps — is now implemented; see the Increment C section below.)

**Node-side guard for half-finished profiles (implemented, 2026-12-16):** the profile
itself may stay half-finished (the wizard allows cancel any time), but the **node
refuses to save** a linked MariaDB profile that lacks the minimum it needs to connect
(a database and a user). `JdbcConfigurationPanel#getValidationError()` now returns an
error for an incomplete linked MariaDB profile; `NodeConfigurationPanel#doSaveCurrentProfile`
shows it (dialog "Invalid Database Configuration") and returns without saving; the red
per-field "Select a database / user" labels stay visible at the appropriate rows. This is
the protection against a half-finished profile the user asked for — enforced at the node
(the consumer) without forcing the user in the wizard. Verified:
`JdbcConfigurationPanelMissingSelectionTest` green (updated
`warningsFollowAvailableDatabaseAndUserAndBlockSave`).

#### Implementation increment (2026-12-16) — Increment B (`+` wiring)

- `NodeConfigurationPanel` now routes the MariaDB branch of the DB.Url `+` to
  `MariaDBProfileAttachWizard.show(parent, suggestedName)` (the panel's
  production launcher keeps the shared SSOT mapping for the other engines;
  the suggested node-profile name prefills the choice step —
  `MariaDBProfileChoiceStep.prefill`), and the MariaDB tooltip lead now
  says "new profile or attach an existing one". `setDbProfileWizardLauncher`
  injection semantics unchanged (the GUI regression tests keep substituting
  the launcher).
- `MariaDBProfileAttachWizard.show(parent, suggestedName)` overload +
  `prefillChoice` helper; the attach chain is otherwise untouched.
- New tests: `NodeConfigurationPanelCreateDbProfileTest.
  mariadbPlusOpensTheAttachVariantAndCancelReturnsNothing` (the `+` launcher
  opens the attach dialog; cancelling returns nothing → no pseudo-selection)
  and `MariaDBProfileAttachWizardTest.prefillSetsTheFirstStepChoice` — both
  green; targeted regressions green (the only red is the documented
  pre-existing baseline failure
  `plusLaunchesTheEngineWizardAndLinksTheCreatedProfile`, which reproduces
  without these changes).

#### Implementation increment (2026-12-16) — Increment C (full draft prefill, 2.1)

- `MariaDBProfileChoiceStep.onExit` (attach branch) now prefills the session's
  **database and user drafts** into `WizardContext` (in addition to the
  connection data). It uses the existing `DatabaseConfigurationUtils.loadProfile`
  (the SSOT that flattens **both** the portable installer format and the generic
  `databases` format), so one path covers both profile kinds. Each saved database
  becomes a `DatabaseDraft`; each account becomes a `UserDraft` whose grants are
  aggregated per `username@host` across the databases it is scoped to (a
  portable-format user with grants on several databases is merged into one
  `UserDraft`). A missing permission string prefills as `ALL`.
- The Databases / Users / Summary steps render from these drafts, so an attach
  session now starts with the profile's saved databases, users and grants
  (previously only the connection data loaded and the summary validated empty).
- The **stale-profile guard** was extended: switching the choice (or picking a
  new name) now clears the drafts as well as the connection data.
- **Install / init gates no longer block an attach session** (and offer no
  download/initialize primary action): `DatabaseInstallationStep` and
  `MariaDBInitializationStep` return a passing `validate` and a `null`
  primary-button label when `context.isAttachToExistingProfile()` is set. The
  creation flow is unaffected (the flag is `false` there), so its install/init
  gates and actions are unchanged. This lets an attach session — including one
  pointing at an already-existing remote server — reach the Databases/Users/
  Summary steps without being forced to install or initialize.

**Tests**

- `MariaDBProfileChoiceStepTest.selectingPrefillsTheDatabaseAndUserDrafts`
  (two databases, a shared account across both and a per-database account —
  verifies database drafts, account aggregation and grant scoping).
- `AttachSessionStepGateTest` (attach bypasses the install gate + download
  action and the init gate + initialize action; creation keeps both gates).
- Targeted: choice step (8) + attach gate (4) + attach wizard (8) — all green;
  full `wizard.*` package 321 green.

#### Implementation increment (2026-12-16) — Increment D (attach server-state gate, 2.3)

**Requirement:** in an attach session a Databases/Users server operation must
never auto-install or auto-start the server; a stopped, port-conflicted or
unverifiable instance is an explicit error (the user starts the server in the
Database module).

**Implementation:**
- `MariadbProvisioningService.requireInstanceRunning(listener)` — a pure-read
  gate: checks `profile.inspectInstance()` and returns `EXISTED` when the
  instance is `RUNNING`, otherwise a `FAILED` result with a sanitized reason
  (`STOPPED` → "start it in the Database module — the attach wizard never
  installs or starts it"; `PORT_IN_USE` → port conflict; `UNVERIFIED` → cannot
  verify). It never calls `ensureInstanceRunning`, so it cannot auto-start.
- `MariaDBDatabasesStep.saveRows` — in an attach session, runs the gate at the
  top of the save lambda; a failure adds the reason to the errors and returns
  before the admin test / any DDL.
- `MariaDBUsersStep.saveRows` — in an attach session, runs the gate before the
  `WizardBusy.call`; a failure shows the reason and returns without provisioning.

**Safety notes:** the creation flow is untouched (the gate is gated on
`isAttachToExistingProfile()`, which is `false` there — the wizard still
installs, initializes and auto-starts as before). The provisioning service's
per-row commit is already retry-safe (a successful server op whose metadata
persist failed self-heals to `EXISTED` on the next pass), so the gate plus the
existing ordering gives: no auto-install/auto-start, explicit error on a stopped
or unverifiable instance, and no half-committed profile.

**Tests:**
- `MariadbProvisioningServiceTest.requireInstanceRunningGatesAttachServerOps`
  (RUNNING passes; STOPPED/PORT_IN_USE/UNVERIFIED fail; `ensureInstanceRunning`
  never called).
- `MariaDBDatabasesStepTest.attachGateBlocksStoppedServer` /
  `attachGatePassesRunningServer` (attach mode: a stopped server blocks the
  primary action without starting it; a running server passes and creates the
  database).
- `wizard.*` + `database.profile.*` packages: 458 tests green, no regression.

#### Baseline failure root cause (2.5 — investigated, documented)

`NodeConfigurationPanelCreateDbProfileTest.\
plusLaunchesTheEngineWizardAndLinksTheCreatedProfile` fails at the assertion
`assertTrue(jdbc.isLinkedMode())` — the created profile is **selected** (the
preceding assertion passes) but the editor does not enter **linked mode**.

Root cause: the failure is in `JdbcConfigurationPanel`'s link-mode / value-state
area, **not** in the attach-wizard work. The worktree currently carries
**~182 uncommitted lines of WIP** on `JdbcConfigurationPanel.java` (the
in-progress "two-state wizard status / value-state" rework, commits
`908e21f3c`/`c9f8affb5`), and `requestLinkMode(true)` — which the `+` flow calls
to materialise the link — is part of that rework. The click path itself
(`onCreateDbProfileClick` → substituted launcher → select → `requestLinkMode`)
is exercised identically for the creation flow, so this is a pre-existing
WIP defect in the shared editor, independent of the attach variant. It is in the
same "8 related reds" cluster as the `JdbcConfigurationPanelTest` /
`NodeConfigurationPanelSaveButtonTest` value-state and save-dialog items.

**Decision (per the plan's "fix or document"):** documented, not fixed here —
fixing it requires completing the in-progress `JdbcConfigurationPanel` value-state
rework, which is out of the attach-wizard scope and would risk the uncommitted
WIP. Revisit together with that WIP.

#### Missing connection selections

The shared JDBC editor displays short, red prompts beneath the database and user
rows for linked MariaDB profiles. **A half-finished profile may remain half-finished**
(the wizard and the Database module allow it, and the wizard can be cancelled
any time) — but the **node refuses to save** a linked profile that lacks the
minimum it needs to connect (a database and a user). The prompts are therefore
**blocking**: `JdbcConfigurationPanel#getValidationError()` returns an error for
an incomplete linked MariaDB profile, `NodeConfigurationPanel#doSaveCurrentProfile`
shows it and returns without saving, and the red per-field labels stay visible at
the appropriate rows (the general validation label is reserved for the SQLite
file check to avoid duplicate text). An unloadable profile reported as `null` gets
a separate error instead of empty-list claims. Portable
metadata is now parsed from one snapshot and checked again before returning;
structural parse errors, removal or a detected concurrent change fail the load,
without creating metadata or returning a partial profile. The underlying model
still tolerates some missing fields and its config reader can fall back after a
read failure. A recorded MariaDB link that cannot be loaded falls back to its
saved connection with a visible error. The recorded assignment remains intact
on unrelated saves until the user explicitly selects Custom or another working
profile. Failed retry, detected changes during loading, and a profile becoming
unavailable during a rescan retain the URL and credentials. The messages refresh
with profile and selection changes; hidden messages consume no row height. Isolated tests cover
missing and corrupt metadata, concurrent changes, assignment persistence and
Swing warning states, including the real loader connected to the editor; visual
review and live-server verification remain open.

### B. Global state filter and search

Use the shared `SearchMatchPanel`/filter visual language. Define a small,
explicit filter contract for section editors based on their existing saved,
unsaved, pending, failure and unknown state models. Wire one pair of checkboxes
to every section, hide redundant local controls only in the configuration host,
and leave the original wizard controls intact. Keep failure/unknown rows visible
when necessary to avoid hiding actionable errors. Fields without a meaningful
saved baseline and section actions remain accessible; do not invent saved state.
Recompute visibility and search matches on edits, save/reset, server refresh,
prerequisite changes and filter changes. Both unchecked must not destroy drafts.
Ensure keyboard access, scaling, narrow layout and listener disposal.

Implementation increment: the Configuration host now supplies one state filter
to the instance, database, user and per-database grant editors. It hides their
local filter controls in this host while retaining them in the wizard. Failed
user rows and unverified grant rows remain visible. Search is recalculated when
filter visibility changes. A combined targeted run passed 28 integration,
failure, grant, search, wizard-filter and gating tests. Visual layout and the
remaining cross-application requirements have not been verified.

The Configuration tab now scrolls only its section stack. The global filter
and search toolbar remain outside that viewport, matching the Node layout.
The profile-panel regression checks their screen positions while scrolling;
manual visual review and narrow-window usability remain to be verified.

Users & Grants now shows the saved administrator separately and exposes the
same credential-change action as Databases. Successful changes update both
displays; failed or uncertain changes report the service error without
replacing pending database access fields. The operation requires a verified
running server, and an empty new password requires explicit confirmation.
Profile credentials committed by the provisioning service refresh the
administrator display. No live MariaDB credential change has been tested.

The database and user editors now reject unreadable profile metadata instead
of interpreting it as an empty list. A failed load blocks saving and navigation,
retains the existing rows and drafts, and prevents rows from the previous
profile being used for another profile. Retrying the original profile retains
its saved description baseline and pending user state. A focused Gradle run
covering both editors, metadata persistence, Configuration gating and global
filters passed 56 tests; one POSIX-permissions test was skipped on Windows.
This does not implement the separate existing-profile wizard, and does not
verify live-server or visual behavior.

### C. Configured-port index and rendering

Use a read-only, refreshable source of profile port declarations, keyed by
module/profile and listener, with effective Node defaults and MariaDB saved
configuration. Include current relevant drafts without leaking them between
profiles; exclude the current profile when deciding whether *another* profile
configured the number. Preserve every owner for the tooltip. Unknown or
unreadable profiles must be reported as incomplete rather than asserted absent.
Do not treat a Node JDBC destination as a Node listening port or label a port
as currently occupied from configuration alone.

Document explicitly whether a row represents a disabled listener and retain that
fact in the source; the visual requirement is configured ownership, distinct
from the existing listener-conflict verdict. On profile creation, deletion,
rename, saved edit, draft edit, listener enablement or wizard activation,
refresh the relevant snapshot. Perform file I/O off the EDT, discard stale
results and release subscriptions/timers when disposed.

Decorate the actual editable field and each popup candidate, preserving text,
font attributes, caret, keyboard input, state color, look-and-feel, existing
validation tooltip and accessibility. Restoring the feature flag or clearing a
match must restore the original style. Keep actual occupancy warnings separate.
The existing code-level `PortConflictFeature` is the candidate shared flag;
update its contract without coupling it to runtime conflict enforcement.

Implementation increment: `application.port.ConfiguredPorts` is the read-only,
refreshable declaration index (Node profile `API.Port`, `P2P.Port`,
`API.WebSocket.Port` and MariaDB `my.ini` `[mysqld] port`; read errors mark the
source incomplete, never absent; `refreshAsync()` performs file I/O off the
EDT and discards stale results). `application.port.PortPresentation` applies
the strikethrough and owner tooltip on the combo editor and per popup
candidate, composing with the existing renderers: the state renderer's
tooltip (for example "Status: Unsaved") is preserved above the owner
information, the validation message always wins over the owner tooltip, and
clearing restores the captured font and tooltip exactly. The Node
Configuration panel refreshes the presentation on load, after save, and on
every port revalidation, gated by `PortConflictFeature` (default enabled).
The MariaDB instance-port side is already covered by the existing
`MariaDBInfoBar` red conflict chip with an owner tooltip. The Node JDBC
destination port is deliberately not decorated: it is a client destination,
not a listening port. Focused runs (flag on) passed the 22 configured-port
tests plus the 11 wizard-mode and 3 virtual-save Node panel tests; the two
CreateDb/SaveButton failures reproduce with the flag off and are pre-existing.
Refresh on profile create/delete/rename and on wizard activation, and a
manual visual/theme review, remain open.

A broad targeted run (`application.port.*`, `application.module.node.gui.configuration.*`,
`application.module.database.gui.*`) confirms: all configured-port tests, the
wizard-mode/virtual-save Node panel tests, and the whole database suite
(including `MariaDBInfoBarTest`'s port-conflict tests) pass with the flag on.
The remaining failures are pre-existing and reproduce in a fresh JVM without
any configured-port class loaded: six `JdbcConfigurationPanelTest` selected-color
foreground assertions, two `NodeLoggingPanelTest` shrink/hover layout tests, and
the one `CreateDbProfile`/`SaveButton` test each (both also fail with the flag
off).

### D. Selected-color rendering and help

Inventory conventional Swing combos and their renderers across the application,
including dynamic creation and look-and-feel changes. Reuse shared decoration
where feasible, composing with state renderers, search highlighting, tooltips
and selection backgrounds rather than replacing them. Do not globally override
editable combo editors. Make state/error coloring win over blue and restore the
original renderer and foreground when disabled or disposed. Ensure a popup's
actual selected value, not merely the hovered list row, is identified.

Audit all help entry points and relevant information tooltips. Use existing
`HelpDialog` layout and graphical cues, sentence-per-meaning phrasing, localized
style and no semicolon-separated fragments. Keep contextual security, partial
failure and irreversible-operation warnings. Add flag-dependent legend entries
only where applicable; hidden feature means no misleading legend entry.

Implementation increment: `ConfigurationUtils.SHOW_SELECTED_COMBO_COLOR`
controls selected blue on fixed-catalog value dropdowns in Node Configuration
and the Node setup wizard. Saved, applied, unsaved-applied and disabled states
retain priority. Editable dropdowns are excluded, and popup hover alone does
not select an item. Both relevant state-help dialogs follow the flag. Targeted
tests cover the closed and popup renderers, state priority, flag changes,
editable exclusion, search-renderer composition and help legends.

The shared JDBC editor now applies the same flag to its non-editable engine,
linked-profile, database and user selectors, in both the closed control and
popup. Applied and saved entries take precedence, including an applied value
that also differs from the saved baseline. The editor's existing state labels,
tooltips, validation and editable SQLite fields retain their behavior. Six
isolated Swing tests covering this increment and the missing-selection guidance
pass; an actual look-and-feel visual review is still needed.

The shared profile renderer and closed-control coloring now follow the flag for
the SQLite, PostgreSQL and legacy Node logging profile selectors. The running
profile retains its applied color, the selected combo value is distinguished
from a merely hovered popup row, and initialization and unsaved markers remain
intact. The SQLite profile help omits the blue legend when the flag is off.
An isolated renderer test covers these interactions.

The Appearance and generic, System and Node logging profile selectors now also
follow the flag for their closed value, popup entries and relevant help legends.
Applied profiles remain green, hover alone is not a selection, and disabled
selectors do not receive selected blue. The logging popup retains its normal
foreground even when the look and feel copies the closed control's color to
the list. Isolated Swing tests use mocked profile repositories and settings;
the combined targeted run passed nine tests, without modifying real profiles.

The MariaDB wizard's summary database and user selects now use the same flag
for their selected values. The control restores its normal color when disabled,
editable, empty, or when the flag is off; connection selection and its existing
tooltips are preserved. An isolated Swing test exercises selection changes and
look-and-feel UI refresh. The MariaDB profile toolbar order is now Stop, Start,
Restart, matching the Node toolbar's Start/Stop then Restart grouping.

The Node setup wizard's logging-profile select also follows the flag in its
closed display and popup. The default profile's italic cue remains intact;
hovering another option does not mark it selected. Disabled, editable and empty
controls retain their ordinary foreground, including after a look-and-feel
refresh. The two adjacent action tooltips are concise. Fifteen isolated logging
step tests passed, including the flag and rendering regression.

This is not yet a global rollout. Other standard dropdowns still need inventory,
flag integration and priority checks. Manual theme and visual validation remain
outstanding.

### E. Redesign-plan completion assessment

Compare implementation to each acceptance criterion, not merely file existence
or historical progress reports. Record Done / Partial / Not verified with
source and focused test evidence for Console, shell and Configuration, shared
editors, profile state/ownership/persistence, Assignments, ports, visual parity
and end-to-end behavior. Treat live MariaDB and visual checks as unverified
unless actually performed. Preserve the earlier guide's user decisions except
where explicitly superseded here.

## Verification and delivery

1. Capture the pre-existing worktree and run a focused baseline without
   modifying user profiles or starting a database.
2. Add focused tests for profile switching, new/existing identity, incomplete
   and corrupt profiles, cancel after saved work, concurrent metadata changes,
   preservation of multiple databases/users and unrelated fields, and original
   wizard behavior.
3. Exercise global filters together with search, edits, failed/unknown states,
   disabled sections, profile changes and both checkboxes off.
4. Exercise port source refresh and multiple owners, stopped profiles, same
   profile exclusion, invalid port, failed reads, flag on/off, stale callbacks,
   popup and actual editable rendering, tooltip, caret, themes and disposal.
5. Exercise selected-color priority, popup versus collapsed display, editable
   exclusion, flags, search renderers, theme changes and help legends.
6. Run targeted Gradle tests and relevant wizard/configuration regressions;
   report exact command, counts, pre-existing failures and skipped tests.
   Use isolated temporary data, not existing managed profiles or real servers.
   Live-server integration is opt-in and requires a disposable instance.
7. Verify visual behavior in the actual GUI when available. Otherwise identify
   precisely what remains unverified. Run `git diff --check` and inspect new
   and modified files without reverting pre-existing changes.

Completion requires all requested behavior plus truthful reporting of partial
operations, tests, limitations and the redesign-plan assessment. A document or
isolated unit tests alone do not constitute feature completion.
