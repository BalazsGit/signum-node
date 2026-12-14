# Qwen instructions: MariaDB wizard — multiple databases and users, launched from the Configuration "+"

> **Historical reference:** This guide describes an earlier wizard task, not
> the current MariaDB profile redesign. Do not execute its phases or recreate
> old step fields from it. For the redesign, current source is the baseline and
> [the MariaDB profile redesign guide](qwen_mariadb_profile_gui_redesign_plan.md)
> takes precedence wherever the documents differ. Preserve existing behavior
> unless the redesign guide explicitly calls for a change.

You are adapting an existing Java 21 Swing codebase (Signum Node). Read `CLAUDE.md` first and follow it.
Make surgical changes. Do not touch protocol/consensus code (`brs/*`). Do not touch the untracked
`implementation/logging-implementation.pdf`. Background/analysis: `implementation/mariadb_wizard_databases_users_plan.md`
(for the earlier wizard task, this file superseded that document's open questions and phases).

Work in the phases below, **one phase per commit-sized change**, run the phase tests, and stop after each phase
with a short report (changed files, tests run, anything skipped and why). Claude will review each phase.

## 0. Decisions (already made — do not re-ask)

| # | Decision |
|---|---|
| D1 | Entry point (phase 1): the discreet **"+" button next to the DB.Url / "Link new database" row** of the node Configuration → Database section (`NodeConfigurationPanel.createDbProfileBtn`, handler `onCreateDbProfileClick`). It already launches `DatabaseSelectionStep.defaultProfileWizardLauncher(engine, suggestedName)`: SQLite → `SqliteDatabaseProfileWizard.show`, server engines → `ServerDatabaseProfileWizard.show` (URL only). **For MARIADB it must launch the full `MariaDBProfileWizard`** (download/install/initialize/databases/users/summary) exactly like the SQLite flow: wizard returns the created profile name (or `null` if cancelled) and the caller selects + links it. |
| D2 | New wizard step order: **Name → Install → Initialize → Databases → Users → Summary** (6 steps; the old `MariaDBConnectionStep` is removed from the chain). |
| D3 | Admin (root) credentials are NOT a separate step. They are a collapsible "Admin access" section at the top of the **Databases** step (user prefilled `root`, password field with show/hide, "Test admin access" button). Reuse `MariadbProfile.getAdminUsername/getAdminPassword/changeAdminCredentials`. |
| D4 | Any number of databases per engine profile; any number of users per profile; per user a grant row per database (preset combo: `ALL PRIVILEGES`, `READ ONLY` (SELECT), `READ/WRITE` (SELECT, INSERT, UPDATE, DELETE), `CUSTOM…` → the legacy granular checkboxes `GRANULAR_PERMISSIONS`). Reuse the legacy constants/mapping (`MariadbProfile.mapPermissionsToSql`, `ALL_PERMISSIONS_KEYWORD`). |
| D5 | Items are created on the server **when the step's primary button is pressed** ("Save & Next"/"Create & Next" semantic, same label rule as the other wizards: unsaved/uncreated items present → "Create databases & Next" / "Create users & Next", else "Next"). No separate "create on server" button. |
| D6 | Passwords: keep the current profile.json behaviour (as `MariadbProfile` already stores them). Never write them to logs, tooltips, exception messages or the summary text unless the user pressed "Show passwords". |
| D7 | Existing profiles that already have `createdDatabases/createdUsers` are shown with state `Created` (no duplicates, no re-create). |
| D8 | Phase 2 (later, separate commit): "+" next to the Database / Username fields of a half-configured OWN profile → same wizard opened at the Databases / Users step (`Mode.ADD_DATABASE`, `Mode.ADD_USER`, `Mode.RESUME_SETUP`). Design the launcher now so this is a parameter, but implement only phase 1 + the launcher modes' skeleton unused code-free (no dead code: add modes only when phase 2 starts). |
| D9 | Scope: only OWN profiles under `./database/MariaDB/<name>` get these features. Connecting to an external server keeps the existing `ServerDatabaseProfileWizard` — expose that as an explicit second choice (see phase 6). |

## 1. Contract with existing patterns (copy, do not invent)

- Wizard framework: `WizardStep`, `WizardContext`, `SetupWizardDialog`, `MariaDBProfileWizardController.defaultSteps()` (step list is the SSOT; "Step X of Y" is derived from it).
- GUI consistency (mandatory, all new UI):
  - Text-field/combos: `ConfigurationUtils.valueStateStyle`, `styleComboEditor`; editable value combo pattern = `InitializationValueCombo` in `MariaDBLegacyProfilePanel`.
  - State colours via `GuiColors` only (`getSaved()`, `getUnsaved()`), never hard-coded, never cached. Rows: **value and key label** share the state colour; ` *` suffix on unsaved rows (see `implementation/qwen_state_label_coloring_instructions.md`).
  - Search/Show-values toolbar: same compact `MigLayout("insets 0 4 0 4, gap 4 0, hidemode 3", "[40::,fill][][][]")` as `MariaDBLegacyProfilePanel`/`NodeConfigurationStep`.
  - Narrow layouts: panels must shrink to 400 px (`setMinimumSize(new Dimension(0,0))`, `growx`, `getPreferredSize` width trick as in `MariaDBConnectionStep`/`MariaDBSummaryStep`). MigLayout: use `hidemode 3` wherever components toggle visibility.
  - Texts: `WizardTexts.responsiveHeading/responsiveInfo`.
  - Button labels: primary button "Save & Next"/"Next" rule as in `MariaDBInitializationStep`.
- Legacy behaviour reference: `MariaDBLegacyProfilePanel.populateStep3Content` (~l.1469) and its workers (`executeCreateDatabaseWorker`, user creation worker with `tempGrantsForNewUser`). Mirror the order and wording, not the code (no Swing code copy-paste; extract shared logic to the service).
- Layering: no SQL in GUI classes. Constructor injection only. No new stateful static references.

## 2. Phase 1 — Headless service layer (no GUI)

Goal: safe, testable server provisioning.

1. `application/module/database/profile/MariadbSqlIdentifiers.java` (new, final util)
   - `requireDatabaseName(String)`: `^[A-Za-z0-9_$]{1,64}$`, not a reserved system schema (`mysql`, `information_schema`, `performance_schema`, `sys`), else `IllegalArgumentException` with a user-facing message.
   - `requireUserName(String)`: `^[A-Za-z0-9_.\-]{1,32}$`.
   - `requireHost(String)`: `localhost`, `%`, IPv4/IPv6 literal, or hostname `[A-Za-z0-9._%\-]{1,255}`.
   - `quoteIdentifier(String)`: backtick-quote with `` ` `` doubled. `quoteString(String)`: single-quote with `'` and `\` escaped (used for user/host/password because `CREATE USER ... IDENTIFIED BY` cannot be parameterised).
2. `application/module/database/profile/MariadbProvisioningService.java` (new)
   - Constructor: `(MariadbProfile profile, ConnectionFactory connections)`; `ConnectionFactory` is a tiny functional interface `Connection open(String url, String user, String password) throws SQLException` (production impl = `DriverManager::getConnection`) so tests inject a fake.
   - Methods (all take a `ProgressListener`, all idempotent, all validate input first with `MariadbSqlIdentifiers`):
     - `testAdminAccess(ProgressListener)` → `boolean`/throws with clear message (instance not running, bad credentials).
     - `listDatabases()` → set of existing non-system schema names; `listUsers()` → `user@host` set.
     - `createDatabase(String name, ProgressListener)` → `CREATE DATABASE IF NOT EXISTS`; returns `true` if newly created.
     - `createUser(String user, String host, String password, ProgressListener)` → `CREATE USER IF NOT EXISTS` + `ALTER USER ... IDENTIFIED BY` (same semantics as `setupDatabase`).
     - `grant(String user, String host, String database, String sqlPermissions, ProgressListener)`; `database` may be `*` only for the explicit global grant.
     - `flushPrivileges()`.
   - Uses `profile.ensureInstanceRunning(listener)` first and the admin credentials from the profile. Never logs passwords.
   - Persists model state through the existing `MariadbProfile` mutators (`addCreatedDatabase`, `addCreatedUser`, `addUserGrant`, `setStep3Completed`, `updateReadiness`, `saveToProfileJson`) **only after** the server call succeeded for that item.
   - Per-item results: return a small immutable `ProvisioningResult(name, Status{CREATED, EXISTED, FAILED}, String error)` list so the GUI can show partial success. Never throw on the first failing item; continue, collect, report.
3. Do NOT remove `MariadbProfile.createDatabase/setupDatabase` (legacy panel still uses them). Optionally make them delegate to the new util for escaping; if you change them, keep behaviour and add a regression test.
4. Tests (`test/java/application/module/database/profile/`): `MariadbSqlIdentifiersTest` (valid/invalid: empty, 65 chars, backtick, apostrophe, `;`, `--`, unicode, `mysql` schema, quote/escape output), `MariadbProvisioningServiceTest` with a fake `ConnectionFactory`/mock `Connection`/`Statement` capturing SQL: idempotent create, existing db → `EXISTED`, failure of item 2 does not stop item 3, SQL text exact for GRANT/CREATE USER with a password containing `'` and `\`, password absent from logs (assert via captured log or from the result strings).

## 3. Phase 2 — Wizard state

1. `WizardContext`: add (with getters/setters, defensive copies, no Swing types):
   - `List<DatabaseDraft> mariaDatabases` (`name`, `state`: `PLANNED|CREATED|FAILED`, `error`),
   - `List<UserDraft> mariaUsers` (`username`, `host`, `password`, `Map<String,String> grants` = databaseName → permission token, `state`, `error`),
   - `String mariaAdminUser`, `String mariaAdminPassword`,
   - `String primaryDatabase`, `String primaryUser` (the pair the node profile will use).
   Model classes as small nested/top-level immutable-ish classes in `application.module.node.gui.wizard` (not in the GUI step classes).
2. Seed from the existing `MariadbProfile` (D7) when the steps enter (`onEnter`): databases/users already in the profile appear as `CREATED`.
3. Test: `WizardContextMariaDraftTest` (defensive copies, seeding does not duplicate).

## 4. Phase 3 — `MariaDBDatabasesStep` (new `WizardStep`, id `mariadb-databases`)

UI (top → bottom; texts in English like the rest of the wizard):
1. Heading "Databases" + info text: "Create the databases this MariaDB server will host. You will assign users and permissions in the next step."
2. Collapsible **Admin access** section (D3): user, password (+show/hide toggle), "Test admin access" button + inline status. Collapsed (but status visible) once the test succeeded.
3. Toolbar: compact Search + Show values legend like the other panels.
4. Database list (rows): name field (state-coloured label+value, ` *` while `PLANNED`), state text (`Planned`, `Created`, `Failed: <reason>`), "Remove" (only for `PLANNED`; removing a `CREATED` one is NOT offered in the wizard — show a tooltip "Manage existing databases in the Database module").
5. "Add database:" name field + "Add" button (Enter also adds). Validation via `MariadbSqlIdentifiers` live (error text under the field, button disabled while invalid/duplicate case-insensitive).
6. Primary button label: any `PLANNED` present → "Create databases & Next" else "Next". Runs the creation in a `SwingWorker`, shows the existing progress dialog/pattern; after completion, states update per item; if any `FAILED` → stay on the step, show the errors, keep the failed rows editable/retryable.
7. `validate(context)`: at least one database (`CREATED` or `PLANNED`) and a successful admin test (or an already-initialized profile with stored admin creds that the test accepts); message tells exactly what to do.
8. Default suggestion: if the list is empty, prefill the add field with `signum` (the old connection step default).
Tests (`test/java/.../wizard/steps/MariaDBDatabasesStepTest`): add valid/duplicate/invalid, button label switches, remove planned, layout at 400 px (no horizontal overflow, copy the assertion style of `SetupWizardDialogLayoutTest`), key-label colour = value colour = `GuiColors.getUnsaved()` for planned and `getSaved()` for created. Use a fake service (inject via constructor; production constructor wires the real one).

## 5. Phase 4 — `MariaDBUsersStep` (id `mariadb-users`)

1. Heading "Users and permissions" + info: "Create the accounts that connect to your databases and choose what each may do."
2. Left: user list (rows with state like above). Right (or below at narrow width): grant editor for the selected user: one row per database from the Databases step (+ optional "global"): preset combo (D4) + "Custom…" opening the granular checkbox dialog (reuse legacy constants).
3. "Add user:" username, host combo (`localhost`, `127.0.0.1`, `%`, editable; reuse legacy `TYPICAL_HOSTS`), password (+show/hide, "Generate" button using `SecureRandom`, 20 chars), "Add" button. Duplicate = same `user@host`.
4. Defaults: first user prefilled `signum`@`localhost`, with `ALL PRIVILEGES` on the first database.
5. Primary button: pending users/grants → "Create users & Next", else "Next". Creation via the service (create user, grants, flush) per user; per-user result states, partial failure handled as in phase 3.
6. `validate`: ≥ 1 user with ≥ 1 grant; a **primary connection** is derived: first user + first database it has a grant on, unless changed in the Summary.
Tests: add user, password generator output length/charset, duplicate `user@host`, grant combo → permission token, label colouring, 400 px layout, partial failure display.

## 6. Phase 5 — `MariaDBSummaryStep` rewrite + finish

1. Replace the text area by a structured read-only view (sections, monospaced values are fine): Profile name, Engine/Version/directory, **my.ini** (path + the managed properties: port, datadir, etc., read via `MariadbProfile.readConfigFileValues`/`getConfigFilePath`, plus an "Open my.ini" button when the file exists), Databases (name, state), Users (`user@host`, password, grants per database).
2. Passwords masked as `••••••••` by default; ONE toggle button "Show passwords / Hide passwords" for all. Masked text must have the same length irrespective of the real password (no length leak).
3. "Node connection" row: Database combo + User combo (only users that have a grant on the chosen database), preview `jdbc:mariadb://localhost:<port>/<db>`, "Test connection" button (reuse the logic of the old `MariaDBConnectionStep.testConnection`). Writes `primaryDatabase/primaryUser` + `dbJdbcUrl/dbUser/dbPassword` to the context.
4. `MariaDBProfileWizard.createProfile(context)` keeps delegating to `ServerDatabaseProfileWizard.createProfile(name, url, user, password)` (generic profile.json) — only the way the context is filled changes. `validateInput` continues to work; update `MariaDBProfileWizardStepsTest` for the new chain.
5. Remove `MariaDBConnectionStep` from `defaultSteps()` (D2). Delete the class only if nothing else uses it (`grep`); move reusable test-connection code out first. Keep `DatabaseConnectionStep` (node-setup wizard) untouched.
6. Tests: mask/unmask, summary content for 2 DBs × 2 users, primary-connection combos filter by grant, Finish produces the expected `profile.json` URL/user, `SetupWizardDialogLayoutTest` still green.

## 7. Phase 6 — Entry point from node Configuration (D1, D9)

1. `DatabaseSelectionStep.defaultProfileWizardLauncher(engine, suggested)`: add `MARIADB` branch → `MariaDBProfileWizard` shown modally; return the created profile name or `null` on cancel (mirror `SqliteDatabaseProfileWizard.show`: add a `static String show(Component parent, String suggestedName)` to `MariaDBProfileWizard` that blocks until the dialog closes; the `onFinished` callback stores the name). The wizard's profile-name step must be prefilled with `suggestedName`.
2. For other server engines (PostgreSQL, external MariaDB) keep `ServerDatabaseProfileWizard.show`. For MariaDB provide an explicit choice before launching: a small dialog (reuse `NewProfileChoiceDialog` style) "Install and manage a local MariaDB (recommended)" / "Connect to an existing MariaDB server". Choice 2 → `ServerDatabaseProfileWizard`.
3. `NodeConfigurationPanel.onCreateDbProfileClick` needs no logic change beyond the launcher (it already refreshes profiles, selects the created one and links it) — verify with a test that after a mocked launcher returns "x", `jdbc.refreshProfiles()` is called and the link mode is requested. Make the launcher injectable (a `Function<..>` field with the production default) so tests do not open real dialogs.
4. Tooltip of the "+" button: engine-specific ("Create a local MariaDB profile (install, databases, users)" / "Create a SQLite database profile").
5. SQLite flow: verify unchanged; add one regression test that engine SQLITE still calls the SQLite wizard.

## 8. Phase 7 (later, only after Claude's review of 1–6) — half-configured profile "+" buttons
Not part of the first delivery. Preview: "+" next to Database/Username of the linked OWN profile (`./database/MariaDB/<name>`), launches the wizard in `ADD_DATABASE`/`ADD_USER`/`RESUME_SETUP` mode starting at the matching step with the profile preloaded (name/install/initialize steps skipped when `isStep1Completed/isStep2Completed`). Do not implement now.

## 9. Error handling and robustness checklist (Claude will review against this)

- Instance not running / start fails → clear message + "Retry"; no stack trace in the UI; full exception only at WARN in the log (without secrets).
- Bad admin credentials → inline error at the admin section; the step cannot proceed.
- Port in my.ini differs from the running instance → use `profile.getPort()`; mention in the error.
- Item already exists on the server → `EXISTED`, treated as success; no duplicate in the model.
- Partial failure → per-item states; successful items persisted; retry only the failed ones; the wizard can be closed and resumed later (state comes from the profile, D7).
- Cancel/close during a running worker → worker cancelled cleanly or the dialog waits for the current statement; no half-written `profile.json` (write via the existing atomic `saveToProfileJson`).
- All server work off the EDT (`SwingWorker`); UI updates on EDT; buttons disabled while running; double click safe.
- Input validated both in the GUI (live) and in the service (authoritative).
- No secrets in logs/tooltips/exception messages; masked by default in the Summary.
- Names are case-insensitively unique; trimmed; no leading/trailing whitespace stored.
- Resource handling: try-with-resources for every `Connection`/`Statement`.
- Narrow layout (400 px) without horizontal scroll; no `hidemode` regressions; theme/LAF change recolours labels and values.

## 10. Commands and definition of done

- Per phase (Windows): `.\gradlew.bat test --tests "<new/changed test classes>" --tests "*MariaDBProfileWizardStepsTest" --tests "*SetupWizardDialogLayoutTest"` then `git diff --check`.
- Known pre-existing failures: `NodeConfigurationPanelSaveButtonTest` ("saved file must contain edited value of API.Port") fails on the base branch — do not fix, do not count. `NodeConfigurationStepTest` layout tests and `NodeConfigurationPanelFontChangeColorTest` are flaky; re-run alone before concluding.
- Done = phases 1–6 implemented, tests green, `git diff --check` clean, no dead code, no unused imports, no new TODOs, final report listing files, decisions taken, anything skipped. Do not commit; Claude reviews the working tree.
