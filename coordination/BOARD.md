# Task Board

States: `backlog` → `research` → `awaiting-decision` → `ready` → `in-dev` → `in-test` → `done` · `blocked`
Owner: `orch` | `researcher` | `developer` | `tester` | `kyle`. Loops = Developer↔Tester round-trips (max 3).

Kyle checkpoints (in order): ~~CP1 Android prototype~~ (passed) → ~~CP1-R recovered build~~ (passed) → ~~CP-v0.2 next update~~ (passed, 0.2.1) → **CP2 Windows app (+ sync)** → **CP3 widget**.

Tasks T-001…T-010 were done in the lost workspace; their history is in `docs/history/agent-reports/`.

| ID | Milestone | Title | State | Owner | Depends on | Tags | Loops | Links |
|---|---|---|---|---|---|---|---|---|
| T-019 | R | Recover source from the 0.1.0 APK into this repo; same schema v2; new permanent signing key | done | orch | — | | 0 | recovery/README.md, handoffs/T-019-dev.md, handoffs/T-019-test.md |
| T-028 | R | 0.1.1 hardening: R8 minify (D36), restore tester findings F-1/F-3/F-4, Android pre-migration DB backup + restore on failure | done | orch | T-019 | | 1 | handoffs/T-028-dev.md, handoffs/T-028-test.md |
| T-020 | R | Rebuild the test suite from the specs, incl. golden-database fixtures | done | orch | T-028 | | 0 | handoffs/T-020-test.md |
| T-021 | CP1-R | **Kyle: uninstall 0.1.0, install recovered build, run smoke script** | done | kyle | T-020 | needs-kyle | 0 | docs/spec/t021-smoke-script.md |
| T-018 | v0.2 | Project list: reorder, hide/show arrow, rename, recolour, delete to trash | done | orch | T-021 | | 1 | handoffs/T-018-dev.md, handoffs/T-018-test.md |
| T-022 | v0.2 | Trash and hidden rows: Show deleted / Show moved, restore, 30-day purge | done | orch | T-016 | | 0 | handoffs/T-022-dev.md, handoffs/T-022-test.md |
| T-017 | v0.2 | Project import from fixed JSON file (schema v3, part 1) | done | orch | T-018 | | 0 | handoffs/T-017-dev.md, handoffs/T-017-test.md |
| T-016 | v0.2 | Calendar view: month, week, day | done | orch | T-017 | | 1 | handoffs/T-016-dev.md, handoffs/T-016-test.md |
| T-023 | v0.2 | Reminders for timed items (schema v3, part 2) | done | orch | T-022 | | 0 | handoffs/T-023-dev.md, handoffs/T-023-test.md |
| T-024 | v0.2 | Time-log CSV export | done | orch | T-023 | | 0 | handoffs/T-024-dev.md, handoffs/T-024-test.md |
| T-025 | v0.2 | Undo and redo (mobile, session) | done | tester | T-024 | | 1 | handoffs/T-025-dev.md, handoffs/T-025-test.md |
| T-026 | v0.2 | README and docs refresh; release 0.2.0 | done | orch | T-025 | | 0 | handoffs/T-026-dev.md, handoffs/T-026-test.md |
| T-027 | CP-v0.2 | **Kyle installs 0.2.0 over the recovered build and tests v0.2** | done | kyle | T-026 | needs-kyle | 0 | docs/spec/t027-v02-script.md |
| T-029 | v0.2.1 | Hidden-list arrows point right (D65) | done | tester | T-026 | | 0 | handoffs/T-029-test.md |
| T-030 | v0.2.1 | Undo/redo keeps the original deletion date (D66) | done | tester | T-026 | | 0 | handoffs/T-029-test.md |
| T-031 | v0.2.1 | Tap a Missed task to open its day in List view | done | tester | T-026 | | 0 | handoffs/T-029-test.md |
| T-032 | v0.2.1 | Calendar Day view as a one-column time grid with tick boxes | done | tester | T-026 | | 0 | handoffs/T-029-test.md |
| T-033 | v0.2.1 | Docs and release 0.2.1 | done | orch | T-029, T-030, T-031, T-032 | | 0 | |
| T-034 | CP-v0.2.1 | **Kyle installs 0.2.1 over 0.2.0 and tests it** | done | kyle | T-033 | needs-kyle | 0 | docs/spec/t034-v021-script.md |
| T-035 | v0.3.0 | Delete on a repeating item: this one / this and following / all | done | tester | T-034 | | 2 | handoffs/T-035-dev.md, handoffs/T-035-test.md |
| T-036 | v0.3.0 | Changes to a repeating item ask which days they apply to | done | tester | T-035 | schema v4 approved (D70) | 1 | handoffs/T-036-dev.md, handoffs/T-036-test.md |
| T-037 | v0.3.0 | Docs and release 0.3.0 | done | orch | T-035, T-036 | | 0 | docs/spec/t038-v030-script.md |
| T-038 | CP-v0.3.0 | **Kyle installs 0.3.0 over 0.2.1 and tests it** | ready | kyle | T-037 | needs-kyle | 0 | docs/spec/t038-v030-script.md |
| T-039 | later | Routines: save a preset day plan and apply it to a chosen day | backlog | orch | T-038 | requested by Kyle; criteria not agreed | 0 | |
| T-040 | later | Projects: priority 1-10 with colour scale, sort by priority and due date, saved view | backlog | orch | T-038 | requested by Kyle; criteria not agreed | 0 | |
| T-041 | later | Projects: custom categories, chosen from a drop-down in the header | backlog | orch | T-038 | requested by Kyle; criteria not agreed | 0 | |
| T-003 | M3 | Spike: Drive `appDataFolder` from JVM desktop and Android | backlog | researcher | T-027 | needs-research, needs-kyle (OAuth client) | 0 | |
| T-011 | M2 | Windows desktop UI + Windows-runnable build | backlog | developer | T-027 | | 0 | |
| T-012 | M3 | Drive sync: transport, merge, background sync | backlog | developer | T-003, T-011 | | 0 | |
| T-013 | CP2 | **Kyle tests Windows app + phone↔PC sync** | backlog | kyle | T-012 | needs-kyle | 0 | |
| T-014 | M4 | Android home-screen widget | backlog | developer | T-013 | | 0 | |
| T-015 | CP3 | **Kyle tests the widget** | backlog | kyle | T-014 | needs-kyle | 0 | |

