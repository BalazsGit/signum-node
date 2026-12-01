# Regression Test Catalog — changes since the last verified baseline

**Baseline commit:** `c7c0444a1` — *"feat(logging): Node & System logging profile tabs (4-state rows, check-icon assignment); stop auto-creating logging placeholders"*
**Compiled:** 2026-11-29
**Scope:** every uncommitted working-tree change since that commit (54 modified tracked files + 8 new files, ~3130 insertions / 1387 deletions).

This catalog lists, for each changed feature area, the **automated tests** to run and the **manual (GUI) scenarios** to walk through. Priority: **P0** = user-facing blocker, **P1** = major, **P2** = minor/visual.

---

## 0. How to run

Run from the repository root in **Windows PowerShell**.

### Affected-area test run (blocker gate)

```powershell
.\gradlew.bat test `
  --tests "application.module.appearance.*" `
  --tests "application.module.logging.*" `
  --tests "application.module.node.gui.ConsoleFilterHeaderTest" `
  --tests "application.module.node.gui.SystemConsoleSubscriberTest" `
  --tests "application.module.node.gui.ProfileConsoleSubscriberTest" `
  --tests "application.module.node.gui.configuration.*" `
  --tests "application.module.node.profile.*" `
  --tests "application.utils.gui.ColorPaletteTest" `
  --tests "application.utils.gui.SearchMatchPanelTest" `
  --tests "application.utils.gui.ConfigurationUtilsTest" `
  --tests "application.utils.logging.*" `
  --tests "application.database.gui.SQLiteConfigurationPanelTest" `
  --console=plain
```

> ⚠️ **Pre-existing hang (not a regression):** a Log4j2 `configWatch` auto-reload test under `application.module.logging` can stall the run (it waits on a file-watcher event that does not fire in this environment). If output stops after ~30–60s of silence on a `P0 Q…` line, it is that hang — not a failure of this change set.

The build is expected to **FAIL** with exactly the 4 pre-existing failures in §1. Any failure *outside* §1 is a real regression.

---

## 1. Known pre-existing failures (do NOT block this change set)

All 4 come from the **prior session's L1-layer removal + reserved-set rework**, not from the console / appearance / node-profile work below.

| Test | Failure | Root cause (prior work) |
|------|---------|--------------------------|
| `LoggingProfileManagerTest` › *L1 layer (default.properties) overrides module defaults (L0)* | expected `FINE`, got `INFO` | L1 layer removed from composition |
| `LoggingProfileRepositoryTest` › *saveProps round-trips; reserved is protected* | expected `IllegalArgumentException`, none | reserved set emptied (`LOGGING_RESERVED_NAMES`) |
| `LoggingProfileRepositoryTest` › *listProfiles excludes the reserved names* | expected `false`, got `true` | reserved set emptied |
| `LoggingAssignmentStoreTest` › *listNodeProfiles excludes reserved defaults* | expected `false`, got `true` | reserved set emptied |

> **Action:** tracked as follow-ups for the prior L1/removal work — **out of scope** here.
>
> **Fixed this session (no longer failing):** the 6 `ModuleLoggingProfilePanelTest` cases about the missing virtual `(default)` combo entry are resolved — see area **G**.

## 2. Feature areas & test cases

### A. Multi-colored console + grouped profile selector (System Console)

**Changed files**
- **new** `src/application/utils/logging/event/LogLevelColors.java` — single source for level→color (`INFO/OFF = null`, `WARN #FFBB00`, `ERROR #F4565D`, `DEBUG/TRACE #A0A0A0`)
- `src/application/utils/logging/gui/BaseConsoleSubscriber.java` — `Segment` record, `resolveSegments`, multi-segment `appendEvent`
- `src/application/module/node/gui/SystemConsoleSubscriber.java` — level-tag + profile-body segments; dynamic scope discovery
- `src/application/module/node/gui/ProfileConsoleSubscriber.java` — level colors via `LogLevelColors`
- `src/application/module/node/gui/ConsoleFilterHeader.java` — grouped `Profiles` dropdown, tinted level checkboxes, module field removed; **always-present `System` toggle (controls the `<system>` null-profile lines) + left-indented per-profile rows (module → profile) + section retitled `Show profiles` + per-profile rows tinted with the console's own `ConsoleColorScheme` color**; **module-name headers left-shifted to the checkmark column (FlatLaf reserves the icon column for every row, so a plain header would start ~12px right of the pipas) + the dropdown stays open while toggling items and closes only on an outside click (re-shown from the item action, since this L&F dismisses the popup *before* the action fires)**
- `src/application/utils/logging/NodeLoggerRegistry.java` — `scopes()`
- `src/application/module/system/SystemConsoleModule.java` — wires selector + dynamic refresh

