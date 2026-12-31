# Habit & Daily Planner — White Paper

Oct 17, 2026 · @Kyle

Repository copy, updated 2026-12-31 for version 0.3.0 (the live copy has not been changed).

## Executive summary

We will build a local-first habit and daily-planning app for Android and Windows that costs nothing to run: each device keeps a full SQLite copy, and devices sync through a hidden folder in the user's own Google Drive, with no server of our own.

- **Product:** checklists of tasks and habits, a timer on every item, one-tap duplication and recurrence across days and weeks, and streak/time tracking.
- **Stack (proposed):** Kotlin Multiplatform with Compose Multiplatform for one shared codebase on Android and Windows; SQLDelight for local storage.
- **Sync (decided, D67; not built yet):** an append-only change log per device, merged with hybrid logical clocks (last-writer-wins per field), shipped through the hidden Google Drive `appDataFolder` with Google OAuth sign-in. The sync layer sits behind one interface, so the transport can be swapped for Firestore or Supabase later without touching the data model.
- **How it gets built:** three Claude Code subagents — Researcher, Developer, Tester — coordinate through a shared task board and written handoffs, with Kyle as the decision-maker at defined checkpoints.
- **Version 0.2.0:** a calendar view for adding and rescheduling items on any date (F10), a file import that fills the Plan list with projects and subtasks (F11), editable and reorderable projects with collapsible task lists (F12, F13), reminders (F7), time-log CSV export (F8), undo and redo (F14) and a 30-day trash (F15). The source code was first recovered from the installed 0.1.0 APK (T-019).
- **Version 0.2.1:** a Missed task opens its day, the calendar Day view is a time grid with tick boxes, hidden-list arrows point right, and undo or redo keeps the original deletion date (D65, D66, D68).
- **Version 0.3.0:** deleting or changing a repeating item asks which days it applies to (D69, D70, D72).

## Problem and goals

Most habit apps track yes/no streaks; most planners track to-dos; few combine both with time spent per item, and fewer run natively on both a Windows PC and an Android phone without a subscription.

Goals, in priority order:

1. **One plan, two screens.** A change on the phone appears on the PC on next sync, and both work fully offline.
2. **Zero running cost.** No paid server, database or subscription; the only account needed is the user's existing Google account.
3. **Fast daily loop.** Open the app, see today's checklist, tick or time an item in under 3 seconds.
4. **Low-friction repetition.** Copy a day or a week forward, or set a recurrence rule once.
5. **Honest tracking.** Streaks, completion rate and minutes per habit, computed from the raw log rather than stored counters.

Success criteria for v1: a week of real use on both devices with no lost or duplicated items, sync round-trip under 60 s while both apps are open, and cold start under 1.5 s on a mid-range Android phone.

## Product requirements

The v1 scope is five feature areas; anything not listed is post-v1.

| ID | Area | Requirement | Priority |
| --- | --- | --- | --- |
| F1 | Checklist | Today view lists tasks and habits; tick to complete; reorder by drag; optional sub-items | Must |
| F2 | Timer | Start/pause/stop timer per item; one active timer at a time; manual time entry; optional target duration | Must |
| F3 | Duplication | Copy an item, a whole day, or a whole week to another date range | Must |
| F4 | Recurrence | Daily, specific weekdays, every N days, N times per week; skip or snooze a single instance | Must |
| F5 | Tracking | Streaks, completion %, minutes per item per day/week; history calendar view | Must |
| F6 | Sync | Offline-first on both devices; background sync on Android; sync on focus and every 2 min on desktop | Must |
| F7 | Reminders | Local notifications for timed items at the start time or N minutes before (per-item switch) | Must |
| F8 | Export | CSV export of the time log: one row per time entry over a chosen date range | Must |
| F9 | Widgets | Android home-screen widget for today's checklist | Could |
| F10 | Calendar view | Month, week and day views; add, move and resize tasks and habits on any date from the calendar | Must |
| F11 | Project import | Import projects, tasks and nested subtasks from one fixed-format JSON file; repeatable without duplicates | Should |
| F12 | Project list | Reorder projects by drag; each project’s task list hides and shows from an arrow (down when shown, right when hidden); order is saved and synced, hidden/shown state stays on the device | Must |
| F13 | Project editing | Rename, recolour and delete projects; deleting a project moves it and its tasks to the trash | Must |
| F14 | Undo and redo | Undo and redo every change from the top bar on mobile; history lasts for the session | Must |
| F15 | Trash and hidden rows | Deleted and moved rows hidden by default with show toggles; deleted rows restorable for 30 days, then erased | Must |