## Acceptance criteria

### T-019
- Follows `recovery/README.md`. Gradle 9.7.0 wrapper with `distributionSha256Sum` matching gradle.org's published checksum; toolchain per D8; modules `shared`, `androidApp`, `desktopApp`; package and applicationId `com.kyle.planner`.
- Every `com.kyle.planner` class in the APK is re-created as idiomatic Kotlin, or listed in `recovery/class-map.md` as compiler-generated (lambdas, `$WhenMappings`, Compose singletons). Dependency classes are not copied.
- SQLDelight generates exactly the statements in `docs/spec/schema-v2-from-apk.sql` (normalised whitespace diff is empty); schema version 2 with the 1→2 migration.
- New keystore `keystore/planner.jks` (RSA 2048, validity ≥ 25 years) wired into debug and release signing; its SHA-256 certificate fingerprint recorded in README.
- `versionName` 0.1.1, `versionCode` greater than 0.1.0's. `bash scripts/gate.sh` green; APK and desktop jar build.
- Any place where the decompiled code and `docs/spec/behaviour-rules.md` disagree is listed in the handoff, not silently resolved.
- Committed and pushed to `origin`.

### T-028
- **R8 (D36):** the release build is minified (code shrinking on; resource shrinking on only if it does not change any resource the manifest or code references). Keep rules cover every entry point: manifest components, SQLDelight schema/driver classes, kotlinx-serialization serializers, Compose and AndroidX startup. `missing_rules.txt` is empty or every entry is explained in the handoff. Without a device, show by `dexdump`/`apkanalyzer` that every class the manifest names, the SQLDelight schema and `PlannerDatabase` implementation, and every `@Serializable` serializer survive; report APK size before and after.
- Debug (unminified) and release APKs both build, both signed with `planner.jks` (fingerprint in README), `versionName` 0.1.1, `versionCode` 2. The R8 mapping file is committed under `release-mappings/0.1.1-mapping.txt`; README says how to decode a crash with it.
- Restore tester findings: **F-1** `Hlc.toString()` returns `encode()` as in 0.1.0; **F-3** the Missed row's "Move to today" button has the `option_missed_<itemId>` test tag; **F-4** the Stats empty-state text matches the 0.1.0 string exactly. Each has a unit test. (The `@Ignore`d F-1 tester test is re-enabled by the Tester, not the Developer.)
- **D24 backup:** on Android and desktop, before a migration runs, the database file is copied to `<name>.bak-v<old>`; if the migration throws, the backup is restored and the app reports the failure. Tests with an injected failure on both drivers prove the restore, and a v2 database that needs no migration makes no backup and changes no row. The README sentence about backup/restore is then true.
- `bash scripts/gate.sh` green.

