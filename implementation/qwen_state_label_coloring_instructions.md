# Qwen instructions: state-dependent key (label) coloring

You are adapting an existing Java 21 Swing codebase (Signum Node). Read `CLAUDE.md` first and follow it.
Make surgical changes only. Do not refactor unrelated code. Do not touch protocol/consensus code (`brs/*`).

## Goal

In every key/value editor panel, the **key label** must take the same state color as its **value editor**,
consistently with the already-converted panels. A panel is "missing" the behavior when only the value
component (text field / combo editor) changes color but the key label stays in the default foreground.

## Rule (the contract)

For each row `key -> value`, whenever the row state is (re)computed:

1. `valueComponent.setForeground(stateColor)` (already exists in most panels; keep it).
2. `keyLabel.setForeground(stateColor)` — **same color, same state, same call site.** (new)
3. Unsaved rows: append ` *` to the label text, saved rows: no suffix. Keep the base text in a field
   (e.g. `row.labelText`) so the suffix can be added/removed without accumulating.
4. Colors come only from `GuiColors` (`getSaved()`, `getUnsaved()`, and where the panel already has the
   applied states: `getUnsavedApplied()`, `getApplied()`), or from the panel's existing state enum
   (e.g. `ValueStatus.color()`, `MariaDBPropertiesModel.ValueState.getColor()`). Never hardcode colors and
   never cache them in fields: read live so theme/LAF changes refresh them (call the refresh again from
   the panel's `updateUI()` / `refreshUIColors()` path).
5. Do NOT change the font style logic (bold = initial value, italic = default) — that stays on the value only.
6. Labels of rows that have no state (headers, section titles, "Add Parameter:") are never colored.
7. Hidden/filtered rows: coloring must be computed regardless of visibility.
8. Secrets/credentials: color the label like any other row, but never put secret values into tooltips.

## Reference implementations (copy the pattern, do not invent a new one)

- `src/application/module/database/gui/MariaDBLegacyProfilePanel.java` -> `updateColor(JComponent, String)`
  (the `row.label.setText(row.labelText + (unsaved ? " *" : ""))` + `row.label.setForeground(...)` block).
- Shared helpers: `src/application/utils/gui/ConfigurationUtils.java` (`valueStateStyle`, `styleComboEditor`,
  `plainComboTextX`), `src/application/utils/gui/GuiColors.java`.

## Procedure (do these in order, one panel per commit-sized change)

1. **Audit.** Run:
   `grep -rn "setForeground(.*GuiColors.get\(Saved\|Unsaved\)" src/application`
   For each hit decide: does the same method also color the matching key label? Produce a table
   `file | method | value colored | label colored | action` BEFORE editing. Candidates seen so far:
   `NodeConfigurationStep` (value only; label not colored), `NodeConfigurationPanel`,
   `JdbcConfigurationPanel`, `LoggerConfigurationPanel`, `PostgreSQLConfigurationPanel`,
   `SQLiteConfigurationPanel`, `SqliteProfileConfigDialog`, `ModuleLoggingProfilePanel`,
   `LoggingProfileConfigDialog`. Verify each; skip those that already color labels.
2. **Locate the label.** Find where the row's `JLabel` is created and make sure the row object/map keeps a
   reference to it (e.g. `Map<String, JLabel>` or a `row.label` field). Add the reference if absent.
3. **Apply.** In the single method that decides the state color, add the label coloring (rule 2-3).
   Do not duplicate state computation; reuse the already computed state/boolean.
4. **Refresh paths.** Make sure the label is recolored on: value edit, save, reset to saved, reset to
   default, profile switch, filter change, and theme/LAF change.
5. **Layout.** The ` *` suffix must not break narrow layouts: labels already use `growx`/wrap, keep it.
6. **Tests** (Swing tests, existing style: JUnit 5, run on EDT, see
   `test/java/application/module/node/gui/wizard/steps/NodeConfigurationStepTest.java`).
   Per converted panel add 1-2 focused tests only:
   - edit a value -> label foreground == `GuiColors.getUnsaved()` and text ends with ` *`;
   - save/reset to saved -> label foreground == `GuiColors.getSaved()` and no ` *`.
   Do not add tests that merely restate constants.
7. **Run** the smallest relevant tests, e.g. on Windows:
   `.\gradlew.bat test --tests "*NodeConfigurationStepTest" --tests "*SetupWizardDialogLayoutTest"`
   then `git diff --check`. Fix failures caused by your change; update existing assertions only if they
   asserted the old (uncolored label) behavior.
8. **Help text.** If a panel's Show-values help legend says colors apply only to values, update the wording
   to "value and key".

## Constraints / pitfalls

- Layering: no business logic in presentation code; state decisions stay in the model/service when one exists.
- Keep constructor injection; no new static global state; profile-aware code only.
- `JComboBox.updateUI()` replaces the editor; do not rely on editor instances surviving a LAF change.
- Do not rename public methods or alter property keys / Flyway / config file formats.
- Do not touch the unrelated untracked `implementation/logging-implementation.pdf`.
- Keep comments minimal; only where intent is non-obvious.

## Definition of done

- Audit table delivered, every "missing" panel converted, already-correct panels untouched.
- Label and value always share the same state color; ` *` only on unsaved rows.
- Targeted tests pass; `git diff --check` clean; summary lists changed files and anything skipped and why.
