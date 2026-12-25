# Golden databases (D24)

`v<N>/planner.db` is a populated database of schema version N. Never edit a checked-in file.
`TesterGoldenDatabaseTest` copies each one to a temp folder, opens it through the real driver factory
(and so through `MigrationGuard`), and checks that every old row survives and a backup is made.

- `v2/`: written by the app's own services with fixed ids and a fixed clock, so two runs give the same bytes.
- `v1/`: the same rows in schema v1 (no `occurrence.pushed`), so the migrate-and-back-up path runs today.

## Regenerating

    PLANNER_REGENERATE_GOLDEN=1 ./gradlew :shared:desktopTest --tests '*TesterGoldenDatabaseTest' --rerun

This writes `golden/v<current schema version>/` (and `v1/` while the current version is 2). Commit the result.

- `v3/` (T-017) was added that way, so it holds the same rows as `v2/`, written by the app at schema v3: the new
  columns (`external_id`, `project.notes`, `done_override`, `reminder_minutes_before`) are NULL on every row. `v1/` and `v2/` are the files of earlier releases
  and were not regenerated. `GoldenV3MigrationTest` compares `v2` and `v1` migrated to v3 column by column.

When a migration adds schema version N+1: keep `v1` ... `vN` exactly as they are, run the command once to
add `v<N+1>/`, and commit it. The tests then check that every older file migrates.