**Automated**
- `LogLevelColorsTest` (new) · `ConsoleFilterHeaderTest` (updated: 4 grouped-selector + 5 System-scope + 2 profile-coloring + 1 “Show profiles” title + 2 profile-menu-behavior tests (module-header checkmark-column alignment + stays-open-on-toggle / closes-on-outside-click)) · `SystemConsoleSubscriberTest` · `ProfileConsoleSubscriberTest`

**Manual — open *System Console***

| ID | Scenario | Expected | P |
|----|----------|----------|---|
| A-1 | Inspect the `[LEVEL]` identifier at each level | INFO = normal fg; WARN = amber; ERROR = red; DEBUG/TRACE = grey | 1 |
| A-2 | Compare message bodies from two profiles | each profile's body is a distinct module/profile color | 1 |
| A-3 | Click the **Profiles** button (under the **Show profiles** box) | "Select all" + a **System** toggle + per-module groups; profiles **indented** under their (bold) module name; **no Module text field** | 0 |
| A-4 | Uncheck one profile | its lines disappear; **the dropdown stays open** so several profiles can be toggled at once; re-check → they return | 0 |
| A-5 | Uncheck *all* / check *all* | none → only unprofiled lines; all → everything | 1 |
| A-6 | Inspect the 5 level checkboxes | each tinted with its level color (INFO neutral) | 2 |
| A-7 | Start a profile not registered at launch | its checkbox appears in the dropdown automatically | 1 |
| A-8 | Switch light/dark theme | INFO stays readable; WARN/ERROR/DEBUG remain visible | 2 |
| A-9 | Uncheck the **System** toggle | the `<system>` (global / no-profile) lines disappear; re-check → they return | 0 |
| A-10 | Inspect module vs. profile rows | the bold module name sits on the **checkmark column** (aligned with the *Select all* / *System* pipas), with its profiles **indented** to the right (module → profile hierarchy visible) | 1 |
| A-11 | Inspect the profile row labels | each profile name is tinted with the SAME color as that profile's body in the console | 1 |
| A-12 | Toggle a few profiles, then click outside the dropdown | the dropdown closes **only** on the outside click, not on each toggle (multi-select stays open) | 0 |

### B. Appearance profiles — `(default)` sentinel, startup profile, Save As

**Changed files**
- `src/application/module/appearance/AppearanceDefaults.java`, `AppearanceModule.java`, `AppearanceProfile.java`, `AppearanceProfileRepository.java`
- `src/application/module/appearance/gui/AppearancePanel.java` (Save As, assignment icon, `(default)` sentinel, startup persistence)

**Automated**
- `AppearanceProfileModelTest` (new): `normalizeProfileName`, `saveAsInitialName`, `resolveStartupProfileName` (new key → legacy fallback → `gui`/`Default` → `(default)`), repository reserved guard
- `AppearancePanelTest` (updated)

**Manual — open *Appearance***

| ID | Scenario | Expected | P |
|----|----------|----------|---|
| B-1 | Delete / rename / save-over the `(default)` profile | refused (reserved); never removed | 0 |
| B-2 | Legacy profile stored as `gui` / `Default` | shown/normalized as `(default)`, not a real profile | 1 |
| B-3 | **Save As** on a real profile vs `(default)` | real name prefilled; `(default)` → empty prefill | 0 |
| B-4 | Set a startup profile, restart | applied on startup (`appearance.startupProfile`); legacy `lastSelectedLafProfile` used if only that exists | 1 |
| B-5 | Toggle a profile's assignment icon | check-circle = assigned, circle-o = unassigned | 1 |
| B-6 | Confirm **Clone** is gone | replaced by **Save As** | 1 |
| B-7 | Create + apply a new profile | L&F changes live; persisted to disk | 0 |

### C. Logging — L1-layer removal + System logging profile

**Changed files**
- `src/application/module/logging/EffectiveProfileResolver.java` — `L1_BASE` source removed (precedence: RUNTIME → ON_DISK → MODULE_DEFAULT)
- `…/logging/NodeLoggingApplier.java`, `NodeLoggingContextApplier.java`, `NodeLoggingConfigResolver.java`, `GlobalLoggingApplier.java`, `LoggingProfileRepository.java`
- `…/logging/gui/ModuleLoggingProfilePanel.java`, `SystemLoggingPanel.java`
- `src/application/utils/logging/RowStateResolver.java` — 2-state / 4-state row models
- **new** `conf/system/logging/profile.json` — System applied-profile SSOT (`{}` = none)