Non-functional requirements:

- **Platforms:** Android 8.0+ (API 26) and Windows 10/11 x64.
- **Data ownership:** all data lives on the user's devices and in their own Drive; nothing is sent to a third-party server we control.
- **Integrity:** no item is ever lost or duplicated by sync; deletes are tombstones, never hard deletes, until compaction.
- **Accessibility:** system font scaling, dark mode, keyboard shortcuts on desktop.
- **Update safety:** an update never changes existing tasks, habits, occurrences, time entries or calendar days. Every schema change ships with a migration, a database backup taken before it runs, and a test that migrates a populated database from the previous release and compares it row for row. Every build is signed with the same key, kept in the private repository, so an update installs over the previous version and keeps its data.

## Calendar view (0.2.0)

A List | Calendar switch on the Today screen opens month, week and day views, from which tasks and habits are added, moved and rescheduled on any date. It is built in the shared Compose UI, so Android and Windows get it together. It is separate from the history calendar in F5, which only reports past results.

| View | Shows | Add and edit |
| --- | --- | --- |
| Month | One cell per day with up to three item chips and a “+N” overflow; a dot shows completion for past days and load for future days | Tap a day to open it in Day view; tap “+” on a cell, or long-press it, to add an item dated to that day |
| Week | Seven day columns (Monday start, D5) over a time grid; untimed items sit in an all-day row above it | Drag on an empty slot to create a timed item of that length; drag a block to move it; drag its bottom edge to resize it |
| Day | One-column time grid in the style of Week view, with an all-day row and a tick box on every block and chip (0.2.1, D68) | Tap an empty slot to add; long-press to move; drag the bottom edge to resize; tap a block to open the item. Timer, move to tomorrow, row menu and cascade switch are in List view |

**Behaviour.**

- Quick add opens pre-filled with the date, and with start time and duration when started from the time grid. The user picks Task or Habit; a habit takes the tapped date as its first occurrence and shows the recurrence picker. “From Plan list” places an existing master-list task or subtask in the slot.
- Future recurrences are projected from Schedule rules and are not stored. Only an edited, completed or moved occurrence becomes a row, as the Occurrence rule in the data model already states.
- Day columns follow the logical day (the day-start setting, D14): with a 2 am day start, an item at 1 am appears under the previous day.
- Moves reuse the existing move-to-date and cascade rules, so the cascade toggle is respected and Undo works. Dropping a habit on a day where it already has an occurrence is refused (one copy per day, D9).
- Windows: mouse drag, arrow keys step by day or week, T jumps to today. Android: long-press, then drag.
- Tapping a Missed task opens its day in List view, where it can be ticked (0.2.1, D68).
- Past dates accept new items (D39). Phone month cells show up to three item titles, then +N (D41).
- Data: no new stored fields. One new read is expected on the planning service, a range query for a date span (up to 42 days for a month); the Developer confirms this in the task plan.

**Acceptance (task T-016).**

1. Month view over a 42-day span shows correct completion dots and recurring habits against a reference computation.
2. Dragging a 30-minute slot at 14:00 in Week view creates one occurrence with plannedStart 14:00 and plannedMinutes 30.
3. Dragging a block to another day moves it, and Undo restores it; cascade on and off both behave as in Today.
4. A habit dropped on a day that already has its occurrence is refused with a message.
5. With day start 02:00, an item at 01:00 appears under the previous day.
6. Dark mode and 2× font stay usable, and tap targets are at least 48 dp.

## Project import (0.2.0)

Settings → Import projects reads one JSON file in a fixed format and fills the Plan list with projects, tasks and nested subtasks. The importer only reads the file and never contacts another service. A project planned elsewhere, for example in Asana, can be loaded by producing a file in this format; Claude can generate it from Asana through its Asana connector.