### T-020
- Tester-owned suites re-created: HLC/merge property tests (commutative, associative, idempotent, convergent), DB convergence soak (≥ 5,000 seeded scenarios), planning engine (recurrence vs. brute-force reference, cascade oracle, placement/Undo-settle, copy rules), stats, and UI tests automating Script A/Part B steps that don't need a real phone.
- Every rule in `docs/spec/behaviour-rules.md` is covered by at least one named test (traceability table in the report).
- The three D17 tests and the D18 test exist and are `@Ignore("Deferred to T-012 (D17/D18)")`.
- Golden-database fixtures: a populated schema-v2 database (projects, nested tasks, habits with streaks, timed lines with +1 day, MOVED lines with pushed JSON, running and finished timers, settings with day start 02:00) checked in under `shared/src/commonTest/resources/golden/v2/`, with a reusable test that future migrations extend.
- Gate green.

### T-021
- Kyle uninstalls 0.1.0 (the only time, D30), installs 0.1.1, and passes a 10-step smoke script drawn from Script A/B (install, add task/habit, timer, cascade resize, move + Undo, Plan project + subtask, Stats, restart persistence).

### T-018
- Plan tab: drag projects to reorder (order persists and is a synced change on `project.sort_key`); each project has an arrow that hides/shows its tasks (down = shown, left = hidden), state kept per device and not in the change log.
- Edit project: rename, change colour. Delete project: confirmation shows the number of tasks; project and all its tasks/subtasks go to the trash together (D29); logged time stays in stats.
- (D55) The 30-day rule applies strictly to rows deleted before 0.2.0 too; logged minutes are still kept.
- (D57) Purging an item that has logged time keeps only what is needed to show its name, project and type (and parent task name for export) in Stats and export; the rest of its content is erased and it no longer appears in the trash. A schema addition is allowed if needed, inside the unreleased v3 (`2.sqm`). (D56) No extra clock safeguard.
- Golden-db test green.
- (D43) In an item's path, tapping the project name opens the Plan tab scrolled to that project (unfolding it on this device if hidden); Back returns to the item.

### T-022
- Delete of task/subtask/project is a soft delete of the whole subtree; Plan, Today and Calendar hide deleted rows unless "Show deleted" is on; shown rows are greyed with Restore, which restores exactly the same subtree.
- "Moved to …" rows hidden by default; "Show moved" reveals them with Undo move. Both toggles default off (D25).
- On app start, rows deleted ≥ 30 days ago (deletion time from `field_clock`) are erased with their time entries' links handled so stats and export keep logged minutes; their change-log rows are dropped when every known peer has synced past the delete (single device: immediately).
- (D45) Deleting a single task or habit keeps its logged minutes in Stats and export, the same as a project delete.
- No schema change. Golden-db test green.

### T-017
- Settings → Import projects; JSON format per white paper "Project import" (`format: planner-import`, `version: 1`). Whole file validated first; any error imports nothing and lists the first errors with JSON paths.
- Preview shows counts of projects/tasks to add and update; nothing is written until confirmed. One atomic write.
- Re-import matches on `externalId`: updates title, notes, due date, done; adds new rows; never deletes; never touches times, schedules or timers, and touches occurrences only to tick / untick (D47).
- Schema v3 part 1: additive storage for `externalId` on project and item (unique per type). Migration backs up the DB file first; golden-db v2→v3 test green.
- (D47) When the file's done state differs from the app's, the task's existing day lines are ticked / unticked to match; only completion changes on an occurrence. Lines that are moved-away or skipped, and repeating tasks' days, are left as they are. The preview shows the number of day ticks and unticks.
- (D48) A matched project or task that is in the trash is restored (with any parent it needs) and updated; rows deleted with it that are not in the file stay deleted. The preview shows how many are restored.
- (D49) Project notes from the file are stored (new nullable column in schema v3, still `2.sqm`), updated on re-import, and shown and editable in Edit project. (D50) A field absent from the file keeps the app's value.
- Skipping and then unskipping a day does not change a task's done state set by an import (tester finding).
- Test with the converted file from Kyle's Asana export (`docs/import/asana-open-tasks.json`, produced by `tools/asana_csv_to_planner.py`).