**Automated**
- `EffectiveProfileResolverTest` · `NodeLoggingApplierTest` · `NodeLoggingConfigResolverTest` · `NodeLoggingContextApplierTest` · `RowStateResolverTest` (new) · `ModuleLoggingProfilePanelTest` (the 6 `(default)`-entry cases fixed this session — area G)

**Manual — open *Node → Logging* and *System → Logging***

| ID | Scenario | Expected | P |
|----|----------|----------|---|
| C-1 | Edit `conf/node/logging/default.properties`, reload | **no effect** (L1 gone); effective = runtime → on-disk → module default | 0 |
| C-2 | Inspect logging row states | 2-state (module tabs) / 4-state (editor w/ init) resolve correctly | 1 |
| C-3 | Apply a System logging profile | writes `conf/system/logging/profile.json` + re-applies global context; "no profile" clears it | 1 |
| C-4 | Reserved logging names | protected from save/list (see §1 — currently failing pre-existing) | 1 |

### D. Node profile — Save As (replaces Clone)

**Changed files**
- `src/application/module/node/gui/configuration/NodeConfigurationPanel.java` — Save As action + toolbar order
- **new** `…/configuration/ProfileSaveAsDialog.java`; **deleted** `ProfileCloneDialog.java`
- `src/application/module/node/profile/ProfileNameSuggester.java`, `ProfileRuntimeService.java`, `ProfileDiffCalculator.java`, `NodeProfileRepository.java`
- `…/configuration/LoggerProfile.java`, `LookAndFeelProfile.java`, `…/wizard/steps/NodeConfigurationStep.java`

**Automated**
- `NodeConfigurationPanelSaveAsActionTest` (new): Save As opens the "Save As" dialog; toolbar order = New, Copy, …, Rename, Save, **Save As**
- `ProfileNameSuggesterTest` · `ProfileRuntimeServiceTest` · `ProfileDiffCalculatorTest` · `NodeConfigurationPanelWizardModeTest`

**Manual — open *Node → Configuration***

| ID | Scenario | Expected | P |
|----|----------|----------|---|
| D-1 | Click **Save As** | the "Save As" dialog **opens** (regression: previously none) | 0 |
| D-2 | Read the toolbar order | New, Copy, …, Rename, Save, Save As (Save As right after Save) | 1 |
| D-3 | Confirm **Clone Configuration** is gone | no "Clone" action; Save As covers it | 1 |
| D-4 | Save As → accept the suggested name | a unique name is suggested; a new profile is written | 0 |
| D-5 | Save As preserves the profile | inherits configuration + logging + look&feel; diff vs source empty except the name | 1 |

### E. Color palette — 8/4-digit hex + search-match border

**Changed files**
- `src/application/utils/gui/ColorPalette.java` — `decodeColor` parses `#AARRGGBB` (8) and `#ARGB` (4)
- `src/application/utils/gui/SearchMatchPanel.java` — search-field border re-derived on `updateUI`
- `src/application/utils/gui/ConfigurationUtils.java`, `DialogUtils.java`

**Automated**
- `ColorPaletteTest` (new): 8/4/6-digit parse, invalid throws, flat-dark `gui.search.match` present + semi-transparent
- `SearchMatchPanelTest` (new): stale border replaced on `updateUI`

**Manual**

| ID | Scenario | Expected | P |
|----|----------|----------|---|
| E-1 | Switch to Flat-Light / Flat-Dark | search-match highlight renders (semi-transparent), not dropped | 1 |
| E-2 | Switch L&F while a search field is focused | border re-applies cleanly (no stale border) | 2 |

### F. Shared GUI helpers (visual regression)

**Changed files**
- `src/application/utils/gui/HelpButton.java` (custom help button)
- `src/application/utils/gui/ProfileActionIcon.java`
- `src/application/database/gui/SQLiteConfigurationPanel.java`

**Automated**
- `SQLiteConfigurationPanelTest` (extended)

**Manual**

| ID | Scenario | Expected | P |
|----|----------|----------|---|
| F-1 | Panels with a help button | HelpButton renders and shows its help | 2 |
| F-2 | Profile rows/icons | ProfileActionIcon renders across themes | 2 |
| F-3 | *Database → SQLite* panel | behavior unchanged | 2 |

### G. Logging profile combo — virtual `(default)` entry restored (this session)

The logging profile selectors (Node → Logging, System → Logging, and the Logging module tabs) follow the **appearance panel's `(default)` convention**: the combo always lists an **italic virtual `(default)` entry first** — the L0 built-in baseline / "no assignment" marker. It is a code-only sentinel (never a file); selecting it loads the built-in defaults, and Save / Rename / Delete / Reset-to-Saved are disabled for it. A regression had removed the entry, leaving the panel's own Javadoc + `ModuleLoggingProfilePanelTest` still expecting it (the 6 §1 failures). This session restores it.