```json
{
  "format": "planner-import",
  "version": 1,
  "projects": [
    {
      "externalId": "asana:1200000000000001",
      "name": "Cardiology elective prep",
      "notes": "",
      "tasks": [
        {
          "externalId": "asana:1200000000000002",
          "title": "Read heart failure guideline",
          "notes": "",
          "dueDate": "2027-01-15",
          "done": false,
          "subtasks": [
            { "externalId": "asana:1200000000000003", "title": "Section 1", "done": true, "subtasks": [] }
          ]
        }
      ]
    }
  ]
}
```

| Field | Required | Meaning |
| --- | --- | --- |
| format, version | Yes | Must be “planner-import” and 1; any other value rejects the file |
| externalId | Yes | Stable key from the source system; the match key on re-import |
| name / title | Yes | Project name or task title |
| notes, dueDate (YYYY-MM-DD), done | No | Copied as given; done defaults to false |
| priority | No | Maps to the Plan list priority levels; omitted means none |
| subtasks | No | Same shape as a task, nested to any depth |

**Rules.**

- The file is validated in full first. A file with any error imports nothing, and the app lists the first errors with their JSON paths.
- Import is repeatable. A row whose externalId already exists is updated (title, notes, due date, done); new rows are added; rows absent from the file are left alone. A field absent from the file keeps the app’s value (D50). The file’s done state also ticks or unticks the days the task is scheduled on (D47); times, schedules and timers are never touched. A matching row that is in the trash is restored and updated (D48).
- The whole import is one atomic write, so a crash leaves the Plan list as it was.
- Imported rows are ordinary changes in the sync log and replicate to the other device.
- Schema: a nullable externalId on Project and Item, unique per type, plus project notes (D49), shipped as schema v3 with a migration (T-017).
- Before anything is written, a preview shows how many projects and tasks will be added and updated; nothing changes until the user confirms.
- The file lists only what should exist. A completed parent with open subtasks stays in the file as done, so its subtasks keep their place in the tree.

## Projects, trash, reminders, export and undo (0.2.0)

Five more features complete v0.2. The upgrade rewrites no existing row; only reminders and the import add columns, in one additive schema v3 migration.

| Feature | Behaviour | Storage |
| --- | --- | --- |
| Project editing | Rename, change colour, drag to reorder, hide or show the task list (arrow down when shown, right when hidden), delete | project name, color and sort\_key already exist; hidden/shown state is a device-only preference |
| Delete and trash | Deleting a task, subtask or project hides it with all its descendants (a project takes its tasks). Deleted rows stay hidden unless “Show deleted” is on; then they show greyed with Restore, which brings back the same tree. Rows deleted for 30 days are erased on the next app start, including rows deleted before 0.2.0 (D55); an erased item with logged time keeps its name, project and type (D57), and the time stays in stats and export | Existing deleted flag; deletion time comes from the field clock, so no new column. Undo or redo keeps the original deletion date, so the 30 days do not restart (0.2.1, D66) |
| Moved rows | “Moved to …” rows are hidden by default; “Show moved” reveals them with Undo move | None |
| Reminders | Per timed item, off by default: at the start time or N minutes before. Re-scheduled after reboot, time-zone or day-start changes and any edit that moves the item; never fire for done, skipped, moved or deleted lines (an unticked line still reminds, D59; a times-per-week habit stays quiet once that week’s quota is met, D60), and a shown notification clears when its line is ticked, skipped, moved or deleted (D61). Exact alarms are a manual Android switch, offered once at first start (D58). Android 13+ asks for notification permission the first time one is switched on | item.reminder\_minutes\_before (nullable) |
| Time-log CSV export | Settings → Export time log; date range, default this week (Monday–Sunday). One row per time entry: logical date, item, kind, project, parent task, start, end, minutes, manual. start and end are empty for hand-entered rows (D62). UTF-8 with standard CSV quoting; Android share sheet, Windows save dialog | None |
| Undo and redo | Top-bar undo and redo on mobile for every change (add, edit, tick, move, reorder, delete, restore, import). History lasts while the app process lives, so Home does not clear it, and neither does Back on Android 12+ (D64; on Android 8–11, Back on the first screen clears it), and is capped at 50 steps; timer start and stop are included (D63); an undo is an ordinary change, so it syncs like any edit | Memory only |