### T-016
- As in white paper "Calendar view (next update)" acceptance 1–6. List | Calendar switch on Today. Hidden/deleted rules from T-022 apply. No schema change.
- (D39) Items can be added to past dates; adding tasks and habits feels like a standard calendar app, and tapping a date opens that day. (D41) Month cells on phones show item titles (up to three, then +N).
- (D51) Undo move (and move-back) restores a ticked line as ticked; on the new day it arrives unticked; ticked lines can be dragged in the calendar. No schema change.
- Carried from T-017 testing: skipping a ticked day of a task with an imported done state must not mark it not-done while another day is still ticked (`planning/DayService.kt`: change the override only when `status == DONE || (status == OPEN && wasDone)`).

### T-023
- Per timed item: reminder off by default; "At start" or N minutes before (nullable `item.reminder_minutes_before`, schema v3 part 2, same migration rules).
- Android: notification at the right instant (exact alarm if permitted, otherwise inexact with a note in Settings); re-scheduled after reboot, time change, time-zone change, day-start change and any edit/cascade/move that changes the start; cancelled for done, skipped, moved or deleted lines. Android 13+ requests POST_NOTIFICATIONS on first use.
- (D58) On the first app start (Android), if exact alarms are not allowed, a one-time prompt asks the user to turn on "Alarms & reminders", with a button to that system setting and a way to dismiss; never shown when already allowed or on desktop. (D59) An unticked line reminds even if the task is marked done by import.
- (D60) A times-per-week habit with its quota met for the (Monday-start) week does not remind for the rest of that week; unticking brings reminders back. (D61) A shown notification is removed when its line is ticked, skipped, moved or deleted (and not otherwise).
- Acceptance 3 of the white paper's T-023 line passes.

### T-024
- Settings → Export time log; date range (default current Monday–Sunday). One row per time entry: logical date, item, kind, project, parent task, start, end, minutes, manual. UTF-8, RFC 4180 quoting. Android share sheet; desktop save dialog.
- (D62) Manual entries have empty start and end; every other column as for timed entries.
- Round-trip test: parse the CSV and compare with the time log row for row, including commas, quotes, line breaks and +1-day entries.

### T-025
- Mobile top bar undo/redo for every user change (add, edit, tick, move, reorder, delete, restore, import, project edits). Session-only history, cleared on close, capped at 50. A new change clears redo. Each undo/redo is one atomic write that goes through the normal change log.
- Tests: every listed change undoes and redoes to the identical state (DB snapshot compare), including a cascade move and an import.

### T-026
- Fix F-14 (`tools/check_release_dex.py` skips a manifest component whose `android:name` is not first); commit release mappings gzipped; reword behaviour-rules §6 per D34.
- README matches the real build and release steps; white paper export in `docs/` refreshed; `versionName` 0.2.0; release check in CLAUDE.md passes.

### T-027
- Kyle installs 0.2.0 **over** 0.1.1 without uninstalling; all earlier data present; runs the v0.2 checkpoint script.

### T-029
- (D65) Plan: a hidden project's arrow and a collapsed task's subtask arrow point right; shown ones point down. Behaviour and spoken labels are otherwise unchanged.

### T-030
- (D66) Restore then Undo, and delete then Undo then Redo, leave the item with its original deletion date: the trash shows it and the 30-day purge counts from it. Same for projects and everything deleted with them. A later delete made by hand starts a new date.
- No schema change. If one is needed, stop and report.

### T-031
- (D68) Tapping a Missed row (not its "Move to today" button) shows that task's date in List view, where it can be ticked. System Back returns to today's list. "Move to today" is unchanged.

### T-032
- (D68) Calendar Day view is a one-column time grid in the style of Week view: hour lines from the day start, an all-day row, tap an empty slot to add, long-press to move, drag the bottom edge to resize, tap a block to open the item.
- Every block and all-day chip has a tick box that ticks and unticks that day, as List view does, with a 48 dp target. Every line List view shows for that date is reachable here.
- The date header, previous/next day, Today and the day menu stay. Timer button, move-to-tomorrow, row menu and cascade switch are in List view only; drags follow the day's cascade setting as in Week view.