**Changed files**
- `src/application/module/logging/gui/ModuleLoggingProfilePanel.java` — `refreshProfileList()` lists `(default)` at index 0; `updateProfileActionButtons()` disables Save/Rename/Delete/Reset-to-Saved for it; `ProfileCellRenderer` paints it italic
- `src/application/module/node/gui/configuration/NodeLoggingPanel.java` — `NodeAssignmentCellRenderer` paints `(default)` italic (the check/circle assignment icon is kept)
- `test/java/application/module/node/gui/configuration/NodeLoggingPanelTest.java` — `appliedProfileIsSelectedByDefault` now reads the selection **on the EDT** (an off-EDT `getSelectedItem()` is not thread-safe and flaked under load — a pre-existing issue surfaced while verifying this area)

**Automated**
- `ModuleLoggingProfilePanelTest` — the 6 previously-failing `(default)`-entry cases now pass
- `NodeLoggingPanelTest` — full class green (assignment pre-select, reserved-default selection, module-marker no-leak)

**Manual — open *Node → Logging* (and *System → Logging*)**

| ID | Scenario | Expected | P |
|----|----------|----------|---|
| G-1 | Open the profile dropdown | an **italic** `(default)` entry is listed first, above the real profiles | 0 |
| G-2 | No profile assigned to the node profile | `(default)` carries the green **check** (built-in default in use) and is selected | 0 |
| G-3 | A profile is assigned to the node profile | that profile carries the check + is selected; `(default)` shows the empty circle | 0 |
| G-4 | Click the `(default)` check icon | the assignment is cleared (node runs with the built-in default); rows re-color applied | 1 |
| G-5 | `(default)` selected | Save / Rename / Delete / Reset-to-Saved disabled; New / Apply / Refresh / Help enabled | 0 |

### H. Titled-box unification tracks in-place appearance changes (this session)

The compact titled boxes of every configuration / logging / database search row ("Show values" + "Search") are height-unified by `ConfigurationUtils.unifyTitledBoxHeights`. The unification padding is baked into the `TitledBorder` itself. A regression kept a reference to the *outer* border as the "pristine base", but the padding mutates that **same** `TitledBorder` in place — so on a runtime appearance / font switch (which re-unifies the row without a rebuild) the **previous, old-font padding leaked back in**, inflating the shared row target and over-padding every box. That is the "the titled-box margins differ after an appearance switch" symptom: the switched row rendered **taller** than the same row built fresh under the same font. The fix also captures the `TitledBorder`'s pristine *inner* border and resets it before every re-measure, so a re-unified row now matches a fresh one exactly.

**Changed files**
- `src/application/utils/gui/ConfigurationUtils.java` — `unifyTitledBoxHeights` captures `UNIFIED_BASE_INNER` (the pristine inner border) and resets the `TitledBorder` inner border to it on every re-unify (the `UNIFIED_BASE_BORDER` object alone was being mutated by the padding, so restoring it brought the old padding back)

**Automated**
- `ConfigurationUtilsTest` — `unifyTitledBoxHeightsSwitchedMatchesFresh` (new): a row re-unified after an in-place font change reaches the **same** height as a row built fresh under that font (both boxes); alongside the existing idempotency + in-place re-apply tests

**Manual — switch appearance profiles (*Node → Configuration*, any module tab, *Database → SQLite*, *System Console*)**

| ID | Scenario | Expected | P |
|----|----------|----------|---|
| H-1 | Switch appearance profile (font grows), inspect the "Show values" / "Search" row | the two boxes keep the **same** margins / height as when that appearance loaded fresh — no extra bottom padding appears after the switch | 1 |
| H-2 | Switch appearance profile back and forth several times | the row height is stable each switch and never accumulates / compounds padding | 1 |

---

## 3. Recommended verification sequence

1. **Automated gate:** run the §0 command; confirm the *only* failures are the 4 in §1 (plus the `configWatch` hang, if it occurs).
2. **P0 manual:** A-3, A-4, B-1, B-3, B-7, C-1, D-1, D-4, G-1, G-2, G-3, G-5 — the user-facing regressions most likely to bite.
3. **P1 manual:** remaining P1 rows.
4. **P2 / visual sweep:** theme switches (A-8, E-1, E-2) and shared helpers (F-1…F-3).

---

## 4. Out of scope

- The 4 pre-existing failures in §1 (prior L1/removal + reserved-set work).
- The pre-existing Log4j2 `configWatch` auto-reload hang.
- Frozen protocol code (consensus / transaction / mining / AT / P2P) — untouched by this change set.