**Storage and size.** The 30-day purge also drops the purged rows’ change-log history once every known device has synced past the delete; with one device that happens at the 30-day mark. No new third-party libraries are added; reminders use the platform notification and alarm APIs.

**Acceptance (tasks T-018 and T-022 to T-025).**

1. T-018: projects reorder by drag and keep their order after restart; the arrow hides and shows the task list; rename and colour changes persist; delete asks first and shows the task count.
2. T-022: delete then restore returns the identical tree; Show deleted and Show moved are off by default; a row deleted 31 days ago is gone after the next start, while its logged minutes remain in stats.
3. T-023: a reminder set 10 minutes before a 09:00 item fires at 08:50, moves with a cascade shift, survives a reboot and is cancelled when the item is done, moved or deleted.
4. T-024: an export over a range with timed, manual and +1-day entries matches the time log row for row, including titles with commas, quotes and line breaks.
5. T-025: every listed change undoes and redoes exactly, including a cascade move and an import, and a new change after an undo clears the redo stack.

## Repeating items (0.3.0)

| Action | Choices | Rules |
| --- | --- | --- |
| Delete… | This one · This and following · All in series | “This and following” removes ticked days too and leaves the item in Plan without a repeat. “All” moves the item to the trash. The first two are restorable for 30 days under “Show deleted” on that day; restoring “This and following” brings back every later day, even after the item was added back to the chosen day (D72). Logged time stays in Stats |
| Change start time, length, name, notes, reminder or timer target | This one (preselected) · This and following · All in series | Ticked days keep their time and length. Plan, Stats and export show the newest name of the series; “This one” never changes it. One Undo reverses one change |
| Change Repeat | This and following · All in series | |

No question for ticking, skipping, the timer, logging time, moving to another date, reordering, priority, project or due date. Schema v4 (`3.sqm`) adds nullable columns only, on `schedule` (a period of a series) and `occurrence` (one day); no existing row is rewritten and the database is backed up first. A value resolves from the day, then the period, then the item.

## Technology stack decision

Recommendation: Kotlin Multiplatform + Compose Multiplatform + SQLDelight, syncing through Google Drive `appDataFolder`. It is the only option compared that is free with no inactivity shutdown and has production-grade clients on both Android and Windows.