### T-033
- versionName 0.2.1, versionCode 4; README and white paper match; release check in CLAUDE.md passes.

### T-034
- Kyle installs 0.2.1 **over** 0.2.0 without uninstalling; all earlier data present; runs the 0.2.1 steps and any unfinished v0.2 steps.

### T-035
- (D69) For an item with a Repeat setting, "Delete…" in the List row menu (in place of "Remove from day") and on the item page asks: This one, This and following, All in series, or Cancel. It acts on the date shown, or the date the page was opened from.
- This one: that day's line leaves List, Calendar, Missed and reminders. It is not shown as Skipped and does not count against streaks or completion. Other days are unchanged.
- This and following: that day and every later one go, ticked days included; the confirmation says how many ticked days will go. Earlier days are unchanged; the item stays in Plan without a repeat.
- All in series: as "Delete…" does now (trash, subtasks included).
- Undo and Redo reverse each choice exactly. This one and This and following can also be restored for 30 days under "Show deleted" on that day; restoring the latter resumes the series with its days as they were.
- Logged time stays in Stats. A running timer on a removed line stops and its notification clears.
- Items without a Repeat setting behave as before. The first two choices do not touch subtasks.
- No schema change. If one is needed, stop and report.
- (D72) Adding the item back to the chosen day does not end Restore. Restoring a "This and following" delete stays offered on that day for the 30 days and brings back all later days; the line added meanwhile is kept, without duplicates.

### T-036
- (D70) Changing a repeating item's start time or length (row menu, drag or resize in List, Day and Week, default time on the item page), name, notes, reminder or timer target asks: This one, This and following, All in series. This one is preselected. Cancel changes nothing; a dragged line goes back.
- Changing the Repeat setting asks This and following or All in series.
- No pop-up for tick, skip, timer, log time, move to another date, list reorder, priority, project or due date. Lines pushed by cascade change that day only.
- This one changes that date only; This and following that date and later; All every day, including unticked days changed individually. Ticked days keep their time and length.
- Plan list, Stats and export show the newest series name; This one never changes it. An import applies to the whole series (D40).
- Name and notes ask once, when the field or page is left. One Undo reverses one scoped change.
- Items without a Repeat setting never ask and behave as before.
- Schema v4 adds only; no existing row is rewritten; the database is backed up before migrating; golden-database tests pass from every earlier version.

### T-037
- versionName 0.3.0, versionCode 5; README and white paper match; release check in CLAUDE.md passes.

### T-038
- Kyle installs 0.3.0 **over** 0.2.1 without uninstalling; all earlier data present; runs the 0.3.0 steps.