**UI and app framework.** JetBrains lists Compose Multiplatform as production-ready for mobile and desktop, desktop meaning Windows, macOS and Linux ([source](https://kotlinlang.org/compose-multiplatform/)). One Kotlin codebase covers UI, domain logic and storage; Android uses native Jetpack Compose. Flutter was the alternative, but its Firebase plugins have no official Windows support ([discussion](https://github.com/firebase/flutterfire/discussions/5557)), which removes its main sync advantage.

**Sync transport options** (all $0):

| Option | Free-tier catch | Windows client | Latency | Verdict |
| --- | --- | --- | --- | --- |
| Google Drive `appDataFolder` + our merge logic | None known; files hidden from user, deleted if app is uninstalled from Drive ([source](https://developers.google.cn/drive/api/guides/appdata?hl=en)) | REST API, any language | Polling, \~30–120 s | **Recommended** |
| Firebase Firestore (Spark plan) | 50,000 reads and 20,000 writes per day; product shut off for the month if exceeded; no billing account needed ([source](https://firebase.google.cn/docs/projects/billing/firebase-pricing-plans?hl=en)) | No official Kotlin/Flutter desktop SDK; REST only | Real-time | Fallback |
| Supabase + PowerSync (free plans) | Supabase pauses after 7 days of inactivity ([source](https://automationatlas.io/answers/supabase-free-tier-limits-2026/)); PowerSync free projects deactivate after 1 week of inactivity ([source](https://powersync.com/pricing)) | PowerSync Kotlin SDK supports Windows x64 ([source](https://docs.powersync.com/client-sdk-references/kotlin-multiplatform)) | Real-time | Best tooling, but two accounts and a vacation could pause sync |
| LAN peer-to-peer | None | Yes | Instant on same Wi-Fi | Fails when phone is away from home |

**Why Drive wins for this app.** It is single-user, so conflicts are rare and simple merge rules suffice; sync volume is tiny (a few KB of changes per day); and it never pauses. The trade-off is polling latency instead of instant push, which matters little for a planner. Because sync sits behind a `SyncTransport` interface, switching to Firestore later is a contained change.

## Data model and sync design

Every write lands in local SQLite and in an append-only change log; sync just exchanges change logs, so the app never waits on the network.

**Entities**

| Entity | Key fields | Notes |
| --- | --- | --- |
| `Item` | id (UUIDv7), kind (task \| habit), title, notes, targetMinutes, sortKey, archived, externalId, doneOverride, reminderMinutesBefore | A template; never tied to one date |
| `Schedule` | itemId, rule (RRULE subset), startDate, endDate; optional title, notes, start time, length, reminder, target | Drives recurrence (F4); the optional fields apply to that period of the series (v4) |
| `Occurrence` | id, itemId, date, status (open \| done \| skipped), sortKey; optional title, notes, reminder, target | One per item per day; created on demand or by duplication (F3); the optional fields apply to that day (v4) |
| `Project` | id, name, color, sortKey, externalId, notes | Groups tasks on the Plan list |
| `TimeEntry` | id, occurrenceId, startedAt, endedAt, manual | Timer sessions (F2); minutes are summed, never stored |
| `Change` | id, deviceId, hlc, entity, entityId, field, value | The sync log; one row per field edit |

**Merge rule.** Each field carries a hybrid logical clock (HLC) timestamp: wall-clock milliseconds plus a counter plus device id. On merge, the higher HLC wins per field (LWW-register CRDT). Deletes set `deleted=true` with an HLC, so a delete and an edit resolve the same way. Merges are commutative and idempotent, so applying a change twice or out of order gives the same result.

**Transport (Drive).** Each device appends its own changes to `changes/<deviceId>/<seq>.jsonl` in `appDataFolder` and only ever writes its own folder, so devices never overwrite each other's files. Each device stores, per peer, the last sequence number it applied. A periodic `snapshot.json` plus log compaction keeps first-time download small.

**Sync triggers.** App start, app focus, after any local write (debounced 5 s), every 2 min while open on desktop, and Android WorkManager every 15 min in background (the platform minimum).

**Auth.** OAuth 2.0 with the non-sensitive `drive.appdata` scope; Android uses Google Sign-In, Windows uses the loopback-redirect desktop flow. Token storage: Android Keystore and Windows Credential Manager.

## Multi-agent development system

The main Claude Code session acts as Orchestrator and delegates to three subagents; no task reaches `done` without passing a Tester verdict, and no architectural or cost decision is made without Kyle.

| Agent | Owns | Can write | Cannot | Output |
| --- | --- | --- | --- | --- |
| Orchestrator (main session) | Task board, routing, asking Kyle | `coordination/` | Write app code; skip a gate | Board updates, questions to Kyle |
| Researcher | Options, evidence, spikes | `docs/research/`, `docs/decisions/` (as Proposed) | Change app code; accept an ADR | Research brief with sources and confidence |
| Developer | Implementation + unit tests | `app/`, `shared/`, build files | Mark a task done; edit acceptance criteria | Dev handoff: files changed, criteria mapping |
| Tester | Test plans, integration and sync tests, verdict | `**/test/**`, `handoffs/*-test.md` | Edit production code | PASS/FAIL verdict with repro steps |

*Diagram: Every task passes the Tester before it is done; decisions go to Kyle (agent flow · 4 agents, 1 decision-maker)*

Research is optional per task; the Developer ↔ Tester loop repeats until PASS or the third FAIL sends the task back to the Orchestrator and Kyle.

**Why subagents cannot ask Kyle directly.** Claude Code subagents return a single result to the main session and cannot prompt the user. Each agent therefore ends with an `OPEN QUESTIONS` block; the Orchestrator batches those into one question to Kyle and records answers in `coordination/DECISIONS.md`.

**Task states:** backlog → research → awaiting-decision → ready → in-dev → in-test → done, with `blocked` reachable from any state.

**Quality gates**

1. **Research gate:** at least two options compared, primary sources linked, confidence stated, unknowns listed.
2. **Decision gate (Kyle):** any ADR, new dependency or external service, scope change, or anything with cost.
3. **Dev gate:** `./gradlew check` green (build, unit tests, ktlint, detekt); handoff maps each acceptance criterion to code.
4. **Test gate:** every acceptance criterion verified; sync property tests prove merges are commutative, idempotent and convergent.
5. **Loop limit:** after 3 Developer ↔ Tester round-trips on one task, the Orchestrator stops and asks Kyle.

## Roadmap and milestones

Five milestones run in order, each closed by a gate; calendar dates get set once M0 is done and the build environment is known.

*Diagram: Each milestone ends at a gate; the first is Kyle accepting the sync decision (roadmap · 5 milestones, 5 gates)*

Sync comes after the local app works, so the data model is proven before it is replicated.

**v0.2 plan.** The workspace holding the source code was lost after CP1, so v0.2 starts by rebuilding the Kotlin source from the installed debug APK, which is unminified and carries the exact schema v2 (T-019), and rewriting the test suite from the specs (T-020). The code then lives in a private GitHub repository with a permanent signing key, and work moves to Claude Code on Kyle’s PC. Features follow in this order: project list and editing (T-018), trash and hidden rows (T-022), project import (T-017), calendar view (T-016), reminders (T-023), CSV export (T-024) and undo and redo (T-025). Reminders and import share one additive schema v3 migration. The Windows app (T-011) and sync (T-012) come after v0.2.

**Backlog, scope to be agreed before building:** routines, a saved preset plan applied to a chosen day (T-039); project priority 1–10 with selectable colour scales, sorting and a saved view (T-040).

## Open questions and decisions needed from Kyle

The list below is the original pre-Milestone-1 list, kept for history. Answers are recorded in `coordination/DECISIONS.md`; D2, D4 and D6 there are still assumed, not confirmed.

- [ ] **D1 — Sync transport.** Accept Google Drive `appDataFolder` (free, no pause, \~1 min latency) over Firestore (real-time, but REST-only on Windows)?
- [ ] **D2 — Google sign-in.** Is a Google account on both devices acceptable as the only login? An OAuth client in “Testing” status has refresh tokens that expire after 7 days, so the app would be published as an unverified personal app; Researcher to confirm the current rules.
- [ ] **D3 — Habit vs task semantics.** Does an unfinished task roll over to tomorrow automatically, or stay on its date as missed?
- [ ] **D4 — Timer rules.** Allow two timers running at once (e.g. “study” and “music”)? v1 assumes one.
- [ ] **D5 — Week start.** Monday or Sunday for weekly duplication and stats?
- [ ] **D6 — Distribution.** Sideload the APK and a Windows installer for personal use, or plan for Play Store / Microsoft Store later?
- [ ] **D7 — Dev environment.** Will development run on your Windows PC (Android Studio + JDK 17+) so the agents can build and run both targets?
- [ ] **D19 — Calendar details.** Allow creating or dropping items on past dates (logged as backfill), and should month view show completion dots or item chips on phone widths?
- [ ] **D20 — Import behaviour.** Confirm that re-import updates title, notes, due date and done but never deletes, and that completion state from the file overwrites the local one.

## References

Pages opened 17 Oct 2026; free-tier terms change, so the Researcher re-checks them at Milestone 0.

1. [Compose Multiplatform — supported platforms](https://kotlinlang.org/compose-multiplatform/) (JetBrains)
2. [PowerSync Kotlin Multiplatform SDK reference](https://docs.powersync.com/client-sdk-references/kotlin-multiplatform)
3. [PowerSync pricing](https://powersync.com/pricing)
4. [Supabase free tier limits 2026](https://automationatlas.io/answers/supabase-free-tier-limits-2026/) (secondary source; confirm on supabase.com/pricing)
5. [Firebase pricing plans — Spark](https://firebase.google.cn/docs/projects/billing/firebase-pricing-plans?hl=en)
6. [FlutterFire Linux and Windows support discussion #5557](https://github.com/firebase/flutterfire/discussions/5557)
7. [Google Drive API — Store application-specific data (appDataFolder)](https://developers.google.cn/drive/api/guides/appdata?hl=en)
8. Kulkarni S, Demirbas M, et al. *Logical Physical Clocks and Consistent Snapshots in Globally Distributed Databases.* OPODIS 2014 — origin of hybrid logical clocks.
9. Shapiro M, Preguiça N, Baquero C, Zawirski M. *Conflict-free Replicated Data Types.* SSS 2011 — LWW-register and convergence properties.