### T-039
Not ready to build. Kyle asked (2026-12-31 UTC) for "a routine feature which can effectively employ a preset plan for a given day". Draft, to be agreed with Kyle first:
- Kyle can save a named routine (a set of tasks and habits with start times and lengths) and apply it to a chosen day.
- Open: build a routine from scratch, from an existing day, or both; apply beside or in place of what the day already has; apply by hand only or also on a repeat (e.g. weekdays); whether editing a routine changes days it was already applied to.
- Differs from Copy day / Copy week: the preset is named, kept and reusable. Likely needs new tables (additive schema, Kyle's approval).

### T-040
Backlog; not ready to build. Kyle's request (2026-12-31 UTC):
- In Projects, give projects, tasks and subtasks a priority from 1 to 10.
- Sort projects by overall project priority or subtask priority, and by due date.
- Save the current view (the sorting of projects and tasks after Kyle adjusts it) so it stays.
- Show priority as a graded colour highlight, not a High/Low tag: 10 red, 1 green, orange to yellow between.
- No number on the highlight. Kyle picks the colour scheme from several, including greyscale.
- A button returns to the saved default view. Manual reordering of projects and tasks still works after sorting.

To agree before building:
- Today priority is None/Low/Medium/High (`item.priority` 0-3) and is used by the Plan list and import. How existing values and import words map to 1-10 (data change, Kyle's approval).
- A project's rank: its own priority, its highest subtask priority, or a choice between them; how priority and due date combine.
- One saved view or several named ones; whether it includes manual order.
- Whether the number appears while setting a priority (never on the highlight).
- Which of the previewed schemes to include (traffic light, colour-blind friendly, reds, blues, greyscale) and the default.

### T-041
Backlog; not ready to build. Kyle's request (2026-12-31 UTC):
- Kyle creates custom categories to group projects.
- A drop-down menu in the Projects header switches category.
- "All projects" stays as an option and is essentially the existing Projects view.

To agree before building:
- One category per project or several; what happens to projects with none.
- Renaming, reordering and deleting categories (deleting a category should not delete its projects).
- How it combines with T-040's sorting and saved view (one view per category or one for all). Plan together with T-040.
- Likely needs a schema addition (additive, Kyle's approval).

### T-003
- Spike creates, lists, reads, deletes a file in `appDataFolder` from JVM desktop and Android; records OAuth flow and latency. Needs Kyle to create a free Google Cloud OAuth client.

### T-011
- Desktop app has feature parity with the Android app using the same shared code; keyboard shortcuts (incl. Esc to close dialogs); runnable on Windows 10/11 (jar + instructions, installer later). Reminders via desktop notifications.

### T-012
- `allowBackup` must not restore the device id onto a new phone (F6-11).
- Drive transport per white paper; sync triggers; property + integration tests with fake transport; no lost/duplicated items.
- Must fix (D17): R3-1 and R3-2; re-enable the ignored D17 tests. D18 rule implemented and its test re-enabled.
- Trash purge waits until every peer has synced past the delete.

### T-013
- Kyle completes the Windows + sync checkpoint script.

### T-014
- Android home-screen widget for today's checklist.

### T-015
- Kyle completes the widget checkpoint script.

### Notes carried from T-035/T-036 testing (not failures)
- T-012 (sync): 0.3.0 records each "This and following" delete as a `following:<id>` entry on the item in field_clock/change_log (beside `removed`, `covered`); the merge must carry it.
- Present since 0.2.1: "Edit time…" cuts off Save at 320 dp with 2x text.

### Notes carried from T-016 testing (not failures)
- T-012 (sync): merging two devices can leave an OPEN line that still has `completed_at`; Move then Undo move would tick it. Keep `completed_at` in `DayEdits.move` only when status is DONE.
- T-026/polish: 640 dp landscape cuts the month title to "Decembe..." and opens on the month's first weeks; from code reading (untested), dragging a 02:00 "+1 day" line up slightly lands it at 23:45.
- Closed (D53): a skipped line moved by menu comes back open on Undo move.

### Notes carried from T-022 testing (not failures)
- T-012 (sync): stubs of erased items have no change-log rows, so a first sync must send them as state; an incoming change to a stub must be ignored or clear the mark. Purge needs peer-aware safeguards before sync is enabled.
- T-024 (export): read names from all rows including stubs; task/project exports leave stubs out. A parent or project with no time of its own keeps its name if something under it has time.
- A timer stopped within seconds counts as logged time, so that item's name is kept (from code reading, untested). Re-importing the same file after a purge can list a name twice in Stats.

### Notes carried from T-023 testing (not failures)
- Android receivers, notifications, permission prompts and timing are untested until run on a phone (phone test in handoffs/T-023-dev.md goes into the T-027 script).
- Android backup restores the "already asked" flag, so a new phone would not show the exact-alarm prompt. A 1440-min notification does not say the start is tomorrow. Rotating during the notification permission prompt loses the "Notifications are off" message.

### Notes carried from T-024 testing (not failures)
- Export minutes reconcile with Stats by day and total; "Minutes by item" can differ by up to 1 minute per item per day with time. The formula guard checks only the first character. On Linux/macOS desktop the saved file is owner-only (T-011).
- Share sheet, FileProvider under R8 and Excel display are untested until run on a phone (phone test in handoffs/T-024-dev.md goes into the T-027 script).

### Notes carried from T-025 testing (not failures)
- Restore then Undo (or delete, Undo, Redo) restarts the 30-day trash countdown and the "deleted on" date. No decision covers it yet; raise with Kyle at T-027.
- A page reopened while its own write is still under way shows the old text (seen only with the write held open). Text pending when an item is deleted from outside becomes the latest Undo step (matters for T-012).

### Notes carried from T-026 testing (not failures)
- D64 as worded holds on Android 12+ only; on 8–11 Back on the first screen clears Undo history. Ask Kyle's Android version at T-027.
- Older than T-026: dragging a "+1 day" block up exactly 24 hours does nothing (no data change).

### Notes carried from T-034
- Kyle reported all steps passed on 0.2.1 (2026-12-31 UTC). Android version not reported, so D64's Android 8-11 case is unchecked.
